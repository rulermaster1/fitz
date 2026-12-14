package io.github.rulermaster1.fitz.ui.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ConversationKind
import io.github.rulermaster1.fitz.data.ConversationMeta
import io.github.rulermaster1.fitz.data.Folder
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.hub.ActionEditor
import io.github.rulermaster1.fitz.ui.hub.AppCatalog
import io.github.rulermaster1.fitz.ui.hub.BubbleCard
import io.github.rulermaster1.fitz.ui.hub.BubbleHost
import io.github.rulermaster1.fitz.ui.hub.BubbleState
import io.github.rulermaster1.fitz.ui.hub.Gap
import io.github.rulermaster1.fitz.ui.hub.HSpace
import io.github.rulermaster1.fitz.ui.hub.LocalInOverlay
import io.github.rulermaster1.fitz.ui.hub.SafeBackHandler
import io.github.rulermaster1.fitz.ui.hub.SettingRow
import io.github.rulermaster1.fitz.ui.hub.StatusDot
import io.github.rulermaster1.fitz.ui.hub.anchor
import io.github.rulermaster1.fitz.ui.hub.cascade
import io.github.rulermaster1.fitz.ui.hub.overscrollSquash
import io.github.rulermaster1.fitz.ui.hub.pressable
import io.github.rulermaster1.fitz.ui.hub.rememberBubbleState
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

enum class HistoryFilter(val label: String) { ALL("All"), CHATS("Chats"), RUNS("Action runs"), PINNED("Pinned"), NEEDS("Needs you"), APPLET("Has applet"), ARCHIVED("Archived"), THIS_APP("This app") }

/** Drag-to-folder state (root coordinates). */
private class DragState {
    var active by mutableStateOf(false)
    var pos by mutableStateOf(Offset.Zero)
    var count by mutableStateOf(0)
    var hoverFolder by mutableStateOf<String?>(null)
    val folderBounds = HashMap<String, Rect>()
}

/**
 * History (DESIGN §3.6). Used inside the overlay drawer and full-screen in the Hub. No Activity-only APIs:
 * menus, editors and confirmations are in-composition bubbles.
 */
@Composable
fun HistoryScreen(
    currentConversationId: String?,
    originPackage: String?,
    onOpen: (String) -> Unit,
    onNewChat: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    inOverlay: Boolean = true,
) {
    CompositionLocalProvider(LocalInOverlay provides inOverlay) {
        val bubbles = rememberBubbleState()
        BubbleHost(modifier.fillMaxSize(), bubbles) {
            HistoryContent(currentConversationId, originPackage, onOpen, onNewChat, onClose, bubbles, inOverlay)
        }
    }
}

