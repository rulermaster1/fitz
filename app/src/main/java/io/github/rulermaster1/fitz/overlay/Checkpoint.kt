package io.github.rulermaster1.fitz.overlay

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.CheckpointAnswer
import io.github.rulermaster1.fitz.agent.UserPrompt
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AskCard
import io.github.rulermaster1.fitz.data.AskOption
import io.github.rulermaster1.fitz.data.AskQuestion
import io.github.rulermaster1.fitz.data.Checkpoint
import io.github.rulermaster1.fitz.data.CheckpointRecord
import io.github.rulermaster1.fitz.data.QuestionType
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// =====================================================================================================================
// Form state — kept in the OverlayModel per prompt id so it survives collapse, tray ↔ chat and recomposition.
// =====================================================================================================================

@Stable
internal class CheckpointForm(val cp: Checkpoint) {
    val values = mutableStateMapOf<String, JsonElement>()
    var page by mutableIntStateOf(0)
    var note by mutableStateOf("")
    var noteOpen by mutableStateOf(false)
    var showErrors by mutableStateOf(false)
    /** One-tap answer in flight (ignore further taps). */
    var submitting by mutableStateOf(false)

    /** Exactly one single-choice question with options and no other inputs: an option tap submits. */
    val oneTap: Boolean get() = cp.questions.size == 1 && cp.questions[0].let { q ->
        (q.type == QuestionType.SINGLE || q.type == QuestionType.COLOR) && q.options.isNotEmpty() || q.type == QuestionType.YES_NO
    }

    init { cp.questions.forEach { q -> defaultFor(q)?.let { values[q.id] = it } } }

    val paged: Boolean get() = cp.questions.size > 2

    fun answered(q: AskQuestion): Boolean = when (val v = values[q.id]) {
        null, is JsonNull -> false
        is JsonArray -> v.isNotEmpty()
        is JsonPrimitive -> v.content.isNotBlank()
        else -> true
    }

    fun missing(): List<AskQuestion> = cp.questions.filter { it.required && !answered(it) }

    fun set(q: AskQuestion, v: JsonElement?) { if (v == null) values.remove(q.id) else values[q.id] = v }

    fun answersJson(): Map<String, JsonElement> = cp.questions.mapNotNull { q -> values[q.id]?.let { q.id to it } }.toMap()

    private fun defaultFor(q: AskQuestion): JsonElement? {
        val d = q.default?.trim()?.takeIf { it.isNotEmpty() }
        return when (q.type) {
            QuestionType.SINGLE, QuestionType.COLOR -> d?.let { dv ->
                q.options.firstOrNull { it.answer.equals(dv, true) || it.label.equals(dv, true) }?.let { JsonPrimitive(it.answer) } ?: JsonPrimitive(dv)
            }
            QuestionType.MULTI -> d?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.map { dv ->
                JsonPrimitive(q.options.firstOrNull { it.label.equals(dv, true) || it.answer.equals(dv, true) }?.answer ?: dv)
            }?.let { JsonArray(it) }
            QuestionType.NUMBER -> num(d?.toDoubleOrNull() ?: q.min ?: 1.0)
            QuestionType.SLIDER -> num(d?.toDoubleOrNull() ?: ((q.min ?: 0.0) + (q.max ?: 100.0)) / 2.0, q.step)
            QuestionType.RATING -> d?.toDoubleOrNull()?.let { num(it) }
            QuestionType.YES_NO -> when (d?.lowercase()) { "true", "yes", "y", "1" -> JsonPrimitive(true); "false", "no", "n", "0" -> JsonPrimitive(false); else -> null }
            QuestionType.DATE, QuestionType.TIME, QuestionType.TEXT -> d?.let { JsonPrimitive(it) }
        }
    }

    companion object {
        fun num(v: Double, step: Double? = null): JsonPrimitive {
            val s = step?.takeIf { it > 0 }
            val r = if (s != null) (v / s).roundToInt() * s else v
            return if (r == r.roundToInt().toDouble()) JsonPrimitive(r.roundToInt()) else JsonPrimitive((r * 100).roundToInt() / 100.0)
        }
    }
}

internal fun OverlayController.formFor(prompt: UserPrompt): CheckpointForm? {
    val cp = prompt.checkpoint ?: return null
    return model.checkpointForms.getOrPut(prompt.id) { CheckpointForm(cp) }
}

// =====================================================================================================================
// The Checkpoint layout (tray and inline chat card)
// =====================================================================================================================

