package io.github.rulermaster1.fitz.ui.hub

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.reports.BugReport
import io.github.rulermaster1.fitz.reports.ReportDrafts
import io.github.rulermaster1.fitz.reports.ReportSender
import io.github.rulermaster1.fitz.reports.ReportSeverity
import io.github.rulermaster1.fitz.reports.ReportSource
import io.github.rulermaster1.fitz.reports.ReportStatus
import io.github.rulermaster1.fitz.reports.ReportTracker
import io.github.rulermaster1.fitz.reports.ReportTracking
import io.github.rulermaster1.fitz.reports.ReportType
import io.github.rulermaster1.fitz.reports.TrackKind
import io.github.rulermaster1.fitz.reports.TrackStatus
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.HubCard
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Bug reports, change and feature requests: System › Your reports, the list, and the editor / status detail.

internal fun typeIcon(t: ReportType): ImageVector = when (t) {
    ReportType.BUG -> FitzIcons.Bug
    ReportType.CHANGE -> FitzIcons.Change
    ReportType.FEATURE -> FitzIcons.Lightbulb
}

@Composable
internal fun statusColor(k: TrackKind): Color {
    val c = Fitz.colors
    return when (k) {
        TrackKind.DRAFT -> c.textSecondary
        TrackKind.LINKING, TrackKind.FILED -> c.accent
        TrackKind.NEEDS_INFO -> c.warn
        TrackKind.PLANNED, TrackKind.IN_PROGRESS -> Spectrum.Gold
        TrackKind.FIXED_INCLUDED, TrackKind.FIXED -> c.good
        TrackKind.FIXED_UPDATE -> Spectrum.Gold
        TrackKind.FIXED_UNRELEASED -> Spectrum.GoldLight
        TrackKind.CLOSED, TrackKind.DISMISSED -> c.textMuted
    }
}

@Composable
private fun StatusPill(s: TrackStatus) = TagChip(s.label, color = statusColor(s.kind))

/** Empty USER drafts are dropped when their editor closes. */
private fun isEmptyDraft(r: BugReport) = r.source == ReportSource.USER && r.status == ReportStatus.DRAFT &&
    listOf(r.title, r.description, r.expected, r.actual).all { it.isBlank() } && r.screenshotPath == null

/** System tab section (kept separate from the updater's section). */
@Composable
fun ReportsSection() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val nav = LocalHubNav.current
    val reports by Graph.reports.state.collectAsState()
    val latest = remember { ReportTracker.latestRelease(ctx) }
    val statuses = remember(reports) { reports.map { ReportTracking.derive(it, ReportTracker.installed, latest) } }
    val crash = reports.lastOrNull { it.source == ReportSource.CRASH && it.status == ReportStatus.DRAFT }
    fun startDraft(type: ReportType) {
        val r = ReportDrafts.fromConversation(null, null, type)
        nav.push(HubScreen.Reports); nav.push(HubScreen.ReportEditor(r.id))
    }
    SettingsGroup("Your reports", footer = "Bugs, changes and feature requests you send to the Fitz project — and whether your version has the fix.") {
        if (crash != null) {
            SettingRow("Fitz crashed recently", subtitle = "Review the crash report and send it", icon = FitzIcons.Bug, onClick = {
                Graph.reports.markSeen(crash.id); nav.push(HubScreen.Reports); nav.push(HubScreen.ReportEditor(crash.id))
            }) { TagChip("Review", color = c.warn) }
            RowDivider()
        }
        SettingRow("Report a bug", subtitle = "You review everything before it's sent", icon = FitzIcons.Bug, onClick = { startDraft(ReportType.BUG) })
        RowDivider()
        SettingRow("Suggest a change or feature", icon = FitzIcons.Lightbulb, onClick = { startDraft(ReportType.FEATURE) })
        RowDivider()
        val drafts = statuses.count { it.kind == TrackKind.DRAFT }
        val open = statuses.count { it.kind in setOf(TrackKind.LINKING, TrackKind.FILED, TrackKind.NEEDS_INFO, TrackKind.PLANNED, TrackKind.IN_PROGRESS) }
        val fixed = statuses.count { it.kind.isFixed }
        val updates = statuses.count { it.kind == TrackKind.FIXED_UPDATE }
        val sub = listOfNotNull(
            drafts.takeIf { it > 0 }?.let { "$it draft${if (it == 1) "" else "s"}" },
            open.takeIf { it > 0 }?.let { "$it open" },
            fixed.takeIf { it > 0 }?.let { "$it fixed" },
        ).joinToString(" · ").ifEmpty { "Nothing filed yet" }
        SettingRow("Your reports", subtitle = sub, icon = FitzIcons.History, onClick = { nav.push(HubScreen.Reports) }) {
            if (updates > 0) TagChip("Fix in an update", color = Spectrum.Gold)
            else if (statuses.any { it.kind == TrackKind.NEEDS_INFO }) TagChip("Needs info", color = c.warn)
        }
    }
}