@Composable
private fun HistoryContent(
    currentConversationId: String?,
    originPackage: String?,
    onOpen: (String) -> Unit,
    onNewChat: () -> Unit,
    onClose: () -> Unit,
    bubbles: BubbleState,
    inOverlay: Boolean,
) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val focus = LocalFocusManager.current
    val idx by Graph.conversations.state.collectAsState()
    val prefsVersion by HistoryPrefs.version.collectAsState()

    var query by remember { mutableStateOf("") }
    val hasThisApp = originPackage != null && idx.conversations.any { it.originPackage == originPackage || originPackage in it.appsTouched }
    var filter by remember(originPackage) { mutableStateOf(if (hasThisApp) HistoryFilter.THIS_APP else HistoryFilter.ALL) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val folding = remember { mutableStateMapOf<String, () -> Unit>() }
    val drag = remember { DragState() }
    var editorDraft by remember { mutableStateOf<Routine?>(null) }
    val searchFocus = remember { FocusRequester() }
    var firstPass by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { AppCatalog.load(ctx); delay(650); firstPass = false }

    // Drawer Peel: rotates in 6° about the left edge (Bounce).
    val peel = remember { Animatable(if (reduce || !inOverlay) 1f else 0f) }
    LaunchedEffect(Unit) { peel.animateTo(1f, if (reduce) tween(150) else Motion.bounce()) }

    // Search: `in:app` tokens + free text; message bodies searched off the main thread.
    val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val appTokens = tokens.filter { it.startsWith("in:", ignoreCase = true) }.map { it.substring(3) }
    val text = tokens.filterNot { it.startsWith("in:", ignoreCase = true) }.joinToString(" ")
    val hits by produceState<Set<String>?>(null, text, idx) {
        if (text.isBlank()) { value = null; return@produceState }
        delay(180)
        value = withContext(Dispatchers.IO) { Graph.conversations.search(text).map { it.id }.toSet() }
    }

    val inSelection = selected.isNotEmpty()
    SafeBackHandler(enabled = inSelection) { selected.clear() }

    val filtered = remember(idx, filter, appTokens, text, hits, originPackage) {
        idx.conversations.filter { m ->
            val passFilter = when (filter) {
                HistoryFilter.ALL -> !m.archived
                HistoryFilter.CHATS -> !m.archived && m.kind != ConversationKind.ROUTINE_RUN
                HistoryFilter.RUNS -> !m.archived && m.kind == ConversationKind.ROUTINE_RUN
                HistoryFilter.PINNED -> !m.archived && m.pinned
                HistoryFilter.NEEDS -> !m.archived && m.status == io.github.rulermaster1.fitz.data.ConversationStatus.NEEDS_USER
                HistoryFilter.APPLET -> !m.archived && m.appletIds.isNotEmpty()
                HistoryFilter.ARCHIVED -> m.archived
                HistoryFilter.THIS_APP -> !m.archived && originPackage != null && (m.originPackage == originPackage || originPackage in m.appsTouched)
            }
            passFilter && appTokens.all { HistoryOps.matchesApp(ctx, m, it) } &&
                (text.isBlank() || m.title.contains(text, true) || m.preview.contains(text, true) || (hits?.contains(m.id) == true) ||
                    (m.routineId != null && Graph.routines.get(m.routineId)?.name?.contains(text, true) == true))
        }.sortedByDescending { it.updatedAt }
    }
    val sectioned = query.isBlank() && filter == HistoryFilter.ALL

    fun foldThen(id: String, action: () -> Unit) { folding[id] = action }
    fun archive(ids: List<String>) {
        ids.forEach { id -> foldThen(id) { Graph.conversations.setArchived(id, true) } }
        bubbles.snackbar(if (ids.size == 1) "Archived" else "Archived ${ids.size}", "Undo") { ids.forEach { Graph.conversations.setArchived(it, false) } }
    }
    fun delete(ids: List<String>) {
        bubbles.confirm(if (ids.size == 1) "Delete this chat?" else "Delete ${ids.size} chats?", "Messages and run receipts are removed. This can't be undone.", "Delete", danger = true) {
            ids.forEach { id -> foldThen(id) { Graph.conversations.delete(id) } }
            selected.clear()
        }
    }
    fun exportMd(ids: List<String>) = scope.launch {
        val convs = ids.mapNotNull { HistoryOps.load(it) }
        if (convs.isEmpty()) return@launch
        val md = convs.joinToString("\n\n---\n\n") { HistoryOps.markdown(it) }
        HistoryOps.share(ctx, if (convs.size == 1) convs[0].meta.title else "${convs.size} Fitz chats", md, markdown = true)
    }
    fun moveTo(ids: List<String>, folderId: String?) {
        val before = ids.associateWith { Graph.conversations.meta(it)?.folderId }
        ids.forEach { Graph.conversations.move(it, folderId) }
        val name = folderId?.let { f -> idx.folders.firstOrNull { it.id == f }?.name } ?: "no folder"
        bubbles.snackbar("Moved ${if (ids.size == 1) "" else "${ids.size} "}to $name", "Undo") { before.forEach { (id, f) -> Graph.conversations.move(id, f) } }
        selected.clear()
    }
    fun folderPicker(ids: List<String>, anchor: Offset? = null) {
        bubbles.show(anchor) { close ->
            BubbleCard("Move to") {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    SettingRow("No folder", onClick = { close(); moveTo(ids, null) })
                    idx.folders.sortedBy { it.order }.forEach { f ->
                        SettingRow(f.name, leading = { StatusDot(Color(HistoryPrefs.color(ctx, f.id, f.color) ?: 0xFF7C7F90), size = 10.dp) }, onClick = { close(); moveTo(ids, f.id) })
                    }
                    SettingRow("New folder…", icon = FitzIcons.Add, onClick = {
                        close()
                        nameBubble(bubbles, "New folder", "", "Create") { name -> val f = Graph.conversations.createFolder(name); moveTo(ids, f.id) }
                    })
                }
            }
        }
    }
    fun saveAsAction(id: String) {
        bubbles.snackbar("Drafting an Action…")
        scope.launch {
            runCatching { Graph.engine.draftActionFrom(id) }
                .onSuccess { r -> editorDraft = if (r.sourceConversationId == null) r.copy(sourceConversationId = id) else r }
                .onFailure { bubbles.snackbar("Couldn't draft: ${it.message ?: "error"}") }
        }
    }
    fun rowMenu(m: ConversationMeta, anchor: Offset?) {
        bubbles.menu(anchor, listOf(
            MenuItem("Rename", FitzIcons.Edit) { nameBubble(bubbles, "Rename", m.title, "Save") { Graph.conversations.rename(m.id, it) } },
            MenuItem("Move to folder", Icons.Rounded.DriveFileMove) { folderPicker(listOf(m.id), anchor) },
            MenuItem(if (m.pinned) "Unpin" else "Pin", FitzIcons.Pin) { Graph.conversations.setPinned(m.id, !m.pinned) },
            MenuItem(if (m.savedRoutineId != null) "Saved as Action ✓" else "Save as Action", FitzIcons.Actions) { saveAsAction(m.id) },
            MenuItem("Duplicate", Icons.Rounded.ContentCopy) { scope.launch { HistoryOps.duplicate(m.id)?.let { bubbles.snackbar("Duplicated") } } },
            MenuItem("Export (Markdown)", Icons.Rounded.IosShare) { exportMd(listOf(m.id)) },
            MenuItem("Share as text", Icons.Rounded.IosShare) { scope.launch { HistoryOps.load(m.id)?.let { HistoryOps.share(ctx, m.title, HistoryOps.plainText(it), markdown = false) } } },
            if (m.archived) MenuItem("Unarchive", Icons.Rounded.Unarchive) { Graph.conversations.setArchived(m.id, false) }
            else MenuItem("Archive", Icons.Rounded.Archive) { archive(listOf(m.id)) },
            MenuItem("Delete", FitzIcons.Delete, danger = true) { delete(listOf(m.id)) },
        ))
    }
    fun folderMenu(f: Folder, anchor: Offset?) {
        bubbles.menu(anchor, listOf(
            MenuItem("Rename", FitzIcons.Edit) { nameBubble(bubbles, "Rename folder", f.name, "Save") { Graph.conversations.renameFolder(f.id, it) } },
            MenuItem("Colour", FitzIcons.Sparkle) {
                bubbles.show(anchor) { close ->
                    BubbleCard("Colour") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HistoryOps.FolderColors.forEach { col ->
                                Box(Modifier.size(44.dp).pressable("Colour") { HistoryPrefs.setColor(ctx, f.id, col); close() }, contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(26.dp).clip(CircleShape).background(Color(col)))
                                }
                            }
                        }
                        Gap(8.dp)
                        FitzButton("No colour", style = ButtonStyle.GHOST, onClick = { HistoryPrefs.setColor(ctx, f.id, null); close() })
                    }
                }
            },
            MenuItem("Delete", FitzIcons.Delete, danger = true) {
                bubbles.show { close ->
                    BubbleCard("Delete ${f.name}?") {
                        Text("Keep its chats (they move out of the folder) or delete them too.", style = FitzType.body, color = c.textSecondary)
                        Gap(18.dp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                            FitzButton("Cancel", style = ButtonStyle.GHOST, onClick = close)
                            FitzButton("Keep chats", style = ButtonStyle.SOFT, onClick = { close(); Graph.conversations.deleteFolder(f.id, false) })
                            FitzButton("Delete all", style = ButtonStyle.DANGER, onClick = { close(); Graph.conversations.deleteFolder(f.id, true) })
                        }
                    }
                }
            },
        ))
    }

    val rowActions = RowActions(
        onTap = { m -> if (inSelection) toggle(selected, m.id) else onOpen(m.id) },
        onSelect = { m -> selected[m.id] = true },
        onMenu = ::rowMenu,
        onPin = { m -> Graph.conversations.setPinned(m.id, !m.pinned); bubbles.snackbar(if (m.pinned) "Unpinned" else "Pinned") },
        onArchive = { m -> if (m.archived) Graph.conversations.setArchived(m.id, false) else archive(listOf(m.id)) },
        onResume = { m -> Graph.engine.resumeParked(m.id); onOpen(m.id) },
        onDragStart = { m, p -> if (m.id !in selected) selected[m.id] = true; drag.active = true; drag.count = selected.size; drag.pos = p },
        onDrag = { p ->
            drag.pos = p
            drag.hoverFolder = drag.folderBounds.entries.firstOrNull { it.value.contains(p) }?.key
        },
        onDragEnd = {
            val target = drag.hoverFolder
            drag.active = false; drag.hoverFolder = null
            if (target != null) moveTo(selected.keys.toList(), target)
        },
    )

    var hostOrigin by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { hostOrigin = it.positionInRoot() }
            .graphicsLayer {
                val p = peel.value
                rotationY = 6f * (1f - p)
                alpha = (0.4f + 0.6f * p).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(0f, 0.5f)
                cameraDistance = 16f * density
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            // Header
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FitzIconButton(if (inOverlay) FitzIcons.Close else FitzIcons.Back, "Close history", onClick = onClose, size = 44.dp)
                Text("History", style = FitzType.headline, color = c.textPrimary, modifier = Modifier.weight(1f).padding(start = 4.dp))
                FitzButton("New chat", icon = FitzIcons.NewChat, style = ButtonStyle.SOFT, onClick = onNewChat)
            }
            // Search
            SearchField(query, { query = it }, searchFocus, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            // Filters
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HistoryFilter.entries.filter { it != HistoryFilter.THIS_APP || originPackage != null }, key = { it.name }) { f ->
                    FitzChip(
                        if (f == HistoryFilter.THIS_APP && originPackage != null) AppCatalog.label(ctx, originPackage) else f.label,
                        selected = filter == f,
                        onClick = { filter = if (filter == f && f != HistoryFilter.ALL) HistoryFilter.ALL else f },
                    )
                }
            }
            Gap(6.dp)
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().overscrollSquash(onPullDown = { searchFocus.requestFocus() }),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp),
            ) {
                if (idx.conversations.isEmpty()) {
                    item(key = "empty") { EmptyBow("No chats yet", Modifier.fillMaxWidth(), sub = "Summon Fitz and ask anything") }
                } else if (filtered.isEmpty()) {
                    item(key = "none") { EmptyBow(if (query.isNotBlank()) "Nothing matches" else "Nothing here", Modifier.fillMaxWidth(), sub = if (query.isNotBlank()) "Try fewer words, or in:app to search one app" else null) }
                }
                fun LazyListScope.rows(list: List<ConversationMeta>, prefix: String) {
                    itemsIndexed(list, key = { _, it -> prefix + it.id }) { i, m ->
                        HistoryRow(
                            m, highlight = text, current = m.id == currentConversationId, selecting = inSelection, selected = m.id in selected,
                            folding = folding[m.id], onFolded = { folding.remove(m.id) }, actions = rowActions,
                            modifier = Modifier.animateItem().cascadeIf(i, firstPass && !reduce),
                        )
                    }
                }
                if (sectioned) {
                    val unfinished = filtered.filter { HistoryOps.isUnfinished(it) }
                    val pinned = filtered.filter { it.pinned && it !in unfinished }
                    val folderIds = idx.folders.map { it.id }.toSet()
                    val inFolders = filtered.filter { it.folderId in folderIds && !it.pinned && it !in unfinished }
                    val recent = filtered.filter { it !in unfinished && !it.pinned && it.folderId !in folderIds }
                    if (unfinished.isNotEmpty()) {
                        item(key = "h_unf") { SectionLabel("Unfinished") }
                        rows(unfinished, "u_")
                    }
                    if (pinned.isNotEmpty()) {
                        item(key = "h_pin") { SectionLabel("Pinned") }
                        item(key = "pin_row") { PinnedRow(pinned, rowActions, currentConversationId) }
                    }
                    item(key = "h_fold") {
                        SectionLabel("Folders") {
                            Text("New folder", style = FitzType.label, color = c.accent, modifier = Modifier.pressable("New folder") {
                                nameBubble(bubbles, "New folder", "", "Create") { Graph.conversations.createFolder(it) }
                            }.padding(horizontal = 8.dp, vertical = 12.dp))
                        }
                    }
                    idx.folders.sortedBy { it.order }.forEach { f ->
                        val convs = inFolders.filter { it.folderId == f.id }
                        val collapsed = HistoryPrefs.collapsed(ctx, f.id, f.collapsed).also { prefsVersion }
                        item(key = "f_" + f.id) {
                            FolderHeader(
                                f, convs.size, collapsed,
                                color = HistoryPrefs.color(ctx, f.id, f.color).also { prefsVersion },
                                hovered = drag.hoverFolder == f.id,
                                onToggle = { HistoryPrefs.setCollapsed(ctx, f.id, !collapsed) },
                                onMenu = { a -> folderMenu(f, a) },
                                onBounds = { drag.folderBounds[f.id] = it },
                                modifier = Modifier.animateItem(),
                            )
                        }
                        if (!collapsed) rows(convs, "fc_")
                    }
                    if (recent.isNotEmpty()) {
                        val (today, week, older) = buckets(recent)
                        if (today.isNotEmpty()) { item(key = "h_today") { SectionLabel("Today") }; rows(today, "r_") }
                        if (week.isNotEmpty()) { item(key = "h_week") { SectionLabel("This week") }; rows(week, "r_") }
                        if (older.isNotEmpty()) { item(key = "h_older") { SectionLabel("Older") }; rows(older, "r_") }
                    }
                } else if (filtered.isNotEmpty()) {
                    item(key = "h_count") { SectionLabel("${filtered.size} ${if (filtered.size == 1) "chat" else "chats"}") }
                    val (today, week, older) = buckets(filtered)
                    if (today.isNotEmpty()) { item(key = "h_today") { SectionLabel("Today") }; rows(today, "r_") }
                    if (week.isNotEmpty()) { item(key = "h_week") { SectionLabel("This week") }; rows(week, "r_") }
                    if (older.isNotEmpty()) { item(key = "h_older") { SectionLabel("Older") }; rows(older, "r_") }
                }
            }
        }

        // Multi-select bar
        AnimatedVisibility(
            inSelection,
            enter = slideInVertically(Motion.bounceOffset) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        ) {
            SelectionBar(
                count = selected.size,
                onClear = { selected.clear() },
                onMove = { folderPicker(selected.keys.toList()) },
                onPin = {
                    val ids = selected.keys.toList()
                    val allPinned = ids.all { Graph.conversations.meta(it)?.pinned == true }
                    ids.forEach { Graph.conversations.setPinned(it, !allPinned) }
                    selected.clear()
                },
                onArchive = { val ids = selected.keys.toList(); selected.clear(); archive(ids) },
                onDelete = { delete(selected.keys.toList()) },
                onExport = { exportMd(selected.keys.toList()); selected.clear() },
            )
        }

        // Drag ghost
        if (drag.active) {
            val d = LocalDensity.current
            Box(
                Modifier.offset { IntOffset((drag.pos.x - hostOrigin.x).roundToInt() + with(d) { 12.dp.roundToPx() }, (drag.pos.y - hostOrigin.y).roundToInt() - with(d) { 28.dp.roundToPx() }) }
                    .clip(FitzShapes.pill).background(c.pillSurface).border(1.dp, if (drag.hoverFolder != null) c.accent else c.hairline, FitzShapes.pill)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(if (drag.hoverFolder != null) "Drop to move ${drag.count}" else "Move ${drag.count} · drag onto a folder", style = FitzType.label, color = Color.White)
            }
        }

        // Save as Action → editor over History.
        val draft = editorDraft
        AnimatedVisibility(draft != null, enter = Motion.bubblePopIn(), exit = Motion.bubblePopOut(), modifier = Modifier.fillMaxSize()) {
            if (draft != null) Box(Modifier.fillMaxSize().background(if (inOverlay) Color.Transparent else c.ink)) {
                ActionEditor(routineId = null, draft = draft, onClose = { editorDraft = null })
            }
        }
    }
}

