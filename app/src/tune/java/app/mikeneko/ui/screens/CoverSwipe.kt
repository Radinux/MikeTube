package app.mikeneko.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mikeneko.R
import app.mikeneko.data.AlbumArt
import app.mikeneko.data.VideoItem
import app.mikeneko.data.sameTrack
import app.mikeneko.player.NowPlaying
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lance le morceau montré par un glissé ([target], attendu à la place [expected] de la file), pas « celui d'après dans
 * la file » : deux glissés rapprochés (le premier encore dans son fondu de sortie) lançaient un autre morceau (3.11.0).
 * Un morceau présent deux fois ne renvoie pas à sa première place.
 */
internal suspend fun playSwiped(context: Context, target: VideoItem?, expected: Int, forward: Boolean) {
    val queue = PlayerHolder.queue.value
    val at = target?.let { t -> expected.takeIf { sameTrack(queue.getOrNull(it)?.url, t.url) } ?: queue.indexOfFirst { sameTrack(it.url, t.url) } } ?: -1
    when {
        at >= 0 -> PlayerHolder.chooseInQueue(context, at)
        forward -> PlayerHolder.next(context)
        else -> PlayerHolder.previous(context, restartFirst = false)
    }
}

/** L'écart entre deux pochettes pendant le glissé, en part de leur largeur. */
private const val GAP = 0.08f

/**
 * La grande pochette du lecteur ouvert. Un glissé vers la gauche passe au morceau suivant, vers la droite à celui
 * d'avant (4.11.0, comme sur la capsule) : la pochette suit le doigt, sa voisine arrive à côté.
 * [remote] (la TV) : pas de doigt, la pochette prend le focus ; ← et → changent de morceau, OK met en pause.
 */