/** Hub start: "Fitz crashed last time — send a report?" once per crash. */
@Composable
fun CrashPrompt() {
    val nav = LocalHubNav.current
    val bubbles = LocalBubbles.current
    LaunchedEffect(Unit) {
        val r = withContext(Dispatchers.IO) { Graph.reports.unseenCrash() } ?: return@LaunchedEffect
        Graph.reports.markSeen(r.id)
        if ((nav.stack.lastOrNull() as? HubScreen.ReportEditor)?.reportId == r.id) return@LaunchedEffect
        bubbles.confirm(
            "Fitz crashed last time", "Send a report? You review it first; the stack trace and logs are scrubbed of personal data.",
            "Review", cancelLabel = "Not now",
        ) { nav.tab = HubTab.SYSTEM; nav.stack.clear(); nav.push(HubScreen.Reports); nav.push(HubScreen.ReportEditor(r.id)) }
    }
}

@Composable
fun ReportsScreen(onClose: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val nav = LocalHubNav.current
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    val reports by Graph.reports.state.collectAsState()
    val refreshing by ReportTracker.refreshing.collectAsState()
    val error by ReportTracker.lastError.collectAsState()
    LaunchedEffect(Unit) { ReportTracker.refresh(ctx) }
    val latest = remember(refreshing) { ReportTracker.latestRelease(ctx) }
    val rows = remember(reports, latest) { reports.map { it to ReportTracking.derive(it, ReportTracker.installed, latest) } }
    val lastCheck = reports.mapNotNull { it.checkedAt }.maxOrNull()
    fun refresh() = scope.launch { ReportTracker.refresh(ctx, force = true) }
    var addAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            FitzIconButton(FitzIcons.Back, "Back", onClick = onClose, size = 44.dp)
            Text("Your reports", style = FitzType.headline, color = c.textPrimary, modifier = Modifier.weight(1f).padding(start = 6.dp))
            if (refreshing) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { FitzSpinner(20.dp) }
            else FitzIconButton(androidx.compose.material.icons.Icons.Rounded.Sync, "Check status", onClick = { refresh() }, size = 44.dp)
            FitzIconButton(FitzIcons.Add, "New report", size = 44.dp, modifier = Modifier.anchor { addAnchor = it }, onClick = {
                bubbles.menu(addAnchor, ReportType.entries.map { t ->
                    MenuItem(if (t == ReportType.BUG) "Report a bug" else "${t.label} request", typeIcon(t)) {
                        val r = ReportDrafts.fromConversation(null, null, t)
                        nav.push(HubScreen.ReportEditor(r.id))
                    }
                })
            })
        }
        LazyColumn(
            Modifier.fillMaxSize().overscrollSquash(onPullDown = { refresh() }),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "meta") {
                Column {
                    Text(
                        "You have ${ReportTracker.installed}" + (latest?.let { " · latest release $it" } ?: "") +
                            (lastCheck?.let { " · checked ${Fmt.ago(it)}" } ?: ""),
                        style = FitzType.label, color = c.textSecondary,
                    )
                    error?.let { Text(it, style = FitzType.caption, color = c.warn) }
                    Text("Pull down to check GitHub. No account or token needed.", style = FitzType.caption, color = c.textMuted)
                }
            }
            if (rows.isEmpty()) item(key = "empty") {
                EmptyBow("No reports yet", Modifier.fillMaxWidth(), sub = "Report a bug here, or tell Fitz \"file a bug: …\"")
            }
            rows.groupBy { ReportTracking.group(it.second.kind) }.toSortedMap().forEach { (g, list) ->
                item(key = "g$g") { Text(ReportTracking.groupTitle(g).uppercase(), style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(start = 6.dp, top = 10.dp)) }
                items(list.sortedByDescending { it.first.updatedAt }, key = { it.first.id }) { (r, s) ->
                    ReportRow(r, s) { nav.push(HubScreen.ReportEditor(r.id)) }
                }
            }
        }
    }
}

