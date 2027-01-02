package app.mikeneko.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * La vitesse d'une platine (4.16.0) : le son plus lent ET plus grave (ou plus vite et plus aigu), pour les effets Slowed,
 * Ultra Slowed, Sped Up… Avant, c'était le Sonic d'ExoPlayer, qui relie les échantillons par des droites : −1,3 dB à 10 kHz,
 * −2,9 dB à 15 kHz, et des fréquences parasites à −22 dB. Ici, chaque échantillon est recalculé à partir des
 * [TAPS] qui l'entourent (sinus cardinal, fenêtre de Kaiser) : plat jusqu'à 20 kHz, parasites sous −85 dB.
 *
 * Pendant que la vitesse glisse d'un effet à l'autre ([gliding]), ExoPlayer vide sa chaîne à chaque pas : le son reprend
 * ici exactement où il en était, sans coupure.
 */
@OptIn(UnstableApi::class)
class TapeSpeedProcessor(private val gliding: () -> Boolean = { AudioEffects.gliding }) : BaseAudioProcessor() {
    /** 1 : le son tel quel ; 0,9 : plus lent et plus grave. Pris en compte au prochain `flush`. */
    @Volatile var rate = 1.0

    private var used = 1.0
    private var channels = 2
    /** Le son qui attend : les [TAPS] trames autour de la suivante, puis la suite. */
    private var kept = FloatArray(0)
    private var frames = 0
    /** Où tombe la prochaine trame à sortir, dans [kept]. */
    private var place = 0.0
    private var running = false
    /** La fin a déjà été dite : ExoPlayer la redit tant qu'il reste du son à prendre. */
    private var ended = false
    private var table = FloatArray(0)
    private var tableWidth = 0.0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) inputAudioFormat else AudioFormat.NOT_SET

    /** (revenu à la vitesse normale en glissant : il finit le morceau, entre deux échantillons) */
    override fun isActive(): Boolean = super.isActive() && (rate != 1.0 || running)

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long = if (durationUs == C.TIME_UNSET) durationUs else (durationUs / rate).toLong()

    override fun onFlush() {
        ended = false
        if (!(running && gliding() && channels == inputAudioFormat.channelCount)) restart()
        used = rate
        if (super.isActive() && used != 1.0) running = true
        if (running) prepare()
    }

    override fun onReset() {
        restart()
        kept = FloatArray(0)
        used = 1.0
    }

    private fun restart() {
        running = false
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        // Avant la première trame : du silence
        frames = HALF - 1
        if (kept.size < frames * channels) kept = FloatArray((frames + 4_096) * channels)
        kept.fill(0f, 0, frames * channels)
        place = frames.toDouble()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return // (rien de neuf : ne pas effacer ce qui attend d'être pris)
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        inputBuffer.order(ByteOrder.nativeOrder())
        val count = inputBuffer.remaining() / (if (float) 4 else 2) / channels
        room(count)
        var at = frames * channels
        if (float) repeat(count * channels) { kept[at++] = inputBuffer.float } else repeat(count * channels) { kept[at++] = inputBuffer.short / 32768f }
        inputBuffer.position(inputBuffer.limit())
        frames += count
        produce(float)
    }

    /**
     * La fin : ce qui attendait encore sort (sauf en glissant : la suite arrive). Une seule fois (4.17.0) : chaque rappel
     * ajoutait du silence, donc du son à prendre, donc un rappel… Le morceau avançait, muet, sans fin.
     */
    override fun onQueueEndOfStream() {
        if (ended || !running || gliding()) return
        ended = true
        room(HALF)
        kept.fill(0f, frames * channels, (frames + HALF) * channels)
        frames += HALF
        produce(inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
    }

    private fun room(more: Int) {
        val size = (frames + more) * channels
        if (kept.size < size) kept = kept.copyOf(size + size / 2)
    }

    private fun produce(float: Boolean) {
        val last = frames - HALF - 1 // la dernière trame qui a tout son voisinage
        val most = ((last + 1 - place) / used).toInt().coerceAtLeast(0) + 2
        val out = replaceOutputBuffer(most * channels * if (float) 4 else 2)
        while (place.toInt() <= last) {
            val base = place.toInt()
            val between = (place - base) * PHASES
            val phase = between.toInt()
            val part = (between - phase).toFloat()
            val row = phase * TAPS
            for (c in 0 until channels) {
                var a = 0f
                var b = 0f
                var i = (base - HALF + 1) * channels + c
                for (k in 0 until TAPS) {
                    val x = kept[i]
                    a += x * table[row + k]
                    b += x * table[row + TAPS + k]
                    i += channels
                }
                val y = a + (b - a) * part
                if (float) out.putFloat(y) else out.putShort((y * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            place += used
        }
        out.flip()
        // Le passé qui ne sert plus
        val drop = (place.toInt() - HALF + 1).coerceIn(0, frames)
        if (drop > 0) {
            kept.copyInto(kept, 0, drop * channels, frames * channels)
            frames -= drop
            place -= drop
        }
    }

    /**
     * Les poids des voisins, pour [PHASES] places entre deux trames (entre deux places : une droite). Plus vite que
     * l'original : le filtre se resserre, pour que les aigus qui dépasseraient ne se replient pas.
     */
    private fun prepare() {
        val width = 1.0 / maxOf(1.0, used)
        if (width == tableWidth) return
        if (table.isEmpty()) table = FloatArray((PHASES + 1) * TAPS)
        tableWidth = width
        for (phase in 0..PHASES) {
            val offset = phase.toDouble() / PHASES
            var sum = 0.0
            for (k in 0 until TAPS) {
                val x = k - (HALF - 1) - offset
                val angle = PI * x * width
                val weight = (if (abs(angle) < 1e-9) 1.0 else sin(angle) / angle) * WINDOW[phase + (TAPS - 1 - k) * PHASES]
                table[phase * TAPS + k] = weight.toFloat()
                sum += weight
            }
            val level = (1 / sum).toFloat()
            for (k in 0 until TAPS) table[phase * TAPS + k] *= level
        }
    }

    internal companion object {
        const val TAPS = 64
        const val HALF = TAPS / 2
        const val PHASES = 512

        /** La fenêtre de Kaiser (β = 9), par pas d'une place : [i] = 0 au bout droit. */
        private val WINDOW = DoubleArray(TAPS * PHASES + 1).also { window ->
            fun bessel(x: Double): Double {
                var term = 1.0
                var sum = 1.0
                var n = 1
                while (term > sum * 1e-16) {
                    term *= (x / 2 / n) * (x / 2 / n)
                    sum += term
                    n++
                }
                return sum
            }
            val top = bessel(9.0)
            for (i in window.indices) {
                val x = (i - HALF * PHASES).toDouble() / (HALF * PHASES)
                window[i] = bessel(9.0 * sqrt((1 - x * x).coerceAtLeast(0.0))) / top
            }
        }
    }
}

/**
 * La chaîne d'ExoPlayer, avec [TapeSpeedProcessor] pour ce qui change vitesse et hauteur ensemble (la hauteur demandée) et
 * Sonic pour le reste (la vitesse réglée à la main, sans changer la hauteur).
 */
@OptIn(UnstableApi::class)
class TapeChain(vararg first: AudioProcessor) : AudioProcessorChain {
    private val tape = TapeSpeedProcessor()
    private val sonic = SonicAudioProcessor()
    private val all = arrayOf(*first, tape, sonic)

    override fun getAudioProcessors(): Array<AudioProcessor> = all

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        tape.rate = playbackParameters.pitch.toDouble()
        sonic.setSpeed(playbackParameters.speed / playbackParameters.pitch)
        sonic.setPitch(1f)
        return playbackParameters
    }

    /** (sauter les silences : l'appli ne le propose pas) */
    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false

    override fun getMediaDuration(playoutDuration: Long): Long =
        ((if (sonic.isActive) sonic.getMediaDuration(playoutDuration) else playoutDuration) * tape.rate).toLong()

    override fun getSkippedOutputFrameCount(): Long = 0L
}
