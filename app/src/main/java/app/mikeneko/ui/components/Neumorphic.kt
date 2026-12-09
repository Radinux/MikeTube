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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Les boutons du lecteur musique : neumorphiques en 3.9.0 (de la couleur du fond, en relief), en verre gelé
 * depuis 4.3.2 (à la demande) : une pastille laiteuse translucide, un reflet en haut, un liseré clair, sans
 * ombre portée ni flou (le fond du lecteur est un dégradé presque uni : un vrai flou n'y changerait rien à
 * l'œil, et coûterait à la puce graphique ; les ombres `setShadowLayer` aussi). [LocalNeuBase] : la couleur
 * du fond (celle de la pochette), qui teinte un peu le verre.
 */
val LocalNeuBase = compositionLocalOf { Color(0xFF221D1A) }

/**
 * Le verre gelé d'une forme : laiteux ([fill] null) ou teinté d'une couleur ([fill] : le bouton lecture, le
 * minuteur en marche). [pressed] : appuyé ou actif, le verre s'éclaircit et son reflet se voit moins.
 */
fun Modifier.frosted(shape: Shape, base: Color, fill: Color? = null, pressed: Boolean = false, subtle: Boolean = false): Modifier = drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    val body = when {
        fill != null -> fill.copy(alpha = if (pressed) 0.72f else 0.88f)
        subtle -> lerp(base, Color.White, 0.5f).copy(alpha = 0.08f)
        else -> lerp(base, Color.White, 0.55f).copy(alpha = if (pressed) 0.30f else 0.16f)
    }
    drawOutline(outline, body)
    // Le reflet : de la lumière en haut, qui s'efface vers le milieu
    drawOutline(
        outline,
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (pressed) 0.06f else 0.16f),
            0.55f to Color.Transparent,
            startY = 0f,
            endY = size.height,
        ),
    )
    // Le liseré : clair en haut à gauche, presque rien au milieu, un peu en bas à droite
    drawOutline(
        outline,
        Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.22f)),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
    )
}

/**
 * Un bouton en verre gelé : rond par défaut, laiteux ([fill] null) ou teinté (le bouton lecture, le minuteur en
 * marche). [checked] le garde éclairci (aléatoire, répéter actifs). À l'appui, il s'écrase un peu.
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
    val down = (pressed && enabled) || checked
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                val s = if (pressed && enabled) 0.93f else 1f
                scaleX = s
                scaleY = s
                alpha = if (enabled) 1f else 0.6f
            }
            .frosted(shape, LocalNeuBase.current, fill, pressed = down)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) content else content.copy(alpha = 0.35f), modifier = Modifier.size(iconSize))
    }
}
