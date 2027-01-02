package app.mikeneko.ui.components

import androidx.compose.animation.core.animateDpAsState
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
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
 * de verre où la barre se déforme, et qui s'agrandit pendant qu'on la tient (voir [drawGlassThumb]).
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
    val thumbWidth by animateDpAsState(if (held) 50.dp else 34.dp, spring(dampingRatio = 0.6f), label = "pilule")
    val thumbHeight by animateDpAsState(if (held) 30.dp else 20.dp, spring(dampingRatio = 0.6f), label = "pilule")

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
            val bar = 6.dp.toPx()
            drawGlassThumb(pill, bar, middle = pill.height * 0.31f) { band ->
                cutAtChapters(chapters) {
                    if (size.height > band + 0.5f && fraction > 0f && fraction < 1f) {
                        // Sous le verre : un petit vide entre ce qui est joué et la suite, toujours au milieu de la pilule
                        // (au tout début et à la toute fin, elle reste au bord de la barre et la lecture n'est pas à son milieu)
                        val played = pill.center.x
                        clipPath(playedGap(played, band), ClipOp.Difference) { drawTrack(played / size.width, segments, color, draft, buffered, band) }
                    } else {
                        drawTrack(fraction, segments, color, draft, buffered, band)
                    }
                }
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
 * La barre ([track]) et sa pilule de verre [pill]. Dans le verre, la barre est un peu plus épaisse ([middle]), et ses deux
 * bouts se tordent : ils remontent et redescendent le long des côtés arrondis ([refractedBar]).
 *
 * 4.17.1 : dessinée ici, sans [app.mikeneko.ui.glass.LiquidGlass]. Son flou étalait une barre aussi fine en un voile gris,
 * et la vraie barre, nette, se voyait à travers : on la voyait deux fois. Ici la barre est coupée sous la pilule.
 * [track] reçoit l'épaisseur de la barre ; la surface où il dessine peut être plus haute.
 */
private fun DrawScope.drawGlassThumb(pill: Rect, bar: Float, middle: Float, track: DrawScope.(band: Float) -> Unit) {
    val shape = Path().apply { addRoundRect(RoundRect(pill, CornerRadius(pill.height / 2f))) }
    clipPath(shape, ClipOp.Difference) {
        val margin = (size.height - bar) / 2f
        inset(0f, margin, 0f, margin) { track(bar) }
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
    clipPath(shape) {
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.04f), Color.White.copy(alpha = 0.10f)), pill.top, pill.bottom), pill.topLeft, pill.size)
        clipPath(refractedBar(pill, middle)) { inset(0f, pill.top, 0f, size.height - pill.bottom) { track(middle) } }
    }
    // Le bord, fin : la lumière s'accroche en haut à gauche et en bas à droite
    val line = 0.9.dp.toPx()
    drawRoundRect(
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.85f), 0.45f to Color.White.copy(alpha = 0.30f), 0.6f to Color.White.copy(alpha = 0.25f), 1f to Color.White.copy(alpha = 0.65f),
            start = pill.topLeft,
            end = pill.bottomRight,
        ),
        pill.topLeft + Offset(line / 2f, line / 2f),
        Size(pill.width - line, pill.height - line),
        CornerRadius((pill.height - line) / 2f),
        style = Stroke(line),
    )
}

/**
 * La forme que prend une barre épaisse de [thick] vue à travers la pilule. Près du bord, le verre bombé montre ce qui est
 * plus vers l'intérieur : en polaire depuis le centre d'un arrondi, le point à la distance r montre celui à r − d(r), et il
 * est sur la barre si (r − d(r))·sin θ < [thick]/2. Plus on approche du bord, plus d(r) est grand, plus l'angle monte.
 */
