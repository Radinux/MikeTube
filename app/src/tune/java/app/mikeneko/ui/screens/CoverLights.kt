package app.mikeneko.ui.screens

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Le son de ce qui joue, pour la lumière derrière la pochette (3.9.0 ; 3.9.2 : la fréquence dominante et
 * la puissance) : [dominant] (0 = les graves, 1 = les aigus, lissée : la lumière glisse), [power] (le
 * volume, 0 à 1), [bass] et les temps forts ([kick]). Nourri par la vague du lecteur musique
 * ([SpectrumWave]), qui analyse déjà le son à chaque image quand la fenêtre est ouverte. Lu pendant le
 * dessin seulement : rien ne se recompose.
 */
object BeatLights {
    var bass by mutableFloatStateOf(0f)
        private set
    /** La force du dernier temps fort, qui s'éteint (la pochette qui « tape », la lumière qui pulse). */
    var kick by mutableFloatStateOf(0f)
        private set
    /** L'éclat du dernier temps fort (4.11.0) : comme [kick], mais il s'éteint plus doucement (~0,7 s ; 0,4 avant 4.17.0). */
    var flash by mutableFloatStateOf(0f)
        private set
    /**
     * Les vagues de lumière des derniers battements (4.12.2 ; 4.17.0 : plusieurs à la fois, chacune finit de s'éteindre
     * pendant que la suivante part) : leur force, et leur âge (0 : elle part de la pochette, 1 : éteinte).
     */
    private val waves = FloatArray(WAVES)
    private val waveAges = FloatArray(WAVES) { 1f }
    /** Où est l'énergie du son : 0 = tout en bas (graves), 1 = tout en haut (aigus). */
    var dominant by mutableFloatStateOf(0.1f)
        private set
    /** La puissance du son (0 à 1). */
    var power by mutableFloatStateOf(0f)
        private set
    /** Compté à chaque image analysée : ce qui fait redessiner la lumière. */
    var frame by mutableIntStateOf(0)
        private set

    /** Le spectre lissé (des graves aux aigus, 0 à 1) : le contour et les barres autour de la pochette (3.9.2). */
    val levels = FloatArray(LEVELS)
    /** Les particules qui partent de la pochette : leur direction (radians) et leur distance (en demi-pochettes). */
    val particleAngle = FloatArray(PARTICLES) { (it * 2.39996f) % (2 * PI.toFloat()) } // (l'angle d'or : bien réparties)
    val particleDistance = FloatArray(PARTICLES) { 1f + (it % 9) * 0.1f }
    private var seed = 7
    private var lastFrame = 0L
    /** Le temps qui passe (s) : l'ondulation du liquide autour de la pochette (3.9.2). */
    var time = 0f
        private set


    /** Le lissage [k] réglé pour une image sur 30 par seconde, ramené aux [steps] 30es de seconde écoulés. */
    private fun ease(k: Float, steps: Float) = 1f - (1f - k).pow(steps)

    /** La vague ne tourne plus (fenêtre fermée, ou cachée par le téléphone) : la pochette ne « tape » plus. */
    fun calm() {
        kick = 0f
        flash = 0f
        waves.fill(0f)
        waveAges.fill(1f)
        lastFrame = 0L
        frame++
    }