@Composable
private fun ReportRow(r: BugReport, s: TrackStatus, onClick: () -> Unit) {
    val c = Fitz.colors
    HubCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(statusColor(s.kind).copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(typeIcon(r.type), r.type.label, tint = statusColor(s.kind), modifier = Modifier.size(18.dp))
            }
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Text(r.title.ifBlank { "Untitled ${r.type.label.lowercase()}" }, style = FitzType.bodyStrong, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(
                    r.issueNumber?.let { "#$it" },
                    when (r.source) { ReportSource.AGENT -> "by Fitz"; ReportSource.CRASH -> "crash"; ReportSource.USER -> null },
                    r.checkedAt?.let { "checked ${Fmt.ago(it)}" } ?: Fmt.ago(r.updatedAt),
                ).joinToString(" · ")
                Text(meta, style = FitzType.caption, color = c.textMuted)
            }
            HSpace(8.dp)
            StatusPill(s)
        }
    }
}

@Composable
fun ReportEditorScreen(reportId: String, onClose: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    val reports by Graph.reports.state.collectAsState()
    val r = reports.firstOrNull { it.id == reportId }
    if (r == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val store = Graph.reports
    fun edit(fn: (BugReport) -> BugReport) = store.update(reportId, fn)
    fun close() {
        store.get(reportId)?.takeIf { isEmptyDraft(it) }?.let { store.remove(it.id) }
        onClose()
    }
    SafeBackHandler(enabled = !bubbles.isShowing) { close() }
    LaunchedEffect(reportId) { if (!r.seen) store.markSeen(reportId) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching false
                    if (bytes.size > 15_000_000) return@runCatching false
                    val ext = if (ctx.contentResolver.getType(uri)?.contains("png") == true) "png" else "jpg"
                    store.attachScreenshot(reportId, bytes, ext)
                }.getOrDefault(false)
            }
            if (!ok) bubbles.snackbar("Couldn't attach that image")
        }
    }
    var menuAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val editable = r.status == ReportStatus.DRAFT || r.status == ReportStatus.READY
    var busy by remember { mutableStateOf(false) }

    fun withPrepared(block: (ReportSender.Prepared) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { ReportSender.prepare(ctx, store.get(reportId) ?: return@launch) }
                .onSuccess { p -> runCatching { block(p) }.onFailure { bubbles.snackbar("No app can open that") } }
                .onFailure { bubbles.snackbar("Couldn't prepare the report") }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            FitzIconButton(FitzIcons.Back, "Back", onClick = { close() }, size = 44.dp)
            Text(
                when {
                    r.source == ReportSource.CRASH -> "Crash report"
                    r.type == ReportType.BUG -> "Bug report"
                    else -> "${r.type.label} request"
                },
                style = FitzType.headline, color = c.textPrimary, modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            FitzIconButton(FitzIcons.More, "More", size = 44.dp, modifier = Modifier.anchor { menuAnchor = it }, onClick = {
                bubbles.menu(menuAnchor, buildList {
                    if (r.status != ReportStatus.DISMISSED) add(MenuItem("Dismiss", FitzIcons.Close) { store.setStatus(reportId, ReportStatus.DISMISSED) })
                    else add(MenuItem("Restore", FitzIcons.Edit) { store.setStatus(reportId, ReportStatus.DRAFT) })
                    add(MenuItem("Delete", FitzIcons.Delete, danger = true) {
                        bubbles.confirm("Delete this report?", "It's removed from this phone. An issue already filed on GitHub stays there.", "Delete", danger = true) {
                            store.remove(reportId); onClose()
                        }
                    })
                })
            })
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 40.dp)) {
            if (r.status == ReportStatus.SUBMITTED || r.issueNumber != null) {
                TrackingCard(r)
                Gap(12.dp)
            }
            if (r.source == ReportSource.AGENT) {
                Text("Drafted by Fitz during a run. Check it reads right — nothing is sent until you file it.", style = FitzType.label, color = c.textSecondary)
                Gap(10.dp)
            }
            Text("Type", style = FitzType.label, color = c.textSecondary)
            Gap(6.dp)
            HubSegmented(ReportType.entries.map { it.label }, r.type.ordinal, { i -> if (editable) edit { it.copy(type = ReportType.entries[i]) } })
            Gap(14.dp)
            Field("Title", r.title, if (r.type == ReportType.BUG) "e.g. Tapped Attach instead of Send in Gmail" else "One line", editable) { v -> edit { it.copy(title = v) } }
            val h = r.type.sections
            Field(h[0], r.description, if (r.type == ReportType.BUG) "What went wrong, in your words" else "Describe it", editable, multi = true) { v -> edit { it.copy(description = v) } }
            Field(h[1], r.stepsToReproduce, if (r.type == ReportType.BUG) "1. Summon Fitz over Gmail\n2. Ask it to …" else "", editable, multi = true) { v -> edit { it.copy(stepsToReproduce = v) } }
            Field(h[2], r.expected, "", editable, multi = true) { v -> edit { it.copy(expected = v) } }
            Field(h[3], r.actual, "", editable, multi = true, mono = r.source == ReportSource.CRASH) { v -> edit { it.copy(actual = v) } }
            if (r.type == ReportType.BUG) {
                Text("Severity", style = FitzType.label, color = c.textSecondary)
                Gap(6.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReportSeverity.entries.forEach { sv -> FitzChip(sv.label, { if (editable) edit { it.copy(severity = sv) } }, selected = r.severity == sv) }
                }
                Gap(14.dp)
            }
            SettingsGroup("Include", footer = "Personal content is scrubbed: message text, typed text, emails, phone and card numbers, keys and URL queries.") {
                SwitchRow("Device and app info", r.includeDevice, { v -> edit { it.copy(includeDevice = v) } }, subtitle = "Version, Android, model id, settings — never keys")
                if (r.conversationId != null) {
                    RowDivider()
                    SwitchRow("What Fitz did", r.includeRun, { v -> edit { it.copy(includeRun = v) } }, subtitle = "Plan and step names of the run, no message text")
                }
                RowDivider()
                SwitchRow("Recent app logs", r.includeLogs, { v -> edit { it.copy(includeLogs = v) } }, subtitle = if (r.logSnapshot.isNotEmpty()) "Captured at the crash" else "Fitz's own log lines only")
                RowDivider()
                ScreenshotRow(r, onPick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            }
            Gap(8.dp)
            PreviewGroup(r)
            Gap(16.dp)
            val ready = r.title.isNotBlank() || r.description.isNotBlank() || r.actual.isNotBlank()
            FitzButton("Open on GitHub", onClick = {
                withPrepared { p ->
                    if (r.status == ReportStatus.DRAFT) store.setStatus(reportId, ReportStatus.READY)
                    val copied = ReportSender.openIssue(ctx, p)
                    if (copied) bubbles.snackbar("Full report copied — paste it into the issue")
                    else if (p.screenshot != null) bubbles.snackbar("Attach the screenshot with Share… or drag it into the issue")
                    scope.launch { delay(600); bubbles.show { close -> FiledBubble(reportId, close) } }
                }
            }, Modifier.fillMaxWidth(), style = ButtonStyle.SPECTRUM, icon = FitzIcons.Send, enabled = ready && r.status != ReportStatus.DISMISSED, loading = busy)
            Gap(8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FitzButton("Share…", onClick = { withPrepared { p -> ReportSender.share(ctx, p) } }, Modifier.weight(1f), style = ButtonStyle.SOFT, enabled = ready)
                FitzButton("Copy", onClick = { withPrepared { p -> ReportSender.copy(ctx, "# ${p.title}\n\n${p.markdown}"); bubbles.snackbar("Report copied") } }, Modifier.weight(1f), style = ButtonStyle.GHOST, enabled = ready)
            }
            if (r.status != ReportStatus.SUBMITTED && r.status != ReportStatus.DISMISSED) {
                Gap(8.dp)
                FitzButton("I filed it", onClick = { bubbles.show { close -> FiledBubble(reportId, close) } }, Modifier.fillMaxWidth(), style = ButtonStyle.GHOST)
            }
            Gap(10.dp)
            Text(
                "Opens github.com/${BuildConfig.GITHUB_REPO} in your browser with the report filled in. Nothing is sent until you submit it there.",
                style = FitzType.caption, color = c.textMuted,
            )
        }
    }
}

