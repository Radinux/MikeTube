package app.mikeneko.ui.tv

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatClock
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.VideoSurface
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.rememberPlaybackProgress
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Le lecteur de la TV, en plein écran. Commandes cachées : OK = lecture / pause, ← → = reculer /
 * avancer de 10 s, ↑ ↓ = afficher les commandes. Commandes affichées : la barre de progression
 * (← → s'y déplacent), les boutons, et « À suivre » en dessous. Retour : cacher les commandes,
 * puis quitter le lecteur.
 */
@Composable
fun TvPlayer(onExit: () -> Unit, onOpen: (VideoItem) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by PlayerHolder.nowPlaying.collectAsState()
    val wantsToPlay by PlayerHolder.playRequested.collectAsState()
    val loading by PlayerHolder.loading.collectAsState()
    val buffering by PlayerHolder.buffering.collectAsState()
    val playlist by PlayerHolder.videoPlaylist.collectAsState()
    val progress = rememberPlaybackProgress()
    var controls by remember { mutableStateOf(true) }
    /** La barre seule, un instant, après ← → commandes cachées. */
    var peek by remember { mutableIntStateOf(0) }
    var poke by remember { mutableIntStateOf(0) } // chaque touche relance le minuteur qui cache les commandes
    val root = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    val pressed = remember { mutableSetOf<Key>() } // appuis vus ici et laissés aux boutons

    // Les commandes se cachent seules pendant la lecture, après quelques secondes sans toucher à rien
    LaunchedEffect(controls, wantsToPlay, poke) {
        if (controls && wantsToPlay) {
            delay(HIDE_AFTER_MS)
            controls = false
        }
    }
    LaunchedEffect(controls) {
        // Le focus suit : sur lecture / pause quand elles s'affichent, sur le lecteur sinon
        delay(16)
        runCatching { if (controls) playButton.requestFocus() else root.requestFocus() }
    }
    var peeking by remember { mutableStateOf(false) }
    LaunchedEffect(peek) {
        if (peek == 0) return@LaunchedEffect
        peeking = true
        delay(PEEK_MS)
        peeking = false
    }

    BackHandler { if (controls) controls = false else onExit() }

    fun switchVideo(load: suspend (Context) -> Unit) {
        scope.launch {
            runCatching { load(context) }
                .onFailure { Toast.makeText(context, context.getString(R.string.error_play_video, it.message.orEmpty()), Toast.LENGTH_SHORT).show() }
        }
    }

    /** Les touches de la télécommande, avant les boutons : média partout, flèches quand c'est caché. */
    fun handleKey(key: Key): Boolean {
        when (key) {
            Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                PlayerHolder.togglePlay()
                return true
            }
            Key.MediaFastForward -> {
                PlayerHolder.seekBy(SEEK_MS)
                peek++
                return true
            }
            Key.MediaRewind -> {
                PlayerHolder.seekBy(-SEEK_MS)
                peek++
                return true
            }
            Key.MediaNext -> {
                switchVideo { PlayerHolder.nextVideo(it) }
                return true
            }
            Key.MediaPrevious -> {
                switchVideo { PlayerHolder.previousVideo(it) }
                return true
            }
        }
        if (controls) {
            poke++
            return false // les boutons s'en occupent
        }
        when (key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                PlayerHolder.togglePlay()
                controls = true
            }
            Key.DirectionLeft -> {
                PlayerHolder.seekBy(-SEEK_MS)
                peek++
            }
            Key.DirectionRight -> {
                PlayerHolder.seekBy(SEEK_MS)
                peek++
            }
            Key.DirectionUp, Key.DirectionDown -> controls = true
            else -> return false
        }
        return true
    }

    // « À suivre » : la suite de la liste d'où vient la vidéo, sinon les suggestions de YouTube
    val current = now
    val upNext = remember(current?.url, current?.related, playlist) {
        val index = current?.let { playing -> playlist.indexOfFirst { it.url == playing.url } } ?: -1
        if (index >= 0) playlist.drop(index + 1) else current?.related.orEmpty()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(root)
            // Les touches de la télécommande, avant les boutons : média partout, flèches quand c'est caché
            .onPreviewKeyEvent { event ->
                // Un relâchement dont l'appui n'est pas passé par ici (le OK qui a ouvert la vidéo,
                // ou un appui déjà traité ci-dessous) : ignoré, sinon le bouton qui vient de prendre
                // le focus croirait à un clic
                if (event.type == KeyEventType.KeyUp) return@onPreviewKeyEvent !pressed.remove(event.key)
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val handled = handleKey(event.key)
                if (!handled) pressed += event.key
                handled
            }
            .focusable(),
    ) {
        VideoSurface(Modifier.fillMaxSize())
        if (loading || (buffering && wantsToPlay)) Loading(Modifier.align(Alignment.Center))

        // ← → commandes cachées : juste la barre et le temps, en bas
        AnimatedVisibility(peeking && !controls, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f)))
                    .padding(horizontal = Tv.SAFE_H, vertical = Tv.SAFE_V),
            ) {
                TimeLine(progress.position, progress.duration)
                Spacer(Modifier.height(8.dp))
                ProgressTrack(progress.position, progress.duration, progress.buffered, focused = false)
            }
        }

        AnimatedVisibility(controls, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                // Le titre en haut
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.75f), 1f to Color.Transparent))
                        .padding(start = Tv.SAFE_H, end = Tv.SAFE_H, top = Tv.SAFE_V, bottom = 40.dp),
                ) {
                    Text(
                        current?.title.orEmpty(),
                        color = Pelage.Creme,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(current?.channel.orEmpty(), color = Pelage.RouxClair, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }

                // En bas : la barre, les boutons, « À suivre » ; le focus ne sort pas du lecteur
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(0f to Color.Transparent, 0.3f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black.copy(alpha = 0.9f)))
                        .padding(top = 60.dp, bottom = Tv.SAFE_V),
                ) {
                    Column(Modifier.padding(horizontal = Tv.SAFE_H)) {
                        TimeLine(progress.position, progress.duration)
                        Spacer(Modifier.height(8.dp))
                        SeekBar(progress.position, progress.duration, progress.buffered)
                        Spacer(Modifier.height(16.dp))
                        Buttons(
                            playing = wantsToPlay,
                            playButton = playButton,
                            hasNext = upNext.isNotEmpty(),
                            onPrevious = { switchVideo { PlayerHolder.previousVideo(it) } },
                            onNext = { switchVideo { PlayerHolder.nextVideo(it) } },
                        )
                    }
                    if (upNext.isNotEmpty()) {
                        Text(
                            stringResource(R.string.up_next),
                            color = Pelage.Texte,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = Tv.SAFE_H, top = 18.dp),
                        )
                        LazyRow(
                            Modifier.fillMaxWidth().focusRestorer(),
                            contentPadding = PaddingValues(horizontal = Tv.SAFE_H, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(upNext.take(20), key = { it.url }) { video ->
                                TvVideoCard(video, Modifier.width(180.dp)) {
                                    controls = false
                                    onOpen(video)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Le temps écoulé et la durée, au-dessus de la barre. */
@Composable
private fun TimeLine(position: Long, duration: Long) {
    Row(Modifier.fillMaxWidth()) {
        Text(formatClock(position), color = Pelage.Creme, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (duration > 0) Text(formatClock(duration), color = Pelage.Gris, fontSize = 13.sp)
    }
}

/** La barre de progression ; avec le focus, ← → avancent ou reculent de 10 s (maintenir = défiler). */
@Composable
private fun SeekBar(position: Long, duration: Long, buffered: Long) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(20.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> PlayerHolder.seekBy(-SEEK_MS)
                    Key.DirectionRight -> PlayerHolder.seekBy(SEEK_MS)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> PlayerHolder.togglePlay()
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        ProgressTrack(position, duration, buffered, focused)
    }
}

@Composable
private fun ProgressTrack(position: Long, duration: Long, buffered: Long, focused: Boolean) {
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val loaded = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val shape = RoundedCornerShape(3.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (focused) 8.dp else 4.dp)
            .background(Color.White.copy(alpha = 0.25f), shape),
    ) {
        Box(Modifier.fillMaxWidth(loaded).fillMaxHeight().background(Color.White.copy(alpha = 0.35f), shape))
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Pelage.Roux, shape))
    }
}

/** Vidéo précédente, reculer, lecture / pause, avancer, vidéo suivante, sous-titres, qualité. */
@Composable
private fun Buttons(
    playing: Boolean,
    playButton: FocusRequester,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val context = LocalContext.current
    val history by PlayerHolder.videoHistory.collectAsState()
    val tracks by PlayerHolder.captionTracks.collectAsState()
    val caption by PlayerHolder.caption.collectAsState()
    val qualities by PlayerHolder.qualities.collectAsState()
    val quality by PlayerHolder.quality.collectAsState()
    val playingHeight by PlayerHolder.playingQuality.collectAsState()
    Row(
        Modifier.fillMaxWidth().focusRestorer(playButton),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (history.isNotEmpty()) TvRoundButton(MkIcons.Previous, stringResource(R.string.tv_previous_video), size = 46.dp, onClick = onPrevious)
        TvRoundButton(MkIcons.Rewind, stringResource(R.string.tv_rewind), size = 46.dp) { PlayerHolder.seekBy(-SEEK_MS) }
        TvRoundButton(
            if (playing) MkIcons.Pause else MkIcons.Play,
            stringResource(if (playing) R.string.tv_pause else R.string.tv_play),
            size = 60.dp,
            modifier = Modifier.focusRequester(playButton),
        ) { PlayerHolder.togglePlay() }
        TvRoundButton(MkIcons.Forward, stringResource(R.string.tv_forward), size = 46.dp) { PlayerHolder.seekBy(SEEK_MS) }
        if (hasNext) TvRoundButton(MkIcons.Next, stringResource(R.string.tv_next_video), size = 46.dp, onClick = onNext)
        Spacer(Modifier.weight(1f))
        if (tracks.isNotEmpty()) {
            TvRoundButton(
                MkIcons.Captions,
                stringResource(if (caption != null) R.string.captions_hide else R.string.captions_show),
                size = 46.dp,
            ) { PlayerHolder.toggleCaptions() }
        }
        if (qualities.isNotEmpty()) {
            // Chaque appui passe à la qualité suivante : Auto, puis de la meilleure à la plus basse
            val choices = listOf<Int?>(null) + qualities.sortedDescending()
            val label = quality?.let { "${it}p" }
                ?: if (playingHeight > 0) context.getString(R.string.quality_auto_with, playingHeight) else context.getString(R.string.quality_auto)
            TvTextButton(label) {
                val next = choices[(choices.indexOf(quality) + 1) % choices.size]
                PlayerHolder.setQuality(next)
            }
        }
    }
}

/** Un bouton-pilule avec du texte (la qualité). */
@Composable
private fun TvTextButton(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(23.dp)
    Box(
        Modifier
            .height(46.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape, scale = 1.08f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin.copy(alpha = 0.85f), shape)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

private const val SEEK_MS = 10_000L
private const val HIDE_AFTER_MS = 5_000L
private const val PEEK_MS = 1_800L