    /**
     * Une image analysée : [bands] (0 à 1, des graves aux aigus, voir AudioSpectrum), à [now] (ns).
     * 3.11.1 : 60 images par seconde au lieu de 30 ; tous les lissages suivent le temps écoulé, pour
     * garder les mêmes montées et retombées qu'avant. [beat] : la force du coup de basse que la lecture
     * vient de passer (0 : aucun), trouvé sur le fil audio par BeatDetector (3.11.7).
     */
    fun feed(bands: FloatArray, playing: Boolean, now: Long, beat: Float = 0f) {
        val dt = if (lastFrame == 0L) 1f / 30 else ((now - lastFrame) / 1e9f).coerceIn(0.005f, 0.1f)
        lastFrame = now
        time += dt
        val steps = dt * 30f
        // Le spectre, ramené à [LEVELS] valeurs et lissé (monte vite, retombe doucement)
        for (i in 0 until LEVELS) {
            val v = if (playing && bands.isNotEmpty()) {
                val x = i.toFloat() / (LEVELS - 1) * (bands.size - 1)
                val a = x.toInt().coerceAtMost(bands.size - 1)
                val b = (a + 1).coerceAtMost(bands.size - 1)
                // Au-dessus d'un plancher, pour que le silence et le souffle restent à plat
                ((bands[a] + (bands[b] - bands[a]) * (x - a) - 0.3f) / 0.7f).coerceIn(0f, 1f)
            } else 0f
            levels[i] += (v - levels[i]) * ease(if (v > levels[i]) 0.7f else 0.18f, steps)
        }
        // Les particules s'éloignent, plus vite avec la basse ; trop loin, elles repartent du bord
        for (i in 0 until PARTICLES) {
            particleDistance[i] += dt * (0.08f + 0.9f * bass + 0.8f * kick) * (0.6f + (i % 5) * 0.12f)
            if (particleDistance[i] > 1.9f) {
                seed = seed * 1103515245 + 12345
                particleAngle[i] = ((seed ushr 8) and 0xFFFF) / 65536f * 2 * PI.toFloat()
                particleDistance[i] = 1.02f
            }
        }
        if (playing && bands.isNotEmpty()) {
            // Les graves : les 6 premières bandes (~40 à 100 Hz)
            var low = 0f
            for (i in 0 until minOf(6, bands.size)) low += bands[i]
            val level = low / 6f
            bass += (level - bass) * ease(if (level > bass) 0.6f else 0.15f, steps)
            // La fréquence dominante : le centre de gravité du spectre (au-dessus d'un plancher, pour
            // que le souffle ne compte pas), puis lissé : la lumière glisse d'une place à l'autre
            var sum = 0f
            var weighted = 0f
            var total = 0f
            for (i in bands.indices) {
                val e = (bands[i] - 0.25f).coerceAtLeast(0f).let { it * it }
                sum += e
                weighted += e * i
                total += bands[i]
            }
            if (sum > 1e-4f) {
                val target = weighted / sum / (bands.size - 1)
                dominant += (target - dominant) * ease(0.08f, steps)
            }
            val loud = (total / bands.size).coerceIn(0f, 1f)
            power += (loud - power) * ease(if (loud > power) 0.5f else 0.12f, steps)
            // Un coup de basse (3.11.7 : trouvé sur le fil audio, avant les effets, voir BeatDetector ;
            // avant, deviné ici quand le niveau des graves dépassait sa moyenne, ce qui en ratait)
            kick = maxOf(kick * 0.8f.pow(steps), beat)
        } else {
            bass *= 0.9f.pow(steps)
            kick *= 0.8f.pow(steps)
            power *= 0.9f.pow(steps)
        }
        flash = maxOf(flash * 0.91f.pow(steps), if (playing) beat.coerceIn(0f, 1f) else 0f)
        if (flash < 0.01f) flash = 0f
        for (i in 0 until WAVES) waveAges[i] = (waveAges[i] + dt / WAVE_S).coerceAtMost(1f)
        val hit = if (playing) beat.coerceIn(0f, 1f) else 0f
        if (hit > 0.05f) {
            // Une nouvelle vague part si la dernière est déjà loin, ou si le coup est plus fort que ce qu'il en reste ;
            // elle prend la place de la plus vieille
            val last = waveAges.indices.minBy { waveAges[it] }
            if (waveAges[last] > 0.2f || hit > waveLight(last) + 0.25f) {
                val i = if (waveAges[last] < 0.06f) last else waveAges.indices.maxBy { waveAges[it] }
                waves[i] = hit
                waveAges[i] = 0f
            }
        }
        frame++
    }

    /** La lumière d'une vague : vive au départ, puis une longue fin très douce. */
    private fun waveLight(i: Int): Float = (1f - waveAges[i]).let { waves[i] * it.pow(1.6f) }

