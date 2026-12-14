package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.overlay.Markdown
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import io.github.rulermaster1.fitz.update.UpdatePhase
import io.github.rulermaster1.fitz.update.Updates
import io.github.rulermaster1.fitz.update.WhatsNew
import androidx.compose.ui.graphics.Brush

/** Hub › System › Updates: version, status, changelog preview, Check now / Download / Open Downloads, and the toggles. */
@Composable
fun UpdatesSection() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val settings by Graph.settings.state.collectAsState()
    val ui by Updates.state.collectAsState()
    val r = ui.release
    val checking = ui.phase == UpdatePhase.CHECKING
    val skipped = r != null && r.version == settings.skippedVersion

    val status = when (ui.phase) {
        UpdatePhase.IDLE -> "Not checked yet"
        UpdatePhase.CHECKING -> "Checking…"
        UpdatePhase.UP_TO_DATE -> if (ui.noReleases) "Up to date — no releases yet" else "Up to date"
        UpdatePhase.AVAILABLE -> "Fitz ${r?.version} is available" + if (skipped) " · skipped" else ""
        UpdatePhase.DOWNLOADING -> "Downloading Fitz ${r?.version}…"
        UpdatePhase.VERIFYING -> "Checking Fitz ${r?.version}…"
        UpdatePhase.READY -> Updates.readyText(r?.version.orEmpty())
        UpdatePhase.ERROR -> if (r != null) "Fitz ${r.version} couldn't be prepared" else "Couldn't check for updates"
    }
    val checked = if (ui.lastCheckedAt > 0) " · checked ${Fmt.ago(ui.lastCheckedAt)}" else ""

    SettingsGroup("Updates", footer = "From github.com/${BuildConfig.GITHUB_REPO}. Downloads land in your Downloads folder and are checked against the published checksum and Fitz's own signing key; anything that fails is deleted. Android's installer does the update when you open the file.") {
        SettingRow("Fitz ${BuildConfig.VERSION_NAME}", subtitle = status + checked) {
            FitzButton("Check now", style = ButtonStyle.SOFT, loading = checking, enabled = ui.phase != UpdatePhase.DOWNLOADING && ui.phase != UpdatePhase.VERIFYING,
                onClick = { Updates.checkNowAsync() })
        }
        ui.message?.let { msg ->
            Text(msg, style = FitzType.label, color = if (ui.phase == UpdatePhase.ERROR) c.bad else c.textSecondary, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
        }
        if (r != null && ui.phase in setOf(UpdatePhase.AVAILABLE, UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING, UpdatePhase.READY, UpdatePhase.ERROR)) {
            RowDivider()
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.title, style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                    if (r.prerelease) TagChip("Pre-release", color = Spectrum.Gold)
                }
                r.publishedAt?.take(10)?.let { Text("Released $it · ${Fmt.bytes(r.apkSize)}", style = FitzType.caption, color = c.textMuted) }
                if (r.notes.isNotBlank()) {
                    Gap(10.dp)
                    Box(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                        Markdown(r.notes, style = FitzType.label, color = c.textSecondary)
                    }
                    Gap(4.dp)
                    Text("Full release notes", style = FitzType.label, color = c.accent,
                        modifier = Modifier.padding(vertical = 6.dp).pressable("Full release notes") { bubbles.show { NotesCard("What's new in ${r.version}", r.notes) } })
                }
                Gap(12.dp)
                when (ui.phase) {
                    UpdatePhase.DOWNLOADING -> {
                        DownloadBar(if (ui.total > 0) ui.downloaded.toFloat() / ui.total else 0f)
                        Gap(6.dp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (ui.total > 0) "${Fmt.bytes(ui.downloaded)} of ${Fmt.bytes(ui.total)}" else Fmt.bytes(ui.downloaded),
                                style = FitzType.mono, color = c.textSecondary, modifier = Modifier.weight(1f))
                            FitzButton("Cancel", style = ButtonStyle.GHOST, onClick = { Updates.cancelDownload() })
                        }
                    }
                    UpdatePhase.VERIFYING -> FitzButton("Checking…", style = ButtonStyle.SPECTRUM, loading = true, onClick = {})
                    UpdatePhase.READY -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FitzButton("Open Downloads", style = ButtonStyle.SPECTRUM, onClick = { Updates.openDownloads(ctx) })
                            FitzButton("Open release page", style = ButtonStyle.GHOST, onClick = { Updates.openReleasePage(ctx, r) })
                        }
                        if (!skipped) FitzButton("Skip this version", style = ButtonStyle.GHOST, onClick = { Updates.skip(r.version) })
                    }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FitzButton(if (ui.phase == UpdatePhase.ERROR) "Try again" else "Download", style = ButtonStyle.SPECTRUM, enabled = r.shaUrl != null,
                            onClick = { Updates.startDownload(fromUser = true) })
                        if (!skipped) FitzButton("Skip this version", style = ButtonStyle.GHOST, onClick = { Updates.skip(r.version) })
                    }
                }
            }
        }
        RowDivider()
        SwitchRow("Check automatically", settings.autoCheckUpdates, { v -> Graph.settings.update { it.copy(autoCheckUpdates = v) } },
            subtitle = "Daily, and when Fitz starts (at most every 12 h)")
        RowDivider()
        SwitchRow("Download automatically", settings.autoDownloadUpdates, { v -> Graph.settings.update { it.copy(autoDownloadUpdates = v) } },
            subtitle = "On Wi-Fi only; you still open it from Downloads to install")
        RowDivider()
        SwitchRow("Include pre-releases", settings.includePrereleases, { v ->
            Graph.settings.update { it.copy(includePrereleases = v) }
            Updates.checkNowAsync()
        }, subtitle = "Beta builds — newer, less tested")
        settings.skippedVersion?.let { v ->
            RowDivider()
            SettingRow("Skipped $v", subtitle = "Not offered automatically", onClick = { Updates.unskip() }) {
                FitzButton("Undo", style = ButtonStyle.GHOST, onClick = { Updates.unskip() })
            }
        }
        Updates.currentNotes()?.let { notes ->
            RowDivider()
            SettingRow("What's new in ${BuildConfig.VERSION_NAME}", subtitle = "Release notes of this version", onClick = {
                bubbles.show { NotesCard("What's new in ${BuildConfig.VERSION_NAME}", notes) }
            })
        }
    }
}

@Composable
private fun DownloadBar(progress: Float) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), label = "download")
    val shown = if (reduce) progress.coerceIn(0f, 1f) else p
    Box(
        Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surfaceRaised)
            .semantics { contentDescription = "Download ${(shown * 100).toInt()} percent" },
    ) {
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(Spectrum.Gold, Spectrum.Brass))))
    }
}

@Composable
private fun NotesCard(title: String, notes: String, onDone: (() -> Unit)? = null) {
    val c = Fitz.colors
    BubbleCard(title) {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            Markdown(notes, color = c.textPrimary)
        }
        if (onDone != null) {
            Gap(16.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FitzButton("Nice", style = ButtonStyle.SPECTRUM, onClick = onDone)
            }
        }
    }
}

/** First Hub open after an update: shows the release notes once. */
@Composable
fun WhatsNewEffect() {
    val bubbles = LocalBubbles.current
    val wn: WhatsNew? by Updates.whatsNew.collectAsState()
    LaunchedEffect(wn) {
        val w = wn ?: return@LaunchedEffect
        Updates.whatsNewShown()
        bubbles.show { close -> NotesCard("What's new in Fitz ${w.version}", w.notes, onDone = close) }
    }
}