private fun refractedBar(pill: Rect, thick: Float): Path {
    val radius = pill.height / 2f
    val half = thick / 2f
    val bezel = radius * 0.66f
    val deepest = radius - half * DEEP
    // L'angle que la barre atteint à chaque distance du centre, de l'intérieur vers le bord, jusqu'au sommet de l'arrondi
    val inner = radius - bezel
    val curve = ArrayList<Pair<Float, Float>>(CURVE_STEPS * 2 + 1)
    // D'abord le long de la barre, jusqu'à l'angle le plus petit…
    val turning = bezel / (2f * deepest)
    val widest = inner + bezel * turning - deepest * turning * turning
    for (i in 0 until CURVE_STEPS) {
        val t = turning * i / CURVE_STEPS
        curve += (inner + bezel * t) to asin((half / (inner + bezel * t - deepest * t * t)).coerceAtMost(1f))
    }
    // … puis en remontant le long du bord, angle par angle
    val lowest = asin((half / widest).coerceAtMost(1f))
    for (i in 0..CURVE_STEPS) {
        val angle = lowest + (PI.toFloat() / 2f - lowest) * i / CURVE_STEPS
        val t = (bezel + sqrt((bezel * bezel + 4f * deepest * (inner - half / sin(angle))).coerceAtLeast(0f))) / (2f * deepest)
        curve += (inner + bezel * t) to angle
    }
    val top = curve.last().first
    val y = pill.center.y
    // Au sommet, la pointe s'affine le long du bord droit, vers le milieu de la pilule
    val reach = (pill.width / 2f - radius) * 0.70f
    val out = radius * 1.5f // plus loin que le bord, que la pilule coupe : sinon un liseré resterait entre les deux
    return Path().apply {
        moveTo(pill.center.x, y - half)
        for ((center, way) in listOf(pill.right - radius to 1f, pill.left + radius to -1f)) {
            val tip = center - way * reach
            // À droite on va du haut vers le bas, à gauche du bas vers le haut
            curve.forEach { (r, angle) -> lineTo(center + way * r * cos(angle), y - way * r * sin(angle)) }
            quadraticTo(center - way * reach * 0.45f, y - way * top, tip, y - way * radius)
            lineTo(tip, y - way * out)
            lineTo(center + way * out, y - way * out)
            lineTo(center + way * out, y + way * out)
            lineTo(tip, y + way * out)
            lineTo(tip, y + way * radius)
            quadraticTo(center - way * reach * 0.45f, y + way * top, center, y + way * top)
            curve.asReversed().forEach { (r, angle) -> lineTo(center + way * r * cos(angle), y + way * r * sin(angle)) }
        }
        close()
    }
}

/** Le vide après [played], d'une largeur constante autour du bout arrondi de la barre épaisse de [band] (au-dessus et en dessous : tout droit). */
private fun DrawScope.playedGap(played: Float, band: Float): Path {
    val gap = band * 0.34f
    val half = band / 2f
    val side = (size.height - band) / 2f
    val center = Offset(played - half, size.height / 2f)
    val open = asin(half / (half + gap)) * 180f / PI.toFloat()
    return Path().apply {
        addRect(Rect(played, 0f, played + gap, side))
        addRect(Rect(played, size.height - side, played + gap, size.height))
        // Le pixel juste au-delà du bord de la barre, sinon un trait fin reste en travers du vide
        addRect(Rect(center.x, side - 1f, played + gap, side))
        addRect(Rect(center.x, size.height - side, played + gap, size.height - side + 1f))
        arcTo(Rect(center, half + gap), -open, 2 * open, forceMoveTo = true)
        arcTo(Rect(center, half), 90f, -180f, forceMoveTo = false)
        close()
    }
}

/** La profondeur de la réfraction au ras du bord : plus c'est petit, plus la barre s'évase (1 = elle touche juste le sommet). */
private const val DEEP = 0.35f
private const val CURVE_STEPS = 12
private const val SHADOW_STEPS = 4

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

/** [band] : l'épaisseur de la barre, quand la surface est plus haute (sous le verre, où [refractedBar] donne la forme). */
private fun DrawScope.drawTrack(progress: Float, segments: List<Pair<Float, Float>>, color: Color, draft: Pair<Float, Float>? = null, buffered: Float = 0f, band: Float = size.height) {
    val tall = size.height > band + 0.5f
    val radius = if (tall) CornerRadius.Zero else CornerRadius(band / 2)
    drawRoundRect(Color.White.copy(alpha = 0.16f), cornerRadius = radius)
    // Déjà chargé : blanc transparent, devant le fond et derrière la progression
    if (buffered > 0f) drawRoundRect(Color.White.copy(alpha = 0.32f), size = Size(size.width * buffered.coerceIn(0f, 1f), size.height), cornerRadius = radius)
    val played = size.width * progress
    if (tall && progress < 1f) {
        // Le bout arrondi, à l'épaisseur de la barre ; avant lui toute la hauteur, et jusqu'à lui au-dessus et en dessous
        val side = (size.height - band) / 2f
        drawRect(color, size = Size((played - band / 2f).coerceAtLeast(0f), size.height))
        drawRect(color, size = Size(played, side))
        drawRect(color, Offset(0f, size.height - side), Size(played, side))
        drawRoundRect(color, Offset(0f, (size.height - band) / 2f), Size(played, band), CornerRadius(band / 2f))
    } else {
        drawRoundRect(color, size = Size(played, size.height), cornerRadius = radius)
    }
    segments.forEach { (start, end) ->
        drawRect(Pelage.Dore, topLeft = Offset(size.width * start, 0f), size = Size(size.width * (end - start), size.height))
    }
    draft?.let { (start, end) ->
        drawRect(Color.White.copy(alpha = 0.85f), topLeft = Offset(size.width * start, 0f), size = Size(size.width * (end - start).coerceAtLeast(0.004f), size.height))
    }
}