    /**
     * La lumière des battements à [distance] du centre de la pochette (1 = son bord, en demi-pochettes). Chaque vague est
     * une lueur sans bord, qui s'élargit vite puis ralentit, jusqu'à [WAVE_FAR].
     */
    fun glowAt(distance: Float): Float {
        var sum = 0f
        for (i in 0 until WAVES) {
            val light = waveLight(i)
            if (light <= 0f) continue
            val left = 1f - waveAges[i]
            val x = distance / (WAVE_NEAR + (WAVE_FAR - WAVE_NEAR) * (1f - left * left))
            if (x < 1f) sum += light * (1f - x * x).let { it * it }
        }
        // Plusieurs vagues ensemble : elles se fondent, sans plafond net (qui ferait un disque plat)
        return 0.8f * (1f - exp(-1.3f * sum))
    }

    /** Le temps qu'une vague met à s'éteindre (s). 4.17.0 : 0,9 → 2. */
    private const val WAVE_S = 2f
    private const val WAVES = 3
    /** L'étendue d'une vague au départ et à la fin, en demi-pochettes : à la fin, du haut de l'écran aux commandes. */
    private const val WAVE_NEAR = 1.9f
    const val WAVE_FAR = 3.4f

    const val LEVELS = 48
    const val PARTICLES = 40
}

/**
 * Le dessin déborde de la pochette de ce facteur (le halo sort de derrière elle). 3.10.1 : 2,8 → 1,6, à
 * la demande (le halo allait jusqu'aux boutons du haut et aux bords de l'écran). 4.17.0 : 1,8, la place d'un flou plus large.
 */
private const val SPREAD = 1.8f

/**
 * Autour de la pochette : un éclairage d'ambiance (4.4.2, à la demande, comme l'éclairage derrière une télé).
 * Derrière la pochette, la même image agrandie et très floue, un peu plus saturée : chaque côté rayonne de la
 * couleur de son propre bord. Sur chaque battement (4.11.0), un éclat de la couleur vive de la pochette (sans blanc : il délavait tout) s'allume à son
 * bord et s'éteint. Sans le blanc du halo d'avant (3.9.0 à 4.4.1 : un liquide en AGSL, ajouté en
 * mode « plus », qui délavait tout). Elle respire avec la basse et pulse sur les temps forts. Avant Android 12
 * (pas de flou) : une lueur de la couleur de la pochette.
 */