@Composable
internal fun SwipeCover(now: NowPlaying?, art: Any?, modifier: Modifier, remote: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val fling = with(LocalDensity.current) { 700.dp.toPx() }
    val queue by PlayerHolder.queue.collectAsState()
    val queueIndex by PlayerHolder.queueIndex.collectAsState()
    val mixing by PlayerHolder.autoMix.collectAsState()
    val loading by PlayerHolder.loading.collectAsState()
    val swipe = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    /** Le morceau où on vient de glisser : sa pochette reste au milieu le temps que la lecture suive. */
    var landed by remember { mutableStateOf<VideoItem?>(null) }
    /** Glissé vers un suivant encore inconnu (bout d'un mix) : le morceau quitté, sa pochette reste cachée. */
    var leaving by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(now?.url, landed) {
        val target = landed ?: return@LaunchedEffect
        if (!sameTrack(now?.url, target.url)) delay(8_000) // (au cas où la file ne suivrait pas)
        landed = null
    }
    LaunchedEffect(now?.url, leaving) {
        val left = leaving ?: return@LaunchedEffect
        if (sameTrack(now?.url, left)) delay(8_000)
        leaving = null
    }

    var focused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val canSwipe = now != null && (queue.size > 1 || mixing)
    val pending = if (loading) queue.getOrNull(queueIndex)?.takeIf { it.url != now?.url } else null
    val size = queue.size
    val index = (landed ?: pending)?.let { t -> queue.indexOfFirst { sameTrack(it.url, t.url) } }?.takeIf { it >= 0 } ?: queueIndex
    // En mix, la file ne boucle pas : rien avant le début, et le suivant du bout n'est pas encore connu
    val next = if (size < 2 || (mixing && index >= size - 1)) null else queue.getOrNull((index + 1) % size)
    val previous = if (size < 2 || (mixing && index <= 0)) null else queue.getOrNull((index - 1 + size) % size)

    fun skip(forward: Boolean) {
        val target = if (forward) next else previous
        if (!forward && target == null) {
            // Rien avant : la pochette revient, le morceau repart du début
            scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.65f)) }
            PlayerHolder.seekTo(0)
            return
        }
        val expected = if (size == 0) -1 else if (forward) (index + 1) % size else (index - 1 + size) % size
        val from = now?.url
        scope.launch {
            val out = width * (1f + GAP)
            // Le son est sur un autre appareil : l'ordre part déjà, la pochette et lui arrivent ensemble (4.14.0)
            if (target != null) app.mikeneko.data.NearbyPlay.slide(target)
            swipe.animateTo(if (forward) -out else out, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow))
            if (target != null) landed = target else leaving = from
            swipe.snapTo(0f) // la voisine devient la pochette du milieu, exactement au même endroit
            runCatching { playSwiped(context, target, expected, forward) }.onFailure {
                landed = null
                leaving = null
                Toast.makeText(context, context.getString(R.string.radio_station_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }
    // Le geste garde sa première version : il appelle toujours la version à jour
    val skipTo by rememberUpdatedState<(Boolean) -> Unit> { skip(it) }
    val nextLabel = stringResource(R.string.radio_next)
    val previousLabel = stringResource(R.string.radio_previous)

    Box(
        modifier
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(canSwipe) {
                if (!canSwipe) return@pointerInput
                var crossed = false
                val speed = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = {
                        crossed = false
                        speed.resetTracking()
                        scope.launch { swipe.stop() }
                    },
                    onDragEnd = {
                        val distance = swipe.value
                        val velocity = speed.calculateVelocity().x
                        // Un quart de la pochette, ou un geste vif dans le même sens
                        val far = abs(distance) >= width * 0.25f
                        val quick = abs(velocity) > fling && velocity * distance > 0
                        val undone = abs(velocity) > fling && velocity * distance < 0
                        if ((far || quick) && !undone) skipTo(distance < 0) else scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.65f)) }
                    },
                    onDragCancel = { scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.65f)) } },
                ) { change, dx ->
                    change.consume()
                    speed.addPosition(change.uptimeMillis, change.position)
                    val to = swipe.value + dx
                    val past = abs(to) >= width * 0.25f
                    if (past && !crossed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    crossed = past
                    scope.launch { swipe.snapTo(to) }
                }
            }
            .then(
                if (!remote) Modifier else Modifier
                    .onFocusChanged { focused = it.isFocused; held = false }
                    .onPreviewKeyEvent { event ->
                        val side = event.key == Key.DirectionLeft || event.key == Key.DirectionRight
                        val ok = event.key == Key.DirectionCenter || event.key == Key.Enter
                        // (touche maintenue : un seul morceau à la fois)
                        val first = event.type == KeyEventType.KeyDown && !held
                        if (side || ok) held = event.type == KeyEventType.KeyDown
                        if (first) {
                            if (side && canSwipe && !swipe.isRunning) skipTo(event.key == Key.DirectionRight)
                            if (ok && now != null) PlayerHolder.togglePlay()
                        }
                        side || ok
                    }
                    .focusable(),
            )
            .semantics {
                if (canSwipe) {
                    customActions = listOf(
                        CustomAccessibilityAction(nextLabel) { skip(true); true },
                        CustomAccessibilityAction(previousLabel) { skip(false); true },
                    )
                }
            },
    ) {
        // Les voisines : hors de vue tant qu'on ne glisse pas
        if (canSwipe) {
            Frame(previous?.let { AlbumArt.of(it) }, null, Modifier.graphicsLayer {
                translationX = swipe.value - width * (1f + GAP)
                alpha = if (previous != null && swipe.value > 0f) (swipe.value / width * 2f).coerceIn(0f, 1f) else 0f
            })
            Frame(next?.let { AlbumArt.of(it) }, null, Modifier.graphicsLayer {
                translationX = swipe.value + width * (1f + GAP)
                alpha = if (next != null && swipe.value < 0f) (-swipe.value / width * 2f).coerceIn(0f, 1f) else 0f
            })
        }
        Frame(landed?.let { AlbumArt.of(it) } ?: art, stringResource(R.string.artwork), Modifier.graphicsLayer {
            // Elle « tape » sur les temps forts (lu au dessin : rien ne se recompose)
            val beat = beatScale()
            scaleX = beat
            scaleY = beat
            translationX = swipe.value
            alpha = if (leaving != null) 0f else (1.5f - abs(swipe.value) / width).coerceIn(0f, 1f)
        }, lit = focused)
    }
}

/** Une pochette dans son cadre. */
@Composable
private fun Frame(art: Any?, label: String?, modifier: Modifier, lit: Boolean = false) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.fillMaxSize().shadow(22.dp, shape).border(if (lit) 6.dp else 3.dp, if (lit) Pelage.RouxClair else Pelage.Creme, shape).clip(shape).background(Pelage.RouxNuit),
        contentAlignment = Alignment.Center,
    ) {
        if (art == null) Icon(MkIcons.Music, null, tint = Pelage.Texte.copy(alpha = 0.6f), modifier = Modifier.size(72.dp))
        AsyncImage(art, label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}