/**
 * Header (app icon + title [+ collapse]) · markdown message · item card · questions (stacked, or a pager with bead
 * progress when > 2) · "Something else…" · action buttons (primary = spectrum). [scrollMax] bounds the middle part.
 */
@Composable
internal fun CheckpointCard(ctl: OverlayController, prompt: UserPrompt, inChat: Boolean, scrollMax: Dp? = null) {
    val c = Fitz.colors
    val form = ctl.formFor(prompt) ?: return
    val cp = form.cp
    val win = if (inChat) Win.CHAT else Win.TRAY
    val scope = rememberCoroutineScope()
    fun answer(raw: String) { ctl.model.checkpointForms.remove(prompt.id); Graph.engine.answer(prompt.id, raw) }
    fun submit(action: String, primary: Boolean) {
        if (primary) {
            val missing = form.missing()
            if (missing.isNotEmpty()) {
                form.showErrors = true
                if (form.paged) form.page = cp.questions.indexOf(missing.first()).coerceAtLeast(0)
                ctl.haptics.tick()
                return
            }
        }
        answer(CheckpointAnswer.encode(action, form.answersJson(), form.note.takeIf { form.noteOpen }))
    }
    // One single-choice question and nothing else to fill: tapping an option IS the answer (no Continue tap).
    val oneTap = form.oneTap
    fun pickSubmit() {
        if (!oneTap || form.submitting) return
        form.submitting = true
        ctl.haptics.tick()
        // Let the selection pop play before the card leaves.
        scope.launch { delay(ONE_TAP_DELAY_MS); answer(CheckpointAnswer.encode(cp.actions.first(), form.answersJson(), form.note.takeIf { form.noteOpen })) }
    }
    fun reply() {
        val t = form.note.trim()
        if (t.isEmpty()) return
        answer(CheckpointAnswer.encode(CheckpointAnswer.REPLY, form.answersJson(), t))
    }

    Column(
        if (inChat) Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.glassRaised)
            .aliveBorder(listOf(c.warn, c.warn.copy(alpha = 0.8f), c.warn.copy(alpha = 0.5f), c.warn)).padding(14.dp)
        else Modifier.fillMaxWidth(),
    ) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (cp.appPackage != null) { AppIcon(cp.appPackage, 22.dp); Spacer(Modifier.width(10.dp)) }
            else { Canvas(Modifier.size(10.dp)) { drawCircle(c.warn) }; Spacer(Modifier.width(10.dp)) }
            Text(cp.title, style = FitzType.title, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (!inChat) Box(Modifier.size(34.dp).clip(CircleShape).squish { ctl.model.trayCollapsed = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.ExpandMore, "Collapse", tint = c.textMuted, modifier = Modifier.size(20.dp))
            }
        }
        Column(
            Modifier.fillMaxWidth().then(if (scrollMax != null) Modifier.heightIn(max = scrollMax).verticalScroll(rememberScrollState()) else Modifier)
                .padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cp.message.isNotBlank()) Markdown(cp.message, Modifier.fillMaxWidth(), color = c.textSecondary)
            cp.card?.let { ItemCard(it) }
            if (cp.questions.isNotEmpty()) {
                if (form.paged) QuestionPager(ctl, form, win) else cp.questions.forEach { q -> QuestionBlock(ctl, form, q, win, onPicked = if (oneTap) ({ pickSubmit() }) else null, immediate = oneTap) }
            }
            // Free-text escape hatch.
            if (!form.noteOpen) {
                Text(
                    "Something else…", style = FitzType.label, color = c.textMuted,
                    modifier = Modifier.clip(FitzShapes.pill).squish { form.noteOpen = true }.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            } else {
                val fr = remember { FocusRequester() }
                LaunchedEffect(Unit) { delay(80); if (inChat) runCatching { fr.requestFocus() } }
                SendField(form.note, { form.note = it }, "Tell Fitz what to do instead", fr, Modifier.imeField(ctl, win, "cp_note", fr)) { reply() }
            }
        }
        Spacer(Modifier.height(12.dp))
        val missing = if (form.showErrors) form.missing() else emptyList()
        if (missing.isNotEmpty()) Text(
            "Answer: " + missing.joinToString { it.label }, style = FitzType.caption, color = c.bad,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 6.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            cp.actions.forEachIndexed { i, a ->
                // One-tap: the options are the primary action; keep only the secondary buttons (Keep looking, Stop).
                if (oneTap && i == 0 && cp.actions.size > 1) return@forEachIndexed
                val stop = CheckpointAnswer.isStop(a)
                FitzButton(
                    a, { scope.launch { submit(a, i == 0) } },
                    style = when { i == 0 -> ButtonStyle.SPECTRUM; stop -> ButtonStyle.DANGER; else -> ButtonStyle.GHOST },
                    modifier = if (i == 0) Modifier.weight(1f, fill = false) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun SendField(value: String, onChange: (String) -> Unit, hint: String, fr: FocusRequester, fieldModifier: Modifier, onSend: () -> Unit) {
    val c = Fitz.colors
    Row(
        Modifier.fillMaxWidth().clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, c.hairline, FitzShapes.pill)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = FitzType.body, color = c.textMuted, maxLines = 1)
            BasicTextField(
                value, onChange, singleLine = true, textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr).then(fieldModifier),
            )
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(if (value.isNotBlank()) Brush.sweepGradient(Spectrum.loop) else Brush.linearGradient(listOf(c.hairline, c.hairline)))
                .squish { onSend() },
            contentAlignment = Alignment.Center,
        ) { Icon(FitzIcons.Send, "Send", tint = if (value.isNotBlank()) Spectrum.Navy else c.textMuted, modifier = Modifier.size(16.dp)) }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Item card: cropped image (Bloom) · title · Fraunces price · Martian Mono facts
// ---------------------------------------------------------------------------------------------------------------------

@Composable
internal fun ItemCard(card: AskCard, compact: Boolean = false) {
    val c = Fitz.colors
    var big by remember(card.imagePath) { mutableStateOf(false) }
    val img by produceState<ImageBitmap?>(null, card.imagePath) {
        value = card.imagePath?.let { p -> withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(p)?.asImageBitmap() }.getOrNull() } }
    }
    Column(
        Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.surfaceRaised.copy(alpha = 0.55f)).border(1.dp, c.hairline, FitzShapes.card)
            .animateContentSize(Motion.bounce()).padding(10.dp),
    ) {
        val image = img
        if (image != null && big && !compact) {
            BloomIn("big" + card.imagePath) {
                Image(
                    image, card.title, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(14.dp)).squish { big = false },
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(verticalAlignment = Alignment.Top) {
            if (image != null && (!big || compact)) {
                val sz = if (compact) 44.dp else 84.dp
                BloomIn(card.imagePath ?: card.title) {
                    Image(
                        image, card.title, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                        modifier = Modifier.size(sz).clip(RoundedCornerShape(if (compact) 10.dp else 14.dp)).border(1.dp, c.hairline, RoundedCornerShape(if (compact) 10.dp else 14.dp))
                            .then(if (compact) Modifier else Modifier.squish { big = true }),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(card.title, style = if (compact) FitzType.label else FitzType.bodyStrong, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                card.subtitle?.let { Text(it, style = FitzType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)) }
                card.price?.let {
                    Text(it, style = if (compact) FitzType.mono else FitzType.headline, color = c.textPrimary, maxLines = 1, modifier = Modifier.padding(top = if (compact) 2.dp else 4.dp))
                }
            }
        }
        if (card.facts.isNotEmpty() && !compact) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                card.facts.forEach { f ->
                    Row(verticalAlignment = Alignment.Top) {
                        Text(f.key.uppercase(), style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
                        Text(f.value, style = FitzType.monoSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.textPrimary, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Questions
// ---------------------------------------------------------------------------------------------------------------------

@Composable
private fun QuestionPager(ctl: OverlayController, form: CheckpointForm, win: Win) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val qs = form.cp.questions
    val page = form.page.coerceIn(0, qs.lastIndex)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${page + 1} of ${qs.size}", style = FitzType.mono, color = c.textSecondary)
            Spacer(Modifier.width(10.dp))
            // Bead progress: answered = filled, current = stretched pill.
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                qs.forEachIndexed { i, q ->
                    val w by animateDpAsState(if (i == page) 16.dp else 6.dp, if (reduce) Motion.reduced() else Motion.jelly(), label = "bead$i")
                    val err = form.showErrors && q.required && !form.answered(q)
                    Box(
                        Modifier.size(w, 6.dp).clip(FitzShapes.pill)
                            .background(
                                when {
                                    err -> c.bad
                                    i == page -> c.accent
                                    form.answered(q) -> c.good
                                    else -> c.hairline
                                },
                            ).squish { form.page = i },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (page > 0) Text("Back", style = FitzType.label, color = c.textMuted, modifier = Modifier.clip(FitzShapes.pill).squish { form.page = page - 1 }.padding(horizontal = 10.dp, vertical = 6.dp))
            if (page < qs.lastIndex) Text("Next", style = FitzType.label, color = c.accent, modifier = Modifier.clip(FitzShapes.pill).squish { form.page = page + 1 }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Spacer(Modifier.height(8.dp))
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                if (reduce) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                else (slideInHorizontally(Motion.bounceOffset) { it / 3 * dir } + fadeIn(tween(160))) togetherWith (slideOutHorizontally(Motion.snapOffset) { -it / 3 * dir } + fadeOut(tween(120)))
            },
            label = "cpPage",
        ) { p ->
            QuestionBlock(ctl, form, qs[p], win, onPicked = { if (p < qs.lastIndex && p == form.page) form.page = p + 1 })
        }
    }
}

@Composable
private fun QuestionBlock(ctl: OverlayController, form: CheckpointForm, q: AskQuestion, win: Win, onPicked: (() -> Unit)? = null, immediate: Boolean = false) {
    val c = Fitz.colors
    val scope = rememberCoroutineScope()
    val err = form.showErrors && q.required && !form.answered(q)
    fun picked() { if (onPicked != null) { if (immediate) onPicked() else scope.launch { delay(260); onPicked() } } }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(q.label, style = FitzType.label, color = if (err) c.bad else c.textSecondary, modifier = Modifier.weight(1f, fill = false))
            if (!q.required) Text("  optional", style = FitzType.caption, color = c.textMuted)
        }
        Spacer(Modifier.height(6.dp))
        when (q.type) {
            QuestionType.SINGLE -> {
                val v = (form.values[q.id] as? JsonPrimitive)?.content
                OptionCards(q.options, setOfNotNull(v), busy = form.submitting) { o -> form.set(q, JsonPrimitive(o.answer)); picked() }
            }
            QuestionType.MULTI -> ChoiceChips(form, q, multi = true) {}
            QuestionType.TEXT -> {
                val fr = remember { FocusRequester() }
                val v = (form.values[q.id] as? JsonPrimitive)?.content.orEmpty()
                QuestionText(v, { form.set(q, if (it.isEmpty()) null else JsonPrimitive(it)) }, q.placeholder ?: "Type here", fr, Modifier.imeField(ctl, win, "q_${q.id}", fr))
            }
            QuestionType.NUMBER -> NumberStepper(form, q)
            QuestionType.YES_NO -> YesNoSegment(form, q) { picked() }
            QuestionType.RATING -> RatingBeads(form, q) { picked() }
            QuestionType.SLIDER -> ValueSlider(form, q)
            QuestionType.DATE -> DateChips(form, q) { picked() }
            QuestionType.TIME -> TimePicker(form, q)
            QuestionType.COLOR -> if (q.options.any { it.image != null } || q.options.size <= 6) {
                val v = (form.values[q.id] as? JsonPrimitive)?.content
                OptionCards(q.options, setOfNotNull(v), busy = form.submitting, colorFallback = true) { o -> form.set(q, JsonPrimitive(o.answer)); picked() }
            } else ColorSwatches(form, q) { picked() }
        }
    }
}

@Composable
private fun QuestionText(value: String, onChange: (String) -> Unit, hint: String, fr: FocusRequester, fieldModifier: Modifier) {
    val c = Fitz.colors
    Box(
        Modifier.fillMaxWidth().clip(FitzShapes.input).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, c.hairline, FitzShapes.input)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        if (value.isEmpty()) Text(hint, style = FitzType.body, color = c.textMuted, maxLines = 1)
        BasicTextField(
            value, onChange, textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(), maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().focusRequester(fr).then(fieldModifier),
        )
    }
}

/** Pause between an option's selection pop and the one-tap submit. */
private const val ONE_TAP_DELAY_MS = 240L

/**
 * Single-choice options as big tappable cards (user feedback: pills were too small). Full-width rows, min 56 dp:
 * leading image / colour / emoji · label · sublabel · check. Options with images (or many short ones) use a
 * 2-column grid with the thumbnail on top. The picked card pops (Jelly) and fills with the accent.
 */
@Composable
internal fun OptionCards(options: List<AskOption>, selected: Set<String>, busy: Boolean = false, colorFallback: Boolean = false, onPick: (AskOption) -> Unit) {
    val withImages = options.any { it.image != null }
    val grid = withImages || (options.size >= 4 && options.all { it.sublabel == null && it.label.length <= 16 })
    if (!grid) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> OptionCard(o, o.answer in selected, busy, colorFallback, tall = false) { onPick(o) } }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
                    row.forEach { o -> Box(Modifier.weight(1f).fillMaxHeight()) { OptionCard(o, o.answer in selected, busy, colorFallback, tall = withImages) { onPick(o) } } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun OptionCard(o: AskOption, selected: Boolean, busy: Boolean, colorFallback: Boolean, tall: Boolean, onClick: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val pop = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected && !reduce) { pop.animateTo(1.05f, tween(90)); pop.animateTo(1f, Motion.jelly()) }
    }
    val img by produceState<ImageBitmap?>(null, o.image) {
        value = o.image?.let { p -> withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(p)?.asImageBitmap() }.getOrNull() } }
    }
    val shape = RoundedCornerShape(18.dp)
    val (emoji, label) = splitEmoji(o.label)
    val swatch = parseHex(o.colorHex) ?: if (colorFallback) namedColor(o.label) else null
    val bg = if (selected) c.accentSoft else c.surfaceRaised.copy(alpha = 0.62f)
    val mod = Modifier.fillMaxWidth().graphicsLayer { scaleX = pop.value; scaleY = pop.value }
        .squish(shape = shape, enabled = !busy, onClick = onClick).clip(shape).background(bg)
        .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.hairline, shape)
    if (tall) {
        Column(mod.fillMaxHeight().padding(8.dp)) {
            val image = img
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(swatch ?: c.hairline), contentAlignment = Alignment.Center) {
                if (image != null) Image(image, label, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                else if (emoji != null) Text(emoji, style = FitzType.headline)
                if (selected) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = c.onAccent, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(label, style = FitzType.bodyStrong, color = if (selected) c.accent else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
            o.sublabel?.let { Text(it, style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) }
        }
    } else {
        Row(mod.fillMaxHeight().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val image = img
            when {
                image != null -> Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
                swatch != null -> Box(Modifier.size(30.dp).clip(CircleShape).background(swatch).border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape))
                emoji != null -> Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { Text(emoji, style = FitzType.title) }
                else -> Box(Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) c.accent else c.textMuted, CircleShape), contentAlignment = Alignment.Center) {
                    if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(c.accent))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = FitzType.bodyStrong, color = if (selected) c.accent else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                o.sublabel?.let { Text(it, style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)) }
            }
            if (selected) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.Check, null, tint = c.accent, modifier = Modifier.size(20.dp)) }
        }
    }
}

