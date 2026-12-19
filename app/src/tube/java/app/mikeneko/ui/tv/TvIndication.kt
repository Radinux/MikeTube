package app.mikeneko.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.launch

/**
 * L'effet des boutons sur TV (fourni par `TvRoot` en `LocalIndication`) : le voile de focus de Material est
 * presque invisible de loin, alors l'élément sous le focus prend un fond clair et un contour crème. Tous les
 * `clickable` ordinaires en profitent (Compte, Réglages…) sans toucher à leur code.
 */
object TvIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource)

    override fun equals(other: Any?) = other === this
    override fun hashCode() = 7

    private class Node(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
        private val focus = Animatable(0f)
        private var pressed = false

        override fun onAttach() {
            coroutineScope.launch {
                var focused = 0
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is FocusInteraction.Focus -> focused++
                        is FocusInteraction.Unfocus -> focused--
                        is PressInteraction.Press -> pressed = true
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                    }
                    invalidateDraw()
                    val target = if (focused > 0) 1f else 0f
                    if (focus.targetValue != target) launch { focus.animateTo(target, tween(120)) { invalidateDraw() } }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            val f = focus.value
            if (f <= 0f && !pressed) return
            val stroke = 3.dp.toPx()
            // L'indication ne connaît pas la forme de l'objet : des coins aussi ronds que les plus ronds de l'appli
            // (28 dp, ou une pilule si c'est plus petit). Plus rond que l'objet, le contour reste dedans ; moins rond,
            // il dépasserait sous ses coins (ou serait coupé par la carte arrondie qui le contient)
            val radius = CornerRadius(minOf(28.dp.toPx(), size.minDimension / 2))
            drawRoundRect(Pelage.Creme.copy(alpha = 0.14f * f + if (pressed) 0.12f else 0f), cornerRadius = radius)
            if (f > 0f) {
                drawRoundRect(
                    Pelage.Creme.copy(alpha = f),
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = radius,
                    style = Stroke(stroke),
                )
            }
        }
    }
}
