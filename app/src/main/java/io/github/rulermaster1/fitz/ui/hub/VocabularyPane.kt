@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.voice.NounDictionary
import io.github.rulermaster1.fitz.voice.VocabEntry
import io.github.rulermaster1.fitz.voice.VocabSource
import io.github.rulermaster1.fitz.voice.VoiceInput

fun sourceLabel(s: VocabSource) = when (s) {
    VocabSource.USER -> "you"
    VocabSource.LEARNED -> "learned"
    VocabSource.MEMORY -> "memory"
    VocabSource.CONTACT -> "contacts"
    VocabSource.MESSAGES -> "your messages"
    VocabSource.APP -> "apps"
}

/** Mind › Vocabulary: your words, learned corrections, automatic terms and a recognition test. */
@Composable
fun VocabularyPane() {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val data by NounDictionary.store.state.collectAsState()
    val version by NounDictionary.version.collectAsState()
    val mems by Graph.memories.state.collectAsState()
    LaunchedEffect(Unit) { NounDictionary.watch(); NounDictionary.refresh(force = true) }
    val auto = remember(data, version, mems) { runCatching { NounDictionary.autoTerms() }.getOrDefault(emptyList()) }
    val yours = data.entries.sortedWith(compareBy<VocabEntry> { it.source != VocabSource.USER }.thenBy { it.term.lowercase() })

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VoiceTestCard()
        SettingsGroup("Your words", footer = "Names, places, foods, family titles and slang from your language — spelled your way. “Sounds like” is how they get misheard (Ammi → “army”).") {
            if (yours.isEmpty()) EmptyBow("No words yet", sub = "Add one, or fix a dictation before sending", modifier = Modifier.fillMaxWidth())
            yours.forEachIndexed { i, e ->
                if (i > 0) RowDivider()
                Row(Modifier.fillMaxWidth().pressable(e.term) { bubbles.show { close -> VocabEditor(e, null, close) } }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.term, style = FitzType.bodyStrong, color = c.textPrimary)
                        Gap(4.dp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            e.soundsLike.forEach { TagChip("≈ $it") }
                            e.language?.takeIf { it.isNotBlank() }?.let { TagChip(it, color = c.accent) }
                            TagChip(sourceLabel(e.source), color = if (e.source == VocabSource.USER) c.good else c.textMuted)
                        }
                        e.note?.takeIf { it.isNotBlank() }?.let { Text(it, style = FitzType.label, color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
        val groups = listOf(VocabSource.MEMORY, VocabSource.CONTACT, VocabSource.MESSAGES, VocabSource.APP)
        SettingsGroup("Learned automatically", footer = "Mined on this phone from memories, apps Fitz uses, opted-in contacts and your own messages (only the words are kept). Tap one to pin, teach or remove it.") {
            if (auto.isEmpty()) Text("Nothing yet", style = FitzType.body, color = c.textMuted, modifier = Modifier.padding(16.dp))
            var first = true
            groups.forEach { src ->
                val list = auto.filter { it.source == src }
                if (list.isEmpty()) return@forEach
                if (!first) RowDivider()
                first = false
                var all by remember(src) { mutableStateOf(false) }
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sourceLabel(src).replaceFirstChar { it.uppercase() }, style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                        Text("${list.size}", style = FitzType.mono, color = c.textMuted)
                    }
                    Gap(8.dp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (if (all) list.take(200) else list.take(24)).forEach { t ->
                            TagChip(if (t.pinned) "• ${t.text}" else t.text, color = if (t.pinned) c.accent else c.textSecondary, onClick = {
                                bubbles.show { close -> AutoTermBubble(t.text, t.pinned, close) }
                            })
                        }
                        if (list.size > 24) TagChip(if (all) "Less" else "+${list.size - 24} more", color = c.accent, onClick = { all = !all })
                    }
                }
            }
            if (data.hidden.isNotEmpty()) {
                RowDivider()
                SettingRow("Removed", subtitle = "${data.hidden.size} words Fitz ignores", onClick = {
                    bubbles.confirm("Restore removed words?", "They can be learned again automatically.", "Restore") { data.hidden.forEach { NounDictionary.store.hide(it, false) } }
                })
            }
        }
    }
}

@Composable
private fun AutoTermBubble(term: String, pinned: Boolean, close: () -> Unit) {
    val bubbles = LocalBubbles.current
    BubbleCard(term) {
        Text("Pinned words are always sent to the recogniser.", style = FitzType.label, color = Fitz.colors.textSecondary)
        Gap(12.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FitzButton(if (pinned) "Unpin" else "Pin", icon = FitzIcons.Pin, style = ButtonStyle.SOFT, onClick = { NounDictionary.store.pin(term, !pinned); close() })
            FitzButton("Teach", icon = FitzIcons.Edit, style = ButtonStyle.SOFT, onClick = { close(); bubbles.show { cl -> VocabEditor(null, term, cl) } })
            FitzButton("Remove", style = ButtonStyle.GHOST, onClick = {
                NounDictionary.store.hide(term); close()
                bubbles.snackbar("Removed $term", "Undo") { NounDictionary.store.hide(term, false) }
            })
        }
    }
}

/** Record once and show what the engine heard, raw and cleaned up. */
@Composable
private fun VoiceTestCard() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val voice = remember { VoiceInput(ctx) }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }
    val status by voice.status.collectAsState()
    val partial by voice.partial.collectAsState()
    val last by voice.last.collectAsState()
    val settings by Graph.settings.state.collectAsState()
    val engine = remember(settings) { voice.engineLabel() }
    SettingsGroup("Test recognition") {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(when (status) {
                        VoiceInput.Status.LISTENING -> partial.ifBlank { "Listening…" }
                        VoiceInput.Status.TRANSCRIBING -> "Transcribing…"
                        VoiceInput.Status.CLEANING -> "Cleaning up…"
                        VoiceInput.Status.ERROR -> "Couldn't listen. Check the microphone."
                        else -> "Say a sentence with your words in it"
                    }, style = FitzType.body, color = c.textPrimary)
                    Text(engine, style = FitzType.monoSmall, color = c.textMuted)
                }
                Spacer(Modifier.padding(4.dp))
                val busy = status == VoiceInput.Status.LISTENING
                FitzButton(if (busy) "Stop" else "Test", icon = FitzIcons.Mic, style = if (busy) ButtonStyle.SOFT else ButtonStyle.SOLID, onClick = {
                    if (busy) voice.stop() else VoiceInput.withPermission(ctx) { voice.start(autoStop = true) { } }
                })
            }
            last?.let { h ->
                Gap(12.dp)
                Text("Heard", style = FitzType.caption, color = c.textMuted)
                Text(h.raw, style = FitzType.body, color = c.textSecondary)
                if (h.text != h.raw) {
                    Gap(6.dp)
                    Text("Cleaned up" + (h.cleanedBy?.let { " · $it" } ?: ""), style = FitzType.caption, color = c.textMuted)
                    Text(h.text, style = FitzType.body, color = c.textPrimary)
                }
            }
        }
    }
}