/** "🍕 Pizza" → ("🍕", "Pizza"); labels without a leading emoji pass through. */
private fun splitEmoji(label: String): Pair<String?, String> {
    val t = label.trim()
    if (t.isEmpty()) return null to label
    val cp = t.codePointAt(0)
    val isEmoji = Character.getType(cp) == Character.OTHER_SYMBOL.toInt() || Character.isSupplementaryCodePoint(cp) && !Character.isLetterOrDigit(cp)
    if (!isEmoji) return null to label
    val end = t.indexOf(' ').takeIf { it > 0 } ?: return null to label
    val rest = t.substring(end).trim()
    return if (rest.isEmpty()) null to label else t.substring(0, end) to rest
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceChips(form: CheckpointForm, q: AskQuestion, multi: Boolean, onPick: () -> Unit) {
    val cur = form.values[q.id]
    val selected: Set<String> = when (cur) {
        is JsonArray -> cur.mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        is JsonPrimitive -> setOf(cur.content)
        else -> emptySet()
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        q.options.forEach { o ->
            val on = o.answer in selected
            OptionChip(o, on, multi) {
                if (multi) {
                    val next = if (on) selected - o.answer else selected + o.answer
                    form.set(q, if (next.isEmpty()) null else JsonArray(q.options.map { it.answer }.filter { it in next }.map { JsonPrimitive(it) }))
                } else {
                    form.set(q, JsonPrimitive(o.answer)); onPick()
                }
            }
        }
    }
}

/** Chip with an optional sublabel and colour dot; selection springs with Jelly. */
@Composable
private fun OptionChip(o: AskOption, selected: Boolean, multi: Boolean, onClick: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(if (selected) 1.04f else 1f, if (reduce) Motion.reduced() else Motion.jelly(), label = "chip")
    val shape = if (o.sublabel != null) RoundedCornerShape(16.dp) else FitzShapes.pill
    Row(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.squish(onClick = onClick).clip(shape)
            .background(if (selected) c.accentSoft else c.glassRaised)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) c.accent else c.hairline, shape)
            .padding(horizontal = 12.dp, vertical = if (o.sublabel != null) 7.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multi) {
            Box(
                Modifier.size(16.dp).clip(RoundedCornerShape(5.dp)).background(if (selected) c.accent else Color.Transparent)
                    .border(1.5.dp, if (selected) c.accent else c.textMuted, RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) { if (selected) Icon(Icons.Rounded.Check, null, tint = c.onAccent, modifier = Modifier.size(12.dp)) }
            Spacer(Modifier.width(8.dp))
        }
        parseHex(o.colorHex)?.let { col ->
            Box(Modifier.size(14.dp).clip(CircleShape).background(col).border(1.dp, c.hairline, CircleShape))
            Spacer(Modifier.width(7.dp))
        }
        Column {
            Text(o.label, style = FitzType.label, color = if (selected) c.accent else c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            o.sublabel?.let { Text(it, style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }

private fun fmtNum(v: Double): String = if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.2f".format(Locale.US, v).trimEnd('0').trimEnd('.')

@Composable
private fun NumberStepper(form: CheckpointForm, q: AskQuestion) {
    val c = Fitz.colors
    val step = q.step?.takeIf { it > 0 } ?: 1.0
    val v = form.values[q.id].number() ?: q.min ?: 1.0
    fun set(n: Double) { form.set(q, CheckpointForm.num(n.coerceIn(q.min ?: -1e9, q.max ?: 1e9), q.step)) }
    Row(
        Modifier.clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, c.hairline, FitzShapes.pill).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(Icons.Rounded.Remove, enabled = q.min == null || v - step >= q.min - 1e-9) { set(v - step) }
        AnimatedContent(v, transitionSpec = { (fadeIn(tween(120))) togetherWith fadeOut(tween(90)) }, label = "num") { n ->
            Text(fmtNum(n), style = FitzType.mono.copy(fontSize = FitzType.title.fontSize), color = c.textPrimary, modifier = Modifier.widthIn(min = 56.dp).padding(horizontal = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        StepButton(FitzIcons.Add, enabled = q.max == null || v + step <= q.max + 1e-9) { set(v + step) }
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val c = Fitz.colors
    Box(
        Modifier.size(38.dp).graphicsLayer { alpha = if (enabled) 1f else 0.35f }.clip(CircleShape).background(c.glassRaised)
            .then(if (enabled) Modifier.squish(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = c.textPrimary, modifier = Modifier.size(18.dp)) }
}

/** Gummy segmented Yes / No: the thumb stretches 1.3× while travelling, settles with Jelly. */
@Composable
private fun YesNoSegment(form: CheckpointForm, q: AskQuestion, onPick: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val v = (form.values[q.id] as? JsonPrimitive)?.content
    val yesLabel = q.options.getOrNull(0)?.label ?: "Yes"
    val noLabel = q.options.getOrNull(1)?.label ?: "No"
    val target = when (v) { "true" -> 0f; "false" -> 1f; else -> -1f }
    val pos by animateFloatAsState(if (target < 0f) 0f else target, if (reduce) Motion.reduced() else Motion.jelly(), label = "yn")
    val stretch = 1f + 0.3f * (1f - kotlin.math.abs(pos - 0.5f) * 2f).coerceIn(0f, 1f)
    BoxWithConstraints(
        Modifier.widthIn(max = 260.dp).fillMaxWidth().height(42.dp).clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, c.hairline, FitzShapes.pill),
    ) {
        val half = maxWidth / 2
        if (target >= 0f) Box(
            Modifier.offset(x = half * pos).padding(3.dp).size(half - 6.dp, 36.dp)
                .graphicsLayer { scaleX = stretch; scaleY = 1f / kotlin.math.sqrt(stretch) }
                .clip(FitzShapes.pill).background(if (v == "true") c.accent else c.textMuted.copy(alpha = 0.5f)),
        )
        Row(Modifier.fillMaxWidth().height(42.dp)) {
            listOf(true to yesLabel, false to noLabel).forEach { (b, label) ->
                Box(Modifier.weight(1f).height(42.dp).clip(FitzShapes.pill).squish { form.set(q, JsonPrimitive(b)); onPick() }, contentAlignment = Alignment.Center) {
                    Text(label, style = FitzType.button, color = if (v == b.toString()) (if (b) c.onAccent else Color.White) else c.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun RatingBeads(form: CheckpointForm, q: AskQuestion, onPick: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val n = (q.max ?: 5.0).toInt().coerceIn(2, 10)
    val v = form.values[q.id].number()?.toInt() ?: 0
    var popped by remember { mutableIntStateOf(-1) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 1..n) {
            val pop = remember { Animatable(1f) }
            LaunchedEffect(popped) { if (popped == i && !reduce) { pop.snapTo(1.35f); pop.animateTo(1f, Motion.jelly()) } }
            Box(
                Modifier.size(36.dp).clip(CircleShape).squish { form.set(q, JsonPrimitive(i)); popped = i; onPick() }.graphicsLayer { scaleX = pop.value; scaleY = pop.value },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (i <= v) Icons.Rounded.Star else Icons.Rounded.StarBorder, "$i", tint = if (i <= v) c.warn else c.textMuted, modifier = Modifier.size(26.dp))
            }
        }
        if (v > 0) Text("$v/$n", style = FitzType.mono, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun ValueSlider(form: CheckpointForm, q: AskQuestion) {
    val c = Fitz.colors
    val min = (q.min ?: 0.0).toFloat()
    val max = (q.max ?: 100.0).toFloat().coerceAtLeast(min + 0.0001f)
    val step = q.step?.takeIf { it > 0 }?.toFloat()
    val steps = step?.let { (((max - min) / it).roundToInt() - 1).coerceIn(0, 200) } ?: 0
    val v = (form.values[q.id].number()?.toFloat() ?: ((min + max) / 2)).coerceIn(min, max)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = v, onValueChange = { form.set(q, CheckpointForm.num(it.toDouble(), q.step)) }, valueRange = min..max, steps = steps,
            colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.hairline, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        Text(fmtNum(form.values[q.id].number() ?: v.toDouble()), style = FitzType.mono, color = c.textPrimary, modifier = Modifier.widthIn(min = 44.dp))
    }
}

@Composable
private fun DateChips(form: CheckpointForm, q: AskQuestion, onPick: () -> Unit) {
    val c = Fitz.colors
    val v = (form.values[q.id] as? JsonPrimitive)?.content
    if (q.options.isNotEmpty()) { ChoiceChips(form, q, multi = false, onPick); return }
    val today = remember { LocalDate.now() }
    val days = remember(v) {
        val base = (0 until 14).map { today.plusDays(it.toLong()) }
        val d = v?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (d != null && d !in base) listOf(d) + base else base
    }
    val iso = DateTimeFormatter.ISO_LOCAL_DATE
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        days.forEach { d ->
            val key = d.format(iso)
            val on = key == v
            val top = when (d) { today -> "Today"; today.plusDays(1) -> "Tmrw"; else -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
            Column(
                Modifier.squish { form.set(q, JsonPrimitive(key)); onPick() }.clip(RoundedCornerShape(14.dp))
                    .background(if (on) c.accentSoft else c.glassRaised).border(if (on) 1.5.dp else 1.dp, if (on) c.accent else c.hairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(top, style = FitzType.caption, color = if (on) c.accent else c.textMuted)
                Text("${d.dayOfMonth}", style = FitzType.mono, color = if (on) c.accent else c.textPrimary)
                Text(d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = FitzType.monoSmall, color = c.textMuted)
            }
        }
    }
}

@Composable
private fun TimePicker(form: CheckpointForm, q: AskQuestion) {
    val c = Fitz.colors
    if (q.options.isNotEmpty()) { ChoiceChips(form, q, multi = false) {}; return }
    val step = (q.step?.toInt()?.takeIf { it in 1..180 }) ?: 15
    val cur = (form.values[q.id] as? JsonPrimitive)?.content?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val shown = cur ?: remember { LocalTime.now().withSecond(0).withNano(0).let { t -> t.plusMinutes(((step - t.minute % step) % step).toLong()) } }
    fun set(t: LocalTime) = form.set(q, JsonPrimitive(t.format(DateTimeFormatter.ofPattern("HH:mm"))))
    Row(
        Modifier.clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, if (cur == null) c.hairline else c.accent, FitzShapes.pill).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(Icons.Rounded.Remove, true) { set(shown.minusMinutes(step.toLong())) }
        Text(
            shown.format(DateTimeFormatter.ofPattern("HH:mm")), style = FitzType.mono.copy(fontSize = FitzType.title.fontSize),
            color = if (cur == null) c.textMuted else c.textPrimary,
            modifier = Modifier.clip(FitzShapes.pill).squish { set(shown) }.padding(horizontal = 14.dp, vertical = 4.dp),
        )
        StepButton(FitzIcons.Add, true) { set(shown.plusMinutes(step.toLong())) }
    }
    if (cur == null) Text("Tap the time to choose it", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 4.dp, start = 6.dp))
}

/** Colour swatches; the chosen one springs up (Jelly) inside a ring, its name underneath. */
@Composable
private fun ColorSwatches(form: CheckpointForm, q: AskQuestion, onPick: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val v = (form.values[q.id] as? JsonPrimitive)?.content
    Column {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            q.options.forEach { o ->
                val on = o.answer == v
                val col = parseHex(o.colorHex) ?: namedColor(o.label) ?: c.textMuted
                val scale by animateFloatAsState(if (on) 1.18f else 1f, if (reduce) Motion.reduced() else Motion.jelly(), label = "sw")
                Box(Modifier.padding(4.dp).size(38.dp).graphicsLayer { scaleX = scale; scaleY = scale }.squish { form.set(q, JsonPrimitive(o.answer)); onPick() }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(38.dp)) {
                        if (on) drawCircle(Brush.sweepGradient(Spectrum.loop, center), size.minDimension / 2, style = Stroke(2.dp.toPx()))
                        drawCircle(col, size.minDimension / 2 - 5.dp.toPx())
                        drawCircle(Color.White.copy(alpha = 0.18f), size.minDimension / 2 - 5.dp.toPx(), style = Stroke(1.dp.toPx()))
                    }
                    if (on) Icon(Icons.Rounded.Check, null, tint = if (col.luminance() > 0.6f) Color.Black else Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
        val label = q.options.firstOrNull { it.answer == v }?.let { o -> o.label + (o.sublabel?.let { " · $it" } ?: "") }
        Text(label ?: "Pick a colour", style = FitzType.label, color = if (label != null) c.textPrimary else c.textMuted, modifier = Modifier.padding(top = 2.dp, start = 4.dp))
    }
}

private fun Color.luminance(): Float = 0.299f * red + 0.587f * green + 0.114f * blue

internal fun parseHex(hex: String?): Color? {
    val h = hex?.trim()?.removePrefix("#") ?: return null
    return runCatching {
        when (h.length) {
            6 -> Color(0xFF000000 or h.toLong(16))
            8 -> Color(h.toLong(16))
            3 -> Color(0xFF000000 or h.map { "$it$it" }.joinToString("").toLong(16))
            else -> null
        }
    }.getOrNull()
}

private fun namedColor(name: String): Color? = when (name.trim().lowercase().substringBefore(' ')) {
    "red" -> Color(0xFFE53935); "blue", "navy" -> Color(0xFF1E5BD8); "green" -> Color(0xFF2E9E5B); "black" -> Color(0xFF111111)
    "white" -> Color(0xFFF5F5F5); "grey", "gray", "silver" -> Color(0xFF9E9E9E); "yellow" -> Color(0xFFFFD54F); "orange" -> Color(0xFFFF8F00)
    "pink" -> Color(0xFFF48FB1); "purple", "violet" -> Color(0xFF7E57C2); "brown" -> Color(0xFF795548); "beige", "cream" -> Color(0xFFE8DCC4)
    "gold" -> Color(0xFFD4AF37); "teal" -> Color(0xFF00897B); "maroon" -> Color(0xFF800000)
    else -> null
}

// =====================================================================================================================
// Answered checkpoint in history (read-only, compact)
// =====================================================================================================================

@Composable
internal fun CheckpointRecordCard(rec: CheckpointRecord) {
    val c = Fitz.colors
    val cp = rec.checkpoint
    Column(
        Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.card).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (cp.appPackage != null) { AppIcon(cp.appPackage, 16.dp); Spacer(Modifier.width(8.dp)) }
            Text(cp.title, style = FitzType.label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val (txt, col) = when {
                rec.action == null -> "Closed" to c.textMuted
                rec.action == CheckpointAnswer.REPLY -> "Replied" to c.accent
                CheckpointAnswer.isStop(rec.action) -> rec.action to c.bad
                else -> rec.action to c.good
            }
            Text("→ $txt", style = FitzType.monoSmall, color = col, maxLines = 1)
        }
        cp.card?.let { ItemCard(it, compact = true) }
        if (rec.answers.isNotEmpty()) {
            Text(
                rec.answers.entries.joinToString("  ·  ") { (k, v) -> "${cp.questions.firstOrNull { it.id == k }?.label ?: k}: $v" },
                style = FitzType.monoSmall, color = c.textPrimary,
            )
        }
        rec.note?.let { Text("“$it”", style = FitzType.label, color = c.textSecondary) }
    }
}
