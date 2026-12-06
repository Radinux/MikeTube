package app.mikeneko.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.WatchPositions
import app.mikeneko.data.formatDuration
import app.mikeneko.data.formatViews
import app.mikeneko.data.uploadedLabel
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.jellyClickable
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun VideoThumbnail(video: VideoItem, modifier: Modifier = Modifier, corner: Dp = 22.dp) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Pelage.Coussin),
    ) {
        AsyncImage(
            model = video.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        // Un léger volume sur l'image (reflet en haut, lisière claire) : la miniature a l'air moulée
        Box(
            Modifier.matchParentSize().drawWithContent {
                drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.3f to Color.Transparent))
                drawRect(Brush.verticalGradient(0.7f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.18f)))
                drawOutline(
                    shape.createOutline(size, layoutDirection, this),
                    Brush.verticalGradient(0f to Color.White.copy(alpha = 0.4f), 0.4f to Color.White.copy(alpha = 0.04f)),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            },
        )
        when {
            video.isLive -> Tag(stringResource(R.string.live_badge), Modifier.align(Alignment.BottomEnd).padding(10.dp), background = Pelage.Roux)
            video.durationSec > 0 -> Tag(formatDuration(video.durationSec), Modifier.align(Alignment.BottomEnd).padding(10.dp))
        }
        WatchProgressBar(video.url, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * La barre sous une miniature : jusqu'où on a regardé la vidéo (parmi les 10 dernières commencées,
 * voir [app.mikeneko.data.WatchPositions]). Rien si elle n'est pas commencée. À poser en bas, sur
 * toute la largeur, dans la miniature (ses coins arrondis la découpent).
 */
@Composable
fun WatchProgressBar(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Le dictionnaire change toutes les 10 s pendant une vidéo (sa position est gardée) : chaque
    // miniature ne se redessine que si SA valeur change, pas à chaque fois (2.25.0, petits à-coups)
    val progress = remember { WatchPositions.progress(context) }.collectAsState()
    val id = remember(url) { app.mikeneko.data.videoIdOf(url) }
    val fraction by remember(id) { androidx.compose.runtime.derivedStateOf { id?.let { progress.value[it] } } }
    val value = fraction ?: return
    Box(modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.35f))) {
        Box(Modifier.fillMaxWidth(value).fillMaxHeight().background(Pelage.Roux))
    }
}

/** [onMore] : ouvre le menu de la vidéo (bouton ⋮ ou appui long). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(video: VideoItem, modifier: Modifier = Modifier, onMore: (() -> Unit)? = null, onClick: () -> Unit) {
    val moreLabel = stringResource(R.string.more_options)
    // Au tap, la miniature s'envole vers le lecteur (VideoMorph) : on voit tout de suite quelle vidéo
    // a été touchée, même si la page change aussitôt. Elle est donc enregistrée dans un calque.
    val thumbnail = rememberGraphicsLayer()
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    fun open() {
        if (opening) return
        opening = true
        scope.launch {
            val image = withTimeoutOrNull(150) { runCatching { thumbnail.toImageBitmap() }.getOrNull() }
            VideoMorph.startWith(image, placed[0]?.takeIf { it.isAttached }?.boundsInRoot())
            onClick()
            opening = false
        }
    }
    Column(
        // Toute la carte s'écrase un peu sous le doigt (moins qu'un bouton : elle est grande)
        modifier.jellyClickable(role = null, strength = 0.35f, onLongClick = onMore, onLongClickLabel = if (onMore != null) moreLabel else null, onClick = ::open),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VideoThumbnail(
            video,
            Modifier
                .fillMaxWidth()
                .onPlaced { placed[0] = it }
                .drawWithContent {
                    thumbnail.record { this@drawWithContent.drawContent() }
                    drawLayer(thumbnail)
                },
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(video.title, Modifier.weight(1f), color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (onMore != null) {
                    Box(
                        Modifier.padding(start = 4.dp).size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = moreLabel, onClick = onMore),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(MkIcons.More, moreLabel, tint = Pelage.Gris, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (video.reason != null) {
                Text(video.reason, color = Pelage.RouxClair, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                listOfNotNull(video.channel.ifEmpty { null }, formatViews(video.views), video.uploadedLabel()).joinToString(" · "),
                color = Pelage.Gris,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Une vidéo en ligne compacte (miniature à gauche) : pour « À suivre » sous le lecteur. */
@Composable
fun CompactVideoRow(video: VideoItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VideoThumbnail(video, Modifier.width(160.dp), corner = 14.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(video.title, color = Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(video.channel, color = Pelage.Gris, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(formatViews(video.views), video.uploadedLabel()).joinToString(" · "),
                color = Pelage.Gris,
                fontSize = 12.sp,
                maxLines = 2, // la colonne est étroite : la date passe à la ligne plutôt que d'être coupée
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
