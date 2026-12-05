package app.mikeneko.player

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * Les coups de basse (3.11.7), pour la pochette qui « tape » et le halo. Avant, un temps fort était
 * deviné à chaque image de l'écran, quand le niveau des graves (en décibels, après les effets audio)
 * dépassait sa moyenne récente : avec une basse boostée (Xstrm Bass, Deep Bass) et le limiteur, les
 * graves restaient collés au maximum et les coups ne dépassaient plus rien ; une basse tenue et un coup
 * de grosse caisse se ressemblaient.
 *
 * Maintenant, sur le fil audio, sur le son **avant** les effets (placé avant eux dans
 * [SpectrumRenderersFactory]) :
 * - les graves seuls (filtre passe-bas à 150 Hz), leur énergie toutes les [HOP] échantillons (~5 ms) ;
 * - une **attaque** : l'énergie (en dB) qui monte d'un coup par rapport au plus bas des ~20 ms
 *   d'avant, nettement plus que d'habitude sur la dernière seconde (seuil qui s'adapte au morceau :
 *   calme ou saturé de basse) ;
 * - chaque coup est daté dans le son (dans le repère de [AudioSpectrum.written]) et rendu par [take]
 *   quand la tête de lecture de l'écran y arrive : la pochette tape avec le coup, même s'il tombe
 *   entre deux images.
 */
@UnstableApi
object BeatDetector : TeeAudioProcessor.AudioBufferSink {
    /** ~5 ms à 48 kHz : la précision d'un coup. */
    private const val HOP = 256
    /** Les ~20 ms d'avant, pour mesurer la montée (en nombre de pas de [HOP]). */
    private const val BACK = 4
    private const val MAX_EVENTS = 64

    private var sampleRate = 44_100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT

    // Le filtre passe-bas (biquad, Butterworth) : coefficients et mémoire
    private var b0 = 0f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    private var energy = 0f
    private var count = 0
    private val history = FloatArray(BACK) { -100f }
    private var historyAt = 0
    /** La montée habituelle et ses écarts, sur ~1 s. */
    private var meanFlux = 0f
    private var deviation = 1f
    private var lastBeat = Long.MIN_VALUE / 2

    // Les coups trouvés : écrits par le fil audio, lus par l'écran (un seul de chaque côté)
    private val positions = LongArray(MAX_EVENTS)
    private val strengths = FloatArray(MAX_EVENTS)
    @Volatile private var written = 0
    @Volatile private var epoch = 0
    private var readAt = 0
    private var readEpoch = -1

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        sampleRate = sampleRateHz.coerceAtLeast(8_000)
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        // Passe-bas à 150 Hz, Q = 0,707 (recette RBJ)
        val w = 2 * PI * 150.0 / sampleRate
        val alpha = sin(w) / (2 * 0.7071)
        val a0 = 1 + alpha
        b0 = ((1 - cos(w)) / 2 / a0).toFloat()
        b1 = ((1 - cos(w)) / a0).toFloat()
        b2 = b0
        a1 = (-2 * cos(w) / a0).toFloat()
        a2 = ((1 - alpha) / a0).toFloat()
        x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        energy = 0f
        count = 0
        history.fill(-100f)
        lastBeat = Long.MIN_VALUE / 2
        epoch++ // les coups en attente ne valent plus (saut, autre morceau)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!AudioSpectrum.listening) return
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        // Ce paquet passe ensuite par les effets puis par AudioSpectrum : ses échantillons y prendront
        // les positions qui suivent celles déjà comptées
        var position = AudioSpectrum.written
        val step = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> return
        }
        while (b.remaining() >= step * channels) {
            var sum = 0f
            repeat(channels) { sum += if (step == 2) b.short / 32768f else b.float }
            val x = sum / channels
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            energy += y * y
            if (++count == HOP) {
                hop(position)
                energy = 0f
                count = 0
            }
            position++
        }
    }

    /** Un pas de [HOP] échantillons, qui finit à [position]. */
    private fun hop(position: Long) {
        val level = 10f * log10(energy / HOP + 1e-10f) // dB
        var low = history[0]
        for (v in history) if (v < low) low = v
        history[historyAt] = level
        historyAt = (historyAt + 1) % BACK
        val flux = (level - low).coerceAtLeast(0f)
        val threshold = maxOf(meanFlux + 2.5f * deviation, MIN_RISE_DB)
        val loud = level > SILENCE_DB
        val ready = position - lastBeat > sampleRate * REFRACTORY_S
        if (flux > threshold && loud && ready) {
            lastBeat = position
            val ratio = flux / threshold
            val strength = (0.55f + 0.3f * (ratio - 1f)).coerceIn(0.55f, 1f)
            val i = written % MAX_EVENTS
            positions[i] = position
            strengths[i] = strength
            written++
        }
        // La montée habituelle (la moyenne et l'écart moyen, sur ~1 s), sans les silences
        if (loud) {
            val k = HOP.toFloat() / sampleRate // ~1 s
            meanFlux += (flux - meanFlux) * k
            deviation += (abs(flux - meanFlux) - deviation) * k
        }
    }

    /**
     * Côté écran : le coup le plus fort que la tête de lecture vient de passer ([playhead], dans le
     * repère de [AudioSpectrum.written]), ou 0. Les coups d'un autre morceau (avant un saut) sont oubliés.
     */
    fun take(playhead: Long): Float {
        val w = written
        if (readEpoch != epoch) {
            readEpoch = epoch
            readAt = w
        }
        if (w - readAt > MAX_EVENTS) readAt = w - MAX_EVENTS // l'écran a pris trop de retard
        var best = 0f
        while (readAt < w) {
            val i = readAt % MAX_EVENTS
            if (positions[i] > playhead) break
            // Un coup déjà loin derrière (l'écran était caché) : on ne le rattrape pas
            if (playhead - positions[i] < sampleRate / 4) best = maxOf(best, strengths[i])
            readAt++
        }
        return best
    }

    /** Une montée d'au moins 4 dB en ~20 ms, quoi qu'il arrive. */
    private const val MIN_RISE_DB = 4f
    /** Sous ce niveau de graves, rien ne compte (silence, fondu). */
    private const val SILENCE_DB = -50f
    /** Pas deux coups à moins de 110 ms (une double croche à 135 BPM passe encore). */
    private const val REFRACTORY_S = 0.11f
}
