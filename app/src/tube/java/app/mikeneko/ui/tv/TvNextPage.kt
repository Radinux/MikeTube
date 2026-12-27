package app.mikeneko.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatViews
import app.mikeneko.data.uploadedLabel
import app.mikeneko.ui.components.VideoThumbnail
import app.mikeneko.ui.theme.Pelage
import kotlin.math.ceil
import kotlinx.coroutines.delay

/** Ce que montre la page de fin : la suivante, d'autres vidéos, des shorts ; [auto] : la suivante démarre toute seule. */
class TvNext(val video: VideoItem, val others: List<VideoItem>, val shorts: List<VideoItem>, val auto: Boolean)

/**
 * La fin d'une vidéo sur TV (4.6.0) : la suivante, choisie, démarre au bout de 5 s. Aller sur une autre vidéo (ou
 * quitter l'appli) arrête le compte, pour de bon : ensuite, c'est OK qui lance.
 */
@Composable
fun TvNextPage(next: TvNext, onOpen: (VideoItem) -> Unit, onOpenShort: (VideoItem, List<VideoItem>) -> Unit) {
    var counting by remember { mutableStateOf(next.auto) }
    val elapsed = remember { Animatable(0f) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(30) {
            delay(32)
            if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    LaunchedEffect(counting) {
        if (!counting) return@LaunchedEffect
        elapsed.animateTo(1f, tween(NEXT_MS, easing = LinearEasing))
        onOpen(next.video)
    }
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) { onStopOrDispose { counting = false } }

    LazyColumn(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f)).focusGroup(),
        contentPadding = PaddingValues(horizontal = Tv.SAFE_H - 24.dp, vertical = Tv.SAFE_V),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "suivante") {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(stringResource(R.string.up_next), Modifier.padding(bottom = 14.dp), color = Pelage.Creme, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                NextCard(next.video, counting, { elapsed.value }, Modifier.focusRequester(first), onLeave = { counting = false }) { onOpen(next.video) }
            }
        }
        if (next.others.isNotEmpty()) item(key = "autres") {
            TvVideoRow(stringResource(R.string.tv_more_videos), next.others, onFocus = {}, onOpen = { video, _ -> onOpen(video) }, preview = false)
        }
        if (next.shorts.isNotEmpty()) item(key = "shorts") {
            TvVideoRow(stringResource(R.string.tab_shorts), next.shorts, onFocus = {}, onOpen = onOpenShort, shorts = true, preview = false)
        }
    }
}

/** La suivante, en grand : le temps qui reste se remplit en bas de sa miniature. */
@Composable
private fun NextCard(video: VideoItem, counting: Boolean, elapsed: () -> Float, modifier: Modifier, onLeave: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    val accent = Pelage.Roux
    val left by remember { derivedStateOf { ceil((1f - elapsed()) * NEXT_MS / 1000f).toInt().coerceAtLeast(1) } }
    Row(
        modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (focused && !it.isFocused) onLeave()
                focused = it.isFocused
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(340.dp).tvFocus(focused, shape, scale = 1.04f)) {
            VideoThumbnail(video, Modifier.fillMaxWidth(), corner = 18.dp)
            if (counting) {
                Box(
                    Modifier.matchParentSize().clip(shape).drawWithContent {
                        val bar = 7.dp.toPx()
                        drawRect(Color.Black.copy(alpha = 0.5f), Offset(0f, size.height - bar), Size(size.width, bar))
                        drawRect(accent, Offset(0f, size.height - bar), Size(size.width * elapsed(), bar))
                    },
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 30.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(video.title, color = Pelage.Creme, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(video.channel, color = Pelage.RouxClair, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            val details = listOfNotNull(formatViews(video.views), video.uploadedLabel()).joinToString(" · ")
            if (details.isNotEmpty()) Text(details, color = Pelage.Gris, fontSize = 13.sp, maxLines = 1)
            // Toujours une ligne, pour que rien ne bouge quand le compte s'arrête
            Box(Modifier.height(24.dp)) {
                if (counting) Text(stringResource(R.string.tv_next_in, left), color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private const val NEXT_MS = 5_000
