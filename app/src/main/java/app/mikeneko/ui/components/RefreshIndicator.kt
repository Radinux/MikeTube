package app.mikeneko.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.statusBarSpacePadding

/**
 * L'indicateur du « tirer pour rafraîchir » : le chat de Mikeneko, sous les capsules du header.
 * Il gonfle sur place et tourne avec le doigt (sans glisser de sous les capsules, qui le
 * cacheraient), descend un peu si on tire plus loin, puis tourne en rebondissant pendant le chargement.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CatRefreshIndicator(state: PullToRefreshState, refreshing: Boolean, modifier: Modifier = Modifier, top: Dp = 128.dp) {
    val spin = rememberInfiniteTransition(label = "chat")
    val turning by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "tour")
    val hop by spin.animateFloat(1f, 1.12f, infiniteRepeatable(tween(300), RepeatMode.Reverse), label = "rebond")
    Box(
        modifier
            .statusBarSpacePadding()
            .padding(top = top) // bien sous les capsules : rien n'est caché derrière le verre
            .graphicsLayer {
                val pulled = if (refreshing) 1f else state.distanceFraction.coerceIn(0f, 1.4f)
                translationY = (pulled - 1f).coerceAtLeast(0f) * 40.dp.toPx() // seulement vers le bas
                alpha = (pulled * 2f).coerceIn(0f, 1f)
                val grow = 0.2f + 0.8f * pulled.coerceAtMost(1f)
                scaleX = grow * (if (refreshing) hop else 1f)
                scaleY = grow * (if (refreshing) hop else 1f)
                rotationZ = if (refreshing) turning else pulled * 270f
            }
            .size(48.dp)
            .shadow(8.dp, CircleShape)
            .clip(CircleShape)
            .background(Pelage.Creme),
        contentAlignment = Alignment.Center,
    ) {
        Mascot(size = 34.dp)
    }
}
