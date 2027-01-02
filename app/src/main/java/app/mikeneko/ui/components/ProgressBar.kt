package app.mikeneko.ui.components

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.mikeneko.R
import app.mikeneko.ui.glass.LiquidGlass
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.theme.Pelage
import kotlin.math.roundToInt

internal const val POP_MS = 520

/** Part de l'animation où la bulle se gonfle, puis où son corps disparaît. */
internal const val POP_INFLATE = 0.32f

internal const val POP_BURST_END = 0.55f

internal const val POP_DROPS = 9

/**
 * Barre de progression, avec les segments sponsor marqués en doré (fractions 0..1).
 *
 * [progress] est lu au dessin seulement (4.1.0) : elle peut changer à chaque image (la musique, voir
 * [rememberPlayerFraction]) sans tout recomposer.
 *
 * Avec [onSeek] : un tap ou un glissé déplace la lecture, et le curseur devient une pilule
 * en liquid glass qui grossit la barre en dessous (et s'agrandit pendant qu'on la tient).
 * [onScrub] : la position visée pendant qu'on glisse (0..1), puis null quand on lâche
 * (pour afficher le temps visé et ne pas masquer les commandes pendant le geste).
 */
@Composable
fun ProgressWithSegments(
    progress: () -> Float,
    segments: List<Pair<Float, Float>>,
    modifier: Modifier = Modifier,
    color: Color = Pelage.Roux,
    onSeek: ((Float) -> Unit)? = null,
    onScrub: ((Float?) -> Unit)? = null,
    /** Passage en cours de marquage (fractions 0..1), dessiné en blanc. */
    draft: Pair<Float, Float>? = null,
    /** Le début de chaque chapitre (fractions 0..1) : la barre est coupée à ces endroits. */
    chapters: List<Float> = emptyList(),
    /** Ce qui est déjà chargé (0..1), en blanc transparent sous la progression. */
    buffered: Float = 0f,
    /** L'aperçu montré au-dessus du curseur pendant qu'on le fait glisser (la fraction visée). */
    preview: (@Composable (Float) -> Unit)? = null,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val scrub by rememberUpdatedState(onScrub)
    fun shown() = (dragging ?: progress()).coerceIn(0f, 1f)
    val seekLabel = stringResource(R.string.seek_to)

    if (onSeek == null) {
        Canvas(modifier.fillMaxWidth().height(6.dp)) { cutAtChapters(chapters) { drawTrack(shown(), segments, color, draft, buffered) } }
        return
    }

    val track = rememberBackdrop()
    val held = dragging != null
    val thumbWidth by animateDpAsState(if (held) 48.dp else 34.dp, spring(dampingRatio = 0.6f), label = "pilule")
    val thumbHeight by animateDpAsState(if (held) 28.dp else 20.dp, spring(dampingRatio = 0.6f), label = "pilule")

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(Unit) {
                detectTapGestures { seek?.invoke((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = (it.x / size.width).coerceIn(0f, 1f)
                        scrub?.invoke(dragging)
                    },
                    onDragEnd = {
                        dragging?.let { f -> seek?.invoke(f) }
                        dragging = null
                        scrub?.invoke(null)
                    },
                    onDragCancel = {
                        dragging = null
                        scrub?.invoke(null)
                    },
                ) { change, _ ->
                    dragging = (change.position.x / size.width).coerceIn(0f, 1f)
                    scrub?.invoke(dragging)
                }
            }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(shown(), 0f..1f)
                setProgress(seekLabel) { target -> seek?.invoke(target.coerceIn(0f, 1f)); true }
            },
    ) {
        val widthPx = constraints.maxWidth.toFloat()

        // La barre elle-même : c'est elle que la pilule réfracte (la pilule n'est pas dedans)
        Box(Modifier.matchParentSize().backdropSource(track), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxWidth().height(6.dp)) { cutAtChapters(chapters) { drawTrack(shown(), segments, color, draft, buffered) } }
        }

        // Pendant le glissé : la vignette de la vidéo à cet endroit, au-dessus du curseur (sans changer la taille de la barre)
        val target = dragging
        if (preview != null && target != null) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .layout { measurable, _ ->
                        val placeable = measurable.measure(Constraints())
                        val gap = 6.dp.roundToPx()
                        val x = (target * widthPx - placeable.width / 2f).coerceIn(0f, (widthPx - placeable.width).coerceAtLeast(0f)).roundToInt()
                        layout(0, 0) { placeable.place(x, -placeable.height - gap) }
                    },
            ) { preview(target) }
        }

        LiquidGlass(
            backdrop = track,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset {
                    val w = thumbWidth.toPx()
                    IntOffset((shown() * widthPx - w / 2f).coerceIn(0f, (widthPx - w).coerceAtLeast(0f)).roundToInt(), 0)
                }
                .size(thumbWidth, thumbHeight),
            cornerRadius = thumbHeight / 2,
            // Bord fin et loupe au centre : la barre paraît grossie sous la pilule, sans se dédoubler
            bezel = thumbHeight * 0.5f,
            refraction = thumbHeight * 0.08f,
            magnification = if (held) 1.9f else 1.5f,
            tint = Color.White.copy(alpha = 0.18f),
            shadowElevation = 4.dp,
        )
    }
}