private fun toggle(map: MutableMap<String, Boolean>, id: String) { if (id in map) map.remove(id) else map[id] = true }

@Composable
private fun Modifier.cascadeIf(i: Int, on: Boolean): Modifier = if (on) this.cascade(i) else this

private fun buckets(list: List<ConversationMeta>): Triple<List<ConversationMeta>, List<ConversationMeta>, List<ConversationMeta>> {
    val startOfToday = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    val weekAgo = startOfToday - 6L * 86_400_000L
    val today = list.filter { it.updatedAt >= startOfToday }
    val week = list.filter { it.updatedAt in weekAgo until startOfToday }
    val older = list.filter { it.updatedAt < weekAgo }
    return Triple(today, week, older)
}

@Composable
private fun SectionLabel(text: String, action: (@Composable () -> Unit)? = null) {
    val c = Fitz.colors
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 14.dp, bottom = 4.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = FitzType.caption, color = c.textMuted, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, focus: FocusRequester, modifier: Modifier) {
    val c = Fitz.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(FitzShapes.pill)
            .background(if (LocalInOverlay.current) c.glassRaised else c.surfaceRaised)
            .border(1.dp, c.hairline, FitzShapes.pill).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FitzIcons.Search, null, tint = c.textMuted, modifier = Modifier.size(20.dp))
        HSpace(10.dp)
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = FitzType.body.copy(color = c.textPrimary),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search history" },
            decorationBox = { inner -> Box { if (value.isEmpty()) Text("Search chats, Actions, in:app", style = FitzType.body, color = c.textMuted); inner() } },
        )
        if (value.isNotEmpty()) FitzIconButton(FitzIcons.Close, "Clear search", onClick = { onChange("") }, size = 44.dp)
    }
}