@Composable
fun CoverLights(cover: Color, model: Any?, modifier: Modifier = Modifier, @Suppress("UNUSED_PARAMETER") corner: Dp = 26.dp) {
    val bright = remember(cover) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(cover.toArgb(), hsv)
        // (une pochette grise n'a pas de couleur à raviver : l'orange du thème)
        if (hsv[1] < 0.12f) return@remember app.mikeneko.ui.theme.Pelage.RouxClair
        hsv[1] = (hsv[1] * 1.15f).coerceIn(0.4f, 0.95f)
        hsv[2] = 1f
        Color(android.graphics.Color.HSVToColor(hsv))
    }
    val color by animateColorAsState(bright, tween(600), label = "lumiere")
    // Plus grand que la pochette, centré sur elle : la lumière a la place de sortir
    val spread = Modifier.layout { measurable, constraints ->
        val w = (constraints.maxWidth * SPREAD).roundToInt()
        val h = (constraints.maxHeight * SPREAD).roundToInt()
        val placeable = measurable.measure(Constraints.fixed(w, h))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place((constraints.maxWidth - w) / 2, (constraints.maxHeight - h) / 2)
        }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && model != null) {
        Box(
            modifier.then(spread).graphicsLayer {
                BeatLights.frame // (redessiné à chaque image analysée)
                val punch = BeatLights.kick * BeatLights.kick
                val grow = 1f + 0.05f * BeatLights.bass + 0.07f * punch
                scaleX = grow
                scaleY = grow
                alpha = (0.72f + 0.18f * BeatLights.bass + 0.1f * punch).coerceAtMost(1f)
            }
                // Le flou dans sa propre couche, immobile (4.6.0) : calculé une fois par pochette, puis seulement
                // agrandi et éclairci ; avant, il était refait à chaque image
                .graphicsLayer { renderEffect = BlurEffect(AMBIENT_BLUR.toPx(), AMBIENT_BLUR.toPx(), TileMode.Decal) },
        ) {
            coil3.compose.AsyncImage(
                model,
                null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                colorFilter = AMBIENT_COLORS,
                modifier = Modifier.align(androidx.compose.ui.Alignment.Center).fillMaxSize(AMBIENT_SIZE / SPREAD),
            )
        }
        BeatGlow(color, modifier)
        // L'éclat du battement : son flou aussi est calculé une fois ; éteint, il n'est pas dessiné
        Box(
            modifier.then(spread).graphicsLayer {
                BeatLights.frame
                val flash = BeatLights.flash
                val grow = 0.94f + 0.1f * flash
                scaleX = grow
                scaleY = grow
                alpha = 0.7f * flash
            }
                .graphicsLayer { renderEffect = BlurEffect(FLASH_BLUR.toPx(), FLASH_BLUR.toPx(), TileMode.Decal) },
        ) {
            Box(Modifier.align(androidx.compose.ui.Alignment.Center).fillMaxSize(FLASH_SIZE / SPREAD).background(color, RoundedCornerShape(34.dp)))
        }
    } else {
        // Avant Android 12 : une lueur de la couleur de la pochette, qui suit la basse
        BeatGlow(color, modifier)
        Canvas(modifier.then(spread)) {
            BeatLights.frame
            val half = size.minDimension / SPREAD / 2f
            val p = (0.35f + 0.5f * BeatLights.bass + 0.6f * BeatLights.flash).coerceAtMost(1f)
            drawCircle(
                Brush.radialGradient(0f to color.copy(alpha = 0.55f * p), 0.7f to color.copy(alpha = 0.25f * p), 1f to Color.Transparent, center = center, radius = half * 1.35f),
                radius = half * 1.35f,
            )
        }
    }
}

/**
 * La lumière des battements (4.17.0) : un dégradé continu depuis la pochette, vers le haut et vers le bas de l'écran.
 * Avant, un carré flou à peine plus grand qu'elle : sa lumière s'arrêtait en bande juste au-dessus et au-dessous. Toutes
 * les vagues dans un seul dégradé (un seul dessin par image, sans flou à calculer).
 */
@Composable
private fun BeatGlow(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        BeatLights.frame // (redessiné à chaque image analysée)
        if (BeatLights.glowAt(0f) < 0.01f) return@Canvas
        val radius = size.minDimension / 2f * BeatLights.WAVE_FAR
        val stops = Array(GLOW_STOPS) { i ->
            val x = i / (GLOW_STOPS - 1f)
            x to color.copy(alpha = BeatLights.glowAt(x * BeatLights.WAVE_FAR))
        }
        drawCircle(Brush.radialGradient(*stops, center = center, radius = radius), radius = radius)
    }
}

private const val GLOW_STOPS = 20

/** La copie floue de la pochette, par rapport à la pochette : elle dépasse de 9 % de chaque côté. */
private const val AMBIENT_SIZE = 1.18f
private val AMBIENT_BLUR = 46.dp // 4.17.0 : 30 → 46, pour se fondre dans la fenêtre au lieu d'y faire une bande
/** L'éclat du battement, plus près de la pochette que la lumière d'ambiance. */
private const val FLASH_SIZE = 1.1f
private val FLASH_BLUR = 34.dp // 4.17.0 : 16 → 34 (on voyait son bord)
/** Un peu plus saturée que la pochette : la lumière garde ses couleurs une fois floutée. */
private val AMBIENT_COLORS = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.35f) })

/** La pochette « tape » sur les temps forts : un léger gonflement, lu au dessin (voir [CoverLights]). */
fun beatScale(): Float = BeatLights.kick.let { 1f + 0.07f * it * it } // 3.11.8 : selon la force du coup (petit coup : à peine ; gros coup : 7 %)

