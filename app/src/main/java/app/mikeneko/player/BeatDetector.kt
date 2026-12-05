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
    /**
     * Le niveau est mesuré sur les [WINDOW] derniers pas (~27 ms), au moins une période d'une basse à
     * 40 Hz (3.11.8 : sur un seul pas, ~5 ms, il tremblait de 10 dB au rythme de l'onde elle-même ; de
     * faux coups partaient dans les creux et pendant les notes tenues, et bloquaient les vrais).
     */
    private const val WINDOW = 5
    /** La montée : le niveau comparé au plus bas de ce qu'il était il y a 6 à 9 pas (~32 à 48 ms). */
    private const val BACK_FROM = 6
    private const val BACK_TO = 9
    private const val BACK = BACK_TO + 1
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
    /** Les derniers niveaux (dB), et les énergies des derniers pas (pour la fenêtre de [WINDOW] pas). */
    private val history = FloatArray(BACK) { -100f }
    private var historyAt = 0
    private val energies = FloatArray(WINDOW)
    private var energiesAt = 0
    /** La montée habituelle et ses écarts, sur ~1 s. */
    private var meanFlux = 0f
    private var deviation = 1f
    private var lastBeat = Long.MIN_VALUE / 2
    /** Le niveau des coups les plus forts du morceau, qui redescend lentement (~4 dB par seconde). */
    private var peak = -100f
    /** Le coup en cours de mesure : sa case, jusqu'où on le suit, son plus haut niveau et sa plus forte montée. */
    private var pending = -1
    private var pendingUntil = 0L
    private var pendingLevel = -100f
    private var pendingFlux = 0f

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
        energies.fill(0f)
        lastBeat = Long.MIN_VALUE / 2
        pending = -1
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
        energies[energiesAt] = energy
        energiesAt = (energiesAt + 1) % WINDOW
        var sum = 0f
        for (e in energies) sum += e
        val level = 10f * log10(sum / (WINDOW * HOP) + 1e-10f) // dB, sur ~27 ms
        // historyAt : la case du pas le plus ancien (BACK pas avant celui-ci)
        var low = Float.MAX_VALUE
        for (k in BACK_FROM..BACK_TO) {
            val v = history[(historyAt + BACK - k) % BACK]
            if (v < low) low = v
        }
        history[historyAt] = level
        historyAt = (historyAt + 1) % BACK
        val flux = (level - low).coerceAtLeast(0f)
        val threshold = maxOf(meanFlux + 2.5f * deviation, MIN_RISE_DB)
        val loud = level > SILENCE_DB
        val ready = position - lastBeat > sampleRate * REFRACTORY_S
        // Le coup trouvé juste avant monte encore (une attaque dure ~20 à 30 ms) : sa force suit
        if (pending >= 0) {
            if (position <= pendingUntil) {
                pendingLevel = maxOf(pendingLevel, level)
                pendingFlux = maxOf(pendingFlux, flux)
                strengths[pending] = strength()
            } else {
                peak = maxOf(peak, pendingLevel)
                pending = -1
            }
        }
        if (flux > threshold && loud && ready) {
            lastBeat = position
            val i = written % MAX_EVENTS
            positions[i] = position
            pending = i
            pendingUntil = position + (sampleRate * 0.04f).toLong()
            pendingLevel = level
            pendingFlux = flux
            strengths[i] = strength()
            written++
        }
        peak = maxOf(peak - 4f * HOP / sampleRate, if (loud) level - 6f else -100f)
        // TEMP journal
        val d = debugWritten % DEBUG
        debugPos[d] = position; debugLevel[d] = level; debugFlux[d] = flux; debugThr[d] = threshold
        debugBeat[d] = if (lastBeat == position) strengths[(written - 1) % MAX_EVENTS] else 0f
        debugPeak[d] = peak
        debugWritten++
        // La montée habituelle (la moyenne et l'écart moyen, sur ~1 s), sans les silences
        if (loud) {
            val k = HOP.toFloat() / sampleRate // ~1 s
            meanFlux += (flux - meanFlux) * k
            deviation += (abs(flux - meanFlux) - deviation) * k
        }
    }

    /**
     * La force du coup en cours (3.11.8, de 0,2 à 1) : moitié la violence de l'attaque (sa montée en
     * dB : 4 dB = rien, 14 dB et plus = tout), moitié sa puissance (son niveau rapporté aux
     * coups les plus forts des dernières secondes : 12 dB en dessous = rien). Un petit coup dans un
     * passage fort reste petit, le gros coup du refrain tape fort.
     */
    private fun strength(): Float {
        val attack = ((pendingFlux - MIN_RISE_DB) / 10f).coerceIn(0f, 1f)
        val power = (1f - (maxOf(peak, pendingLevel) - pendingLevel) / 12f).coerceIn(0f, 1f)
        return (0.2f + 0.8f * (0.5f * attack + 0.5f * power)).coerceIn(0.2f, 1f)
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

    // ---- TEMP : journal des pas (mesure sur le téléphone), à retirer ----
    private const val DEBUG = 4096
    private val debugPos = LongArray(DEBUG)
    private val debugLevel = FloatArray(DEBUG)
    private val debugFlux = FloatArray(DEBUG)
    private val debugThr = FloatArray(DEBUG)
    private val debugBeat = FloatArray(DEBUG)
    private val debugPeak = FloatArray(DEBUG)
    @Volatile private var debugWritten = 0
    private var debugRead = 0
    private var debugOut: java.io.Writer? = null

    /** TEMP : écrit les pas que la tête de lecture a passés, avec leur temps dans le morceau (ms). */
    fun debugDrain(context: android.content.Context, playhead: Long, mediaMs: Long) {
        val w = debugWritten
        if (w - debugRead > DEBUG) debugRead = w - DEBUG
        val out = debugOut ?: java.io.File(context.getExternalFilesDir(null), "beats.csv").bufferedWriter().also {
            it.write("ms,level,flux,threshold,peak,beat\n")
            debugOut = it
        }
        while (debugRead < w) {
            val i = debugRead % DEBUG
            if (debugPos[i] > playhead) break
            val t = mediaMs - (playhead - debugPos[i]) * 1000 / sampleRate
            if (t in 14_000..36_000) out.write(String.format(java.util.Locale.ROOT, "%d,%.1f,%.1f,%.1f,%.1f,%.2f\n", t, debugLevel[i], debugFlux[i], debugThr[i], debugPeak[i], debugBeat[i]))
            debugRead++
        }
        out.flush()
    }

    /** Une montée d'au moins 4 dB, quoi qu'il arrive. */
    private const val MIN_RISE_DB = 4f
    /** Sous ce niveau de graves, rien ne compte (silence, fondu). */
    private const val SILENCE_DB = -50f
    /** Pas deux coups à moins de 100 ms (une double croche à 150 BPM passe encore). */
    private const val REFRACTORY_S = 0.10f
}