@Composable
private fun Field(label: String, value: String, placeholder: String, enabled: Boolean, multi: Boolean = false, mono: Boolean = false, onChange: (String) -> Unit) {
    val c = Fitz.colors
    Text(label, style = FitzType.label, color = c.textSecondary)
    Gap(6.dp)
    FitzTextField(
        value, { if (enabled) onChange(it) }, Modifier.fillMaxWidth().then(if (multi) Modifier.heightIn(min = 72.dp) else Modifier),
        placeholder = placeholder, singleLine = !multi, minLines = if (multi) 2 else 1, mono = mono,
    )
    Gap(14.dp)
}

@Composable
private fun ScreenshotRow(r: BugReport, onPick: () -> Unit) {
    val c = Fitz.colors
    val path = r.screenshotPath
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, path) {
        value = path?.let { p ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(p, o)
                    var s = 1
                    while (maxOf(o.outWidth, o.outHeight) / s > 360) s *= 2
                    BitmapFactory.decodeFile(p, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val b = bmp
        if (b != null) {
            Image(b, "Screenshot", Modifier.size(56.dp).clip(FitzShapes.input).border(1.dp, c.hairline, FitzShapes.input), contentScale = ContentScale.Crop)
            HSpace(12.dp)
        }
        Column(Modifier.weight(1f)) {
            Text("Screenshot", style = FitzType.bodyStrong, color = c.textPrimary)
            Text(if (path == null) "Optional — choose one to attach" else if (r.includeScreenshot) "Attached when you share" else "Not included", style = FitzType.label, color = c.textSecondary)
        }
        if (path == null) FitzButton("Choose", onClick = onPick, style = ButtonStyle.SOFT)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            FitzIconButton(FitzIcons.Delete, "Remove screenshot", onClick = { Graph.reports.removeScreenshot(r.id) })
            io.github.rulermaster1.fitz.ui.components.GummySwitch(r.includeScreenshot, { v -> Graph.reports.update(r.id) { it.copy(includeScreenshot = v) } })
        }
    }
}

