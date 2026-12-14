package io.github.rulermaster1.fitz.ui.hub

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ScreenSide
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import io.github.rulermaster1.fitz.ui.PermissionActivity
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum

enum class HealthItem { ACCESSIBILITY, ASSISTANT, SIDE_KEY, NOTIFICATIONS, MICROPHONE, BATTERY, PROVIDER }

/** ok = true good, false needs fixing, null = guidance only (cannot be detected). */
data class HealthCheck(val item: HealthItem, val title: String, val detail: String, val ok: Boolean?, val fixLabel: String)

object Health {
    fun accessibilityEnabled(ctx: Context): Boolean {
        if (Graph.accessibilityRunning) return true
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(ctx, FitzAccessibilityService::class.java)
        val split = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        return split.any { ComponentName.unflattenFromString(it) == me }
    }

    fun accessibilityIntent(ctx: Context): Intent {
        val cn = ComponentName(ctx, FitzAccessibilityService::class.java).flattenToString()
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", cn)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", cn) })
    }

    fun assistantHeld(ctx: Context): Boolean {
        val rm = ctx.getSystemService(RoleManager::class.java) ?: return false
        return runCatching { rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT) }.getOrDefault(false)
    }

    fun assistantSettingsIntents(): Array<Intent> = arrayOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    fun notificationsOk(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || PermissionActivity.granted(ctx, Manifest.permission.POST_NOTIFICATIONS))

    fun micOk(ctx: Context) = PermissionActivity.granted(ctx, Manifest.permission.RECORD_AUDIO)

    fun batteryOk(ctx: Context) = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

    fun providerOk(): Boolean {
        val s = Graph.settings.value
        val p = s.provider
        val hasKey = !p.needsKey || Graph.secrets.has(SecretStore.providerKey(p))
        return hasKey && s.configFor(p).lastValidatedAt != null
    }

    fun providerKeySet(): Boolean { val p = Graph.settings.value.provider; return !p.needsKey || Graph.secrets.has(SecretStore.providerKey(p)) }

    val manufacturer: String get() = Build.MANUFACTURER.lowercase()
    val isSamsung get() = manufacturer.contains("samsung")
    val isPixel get() = manufacturer.contains("google")

    fun checks(ctx: Context): List<HealthCheck> {
        val p = Graph.settings.value.provider
        return listOf(
            HealthCheck(HealthItem.ACCESSIBILITY, "Accessibility service", if (accessibilityEnabled(ctx)) "Fitz can see the screen and use apps" else "Needed to see the screen and tap for you", accessibilityEnabled(ctx), "Turn on"),
            HealthCheck(HealthItem.ASSISTANT, "Default assistant", if (assistantHeld(ctx)) "Fitz answers the assist gesture" else "Make Fitz the digital assistant app", assistantHeld(ctx), "Set"),
            HealthCheck(HealthItem.SIDE_KEY, "Side key", if (isSamsung) "Map press-and-hold to the digital assistant" else "Press and hold the power button to summon", null, "How"),
            HealthCheck(HealthItem.NOTIFICATIONS, "Notifications", if (notificationsOk(ctx)) "Progress, results and questions" else "Blocked — background results stay silent", notificationsOk(ctx), "Allow"),
            HealthCheck(HealthItem.MICROPHONE, "Microphone", if (micOk(ctx)) "Voice input ready" else "Needed to talk to Fitz", micOk(ctx), "Allow"),
            HealthCheck(HealthItem.BATTERY, "Battery optimisation", if (batteryOk(ctx)) "Scheduled Actions run on time" else "Android may delay scheduled Actions", batteryOk(ctx), "Exempt"),
            HealthCheck(HealthItem.PROVIDER, "Provider key", when {
                providerOk() -> "${p.display} key works"
                providerKeySet() -> "${p.display} key not tested yet"
                else -> "No key for ${p.display}"
            }, providerOk(), "Fix"),
        )
    }

    fun requestNotifications(ctx: Context, after: (Boolean) -> Unit = {}) {
        if (Build.VERSION.SDK_INT >= 33 && !PermissionActivity.granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
            PermissionActivity.request(ctx, arrayOf(Manifest.permission.POST_NOTIFICATIONS)) { ok -> if (!ok) openNotificationSettings(ctx); after(ok) }
        } else if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) { openNotificationSettings(ctx); after(false) } else after(true)
    }

    fun openNotificationSettings(ctx: Context) {
        ctx.tryStart(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
            appDetails(ctx),
        )
    }

    fun appDetails(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    fun requestMic(ctx: Context, after: (Boolean) -> Unit = {}) {
        PermissionActivity.request(ctx, arrayOf(Manifest.permission.RECORD_AUDIO)) { ok -> if (!ok) ctx.tryStart(appDetails(ctx)); after(ok) }
    }

    /**
     * Opens the system battery-optimisation list (no permission needed, unlike the direct "allow?" dialog that
     * requires REQUEST_IGNORE_BATTERY_OPTIMIZATIONS); falls back to Fitz's App info › Battery.
     */
    fun requestBattery(ctx: Context) {
        val opened = ctx.tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails(ctx))
        if (opened) android.widget.Toast.makeText(ctx, "Find Fitz (show all apps) and set it to “Don't optimise” / “Unrestricted”", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Increments whenever the host lifecycle resumes (re-check permissions after returning from Settings). */
@Composable
fun rememberResumeTick(): Int {
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return tick
}

/**
 * Request the assistant role. ROLE_ASSISTANT is usually not requestable, so when the dialog is refused or
 * unavailable we open the system "Digital assistant app" screen instead.
 */
@Composable
fun rememberAssistantRequester(onResult: (Boolean) -> Unit = {}): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val held = Health.assistantHeld(ctx)
        if (!held) ctx.tryStart(*Health.assistantSettingsIntents())
        onResult(held)
    }
    return {
        val rm = ctx.getSystemService(RoleManager::class.java)
        val intent = runCatching {
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT) else null
        }.getOrNull()
        if (intent != null && runCatching { launcher.launch(intent) }.isSuccess) Unit
        else ctx.tryStart(*Health.assistantSettingsIntents())
    }
}