/**
 * Où en est le morceau (0..1), relu à chaque image pendant la lecture (4.1.0 : avant, relu toutes les
 * 250 ms, la barre avançait par petits sauts). Media3 estime la position entre deux mises à jour du
 * lecteur, la lire souvent ne coûte presque rien. À lire au dessin (pas de recomposition à chaque image).
 */
@Composable
fun rememberPlayerFraction(key: Any?, active: Boolean): androidx.compose.runtime.FloatState {
    val fraction = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val playing by app.mikeneko.player.PlayerHolder.isPlaying.collectAsState()
    fun read() {
        val (p, d) = app.mikeneko.player.PlayerHolder.progress()
        fraction.floatValue = if (d > 0) (p.toFloat() / d).coerceIn(0f, 1f) else 0f
    }
    androidx.compose.runtime.LaunchedEffect(key, active, playing) {
        read()
        if (!active) return@LaunchedEffect
        // En lecture : avancement constant, à chaque image ; en pause : de temps en temps (un saut, un morceau qui change)
        if (playing) smoothPlayerProgress { fraction.floatValue = it }
        while (true) {
            kotlinx.coroutines.delay(250)
            read()
        }
    }
    return fraction
}

/**
 * La progression du morceau en cours, à chaque image, qui avance à vitesse constante (4.2.0) : calculée depuis
 * une position de départ, le temps des images et la vitesse de lecture, au lieu de la position relue au lecteur
 * à chaque image (4.1.0), qui avance par petits bonds irréguliers (le lecteur ne la met à jour que de temps en
 * temps et l'estime entre deux). On ne se recale sur le lecteur que s'il s'écarte de plus de [RESYNC_MS] (un
 * saut, une attente de chargement) ou que la durée change (autre morceau). Ne finit jamais : à lancer dans un
 * effet qui s'arrête avec la lecture.
 */
suspend fun smoothPlayerProgress(set: (Float) -> Unit): Nothing {
    var (anchor, duration) = app.mikeneko.player.PlayerHolder.progress()
    var anchorNanos = androidx.compose.runtime.withFrameNanos { it }
    while (true) {
        val now = androidx.compose.runtime.withFrameNanos { it }
        val speed = app.mikeneko.player.PlayerHolder.speed.value.toDouble()
        val estimate = anchor + (now - anchorNanos) / 1_000_000.0 * speed
        val (real, d) = app.mikeneko.player.PlayerHolder.progress()
        if (d != duration || kotlin.math.abs(real - estimate) > RESYNC_MS) {
            anchor = real
            anchorNanos = now
            duration = d
        }
        val position = anchor + (now - anchorNanos) / 1_000_000.0 * speed
        set(if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f)
    }
}

private const val RESYNC_MS = 300.0

/** Dessine une barre de lecture coupée d'un petit vide au début de chaque chapitre ([starts] : fractions 0..1). */
fun DrawScope.cutAtChapters(starts: List<Float>, draw: DrawScope.() -> Unit) {
    val cuts = chapterCuts(starts, size.width, minPart = 6.dp.toPx())
    if (cuts.isEmpty()) return draw()
    val half = 1.dp.toPx()
    val gaps = Path().apply { cuts.forEach { addRect(Rect(it - half, 0f, it + half, size.height)) } }
    clipPath(gaps, ClipOp.Difference) { draw() }
}

/**
 * Où couper une barre large de [width] : pas au tout début ni à la fin, et jamais deux coupures à moins de
 * [minPart] (une compilation de 100 titres donnerait des pointillés).
 */
internal fun chapterCuts(starts: List<Float>, width: Float, minPart: Float): List<Float> {
    val cuts = mutableListOf<Float>()
    starts.sorted().forEach { start ->
        val x = start * width
        if (x - (cuts.lastOrNull() ?: 0f) >= minPart && width - x >= minPart) cuts += x
    }
    return cuts
}

private fun DrawScope.drawTrack(progress: Float, segments: List<Pair<Float, Float>>, color: Color, draft: Pair<Float, Float>? = null, buffered: Float = 0f) {
    val radius = CornerRadius(size.height / 2)
    drawRoundRect(Color.White.copy(alpha = 0.16f), cornerRadius = radius)
    // Déjà chargé : blanc transparent, devant le fond et derrière la progression
    if (buffered > 0f) drawRoundRect(Color.White.copy(alpha = 0.32f), size = Size(size.width * buffered.coerceIn(0f, 1f), size.height), cornerRadius = radius)
    drawRoundRect(color, size = Size(size.width * progress, size.height), cornerRadius = radius)
    segments.forEach { (start, end) ->
        drawRect(Pelage.Dore, topLeft = Offset(size.width * start, 0f), size = Size(size.width * (end - start), size.height))
    }
    draft?.let { (start, end) ->
        drawRect(Color.White.copy(alpha = 0.85f), topLeft = Offset(size.width * start, 0f), size = Size(size.width * (end - start).coerceAtLeast(0.004f), size.height))
    }
}
