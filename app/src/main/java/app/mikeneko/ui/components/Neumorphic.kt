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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Les boutons du lecteur musique : neumorphiques en 3.9.0 ; en 4.3.2, après des essais (gelée, pop), à la
 * demande : du Material simple, un fond tonal plein avec un peu d'ombre et de lumière (une ombre douce discrète,
 * un léger dégradé clair en haut, sombre en bas) et un joli liseré de couleur dynamique : une teinte vive tirée
 * de la pochette ([LocalNeuAccent]), qui change avec le morceau. [LocalNeuBase] : la couleur du fond de la
 * fenêtre, dont le fond tonal des boutons est une version plus claire.
 */
val LocalNeuBase = compositionLocalOf { Color(0xFF221D1A) }

/** La couleur dynamique des liserés : celle de la pochette, ravivée ([vivid]). */
val LocalNeuAccent = compositionLocalOf { Color(0xFFE07A2E) }

/** Le fond tonal des boutons sans couleur à eux : celui de la fenêtre, éclairci (plus encore quand actif). */
fun jellyTone(base: Color, active: Boolean = false): Color = lerp(base, Color.White, if (active) 0.24f else 0.13f)

/** Une couleur ravivée pour un liseré : bien saturée et lumineuse, même si la pochette est terne ou sombre. */
fun vivid(color: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[1] = hsv[1].coerceAtLeast(0.5f).coerceAtMost(0.85f)
    hsv[2] = 0.95f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/**
 * La couleur de la ligne de paroles en cours (4.16.0) : la teinte de la pochette, éclaircie jusqu'à se lire sur le
 * fond du lecteur, lui-même de cette teinte (un bleu s'éclaircit donc bien plus qu'un jaune). Une pochette grise
 * donne presque du blanc, pas une couleur inventée. La même règle que `readable` de l'app Linux (backdrop.rs).
 */
fun readable(cover: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(cover.toArgb(), hsv)
    hsv[1] = (hsv[1] * 2f).coerceAtMost(0.8f)
    hsv[2] = 1f
    val pure = Color(android.graphics.Color.HSVToColor(hsv))
    var light = 0f
    while (light < 1f && lerp(pure, Color.White, light).luminance() < 0.5f) light += 0.04f
    return lerp(pure, Color.White, light.coerceAtMost(1f))
}

/**
 * Le fond d'un bouton : la couleur [color] pleine, un léger dégradé de lumière (clair en haut, sombre en bas) et
 * un liseré de la couleur [rim] (vif en haut à gauche, plus discret en bas à droite). [light] : la force du
 * dégradé et du liseré (moins pour le plateau des actions).
 */
fun Modifier.tonal(shape: Shape, color: Color, rim: Color, light: Float = 1f): Modifier = drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutline(outline, color)
    drawOutline(
        outline,
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.12f * light),
            0.5f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.14f * light),
        ),
    )
    drawOutline(
        outline,
        Brush.linearGradient(
            listOf(rim.copy(alpha = 0.95f * light), rim.copy(alpha = 0.35f * light), rim.copy(alpha = 0.7f * light)),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        style = Stroke(width = 1.5.dp.toPx()),
    )
}

/**
 * Un bouton rond (par défaut) : fond tonal ([fill] null) ou d'une couleur (le bouton lecture, le minuteur en
 * marche), liseré de la couleur de la pochette. [checked] : actif (aléatoire, répéter), un peu plus clair.
 *
 * [bare] (4.3.2, les 5 boutons de lecture) : juste le symbole, sans fond, ni ombre, ni liseré.
 *
 * L'appui : le bouton rentre dans l'écran (il rapetisse depuis son centre, son ombre se réduit), avec une
 * micro-vibration ; au lâcher, il rebondit un peu plus gros que sa taille et ondule. Un appui très rapide joue
 * tout : le bouton finit de s'enfoncer avant de rebondir.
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
    bare: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current
    // 0 : au repos ; 1 : enfoncé ; sous 0 au rebond
    val squish = remember { Animatable(0f) }
    LaunchedEffect(interaction) {
        interaction.interactions.collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    squish.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessHigh))
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    // Même un tap très court : on finit d'enfoncer avant de rebondir
                    if (squish.value < 0.85f) squish.animateTo(1f, tween(70))
                    squish.animateTo(0f, spring(dampingRatio = 0.32f, stiffness = Spring.StiffnessMediumLow))
                }
            }
        }
    }
    val color = fill ?: jellyTone(LocalNeuBase.current, active = checked)
    val rim = if (fill != null) lerp(fill, Color.White, 0.45f) else LocalNeuAccent.current
    val rest = if (size >= 56.dp) 6.dp else 3.dp
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                val v = squish.value
                val scale = 1f - 0.11f * v
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.55f
                shadowElevation = if (enabled && !bare) rest.toPx() * (1f - 0.8f * v.coerceIn(0f, 1f)) else 0f
                this.shape = shape
                clip = false
                ambientShadowColor = Color.Black
                spotShadowColor = Color.Black
            }
            .then(if (bare) Modifier else Modifier.tonal(shape, color, rim))
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) content else content.copy(alpha = 0.35f), modifier = Modifier.size(iconSize))
    }
}