/** Device-specific side-key instructions (Samsung, Pixel, others). */
@Composable
fun SideKeyGuide(modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    Column(modifier) {
        val steps = when {
            Health.isSamsung -> listOf("Open Settings › Advanced features › Side button", "Under Press and hold, choose Digital assistant", "Make sure Fitz is the default digital assistant")
            Health.isPixel -> listOf("Open Settings › System › Gestures", "Press and hold power button › Digital assistant", "Make sure Fitz is the default digital assistant")
            else -> listOf("Set Fitz as the default digital assistant app", "In your phone's button or gesture settings, map press-and-hold to the assistant", "Or add the Fitz quick-settings tile")
        }
        Text(
            when { Health.isSamsung -> "On this Samsung"; Health.isPixel -> "On this Pixel"; else -> "On this phone" },
            style = FitzType.label, color = c.textMuted,
        )
        Spacer(Modifier.height(8.dp))
        steps.forEachIndexed { i, s ->
            Row(Modifier.padding(vertical = 4.dp)) {
                Text("${i + 1}", style = FitzType.mono, color = c.accent, modifier = Modifier.width(22.dp))
                Text(s, style = FitzType.body, color = c.textPrimary)
            }
        }
        Spacer(Modifier.height(10.dp))
        io.github.rulermaster1.fitz.ui.components.FitzButton(
            if (Health.isSamsung) "Open Side button settings" else "Open gesture settings",
            onClick = {
                val samsung = Intent().setClassName("com.android.settings", "com.android.settings.Settings\$FunctionKeySettingsActivity")
                val gestures = Intent("android.settings.GESTURE_SETTINGS")
                if (Health.isSamsung) ctx.tryStart(samsung, Intent(Settings.ACTION_SETTINGS)) else ctx.tryStart(gestures, Intent(Settings.ACTION_SETTINGS))
            },
            style = io.github.rulermaster1.fitz.ui.components.ButtonStyle.SOFT,
        )
    }
}

/** A compact card used for a single health line. */
@Composable
fun HealthLine(check: HealthCheck, onFix: () -> Unit) {
    val c = Fitz.colors
    SettingRow(
        check.title, subtitle = check.detail,
        leading = { StatusDot(when (check.ok) { true -> c.good; false -> c.warn; null -> c.textMuted }, size = 10.dp) },
    ) {
        if (check.ok != true) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(c.accentSoft).border(1.dp, c.accent.copy(alpha = 0.4f), RoundedCornerShape(50))
                    .pressable("${check.fixLabel} ${check.title}", onClick = onFix).padding(horizontal = 14.dp, vertical = 10.dp),
            ) { Text(check.fixLabel, style = FitzType.button, color = c.accent) }
        } else Text("✓", style = FitzType.title, color = c.good, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