/** Exactly what will be sent (rebuilt after edits settle). */
@Composable
private fun PreviewGroup(r: BugReport) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val text by produceState<String?>(null, show, r) {
        if (!show) { value = null; return@produceState }
        delay(350)
        value = runCatching { ReportSender.prepare(ctx, r) }.getOrNull()?.let { p ->
            "# ${p.title}\n\n${p.markdown}" + if (p.link.truncated) "\n\n(Too long for a link: the page opens with a summary and this full text is copied for you to paste.)" else ""
        } ?: "Couldn't build the preview."
    }
    SettingsGroup("Preview") {
        SettingRow(if (show) "Hide preview" else "Show exactly what will be sent", icon = FitzIcons.Eye, onClick = { show = !show })
        if (show) {
            RowDivider()
            Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                val t = text
                if (t == null) FitzSpinner(20.dp)
                else SelectionContainer { Text(t, style = FitzType.code, color = c.textSecondary) }
            }
        }
    }
}

/** "Filed it?" — optional issue link; otherwise Fitz finds the issue by its hidden marker. */
@Composable
private fun FiledBubble(reportId: String, close: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    var link by remember { mutableStateOf("") }
    BubbleCard("Filed it?") {
        Text("Fitz finds the issue on its own and tracks it. You can also paste its link or number.", style = FitzType.body, color = c.textSecondary)
        Gap(12.dp)
        FitzTextField(link, { link = it }, Modifier.fillMaxWidth(), placeholder = "Issue link or #number (optional)")
        Gap(16.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            FitzButton("Not yet", onClick = close, style = ButtonStyle.GHOST)
            FitzButton("Mark filed", onClick = {
                if (link.isNotBlank() && !ReportTracker.linkManually(reportId, link)) {
                    bubbles.snackbar("That isn't an issue in ${BuildConfig.GITHUB_REPO}")
                    return@FitzButton
                }
                Graph.reports.update(reportId) {
                    it.copy(status = ReportStatus.SUBMITTED, filedAt = it.filedAt ?: System.currentTimeMillis(), lastStatus = it.lastStatus ?: TrackKind.LINKING.name)
                }
                close()
                bubbles.snackbar("Marked as filed — Fitz will track it")
                ReportTracker.schedule(ctx)
                // Give GitHub's search index a moment before looking for the marker.
                Graph.scope.launch { delay(if (link.isBlank()) 20_000 else 500); ReportTracker.refresh(ctx.applicationContext, force = true, onlyId = reportId) }
            })
        }
    }
}

