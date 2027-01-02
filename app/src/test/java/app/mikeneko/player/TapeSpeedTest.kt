package app.mikeneko.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La vitesse d'une platine (4.16.0) : juste, sans aigus perdus, sans parasites, et sans coupure quand elle glisse. */
class TapeSpeedTest {
    private val fs = 48_000
    private var gliding = false

    private fun processor(rate: Double) = TapeSpeedProcessor { gliding }.also {
        it.rate = rate
        it.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
        it.flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun TapeSpeedProcessor.play(sound: ShortArray, end: Boolean = true): ShortArray {
        val out = ArrayList<Short>()
        fun take() = getOutput().let { b -> while (b.hasRemaining()) out += b.short }
        for (from in sound.indices step 2_002) {
            val part = sound.copyOfRange(from, minOf(from + 2_002, sound.size))
            queueInput(ByteBuffer.allocateDirect(part.size * 2).order(ByteOrder.nativeOrder()).apply { part.forEach(::putShort); flip() })
            take()
        }
        if (end) { queueEndOfStream(); take() }
        return out.toShortArray()
    }

    private fun tone(hz: Double, seconds: Double, level: Double = 0.5) =
        ShortArray((fs * seconds).toInt() * 2) { i -> (level * 32767 * sin(2 * PI * hz * (i / 2) / fs)).roundToInt().toShort() }

    /** Le niveau de la note attendue (dB), et tout le reste par rapport à elle (dB). */
    private fun measure(sound: ShortArray, hz: Double): Pair<Double, Double> {
        val n = sound.size / 2
        val from = n / 4
        val count = n / 2
        var a = 0.0
        var b = 0.0
        for (i in 0 until count) { val x = sound[2 * (from + i)] / 32767.0; a += x * cos(2 * PI * hz * i / fs); b += x * sin(2 * PI * hz * i / fs) }
        a *= 2.0 / count
        b *= 2.0 / count
        var rest = 0.0
        for (i in 0 until count) { val x = sound[2 * (from + i)] / 32767.0 - a * cos(2 * PI * hz * i / fs) - b * sin(2 * PI * hz * i / fs); rest += x * x }
        val level = sqrt(a * a + b * b)
        return 20 * log10(level / 0.5) to 10 * log10(rest / count / (level * level / 2))
    }

    @Test fun slowedKeepsTheTreble() {
        for (rate in listOf(0.9, 0.7, 0.96)) for (hz in listOf(60.0, 1_000.0, 5_000.0, 10_000.0, 15_000.0, 19_000.0)) {
            val (level, dirt) = measure(processor(rate).play(tone(hz, 1.0)), hz * rate)
            assertEquals("×$rate, $hz Hz", 0.0, level, 0.02)
            assertTrue("×$rate, $hz Hz : parasites à $dirt dB", dirt < -80)
        }
    }

    @Test fun fasterDoesNotFold() {
        val (level, dirt) = measure(processor(1.24).play(tone(10_000.0, 1.0)), 12_400.0)
        assertEquals(0.0, level, 0.02)
        assertTrue("parasites à $dirt dB", dirt < -80)
        // 23 kHz donnerait 28,5 kHz, au-dessus de ce qui existe : il disparaît au lieu de revenir à 19,5 kHz
        val folded = processor(1.24).play(tone(23_000.0, 1.0))
        assertTrue(folded.drop(400).dropLast(400).maxOf { abs(it.toInt()) } < 40)
    }

    @Test fun theLengthIsRight() {
        for (rate in listOf(0.9, 0.7, 1.18)) assertEquals(fs * 3 / rate, processor(rate).play(tone(440.0, 3.0)).size / 2.0, 2.0)
    }

    /** ExoPlayer vide sa chaîne à chaque changement de vitesse : elle doit finir, avec tout le son et rien de plus. */
    @Test fun theChainEnds() {
        AudioEffects.musicPlaying = true
        AudioEffects.preset = AudioPreset.Slowed
        try {
            val chain = TapeChain(PresetAudioProcessor(), LevelAudioProcessor())
            val pipeline = AudioProcessingPipeline(ImmutableList.copyOf(chain.audioProcessors))
            pipeline.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            chain.applyPlaybackParameters(PlaybackParameters(0.9f, 0.9f))
            pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
            var frames = 0
            fun take() { while (true) { val b = pipeline.output; if (!b.hasRemaining()) return; frames += b.remaining() / 4; b.position(b.limit()); check(frames < fs * 3) { "du silence sans fin" } } }
            val sound = ByteBuffer.allocateDirect(fs * 4).order(ByteOrder.nativeOrder())
            tone(440.0, 1.0).forEach(sound::putShort)
            sound.flip()
            while (sound.hasRemaining()) { pipeline.queueInput(sound); take() }
            pipeline.queueEndOfStream()
            take()
            assertTrue(pipeline.isEnded)
            assertEquals(fs / 0.9, frames.toDouble(), 2.0)
        } finally {
            AudioEffects.musicPlaying = false
            AudioEffects.preset = AudioPreset.Normal
        }
    }

    @Test fun normalIsOut() = assertFalse(processor(1.0).isActive)

    @Test fun aGlideHasNoGap() {
        gliding = true
        val tape = processor(1.0)
        val sound = tone(300.0, 4.0)
        val out = ArrayList<Short>()
        val step = 48_00 * 2
        for ((n, from) in (sound.indices step step).withIndex()) {
            val part = sound.copyOfRange(from, minOf(from + step, sound.size))
            out += (if (tape.isActive) tape.play(part) else part).toList()
            // 1 → 0,7 → 1, un pas toutes les 100 ms, la chaîne vidée à chaque fois comme le fait ExoPlayer
            tape.rate = 1 - 0.3 * minOf(n + 1, 40 - (n + 1), 10).coerceAtLeast(0) / 10.0
            tape.flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
        // La plus grande pente d'une note de 300 Hz : aucune marche au-delà
        val steepest = 0.5 * 32767 * 2 * PI * 300 / fs
        val left = out.filterIndexed { i, _ -> i % 2 == 0 }
        val jump = left.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue("une marche de $jump (au plus $steepest)", jump < steepest * 1.05)
    }

    @Test fun normalLeavesTheSoundAsItIs() {
        val sound = ShortArray(20_000) { (it * 7919 % 65_536 - 32_768).toShort() }
        val processor = PresetAudioProcessor { AudioPreset.Normal }
        processor.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.queueInput(ByteBuffer.allocateDirect(sound.size * 2).order(ByteOrder.nativeOrder()).apply { sound.forEach(::putShort); flip() })
        val out = processor.output
        assertArrayEquals(sound, ShortArray(sound.size) { out.short })
    }
}
