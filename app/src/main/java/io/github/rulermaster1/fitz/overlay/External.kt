package io.github.rulermaster1.fitz.overlay

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.ui.motion.squish

// Single seam to other builders' composables (W3 applets, W5 history) used inside overlay windows.

/** True inside the tray window: applets show a teaser there instead of an inline WebView (which rendered broken). */
internal val LocalAppletTeaser = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
internal fun ExtAppletCard(appletId: String, modifier: Modifier, onOpen: () -> Unit) {
    if (LocalAppletTeaser.current) AppletTeaser(appletId, modifier, onOpen)
    else io.github.rulermaster1.fitz.applet.AppletCard(appletId = appletId, modifier = modifier, onOpen = onOpen)
}

/** Thumbnail + name + "Open in chat": tapping returns to the chat, where the full applet renders. */
@Composable
private fun AppletTeaser(appletId: String, modifier: Modifier, onOpen: () -> Unit) {
    val c = io.github.rulermaster1.fitz.ui.theme.Fitz.colors
    val applets by io.github.rulermaster1.fitz.core.Graph.applets.state.collectAsState()
    val a = applets.firstOrNull { it.id == appletId }
    val shape = io.github.rulermaster1.fitz.ui.theme.FitzShapes.card
    Row(
        modifier.squish(shape = shape, onClick = onOpen).clip(shape).background(c.glassRaised).border(1.dp, c.hairline, shape).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExtAppletThumbnail(appletId, Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(12.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${a?.emoji ?: ""} ${a?.name ?: "Applet"}".trim(), style = io.github.rulermaster1.fitz.ui.theme.FitzType.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Open in chat", style = io.github.rulermaster1.fitz.ui.theme.FitzType.label, color = c.accent)
        }
        Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.textMuted, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun ExtAppletFull(appletId: String, onClose: () -> Unit, onEditWithAi: () -> Unit, modifier: Modifier) =
    io.github.rulermaster1.fitz.applet.AppletFull(appletId = appletId, onClose = onClose, onEditWithAi = onEditWithAi, modifier = modifier)

@Composable
internal fun ExtAppletThumbnail(appletId: String, modifier: Modifier) = io.github.rulermaster1.fitz.applet.AppletThumbnail(appletId, modifier)

internal fun extKeepApplet(appletId: String) { io.github.rulermaster1.fitz.applet.AppletKit.keep(appletId) }

@Composable
internal fun ExtHistory(
    currentConversationId: String?, originPackage: String?, onOpen: (String) -> Unit, onNewChat: () -> Unit, onClose: () -> Unit, modifier: Modifier,
) = io.github.rulermaster1.fitz.ui.history.HistoryScreen(
    currentConversationId = currentConversationId, originPackage = originPackage, onOpen = onOpen,
    onNewChat = onNewChat, onClose = onClose, modifier = modifier, inOverlay = true,
)
