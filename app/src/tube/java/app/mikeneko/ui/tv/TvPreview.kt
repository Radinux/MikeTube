package app.mikeneko.ui.tv

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.player.MediaSources
import app.mikeneko.player.PlayerHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Le focus doit rester ce temps-là sur une vidéo pour que l'aperçu se lance. */
private const val PREVIEW_AFTER_MS = 5_000L

/** L'adresse de la vidéo se cherche un peu avant, pour que l'image arrive à l'heure. */
private const val PREVIEW_FETCH_MS = 3_000L
private const val PREVIEW_LENGTH_MS = 15_000L
private const val PREVIEW_HEIGHT = 480

/**
 * L'aperçu d'une vidéo dans sa carte (4.3.1) : après 5 s sous le focus, ses 15 premières secondes, sans le son, puis la
 * miniature revient. Un lecteur à part, qui n'existe que le temps de l'aperçu : rien ne va dans l'historique.
 * Rien non plus tant qu'une vidéo joue ou se charge (une seule vidéo à la fois pour la TV et le réseau).
 */
@Composable
fun TvPreview(video: VideoItem, focused: Boolean, modifier: Modifier = Modifier) {
    val playing by PlayerHolder.isPlaying.collectAsStateWithLifecycle()
    val loading by PlayerHolder.loading.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (focused && !playing && !loading && lifecycle == Lifecycle.State.RESUMED) Preview(video, modifier)
}

@OptIn(UnstableApi::class)
@Composable
private fun Preview(video: VideoItem, modifier: Modifier) {
    val context = LocalContext.current
    var player by remember(video.url) { mutableStateOf<ExoPlayer?>(null) }
    // [shown] : la première image est arrivée ; [visible] : l'image est affichée (faux pendant le fondu de fin)
    var shown by remember(video.url) { mutableStateOf(false) }
    var visible by remember(video.url) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(300), label = "preview")

    LaunchedEffect(video.url) {
        delay(PREVIEW_FETCH_MS)
        val started = System.nanoTime()
        val source = try {
            MediaSources.build(YouTubeRepository.stream(video.url, background = true), audioOnly = false, maxHeight = PREVIEW_HEIGHT).source
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@LaunchedEffect // pas d'aperçu : la miniature reste
        }
        delay(PREVIEW_AFTER_MS - PREVIEW_FETCH_MS - (System.nanoTime() - started) / 1_000_000)
        val created = ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 10_000, 500, 1_000).build())
            .build()
        // (gardé tout de suite : libéré par l'effet ci-dessous quoi qu'il arrive)
        player = created
        created.trackSelectionParameters = created.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setMaxVideoSize(Int.MAX_VALUE, PREVIEW_HEIGHT)
            .build()
        created.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { shown = true }
        })
        created.setMediaSource(source)
        created.playWhenReady = true
        created.prepare()
    }
    // 15 s à partir de la première image, chargement non compté
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect
        visible = true
        delay(PREVIEW_LENGTH_MS)
        visible = false
        delay(300)
        player = null
    }
    val current = player
    DisposableEffect(current) { onDispose { current?.release() } }
    if (current != null) {
        AndroidView(
            factory = {
                (LayoutInflater.from(it).inflate(R.layout.player_texture, null) as PlayerView).apply {
                    useController = false
                    isFocusable = false
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
            },
            update = { it.player = current },
            onRelease = { it.player = null },
            modifier = modifier.graphicsLayer { this.alpha = alpha },
        )
    }
}
