package io.github.rulermaster1.fitz.background

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RunMode
import io.github.rulermaster1.fitz.data.Schedule
import io.github.rulermaster1.fitz.data.ScheduleType
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Keeps one unique WorkManager job per scheduled Action (DESIGN §5.5, F3, §11.7–8): inexact windows, constraints,
 * min interval 15 min, runs due within 5 min batched onto the same wake-up, global quiet hours. Screen Actions that
 * cannot run now are posted as a Scheduled notification and run at the next unlock within their grace window.
 */
object RoutineScheduler {
    private const val PREFS = "routine_scheduler"
    private const val TAG = "fitz-routine"
    private const val BATCH_MS = 5 * 60_000L
    private const val OVERDUE_MS = 6 * 60 * 60_000L
    internal const val KEY_ID = "routineId"
    internal const val KEY_AT = "at"

    /** Actions whose worker is running right now (never replaced mid-run). */
    internal val running: MutableSet<String> = Collections.synchronizedSet(HashSet())

    private data class Key(val id: String, val enabled: Boolean, val schedule: Schedule, val mode: RunMode)

    @Volatile private var observing = false

    fun observe(app: Application) {
        if (observing) return
        observing = true
        Graph.scope.launch {
            combine(Graph.routines.state, Graph.settings.state) { list, s ->
                list.map { Key(it.id, it.enabled, it.schedule.copy(nextRunAt = null), it.mode) } to listOf(s.quietHoursStart, s.quietHoursEnd, s.routineWifiOnly, s.routineMinBattery)
            }.distinctUntilChanged().collect { withContext(Dispatchers.IO) { reschedule(app) } }
        }
        // Run-at-unlock for deferred screen Actions.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_USER_PRESENT) runPending(context.applicationContext)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Next-run computation
    // -----------------------------------------------------------------------------------------

    /** Next run strictly after [from] (null = never). [lastRunAt] anchors INTERVAL schedules. */
    fun computeNext(s: Schedule, from: Long, lastRunAt: Long? = null): Long? = when (s.type) {
        ScheduleType.NONE -> null
        ScheduleType.ONCE -> s.atEpochMs.takeIf { it > from }
        ScheduleType.DAILY -> atOrNext(from, s.hour, s.minute) { true }
        ScheduleType.WEEKLY -> if (s.daysOfWeek.isEmpty()) null else atOrNext(from, s.hour, s.minute) { iso -> iso in s.daysOfWeek }
        ScheduleType.INTERVAL -> {
            val iv = s.intervalMinutes.coerceAtLeast(15) * 60_000L
            val anchor = lastRunAt ?: from
            var t = anchor + iv
            if (t <= from) t = anchor + ((from - anchor) / iv + 1) * iv
            t
        }
    }

    private inline fun atOrNext(from: Long, h: Int, m: Int, dayOk: (Int) -> Boolean): Long? {
        val c = Calendar.getInstance().apply { timeInMillis = from; set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        repeat(8) {
            val iso = ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1 // Monday = 1 … Sunday = 7
            if (c.timeInMillis > from && dayOk(iso)) return c.timeInMillis
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    /** Moves [t] out of global quiet hours (minutes after midnight; window may wrap midnight). */
    private fun outOfQuiet(t: Long, start: Int?, end: Int?): Long {
        if (start == null || end == null || start == end) return t
        val c = Calendar.getInstance().apply { timeInMillis = t }
        val mod = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val inQuiet = if (start < end) mod in start until end else mod >= start || mod < end
        if (!inQuiet) return t
        val minutesUntilEnd = ((end - mod) + 1440) % 1440
        c.add(Calendar.MINUTE, minutesUntilEnd)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    // -----------------------------------------------------------------------------------------
    // WorkManager
    // -----------------------------------------------------------------------------------------

    private fun workName(id: String) = "routine-$id"

    /** Called by the worker when a slot has been handled (run, deferred or skipped). */
    internal fun markDone(ctx: Context, routineId: String, at: Long) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("done_$routineId", at).apply()
    }

    /** Recomputes every schedule and (re)enqueues work where the time changed. Safe from any thread. */
    @Synchronized
    fun reschedule(ctx: Context) {
        val app = ctx.applicationContext
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val settings = Graph.settings.value
        val t0 = now()
        val due = Graph.routines.all
            .filter { it.enabled && it.schedule.type != ScheduleType.NONE }
            .mapNotNull { r ->
                val stored = prefs.getLong("t_${r.id}", -1L)
                val raw = if (r.schedule.type == ScheduleType.INTERVAL && r.lastRunAt == null && stored > t0) stored
                else computeNext(r.schedule, t0, r.lastRunAt)
                raw?.let { r to outOfQuiet(it, settings.quietHoursStart, settings.quietHoursEnd) }
            }
            .sortedBy { it.second }
        // Batch: anything due within 5 min of a batch's first run wakes up with it.
        var batchStart = -1L
        val aligned = due.map { (r, t) ->
            if (batchStart >= 0 && t - batchStart <= BATCH_MS) r to batchStart else { batchStart = t; r to t }
        }
        val keep = HashSet<String>()
        val edit = prefs.edit()
        for ((r, t) in aligned) {
            keep += r.id
            if (r.id in running) continue
            val stored = prefs.getLong("t_${r.id}", -1L)
            // An overdue slot (phone was off / Doze) that has not run yet: leave it so WorkManager runs it now.
            val done = prefs.getLong("done_${r.id}", -1L)
            if (stored in (t0 - OVERDUE_MS)..t0 && done < stored) continue
            if (stored != t) {
                wm.enqueueUniqueWork(workName(r.id), ExistingWorkPolicy.REPLACE, request(r, t, settings.routineWifiOnly, settings.routineMinBattery))
                edit.putLong("t_${r.id}", t)
            }
            if (r.schedule.nextRunAt != t) Graph.routines.update(r.id) { it.copy(schedule = it.schedule.copy(nextRunAt = t)) }
        }
        prefs.all.keys.filter { it.startsWith("t_") }.map { it.removePrefix("t_") }.filter { it !in keep }.forEach { id ->
            if (id !in running) wm.cancelUniqueWork(workName(id))
            edit.remove("t_$id").remove("done_$id")
            Graph.routines.get(id)?.takeIf { it.schedule.nextRunAt != null }?.let { Graph.routines.update(id) { r -> r.copy(schedule = r.schedule.copy(nextRunAt = null)) } }
        }
        edit.apply()
    }

    private fun request(r: Routine, at: Long, globalWifi: Boolean, globalMinBattery: Int) =
        OneTimeWorkRequestBuilder<RoutineWorker>()
            .setInitialDelay((at - now()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (r.schedule.wifiOnly || globalWifi) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresCharging(r.schedule.chargingOnly)
                    .setRequiresBatteryNotLow(r.schedule.minBattery > 0 || globalMinBattery > 0)
                    .build(),
            )
            .setInputData(workDataOf(KEY_ID to r.id, KEY_AT to at))
            .addTag(TAG)
            .build()

    // -----------------------------------------------------------------------------------------
    // Pending screen runs (run at unlock within grace window)
    // -----------------------------------------------------------------------------------------

    private const val PENDING = "routine_pending"

    fun addPending(ctx: Context, routineId: String, deadline: Long) {
        ctx.getSharedPreferences(PENDING, Context.MODE_PRIVATE).edit().putLong(routineId, deadline).apply()
    }

    fun clearPending(ctx: Context, routineId: String) {
        ctx.getSharedPreferences(PENDING, Context.MODE_PRIVATE).edit().remove(routineId).apply()
    }

    fun runPending(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PENDING, Context.MODE_PRIVATE)
        val t = now()
        val all = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }
        if (all.isEmpty()) return
        val live = all.filter { it.second > t }.map { it.first }
        prefs.edit().clear().apply()
        if (live.isEmpty()) return
        Graph.scope.launch(Dispatchers.Main) {
            delay(1200) // let the unlock animation settle
            for (id in live) {
                AgentNotifier.cancelScheduled(ctx, id)
                val ov = Graph.overlay
                if (Graph.routines.get(id)?.enabled != true) continue
                if (ov == null) { Graph.engine.runRoutine(id, RunSource.SCHEDULE); continue }
                val go = runCatching { ov.showCountdown(id, 5) }.getOrDefault(false)
                if (go) Graph.engine.runRoutine(id, RunSource.SCHEDULE)
            }
        }
    }
}

/** Runs one scheduled Action (F3). */
class RoutineWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(RoutineScheduler.KEY_ID) ?: return Result.success()
        val r = Graph.routines.get(id) ?: return Result.success()
        if (!r.enabled) return Result.success()
        RoutineScheduler.running += id
        try {
            if (!batteryOk(r)) return Result.success()
            when (r.mode) {
                RunMode.BACKGROUND -> runBackground(r)
                RunMode.SCREEN -> if (screenReady()) runOnScreen(r) else defer(r)
                RunMode.AUTO -> if (screenReady()) runOnScreen(r) else if (!runBackground(r)) defer(r)
            }
        } finally {
            RoutineScheduler.markDone(applicationContext, id, inputData.getLong(RoutineScheduler.KEY_AT, now()))
            RoutineScheduler.running -= id
            RoutineScheduler.reschedule(applicationContext)
        }
        return Result.success()
    }

    private fun batteryOk(r: Routine): Boolean {
        val min = maxOf(r.schedule.minBattery, Graph.settings.value.routineMinBattery)
        if (min <= 0) return true
        val bm = applicationContext.getSystemService(BatteryManager::class.java) ?: return true
        if (bm.isCharging) return true
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) >= min
    }