@Composable
private fun SelectionBar(count: Int, onClear: () -> Unit, onMove: () -> Unit, onPin: () -> Unit, onArchive: () -> Unit, onDelete: () -> Unit, onExport: () -> Unit) {
    val c = Fitz.colors
    Row(
        Modifier.fillMaxWidth().clip(FitzShapes.pill).background(c.pillSurface).border(1.dp, c.hairline, FitzShapes.pill).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FitzIconButton(FitzIcons.Close, "Clear selection", onClick = onClear, tint = Color.White, size = 44.dp)
        Text("$count", style = FitzType.mono, color = Color.White, modifier = Modifier.weight(1f))
        FitzIconButton(Icons.Rounded.DriveFileMove, "Move", onClick = onMove, tint = Color.White, size = 44.dp)
        FitzIconButton(FitzIcons.Pin, "Pin", onClick = onPin, tint = Color.White, size = 44.dp)
        FitzIconButton(Icons.Rounded.Archive, "Archive", onClick = onArchive, tint = Color.White, size = 44.dp)
        FitzIconButton(Icons.Rounded.IosShare, "Export", onClick = onExport, tint = Color.White, size = 44.dp)
        FitzIconButton(FitzIcons.Delete, "Delete", onClick = onDelete, tint = c.bad, size = 44.dp)
    }
}

