package app.mikeneko.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * Le spectre en fréquence de ce qui joue (2.5.0), pour la barre de progression de la musique.
 *
 * Le son est lu au passage dans ExoPlayer ([TeeAudioProcessor], voir [SpectrumRenderersFactory]) :
 * pas besoin de la permission micro, contrairement au `Visualizer` d'Android. Une FFT de 1024
 * échantillons à chaque image de l'écran (2.5.2 : avant, au rythme des paquets de son, ~4 par seconde),
 * regroupée en [BANDS] bandes de 40 Hz à 16 kHz (échelle
 * logarithmique, comme l'oreille), adoucie (monte vite, retombe doucement). Rien n'est calculé tant
 * que personne ne regarde ([listening]).
 */
@UnstableApi
object AudioSpectrum : TeeAudioProcessor.AudioBufferSink {
    const val BANDS = 40
    private const val N = 1024
    private const val RING = 1 shl 16 // ~1,5 s à 44,1 kHz
    private const val MIN_HZ = 40.0
    private const val MAX_HZ = 16_000.0

    /** Mis à true par l'écran qui affiche le spectre (sinon, rien n'est gardé sur le fil audio). */
    @Volatile var listening = false
        private set

    private val watchers = HashSet<Any>()

    /**
     * L'écran [who] montre la vague, ou plus (fil principal). Chacun répond pour lui (4.18.0) : un ancien écran qui se ferme
     * après l'ouverture du nouveau ne coupe plus sa vague.
     */
    fun watch(who: Any, on: Boolean) {
        if (on) watchers.add(who) else watchers.remove(who)
        listening = watchers.isNotEmpty()
    }

    /** Le lecteur d'un autre appareil montre cette vague (4.14.0, voir NearbyPlay). */
    @Volatile var sending = false

    val noted: Boolean get() = listening || sending

    /** La fréquence d'échantillonnage du son en cours. */
    @Volatile var sampleRate = 44_100
        private set
    /** Combien d'échantillons sont passés en tout (le son arrive par paquets, environ 4 fois par seconde). */
    @Volatile var written = 0L
        private set
    /** Change à chaque saut / changement de morceau : l'écran recale sa tête de lecture. */
    @Volatile var epoch = 0
        private set

    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private val ring = FloatArray(RING)

    // Côté écran (fil principal) : la FFT et le lissage
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() } // Hann
    private val screen = Analyser()
    private val now = FloatArray(BANDS)
    private val smooth = FloatArray(BANDS)

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        sampleRate = sampleRateHz.coerceAtLeast(8_000)
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        epoch++
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!noted) return
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        var w = written
        when (encoding) {
            C.ENCODING_PCM_16BIT -> while (b.remaining() >= 2 * channels) {
                var sum = 0f
                repeat(channels) { sum += b.short / 32768f }
                ring[(w and (RING - 1).toLong()).toInt()] = sum / channels
                w++
            }
            C.ENCODING_PCM_FLOAT -> while (b.remaining() >= 4 * channels) {
                var sum = 0f
                repeat(channels) { sum += b.float }
                ring[(w and (RING - 1).toLong()).toInt()] = sum / channels
                w++
            }
            else -> return
        }
        written = w
    }

    /**
     * Le spectre des [N] échantillons qui finissent à [end] (appelé à chaque image de l'écran, avec
     * une tête de lecture qui avance en temps réel : voir `SpectrumBars`). Hauteurs de 0 à 1,
     * adoucies d'une image à l'autre (montent vite, retombent doucement). [steps] : le temps écoulé
     * depuis l'appel précédent, en 30es de seconde (3.11.1 : la vague passe à 60 images par seconde ;
     * l'adoucissement suit le temps, pas le nombre d'images). [dry] : plus de son reçu, la vague retombe.
     */
    fun bandsAt(end: Long, out: FloatArray, steps: Float = 1f, dry: Boolean = false) {
        val rise = 1f - 0.45f.pow(steps)
        val fall = 1f - 0.86f.pow(steps)
        if (dry) now.fill(0f) else if (!screen.at(end, now)) return
        for (band in 0 until BANDS) {
            smooth[band] += (now[band] - smooth[band]) * if (now[band] > smooth[band]) rise else fall
            out[band] = smooth[band]
        }
    }

    /** Un calcul du spectre, avec sa mémoire : un par fil qui en a besoin. */
    class Analyser {
        private val re = FloatArray(N)
        private val im = FloatArray(N)

        /** Les hauteurs brutes (0 à 1) des [N] échantillons qui finissent à [end]. Faux : pas assez de son. */
        fun at(end: Long, out: FloatArray): Boolean {
            val start = end - N
            if (start < 0) return false
            for (i in 0 until N) {
                re[i] = ring[((start + i) and (RING - 1).toLong()).toInt()] * window[i]
                im[i] = 0f
            }
            fft(re, im)
            bands(re, im, out)
            return true
        }
    }

    private fun bands(re: FloatArray, im: FloatArray, out: FloatArray) {
        val rate = sampleRate
        val binHz = rate.toDouble() / N
        val top = minOf(MAX_HZ, rate / 2.0)
        for (band in 0 until BANDS) {
            val lo = MIN_HZ * (top / MIN_HZ).pow(band.toDouble() / BANDS)
            val hi = MIN_HZ * (top / MIN_HZ).pow((band + 1).toDouble() / BANDS)
            val from = (lo / binHz).toInt().coerceIn(1, N / 2 - 1)
            val to = (hi / binHz).toInt().coerceIn(from, N / 2 - 1)
            var peak = 0f
            for (k in from..to) peak = maxOf(peak, hypot(re[k], im[k]))
            // En décibels, ramenés de [-60 dB, 0 dB] à [0, 1] ; les aigus un peu relevés (ils sont plus faibles)
            val db = 20 * log10(peak / (N / 4f) + 1e-9f) + 6f * band / BANDS
            out[band] = ((db + 60f) / 60f).coerceIn(0f, 1f)
        }
    }

    /** FFT radix 2 sur place (taille puissance de 2). */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2 * PI / len
            val wr = cos(angle).toFloat()
            val wi = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/** Les renderers d'ExoPlayer, avec le son qui passe aussi par [AudioSpectrum]. */
@UnstableApi
class SpectrumRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            // Les effets audio de la musique d'abord (3.3.0) : la vague montre le son tel qu'on l'entend.
            // Les coups de basse, eux, sont cherchés avant les effets (3.11.7, voir BeatDetector)
            .setAudioProcessorChain(TapeChain(TeeAudioProcessor(BeatDetector), PresetAudioProcessor(), TeeAudioProcessor(AudioSpectrum), LevelAudioProcessor()))
            .build()
}

/**
 * Le lecteur muet qui donne le son à la vague pendant un cast (4.18.0, voir `PlayerHolder.hearCast`) : sans les effets audio,
 * l'appareil ne les joue pas.
 */
@UnstableApi
class CastWaveRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessorChain(TapeChain(TeeAudioProcessor(BeatDetector), TeeAudioProcessor(AudioSpectrum)))
            .build()
}

/** Le lecteur du fondu enchaîné : les mêmes effets audio, sans la vague (3.3.0). */
@UnstableApi
class EffectsRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessorChain(TapeChain(PresetAudioProcessor(), LevelAudioProcessor()))
            .build()
}
