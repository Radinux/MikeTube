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
import androidx.compose.ui.input.pointer.PointerInputScope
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
import kotlin.math.abs

/** Hauteur de la barre de titre (dp, sans le zoom de l'utilisateur). */
const val TITLE_BAR_DP = 34

/** Largeur d'un bouton de la barre (réduire, agrandir, fermer), en dp. */
const val FRAME_BUTTON_DP = 46

/** Bords à tirer pour redimensionner et coins (dp). */
const val EDGE_DP = 6
const val EDGE_CORNER_DP = 16

/** Coins de la fenêtre (dp) ; carrés quand elle est agrandie. */
private const val CORNER_DP = 14

/**
 * Ce que le cadre demande à la fenêtre qui le porte : celle de Compose Desktop ([AwtFrameHost], sous X11) ou la
 * fenêtre SDL du mode Vulkan (Wayland natif).
 */
interface FrameHost {
    /** Agrandie : lu pendant la composition (un état de Compose). */
    val maximized: Boolean
    /** L'échelle de la barre en plus de la densité reçue (celle de l'écran que Java n'applique pas : [Scale.extra]). */
    val barScale: Float
    fun minimize()
    fun toggleMaximized()
    /** Le geste qui déplace la fenêtre depuis la barre ; null : la fenêtre a sa propre zone de déplacement (SDL). */
    val drag: (suspend PointerInputScope.(toggleMaximized: () -> Unit) -> Unit)?
    /** Les bords à tirer, dessinés par l'appli (sinon le système s'en charge). */
    val drawsEdges: Boolean
    fun startResize(edge: WindowManager.Edge) {}
}

/** La fenêtre de Compose Desktop : l'état agrandi suit Java, les gestes passent par le gestionnaire X ([WindowManager]). */
class AwtFrameHost(private val window: java.awt.Frame) : FrameHost {
    private var state by mutableStateOf(window.extendedState and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH)
    init {
        window.addWindowStateListener { state = window.extendedState and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH }
    }
    override val maximized get() = state
    override val barScale get() = Scale.extra
    override fun minimize() { window.extendedState = window.extendedState or Frame.ICONIFIED }
    override fun toggleMaximized() { window.extendedState = if (state) Frame.NORMAL else Frame.MAXIMIZED_BOTH }
    override val drag: suspend PointerInputScope.(() -> Unit) -> Unit = { toggle -> moveWindow(window, toggle) }
    override val drawsEdges get() = WindowManager.available
    override fun startResize(edge: WindowManager.Edge) { WindowManager.start(window, edge) }
}

/**
 * Le cadre de la fenêtre, dessiné par l'appli (la fenêtre n'a plus la décoration du système, qui ne sait pas arrondir
 * les coins sous X11) : coins arrondis sur fond transparent, une barre de titre aux couleurs de MikeTune (on la tire
 * pour déplacer la fenêtre, double clic pour l'agrandir), réduire / agrandir / fermer. Déplacer et redimensionner
 * (par les bords) passent par le gestionnaire de fenêtres ([WindowManager]) : ses aimants de GNOME marchent.
 */
@Composable
fun WindowFrame(host: FrameHost, onClose: () -> Unit, content: @Composable () -> Unit) {
    val maximized = host.maximized
    val shape = RoundedCornerShape(if (maximized) 0.dp else (CORNER_DP * host.barScale).dp)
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
            CompositionLocalProvider(LocalDensity provides Density(base.density * host.barScale, base.fontScale)) {
                TitleBar(host, onClose)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
        if (!maximized && host.drawsEdges) ResizeEdges(host)
    }
}

/** Les bords et les coins qu'on tire pour redimensionner : par-dessus tout, le gestionnaire de fenêtres prend la main. */
@Composable
private fun BoxScope.ResizeEdges(host: FrameHost) {
    val edge = EDGE_DP.dp
    val corner = EDGE_CORNER_DP.dp
    fun Modifier.resizes(side: WindowManager.Edge, cursor: Int) = this
        .pointerHoverIcon(PointerIcon(Cursor(cursor)))
        .pointerInput(side) {
            awaitEachGesture {
                awaitFirstDown().consume()
                host.startResize(side)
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
private fun TitleBar(host: FrameHost, onClose: () -> Unit) {
    val maximized = host.maximized
    Row(Modifier.fillMaxWidth().height(TITLE_BAR_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(host.drag?.let { drag -> Modifier.pointerInput(host) { drag(host::toggleMaximized) } } ?: Modifier)
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Mascot(size = 18.dp)
            Text("MikeTune", color = Pelage.Gris, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        FrameButton("Réduire", danger = false, onClick = host::minimize) { color ->
            val y = size.height / 2
            drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.4.dp.toPx())
        }
        FrameButton(if (maximized) "Restaurer" else "Agrandir", danger = false, onClick = host::toggleMaximized) { color ->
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
private suspend fun PointerInputScope.moveWindow(window: java.awt.Frame, toggleMaximized: () -> Unit) {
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
            .width(FRAME_BUTTON_DP.dp)
            .fillMaxHeight()
            .background(background)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(10.dp)) { icon(tint) }
    }
}