    private fun screenReady(): Boolean = FitzAccessibilityService.instance?.isScreenInteractive == true && Graph.overlay != null

    private suspend fun runBackground(r: Routine): Boolean {
        runCatching { setForeground(foregroundInfo(r)) }
        val pm = applicationContext.getSystemService(PowerManager::class.java)
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fitz:routine")?.apply { setReferenceCounted(false); acquire(20 * 60_000L) }
        return try {
            runCatching { Graph.engine.runRoutineInBackground(r.id, RunSource.SCHEDULE) }.getOrDefault(false)
        } finally {
            runCatching { if (wl?.isHeld == true) wl.release() }
        }
    }

    private suspend fun runOnScreen(r: Routine) {
        val ov = Graph.overlay ?: return defer(r)
        val go = withContext(Dispatchers.Main) { runCatching { ov.showCountdown(r.id, 5) }.getOrDefault(false) }
        if (go) withContext(Dispatchers.Main) { Graph.engine.runRoutine(r.id, RunSource.SCHEDULE) }
    }

    private fun defer(r: Routine) {
        RoutineScheduler.addPending(applicationContext, r.id, now() + r.schedule.graceMinutes.coerceAtLeast(5) * 60_000L)
        AgentNotifier.postScheduled(applicationContext, r)
    }

    private fun foregroundInfo(r: Routine): ForegroundInfo {
        val n = AgentNotifier.workingPlaceholder(applicationContext, r.name)
        return if (Build.VERSION.SDK_INT >= 34) ForegroundInfo(AgentNotifier.WORKING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else ForegroundInfo(AgentNotifier.WORKING_ID, n)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val id = inputData.getString(RoutineScheduler.KEY_ID)
        val name = id?.let { Graph.routines.get(it)?.name } ?: "Fitz"
        val n = AgentNotifier.workingPlaceholder(applicationContext, name)
        return if (Build.VERSION.SDK_INT >= 34) ForegroundInfo(AgentNotifier.WORKING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else ForegroundInfo(AgentNotifier.WORKING_ID, n)
    }
}
