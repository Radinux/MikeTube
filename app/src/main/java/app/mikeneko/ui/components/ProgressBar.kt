package app.mikeneko.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.mikeneko.R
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
 * Avec [onSeek] : un tap ou un glissé déplace la lecture, et le curseur est une pilule
 * pleine, qui s'agrandit et devient du verre pendant qu'on la tient (voir [drawGlassThumb]).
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

    val held = dragging != null
    val thumbWidth by animateDpAsState(if (held) 48.dp else 28.dp, spring(dampingRatio = 0.6f), label = "pilule")
    val thumbHeight by animateDpAsState(if (held) 28.dp else 16.dp, spring(dampingRatio = 0.6f), label = "pilule")

    // Pleine au repos, en verre clair tant qu'on la tient (4.17.1)
    val glass by animateFloatAsState(if (held) 1f else 0f, tween(if (held) 140 else 260), label = "verre")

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

        // La barre et sa pilule, d'un seul dessin (4.17.1) : voir [drawGlassThumb]
        Canvas(Modifier.matchParentSize()) {
            val fraction = shown()
            val thumb = Size(thumbWidth.toPx(), thumbHeight.toPx())
            val left = (fraction * size.width - thumb.width / 2f).coerceIn(0f, (size.width - thumb.width).coerceAtLeast(0f))
            val pill = Rect(Offset(left, (size.height - thumb.height) / 2f), thumb)
            // La couleur de la barre à cet endroit, pour les reflets de la pilule
            fun colorAt(x: Float): Color {
                val f = x / size.width
                return when {
                    segments.any { (start, end) -> f in start..end } -> Pelage.Dore
                    f < fraction || fraction >= 1f -> color
                    else -> Color.White.copy(alpha = if (f < buffered) 0.40f else 0.22f)
                }
            }
            drawGlassThumb(pill, glass, bar = 6.dp.toPx(), swell = pill.height * 0.46f, colorAt(pill.left), colorAt(pill.right)) {
                cutAtChapters(chapters) { drawTrack(fraction, segments, color, draft, buffered) }
            }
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

/**
 * La barre ([track], dessinée à la hauteur qu'on lui donne) et sa pilule [pill] : pleine au repos ([glass] = 0), elle
 * devient du verre clair quand on la tient (1), où la barre s'épaissit vers le milieu, de [bar] au bord à [swell] au centre.
 * Les couleurs de la barre de chaque côté ([left], [right]) remontent le long des bords arrondis, comme dans du verre.
 *
 * 4.17.1 : dessinée ici, sans [app.mikeneko.ui.glass.LiquidGlass]. Son flou étalait une barre aussi fine en un voile gris,
 * et la vraie barre, nette, se voyait à travers : on la voyait deux fois. Ici la barre est coupée sous la pilule.
 */
private fun DrawScope.drawGlassThumb(pill: Rect, glass: Float, bar: Float, swell: Float, left: Color, right: Color, track: DrawScope.() -> Unit) {
    val radius = CornerRadius(pill.height / 2f)
    val shape = Path().apply { addRoundRect(RoundRect(pill, radius)) }
    val middle = pill.center.y
    clipPath(shape, ClipOp.Difference) {
        inset(0f, middle - bar / 2f, 0f, size.height - middle - bar / 2f) { track() }
        // Une ombre douce autour, jamais dessous : elle salirait le verre
        for (i in 1..SHADOW_STEPS) {
            val out = i * 0.9.dp.toPx()
            drawRoundRect(
                Color.Black.copy(alpha = 0.055f),
                Offset(pill.left - out, pill.top - out + 1.dp.toPx()),
                Size(pill.width + 2 * out, pill.height + 2 * out),
                CornerRadius(pill.height / 2f + out),
            )
        }
    }
    if (glass > 0f) clipPath(shape) {
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.04f), Color.White.copy(alpha = 0.12f)), pill.top, pill.bottom), pill.topLeft, pill.size)
        // La loupe : les bords de la barre s'écartent en douceur, et rejoignent la barre de dehors aux deux bouts
        val edge = bar / 2f
        val full = swell / 2f
        val bend = pill.width * 0.28f
        val lens = Path().apply {
            moveTo(pill.left, middle - edge)
            cubicTo(pill.left + bend, middle - edge, pill.center.x - bend, middle - full, pill.center.x, middle - full)
            cubicTo(pill.center.x + bend, middle - full, pill.right - bend, middle - edge, pill.right, middle - edge)
            lineTo(pill.right, middle + edge)
            cubicTo(pill.right - bend, middle + edge, pill.center.x + bend, middle + full, pill.center.x, middle + full)
            cubicTo(pill.center.x - bend, middle + full, pill.left + bend, middle + edge, pill.left, middle + edge)
            close()
        }
        clipPath(lens) { inset(0f, middle - full, 0f, size.height - middle - full) { track() } }
    }
    if (glass < 1f) {
        drawRoundRect(Brush.verticalGradient(listOf(Color.White, THUMB_SHADE), pill.top, pill.bottom), pill.topLeft, pill.size, radius, alpha = 1f - glass)
    }
    // Les couleurs qui remontent sur les côtés : une lueur depuis l'endroit où la barre touche la pilule, puis, plus vive,
    // le long du bord, de plus en plus fine vers l'intérieur
    clipPath(shape) {
        listOf(left to pill.left, right to pill.right).forEach { (tint, x) ->
            val from = Offset(x, middle)
            val glow = pill.height * (0.62f + 0.13f * glass)
            drawCircle(Brush.radialGradient(0f to tint, 0.45f to tint.copy(alpha = tint.alpha * 0.45f), 1f to tint.copy(alpha = 0f), center = from, radius = glow), glow, from, alpha = 0.62f)
            val climb = pill.height * 1.05f
            val rim = Brush.radialGradient(0f to tint, 0.5f to tint.copy(alpha = tint.alpha * 0.8f), 1f to tint.copy(alpha = 0f), center = from, radius = climb)
            for (i in 1..RIM_STEPS) drawRoundRect(rim, pill.topLeft, pill.size, radius, alpha = 0.19f, style = Stroke(pill.height * 0.36f * i / RIM_STEPS))
        }
    }
    if (glass <= 0f) return
    // Le bord : la lumière s'accroche en haut à gauche et en bas à droite
    val line = 1.2.dp.toPx()
    drawRoundRect(
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.95f), 0.45f to Color.White.copy(alpha = 0.28f), 0.6f to Color.White.copy(alpha = 0.22f), 1f to Color.White.copy(alpha = 0.7f),
            start = pill.topLeft,
            end = pill.bottomRight,
        ),
        pill.topLeft + Offset(line / 2f, line / 2f),
        Size(pill.width - line, pill.height - line),
        CornerRadius((pill.height - line) / 2f),
        alpha = glass,
        style = Stroke(line),
    )
}

/** Le bas de la pilule pleine : un blanc un peu chaud. */
private val THUMB_SHADE = Color(0xFFF1E7DD)

private const val SHADOW_STEPS = 4
private const val RIM_STEPS = 8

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
