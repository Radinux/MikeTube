package app.mikeneko.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Les boutons du lecteur musique : neumorphiques en 3.9.0, puis « pop » en 4.3.2 (à la demande, après un essai en
 * gelée) : des boutons de dessin animé, une face de couleur franche et plate avec un petit reflet blanc net, posée
 * sur une tranche plus foncée qui fait l'épaisseur, comme une touche de clavier en bonbon. À l'appui, la face
 * descend sur sa tranche ; au lâcher, elle remonte en sautant un peu plus haut, puis se pose. Tout en aplats :
 * ni flou ni ombre douce, presque rien pour la puce graphique. [LocalNeuBase] : la couleur du fond (celle de la
 * pochette), dont les boutons sans couleur à eux prennent une teinte.
 */
val LocalNeuBase = compositionLocalOf { Color(0xFF221D1A) }

/** La couleur des boutons sans couleur à eux : celle du fond, bien éclaircie (plus claire encore quand actif). */
fun jellyTone(base: Color, active: Boolean = false): Color = lerp(base, Color.White, if (active) 0.42f else 0.26f)

/** L'épaisseur de la tranche sous la face. */
private val DEPTH = 5.dp

/**
 * Dessine un bouton pop : la tranche (la forme, plus foncée, [depth] plus bas), puis la face de couleur [color],
 * descendue de [press] × [depth] (0 : en haut ; 1 : posée sur la tranche ; un peu sous 0 au rebond), un liseré
 * foncé et un reflet blanc net en haut à gauche. [shine] = false : sans reflet (le plateau des actions).
 */
fun Modifier.pop(shape: Shape, color: Color, depth: Dp = DEPTH, shine: Boolean = true, press: () -> Float = { 0f }): Modifier = drawBehind {
    val d = depth.toPx()
    val faceSize = Size(size.width, size.height - d)
    val outline = shape.createOutline(faceSize, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val edge = lerp(color, Color.Black, 0.42f)
    // La tranche
    translate(top = d) { drawPath(path, edge) }
    // La face, qui descend à l'appui
    translate(top = d * press().coerceIn(-0.6f, 1f)) {
        drawPath(path, color)
        // Une bande un peu plus claire en haut de la face (aplat, pas de dégradé doux)
        clipPath(path) {
            drawRect(lerp(color, Color.White, 0.14f), size = Size(faceSize.width, faceSize.height * 0.42f))
        }
        drawPath(path, edge.copy(alpha = 0.55f), style = Stroke(width = 1.5.dp.toPx()))
        if (shine) {
            val m = minOf(faceSize.width, faceSize.height)
            // Le reflet : une petite pilule blanche penchée et un point, en haut à gauche
            val at = Offset(minOf(m * 0.3f, faceSize.width * 0.3f), m * 0.24f)
            rotate(-35f, at) {
                drawRoundRect(
                    Color.White.copy(alpha = 0.85f),
                    topLeft = at - Offset(m * 0.11f, m * 0.035f),
                    size = Size(m * 0.22f, m * 0.07f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(m * 0.035f),
                )
            }
            drawCircle(Color.White.copy(alpha = 0.85f), radius = m * 0.035f, center = at + Offset(m * 0.15f, -m * 0.1f))
        }
    }
}

/**
 * Un bouton pop : rond par défaut (la face ; la tranche dépasse en dessous), de la teinte du fond ([fill] null) ou
 * d'une couleur (le bouton lecture, le minuteur en marche). [checked] : actif (aléatoire, répéter), plus clair.
 *
 * L'appui : la face descend sur sa tranche, avec une micro-vibration ; au lâcher, elle remonte en sautant un peu
 * plus haut, puis se pose. Un appui très rapide joue tout : la face finit de descendre avant de remonter.
 */
@Composable
fun NeuButton(
    icon: ImageVector,
    label: String,
    size: Dp = 44.dp,
    shape: Shape = CircleShape,
    fill: Color? = null,
    content: Color = Color.White,
    iconSize: Dp = size * 0.46f,
    enabled: Boolean = true,
    checked: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current
    // 0 : en haut ; 1 : posé sur la tranche ; sous 0 au rebond
    val press = remember { Animatable(0f) }
    LaunchedEffect(interaction) {
        interaction.interactions.collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    press.animateTo(1f, tween(60))
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    // Même un tap très court : la face finit de descendre avant de remonter
                    if (press.value < 0.9f) press.animateTo(1f, tween(50))
                    press.animateTo(0f, spring(dampingRatio = 0.38f, stiffness = Spring.StiffnessMedium))
                }
            }
        }
    }
    val color = fill ?: jellyTone(LocalNeuBase.current, active = checked)
    Box(
        modifier
            .size(size, size + DEPTH)
            .graphicsLayer { alpha = if (enabled) 1f else 0.55f }
            .pop(shape, color, press = { press.value })
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier.size(size).graphicsLayer { translationY = DEPTH.toPx() * press.value.coerceIn(-0.6f, 1f) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = if (enabled) content else content.copy(alpha = 0.35f), modifier = Modifier.size(iconSize))
        }
    }
}