@Composable
private fun TrackingCard(r: BugReport) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val nav = LocalHubNav.current
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    val refreshing by ReportTracker.refreshing.collectAsState()
    val s = remember(r, refreshing) { ReportTracker.status(ctx, r) }
    LaunchedEffect(r.id) { ReportTracker.refresh(ctx, onlyId = r.id) }
    var link by remember { mutableStateOf("") }
    HubCard(Modifier.fillMaxWidth(), raised = true) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(s)
                Text(r.issueNumber?.let { "  Issue #$it" } ?: "", style = FitzType.label, color = c.textSecondary, modifier = Modifier.weight(1f))
                if (refreshing) FitzSpinner(18.dp)
            }
            Gap(8.dp)
            Text(s.explanation, style = FitzType.body, color = c.textPrimary)
            r.issue?.lastComment?.let { cm ->
                Gap(10.dp)
                Column(Modifier.fillMaxWidth().clip(FitzShapes.input).background(c.surface).padding(12.dp)) {
                    Text("Latest comment${r.issue.lastCommentBy?.let { " · $it" } ?: ""}", style = FitzType.caption, color = c.textMuted)
                    Text(cm, style = FitzType.label, color = c.textSecondary, maxLines = 5, overflow = TextOverflow.Ellipsis)
                }
            }
            if (s.kind == TrackKind.LINKING) {
                Gap(10.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FitzTextField(link, { link = it }, Modifier.weight(1f), placeholder = "Paste the issue link or #number")
                    HSpace(8.dp)
                    FitzButton("Link", style = ButtonStyle.SOFT, enabled = link.isNotBlank(), onClick = {
                        if (ReportTracker.linkManually(r.id, link)) { link = ""; scope.launch { ReportTracker.refresh(ctx, force = true, onlyId = r.id) } }
                        else bubbles.snackbar("That isn't an issue in ${BuildConfig.GITHUB_REPO}")
                    })
                }
            }
            Gap(12.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.kind == TrackKind.FIXED_UPDATE) FitzButton("Update", onClick = {
                    nav.stack.clear(); nav.tab = HubTab.SYSTEM
                    bubbles.snackbar("Get ${s.fixedIn ?: "the update"} from Updates in System")
                }, style = ButtonStyle.SOLID)
                r.submittedUrl?.let { u ->
                    FitzButton("Open issue", onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, style = ButtonStyle.GHOST)
                }
                FitzButton("Check now", onClick = { scope.launch { ReportTracker.refresh(ctx, force = true, onlyId = r.id) } }, style = ButtonStyle.SOFT, loading = refreshing)
            }
        }
    }
}
