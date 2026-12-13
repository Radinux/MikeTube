package app.mikeneko.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.ui.components.Mascot
import app.mikeneko.ui.theme.Pelage
import java.awt.Cursor
import java.awt.Frame
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import java.awt.MouseInfo
import java.awt.event.WindowStateListener
import kotlin.math.abs

/** Hauteur de la barre de titre (dp, sans le zoom de l'utilisateur). */
const val TITLE_BAR_DP = 34

/** Coins de la fenêtre (dp) ; carrés quand elle est agrandie. */
private const val CORNER_DP = 14

/**
 * Le cadre de la fenêtre, dessiné par l'appli (la fenêtre n'a plus la décoration du système, qui ne sait pas arrondir
 * les coins sous X11) : coins arrondis sur fond transparent, une barre de titre aux couleurs de MikeTune (on la tire
 * pour déplacer la fenêtre, double clic pour l'agrandir), réduire / agrandir / fermer. Déplacer et redimensionner
 * (par les bords) passent par le gestionnaire de fenêtres ([WindowManager]) : ses aimants de GNOME marchent.
 */
@Composable
fun WindowFrame(window: java.awt.Frame, onClose: () -> Unit, content: @Composable () -> Unit) {
    var maximized by remember { mutableStateOf(window.extendedState and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH) }
    DisposableEffect(window) {
        val listener = WindowStateListener { maximized = window.extendedState and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH }
        window.addWindowStateListener(listener)
        onDispose { window.removeWindowStateListener(listener) }
    }
    fun toggleMaximized() {
        window.extendedState = if (maximized) Frame.NORMAL else Frame.MAXIMIZED_BOTH
    }

    val shape = RoundedCornerShape(if (maximized) 0.dp else (CORNER_DP * Scale.extra).dp)
    Box(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Pelage.Nuit)
            .then(if (maximized) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.1f), shape)),
    ) {
        Column(Modifier.fillMaxSize()) {
            // La barre suit l'échelle de l'écran (pas le zoom de l'utilisateur)
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density * Scale.extra, base.fontScale)) {
                TitleBar(window, maximized, ::toggleMaximized, onClose)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
        if (!maximized && WindowManager.available) ResizeEdges(window)
    }
}

/** Les bords et les coins qu'on tire pour redimensionner : par-dessus tout, le gestionnaire de fenêtres prend la main. */
@Composable
private fun BoxScope.ResizeEdges(window: java.awt.Frame) {
    val edge = 6.dp
    val corner = 16.dp
    fun Modifier.resizes(side: WindowManager.Edge, cursor: Int) = this
        .pointerHoverIcon(PointerIcon(Cursor(cursor)))
        .pointerInput(side) {
            awaitEachGesture {
                awaitFirstDown().consume()
                WindowManager.start(window, side)
            }
        }
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(edge).resizes(WindowManager.Edge.Top, Cursor.N_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(edge).resizes(WindowManager.Edge.Bottom, Cursor.S_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(edge).resizes(WindowManager.Edge.Left, Cursor.W_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(edge).resizes(WindowManager.Edge.Right, Cursor.E_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.TopStart).size(corner).resizes(WindowManager.Edge.TopLeft, Cursor.NW_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.TopEnd).size(corner).resizes(WindowManager.Edge.TopRight, Cursor.NE_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.BottomStart).size(corner).resizes(WindowManager.Edge.BottomLeft, Cursor.SW_RESIZE_CURSOR))
    Box(Modifier.align(Alignment.BottomEnd).size(corner).resizes(WindowManager.Edge.BottomRight, Cursor.SE_RESIZE_CURSOR))
}

@Composable
private fun TitleBar(window: java.awt.Frame, maximized: Boolean, toggleMaximized: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(TITLE_BAR_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerInput(window) { moveWindow(window, toggleMaximized) }
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Mascot(size = 18.dp)
            Text("MikeTune", color = Pelage.Gris, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        FrameButton("Réduire", danger = false, onClick = { window.extendedState = window.extendedState or Frame.ICONIFIED }) { color ->
            val y = size.height / 2
            drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.4.dp.toPx())
        }
        FrameButton(if (maximized) "Restaurer" else "Agrandir", danger = false, onClick = toggleMaximized) { color ->
            val stroke = Stroke(1.4.dp.toPx())
            if (maximized) {
                val s = size.width * 0.78f
                drawRect(color, Offset(size.width - s, 0f), Size(s, s), style = stroke)
                drawRect(Pelage.Nuit, Offset(0f, size.height - s), Size(s, s))
                drawRect(color, Offset(0f, size.height - s), Size(s, s), style = stroke)
            } else {
                drawRect(color, Offset.Zero, size, style = stroke)
            }
        }
        FrameButton("Fermer", danger = true, onClick = onClose) { color ->
            val w = 1.4.dp.toPx()
            drawLine(color, Offset.Zero, Offset(size.width, size.height), strokeWidth = w)
            drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = w)
        }
    }
}

/**
 * Tirer la barre déplace la fenêtre : le gestionnaire de fenêtres s'en charge (ses aimants marchent, et tirer une
 * fenêtre agrandie la rétablit) ; sinon (hors X11), on la déplace nous-mêmes, positions prises à l'écran. Deux clics
 * rapprochés l'agrandissent ou la rétablissent.
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.moveWindow(window: java.awt.Frame, toggleMaximized: () -> Unit) {
    var lastClick = 0L
    awaitEachGesture {
        awaitFirstDown()
        val start = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
        val origin = window.location
        var moved = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: break
            if (!change.pressed) break
            val now = MouseInfo.getPointerInfo()?.location ?: continue
            val dx = now.x - start.x
            val dy = now.y - start.y
            if (!moved && (abs(dx) > 3 || abs(dy) > 3)) {
                moved = true
                if (WindowManager.start(window, WindowManager.Edge.Move)) {
                    change.consume()
                    break
                }
            }
            if (moved && window.extendedState and Frame.MAXIMIZED_BOTH == 0) {
                window.setLocation(origin.x + dx, origin.y + dy)
                change.consume()
            }
        }
        if (!moved) {
            val now = System.currentTimeMillis()
            if (now - lastClick < 400) {
                toggleMaximized()
                lastClick = 0L
            } else {
                lastClick = now
            }
        }
    }
}

/** Un bouton de la barre de titre : le symbole dessiné ([icon], dans un carré de 10 dp), un fond au survol. */
@Composable
private fun FrameButton(
    label: String,
    danger: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.drawscope.DrawScope.(Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background = when {
        !hovered -> Color.Transparent
        danger -> Color(0xFFD9443F)
        else -> Color.White.copy(alpha = 0.1f)
    }
    val tint = if (hovered && danger) Color.White else Pelage.Texte.copy(alpha = 0.85f)
    Box(
        Modifier
            .width(46.dp)
            .fillMaxHeight()
            .background(background)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(10.dp)) { icon(tint) }
    }
}
