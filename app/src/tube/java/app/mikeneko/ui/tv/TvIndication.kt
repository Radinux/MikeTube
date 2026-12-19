package app.mikeneko.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import app.mikeneko.ui.components.FocusShapeNode
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.launch

/**
 * L'effet des boutons sur TV (fourni par `TvRoot` en `LocalIndication`) : le voile de focus de Material est
 * presque invisible de loin, alors l'élément sous le focus prend un fond clair et un contour crème. Tous les
 * `clickable` ordinaires en profitent (Compte, Réglages…) sans toucher à leur code.
 */
private val DEFAULT_SHAPE = RoundedCornerShape(12.dp)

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
            // La forme déclarée par l'objet (Modifier.focusShape) ; sinon de petits coins arrondis
            val declared = FocusShapeNode.of(this@Node)
            val shape = declared?.shape ?: DEFAULT_SHAPE
            val inset = declared?.inset?.toPx() ?: 0f
            val inner = Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f))
            translate(inset, inset) {
                drawOutline(shape.createOutline(inner, layoutDirection, this), Pelage.Creme.copy(alpha = 0.14f * f + if (pressed) 0.12f else 0f))
            }
            if (f > 0f) {
                val ring = Size((inner.width - stroke).coerceAtLeast(0f), (inner.height - stroke).coerceAtLeast(0f))
                translate(inset + stroke / 2, inset + stroke / 2) {
                    drawOutline(shape.createOutline(ring, layoutDirection, this), Pelage.Creme.copy(alpha = f), style = Stroke(stroke))
                }
            }
        }
    }
}