@Composable
private fun FolderHeader(
    f: Folder, count: Int, collapsed: Boolean, color: Long?, hovered: Boolean,
    onToggle: () -> Unit, onMenu: (Offset?) -> Unit, onBounds: (Rect) -> Unit, modifier: Modifier,
) {
    val c = Fitz.colors
    var anchor by remember { mutableStateOf<Offset?>(null) }
    val rot by androidx.compose.animation.core.animateFloatAsState(if (collapsed) -90f else 0f, Motion.snap(), label = "chev")
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .anchor { anchor = it }
            .clip(FitzShapes.input)
            .background(if (hovered) c.accentSoft else Color.Transparent)
            .border(if (hovered) 1.dp else 0.dp, if (hovered) c.accent else Color.Transparent, FitzShapes.input)
            .pressable("${f.name}, $count chats, ${if (collapsed) "collapsed" else "expanded"}", onLongPress = { onMenu(anchor) }, onClick = onToggle)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.ExpandMore, null, tint = c.textMuted, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rot })
        HSpace(6.dp)
        StatusDot(color?.let { Color(it) } ?: c.textMuted, size = 10.dp)
        HSpace(10.dp)
        Text(f.name, style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("$count", style = FitzType.monoSmall, color = c.textMuted)
        FitzIconButton(FitzIcons.More, "Folder options", onClick = { onMenu(anchor) }, size = 44.dp)
    }
}

