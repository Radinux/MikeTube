package app.mikeneko.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * La forme du contour de focus (MikeTube sur TV, voir TvIndication) de ce qui suit : à mettre juste avant
 * `clickable`, avec la forme de l'objet. [inset] : le contour rentré d'autant (les lignes pleine largeur
 * d'une carte arrondie : il suit les coins de la carte au lieu d'être coupé par eux). Sans effet sur téléphone.
 */
fun Modifier.focusShape(shape: Shape, inset: Dp = 0.dp): Modifier = this then FocusShapeElement(shape, inset)

/** Une ligne pleine largeur d'une carte de réglages (coins de 22 dp) : rentrée de 4 dp, coins de 18 dp. */
val RowFocusInset = 4.dp

private data class FocusShapeElement(val shape: Shape, val inset: Dp) : ModifierNodeElement<FocusShapeNode>() {
    override fun create() = FocusShapeNode(shape, inset)
    override fun update(node: FocusShapeNode) {
        node.shape = shape
        node.inset = inset
    }
}

class FocusShapeNode(var shape: Shape, var inset: Dp) : Modifier.Node(), TraversableNode {
    override val traverseKey: Any get() = Key

    private object Key
    companion object {
        /** La forme déclarée pour [node] (dans sa chaîne, avant lui, ou chez un parent proche). */
        fun of(node: DelegatableNode): FocusShapeNode? = node.findNearestAncestor(Key) as? FocusShapeNode
    }
}
