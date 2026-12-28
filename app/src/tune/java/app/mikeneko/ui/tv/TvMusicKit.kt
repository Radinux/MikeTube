package app.mikeneko.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatClock
import app.mikeneko.ui.components.Tag
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.Cover
import app.mikeneko.ui.screens.PlayingBars
import app.mikeneko.ui.theme.Pelage

// Les briques des écrans de MikeTune sur TV : la carte carrée, la rangée, la ligne de morceau.

internal val TV_COVER = 140.dp

/** Une pochette et son nom (morceau, playlist, album, artiste en rond). OK : [onClick] ; OK maintenu : [onMenu]. */
@Composable
internal fun TvCoverCard(
    cover: Any?,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    size: Dp = TV_COVER,
    icon: ImageVector = MkIcons.Music,
    round: Boolean = false,
    live: Boolean = false,
    /** La musique vient de là : les petites barres sur la pochette. */
    playing: Boolean = false,
    /** Où en est le morceau (0..1), en barre au bas de la pochette. */
    progress: (() -> Float)? = null,
    onMenu: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val corner = if (round) size / 2 else 14.dp
    Column(
        modifier
            .width(size)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClick = onMenu, onClick = onClick),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(Modifier.tvFocus(focused, RoundedCornerShape(corner))) {
            Cover(cover, size, corner, icon = icon)
            if (live) Tag(stringResource(R.string.live_badge), Modifier.padding(8.dp), background = Pelage.Roux)
            if (playing) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(8.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) { PlayingBars() }
            }
            if (progress != null) {
                androidx.compose.foundation.Canvas(Modifier.align(Alignment.BottomCenter).width(size).height(4.dp)) {
                    drawRect(Color.Black.copy(alpha = 0.5f))
                    drawRect(Pelage.RouxClair, size = this.size.copy(width = this.size.width * progress()))
                }
            }
        }
        Text(
            title,
            Modifier.padding(top = 10.dp),
            color = if (playing) Pelage.RouxClair else if (focused) Pelage.Creme else Pelage.Texte.copy(alpha = 0.85f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) Text(subtitle, color = Pelage.Gris, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Un morceau en carte : sa pochette, son titre, son artiste, et son menu (OK maintenu). */
@Composable
internal fun TvTrackCard(track: VideoItem, actions: TvActions, onClick: () -> Unit) {
    TvCoverCard(
        rememberArtwork(track), track.title, track.channel,
        live = track.isLive,
        onMenu = { actions.menu(TvTrackMenuOf(track)) },
        onClick = onClick,
    )
}

/** Une rangée sous son titre ; le focus y retrouve la dernière carte choisie. */
@Composable
internal fun TvShelf(title: String, gap: Dp = 18.dp, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        TvSectionTitle(title, Modifier.padding(start = 20.dp))
        LazyRow(
            Modifier.fillMaxWidth().focusRestorer(),
            contentPadding = PaddingValues(start = 24.dp, end = Tv.SAFE_H, top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            content = content,
        )
    }
}

/**
 * Un morceau dans une liste : OK le joue ; OK maintenu, ou le bouton ⋮ à sa droite, ouvre son menu.
 */
@Composable
internal fun TvTrackRow(track: VideoItem, playing: Boolean, onMenu: () -> Unit, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .weight(1f)
                .height(60.dp)
                .onFocusChanged { focused = it.isFocused }
                .combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClick = onMenu, onClick = onClick)
                .background(if (focused) Pelage.Creme else Color.Transparent, shape)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Cover(rememberArtwork(track), 46.dp, 10.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    color = if (focused) Pelage.Encre else if (playing) Pelage.RouxClair else Pelage.Texte,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(track.channel, color = if (focused) Pelage.Encre.copy(alpha = 0.7f) else Pelage.Gris, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (playing) PlayingBars(color = if (focused) Pelage.Encre else Pelage.RouxClair)
            if (track.durationSec > 0) {
                Text(formatClock(track.durationSec * 1000), color = if (focused) Pelage.Encre.copy(alpha = 0.7f) else Pelage.Gris, fontSize = 13.sp)
            }
        }
        TvRoundButton(MkIcons.More, stringResource(R.string.more_options), size = 40.dp, onClick = onMenu)
    }
}

/** La touche OK de la télécommande. */
internal val Key.isOk: Boolean get() = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter
