package app.mikeneko.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
 * Les boutons du lecteur musique : neumorphiques en 3.9.0, en gelée depuis 4.3.2 (à la demande, d'après une
 * image de boutons « bonbon ») : une couleur pleine et bombée, plus claire en haut, plus sombre vers les bords et
 * en bas, un petit reflet blanc vif en haut à droite, une ombre douce dessous. Pas de flou, et l'ombre est celle
 * du rendu matériel (pas `setShadowLayer`) : léger pour la puce graphique. [LocalNeuBase] : la couleur du fond
 * (celle de la pochette), dont les boutons sans couleur à eux prennent une teinte.
 */
val LocalNeuBase = compositionLocalOf { Color(0xFF221D1A) }

/** La couleur des boutons de gelée sans couleur à eux : celle du fond, éclaircie. */
fun jellyTone(base: Color, active: Boolean = false): Color = lerp(base, Color.White, if (active) 0.34f else 0.2f)

/**
 * La gelée d'une forme, de la couleur [color]. [pressed] : enfoncée (un peu plus sombre, le reflet s'atténue) ;
 * [subtle] : moins de relief (le plateau des actions, sous ses boutons).
 */
fun Modifier.jelly(shape: Shape, color: Color, pressed: Boolean = false, subtle: Boolean = false): Modifier = drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val body = if (pressed) lerp(color, Color.Black, 0.1f) else color
    drawPath(path, body)
    clipPath(path) {
        // Le bombé : clair en haut, sombre en bas
        drawRect(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (subtle) 0.08f else 0.2f),
                0.45f to Color.Transparent,
                1f to Color.Black.copy(alpha = if (subtle) 0.16f else 0.3f),
                startY = 0f,
                endY = size.height,
            ),
        )
        // Les bords plus sombres (la gelée est plus épaisse vers le milieu)
        val edge = Stroke(width = 5.dp.toPx())
        drawPath(path, Color.Black.copy(alpha = if (subtle) 0.06f else 0.1f), style = edge)
        drawPath(path, Color.Black.copy(alpha = if (subtle) 0.06f else 0.12f), style = Stroke(width = 2.dp.toPx()))
        if (!subtle) {
            // Le reflet (4.3.2) : un arc qui suit le contour du bouton, un peu en retrait du bord, vif en haut à
            // droite et qui s'efface en s'en éloignant (une lueur large, puis un trait fin par-dessus)
            val m = minOf(size.width, size.height)
            val inset = m * 0.09f
            val inner = Path().apply {
                addOutline(shape.createOutline(Size(size.width - 2 * inset, size.height - 2 * inset), layoutDirection, this@drawBehind))
                translate(Offset(inset, inset))
            }
            val spot = Offset(size.width - m * 0.24f, m * 0.2f)
            fun light(alpha: Float) = Brush.radialGradient(
                0f to Color.White.copy(alpha = alpha),
                0.55f to Color.White.copy(alpha = alpha * 0.35f),
                1f to Color.Transparent,
                center = spot,
                radius = m * 0.62f,
            )
            val strength = if (pressed) 0.5f else 1f
            drawPath(inner, light(0.28f * strength), style = Stroke(width = m * 0.11f))
            drawPath(inner, light(0.95f * strength), style = Stroke(width = m * 0.035f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
    }
}

/**
 * Un bouton de gelée : rond par défaut, de la teinte du fond ([fill] null) ou d'une couleur (le bouton lecture,
 * le minuteur en marche). [checked] : actif (aléatoire, répéter), un peu plus clair. À l'appui, il s'enfonce.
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
    val pressed by interaction.collectIsPressedAsState()
    val down = pressed && enabled
    val color = fill ?: jellyTone(LocalNeuBase.current, active = checked)
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                val s = if (down) 0.93f else 1f
                scaleX = s
                scaleY = s
                alpha = if (enabled) 1f else 0.55f
            }
            .shadow(if (down || !enabled) 2.dp else if (size >= 56.dp) 9.dp else 6.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .jelly(shape, color, pressed = down)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) content else content.copy(alpha = 0.35f), modifier = Modifier.size(iconSize))
    }
}
