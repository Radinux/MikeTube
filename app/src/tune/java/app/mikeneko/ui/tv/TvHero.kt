package app.mikeneko.ui.tv

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.Cover
import app.mikeneko.ui.screens.PlayingBars
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/** Un raccourci de l'accueil, et ce que le haut de l'écran en montre quand il a le focus. */
internal class TvTile(
    val key: String,
    val cover: Any?,
    val title: String,
    val subtitle: String,
    val icon: ImageVector = MkIcons.Music,
    val playing: Boolean = false,
    val onMenu: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

/** Le haut de l'accueil (4.13.0) : le raccourci choisi. [fade] : 1 en haut de la page, 0 une fois défilée. */
internal class TvHeroState {
    var tile by mutableStateOf<TvTile?>(null)
    var fade: () -> Float = { 1f }
}

/** La pochette du raccourci choisi, en grand à droite, fondue dans le noir. Derrière la barre du haut aussi. */
@Composable
internal fun TvHeroImage(state: TvHeroState, modifier: Modifier = Modifier) {
    // (les raccourcis qu'on ne fait que traverser ne changent pas l'image)
    var shown by remember { mutableStateOf(state.tile?.cover) }
    LaunchedEffect(state.tile?.key, state.tile?.cover) {
        if (shown != null) delay(220)
        shown = state.tile?.cover
    }
    Box(modifier.width(560.dp).height(330.dp).graphicsLayer { alpha = 0.75f * state.fade() }) {
        Crossfade(shown, animationSpec = tween(700), label = "fond") { cover ->
            if (cover != null) AsyncImage(
                cover, null,
                Modifier.fillMaxSize().drawWithContent {
                    drawContent()
                    drawRect(Brush.horizontalGradient(0f to Pelage.Nuit, 0.55f to Pelage.Nuit.copy(alpha = 0.25f), 1f to Color.Transparent))
                    drawRect(Brush.verticalGradient(0f to Pelage.Nuit.copy(alpha = 0.55f), 0.35f to Color.Transparent, 0.6f to Pelage.Nuit.copy(alpha = 0.3f), 1f to Pelage.Nuit))
                },
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** Le nom du raccourci choisi, en grand. */
@Composable
internal fun TvHeroTitle(state: TvHeroState, greeting: String) {
    val tile = state.tile
    Column(Modifier.fillMaxWidth().height(150.dp).padding(start = 24.dp), verticalArrangement = Arrangement.Center) {
        Text(
            tile?.title ?: greeting, Modifier.widthIn(max = 520.dp),
            color = Pelage.Creme, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (!tile?.subtitle.isNullOrBlank()) Text(tile.subtitle, Modifier.padding(top = 6.dp).widthIn(max = 520.dp), color = Pelage.Texte.copy(alpha = 0.75f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Les raccourcis, quatre par ligne. [onFocus] : l'un d'eux est choisi. */
@Composable
internal fun TvTiles(tiles: List<TvTile>, onFocus: (TvTile) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = Tv.SAFE_H, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(4).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                line.forEach { tile -> Tile(tile, Modifier.weight(1f)) { onFocus(tile) } }
                repeat(4 - line.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(tile: TvTile, modifier: Modifier, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .height(50.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClick = tile.onMenu, onClick = tile.onClick)
            .then(if (focused) Modifier.border(2.5.dp, Pelage.Creme, shape) else Modifier)
            .clip(shape)
            .background(if (focused) Pelage.RouxNuit else Pelage.Coussin.copy(alpha = 0.92f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(tile.cover, 50.dp, 0.dp, icon = tile.icon)
        Text(
            tile.title, Modifier.weight(1f).padding(horizontal = 12.dp),
            color = if (tile.playing) Pelage.RouxClair else Pelage.Texte,
            fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (tile.playing) Box(Modifier.padding(end = 10.dp)) { PlayingBars(color = Pelage.RouxClair) }
    }
}