@Composable
private fun PinnedRow(list: List<ConversationMeta>, actions: RowActions, current: String?) {
    val c = Fitz.colors
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
        items(list, key = { it.id }) { m ->
            var anchor by remember { mutableStateOf<Offset?>(null) }
            Column(
                Modifier.width(156.dp).heightIn(min = 104.dp)
                    .anchor { anchor = it }
                    .clip(FitzShapes.sheet)
                    .background(if (LocalInOverlay.current) c.glassRaised else c.surface)
                    .border(1.dp, if (m.id == current) c.accent else c.hairline, FitzShapes.sheet)
                    .pressable(m.title, onLongPress = { actions.onMenu(m, anchor) }) { actions.onTap(m) }
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    io.github.rulermaster1.fitz.ui.hub.AppIcon(m.originPackage ?: m.appsTouched.firstOrNull(), size = 20.dp)
                    Spacer(Modifier.weight(1f))
                    Text(io.github.rulermaster1.fitz.ui.hub.Fmt.rowTime(m.updatedAt), style = FitzType.monoSmall, color = c.textMuted)
                }
                Gap(8.dp)
                Text(m.title, style = FitzType.bodyStrong, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (m.lastBeads.isNotEmpty()) { Gap(6.dp); io.github.rulermaster1.fitz.ui.components.BeadRow(m.lastBeads) }
            }
        }
    }
}

/** Single-line text bubble (rename / new folder). */
internal fun nameBubble(bubbles: BubbleState, title: String, initial: String, confirm: String, onDone: (String) -> Unit) {
    bubbles.show { close ->
        var v by remember { mutableStateOf(initial) }
        val fr = remember { FocusRequester() }
        LaunchedEffect(Unit) { delay(120); runCatching { fr.requestFocus() } }
        BubbleCard(title) {
            FitzTextField(v, { v = it }, Modifier.fillMaxWidth().focusRequester(fr))
            Gap(16.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                FitzButton("Cancel", style = ButtonStyle.GHOST, onClick = close)
                FitzButton(confirm, enabled = v.isNotBlank(), onClick = { onDone(v.trim()); close() })
            }
        }
    }
}