/** Add / edit a vocabulary word: spelling, sounds-like forms (typed or recorded), origin language, note. */
@Composable
fun VocabEditor(existing: VocabEntry?, presetTerm: String?, close: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    var term by remember { mutableStateOf(existing?.term ?: presetTerm ?: "") }
    val sounds = remember { mutableStateListOf<String>().apply { addAll(existing?.soundsLike.orEmpty()) } }
    var newSound by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(existing?.language ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    val voice = remember { VoiceInput(ctx) }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }
    val status by voice.status.collectAsState()
    var heardMsg by remember { mutableStateOf<String?>(null) }
    BubbleCard(if (existing == null) "New word" else "Edit word") {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            FitzTextField(term, { term = it }, Modifier.fillMaxWidth(), placeholder = "Spelled your way, e.g. Daraz")
            Gap(14.dp)
            Text("Sounds like", style = FitzType.label, color = c.textMuted)
            Gap(6.dp)
            if (sounds.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sounds.toList().forEach { s ->
                        FitzChip(s, onClick = { sounds.remove(s) }, trailing = { androidx.compose.material3.Icon(FitzIcons.Close, "Remove $s", tint = c.textMuted) })
                    }
                }
                Gap(8.dp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitzTextField(newSound, { newSound = it }, Modifier.weight(1f), placeholder = "e.g. the rods")
                HSpace(8.dp)
                FitzButton("Add", style = ButtonStyle.SOFT, enabled = newSound.isNotBlank(), onClick = {
                    val s = newSound.trim(); if (sounds.none { it.equals(s, true) }) sounds += s; newSound = ""
                })
            }
            Gap(8.dp)
            val listening = status == VoiceInput.Status.LISTENING || status == VoiceInput.Status.TRANSCRIBING
            FitzButton(if (listening) "Listening…" else "Say it", icon = FitzIcons.Mic, style = ButtonStyle.GHOST, onClick = {
                if (listening) voice.stop() else VoiceInput.withPermission(ctx) {
                    heardMsg = null
                    voice.start(autoStop = true, onRaw = { raw ->
                        val r = raw.trim().trimEnd('.', '!', '?')
                        heardMsg = "Heard “$r”"
                        if (r.isNotEmpty() && !r.equals(term.trim(), true) && sounds.none { it.equals(r, true) }) sounds += r
                        voice.cancel() // only the raw hearing matters here: skip cleanup
                    }) { }
                }
            })
            heardMsg?.let { Text(it, style = FitzType.label, color = c.textSecondary) }
            Gap(14.dp)
            FitzTextField(language, { language = it }, Modifier.fillMaxWidth(), placeholder = "Language (optional), e.g. Urdu")
            Gap(10.dp)
            FitzTextField(note, { note = it }, Modifier.fillMaxWidth(), placeholder = "Note (optional), e.g. my mother")
            Gap(16.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) FitzButton("Delete", style = ButtonStyle.DANGER, onClick = {
                    NounDictionary.store.remove(existing.id); close()
                    bubbles.snackbar("Deleted", "Undo") { NounDictionary.store.upsert(existing) }
                })
                Spacer(Modifier.weight(1f))
                FitzButton("Cancel", style = ButtonStyle.GHOST, onClick = close)
                FitzButton("Save", enabled = term.isNotBlank(), onClick = {
                    val e = (existing ?: VocabEntry(term = term.trim())).copy(
                        term = term.trim(), soundsLike = sounds.toList().distinct(), language = language.trim().ifEmpty { null },
                        note = note.trim().ifEmpty { null }, source = VocabSource.USER,
                    )
                    NounDictionary.store.upsert(e)
                    close()
                })
            }
        }
    }
}

