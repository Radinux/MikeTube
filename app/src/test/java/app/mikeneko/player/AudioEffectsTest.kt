package app.mikeneko.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les effets audio (3.3.0) : pas de bruit numérique, pas de saturation, et chacun change bien le son. */
class AudioEffectsTest {
    /** Un signal fort et riche : basses (55 Hz), médiums, aigus, et un côté différent de l'autre. */
    private fun signal(i: Int, fs: Int, right: Boolean): Float {
        val t = i.toDouble() / fs
        val bass = 0.45 * sin(2 * PI * 55 * t)
        val mid = 0.25 * sin(2 * PI * (440 + if (right) 3 else 0) * t)
        val high = 0.15 * sin(2 * PI * 9_000 * t + if (right) 1.0 else 0.0)
        return (bass + mid + high).toFloat()
    }

    @Test fun everyPresetStaysFiniteAndBelowFullScale() {
        for (fs in intArrayOf(44_100, 48_000)) {
            for (preset in AudioPreset.entries) {
                val chain = EffectChain(preset, fs)
                val frame = FloatArray(2)
                var peak = 0f
                var changed = 0.0
                for (i in 0 until fs * 3) {
                    val l = signal(i, fs, false)
                    val r = signal(i, fs, true)
                    frame[0] = l
                    frame[1] = r
                    chain.process(frame)
                    assertTrue("$preset @ $fs : NaN/infini", frame[0].isFinite() && frame[1].isFinite())
                    peak = maxOf(peak, abs(frame[0]), abs(frame[1]))
                    changed += abs(frame[0] - l) + abs(frame[1] - r)
                }
                assertTrue("$preset @ $fs : crête $peak ≥ 0 dBFS", peak < 1f)
                if (preset == AudioPreset.Normal) {
                    assertEquals("$preset doit laisser le son intact", 0.0, changed, 1e-6)
                } else {
                    assertTrue("$preset @ $fs ne change rien au son", changed / (fs * 3) > 1e-3)
                }
            }
        }
    }

    @Test fun silenceStaysQuietExceptTheRadioHiss() {
        for (preset in AudioPreset.entries) {
            val chain = EffectChain(preset, 48_000)
            val frame = FloatArray(2)
            var peak = 0f
            repeat(48_000) {
                frame[0] = 0f
                frame[1] = 0f
                chain.process(frame)
                peak = maxOf(peak, abs(frame[0]), abs(frame[1]))
            }
            // Le souffle de la vieille radio est à −38 dB (≈ 0,0126) ; le reste ne doit rien inventer
            val allowed = if (preset == AudioPreset.OldRadio || preset == AudioPreset.LoFi) 0.05f else 1e-6f
            assertTrue("$preset : bruit $peak sur du silence", peak <= allowed)
        }
    }

    @Test fun processorTurnsMono16BitIntoStereo() {
        val processor = PresetAudioProcessor { AudioPreset.BassBoost }
        val out = processor.configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        assertEquals(2, out.channelCount)
        processor.flush()
        val frames = 4_800
        val input = ByteBuffer.allocateDirect(frames * 2).order(ByteOrder.nativeOrder())
        repeat(frames) { input.putShort((sin(2 * PI * 100 * it / 48_000.0) * 12_000).toInt().toShort()) }
        input.flip()
        processor.queueInput(input)
        val output = processor.output
        assertEquals(frames * 2 * 2, output.remaining())
        assertEquals(0, input.remaining())
    }

    /** Le limiteur à anticipation (3.6.0) : même un son beaucoup trop fort ne dépasse jamais −0,3 dBFS. */
    @Test fun limiterHoldsTheCeilingOnAVeryLoudSignal() {
        for (preset in listOf(AudioPreset.DeepBass, AudioPreset.XstrmBass, AudioPreset.BassBoost)) {
            val chain = EffectChain(preset, 48_000)
            val frame = FloatArray(2)
            var peak = 0f
            for (i in 0 until 48_000 * 2) {
                // Des rafales : silence, puis d'un coup des basses à pleine échelle avec des aigus
                val on = (i / 6_000) % 2 == 1
                val x = if (on) (sin(2 * PI * 60 * i / 48_000.0) + 0.5 * sin(2 * PI * 7_000 * i / 48_000.0)).toFloat() else 0f
                frame[0] = x
                frame[1] = -x * 0.8f
                chain.process(frame)
                peak = maxOf(peak, abs(frame[0]), abs(frame[1]))
            }
            assertTrue("$preset : crête $peak au-dessus de −0,3 dBFS", peak <= 0.9661f)
        }
    }

    /** Changer de préréglage en pleine lecture (3.6.0) : un fondu, pas de saut dans le signal. */
    @Test fun switchingPresetMidStreamDoesNotJump() {
        var preset = AudioPreset.Normal
        val processor = PresetAudioProcessor { preset }
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()
        var n = 0
        var last = 0f
        var worst = 0f
        fun feed(frames: Int) {
            val input = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
            repeat(frames) {
                val x = (0.5 * sin(2 * PI * 100 * n++ / 48_000.0)).toFloat()
                input.putFloat(x)
                input.putFloat(x)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.output.order(ByteOrder.nativeOrder())
            while (output.remaining() >= 8) {
                val l = output.float
                output.float
                worst = maxOf(worst, abs(l - last))
                last = l
            }
        }
        feed(4_800)
        for (next in listOf(AudioPreset.DeepBass, AudioPreset.Normal, AudioPreset.Vocal, AudioPreset.XstrmBass, AudioPreset.Normal)) {
            preset = next
            feed(4_800)
        }
        // Un sinus de 100 Hz à 0,5 bouge de 0,0065 par trame ; un changement sec ferait un saut bien plus grand
        assertTrue("saut de $worst au changement de préréglage", worst < 0.03f)
    }

    /** 4.2.7 : le passage d'un préréglage à l'autre dure 2 s (on l'entend), et finit bien sur le nouveau. */
    @Test fun switchingPresetFadesOverTwoSeconds() {
        var preset = AudioPreset.Normal
        val processor = PresetAudioProcessor { preset }
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()
        var n = 0
        // Le niveau (crête) d'un sinus de 6 kHz sur [frames] trames : Muffled le coupe presque entièrement
        fun peak(frames: Int): Float {
            var peak = 0f
            var left = frames
            while (left > 0) {
                val chunk = minOf(left, 2_400)
                val input = ByteBuffer.allocateDirect(chunk * 8).order(ByteOrder.nativeOrder())
                repeat(chunk) {
                    val x = (0.5 * sin(2 * PI * 6_000 * n++ / 48_000.0)).toFloat()
                    input.putFloat(x)
                    input.putFloat(x)
                }
                input.flip()
                processor.queueInput(input)
                val output = processor.output.order(ByteOrder.nativeOrder())
                while (output.remaining() >= 8) {
                    peak = maxOf(peak, abs(output.float))
                    output.float
                }
                left -= chunk
            }
            return peak
        }
        val before = peak(9_600)
        preset = AudioPreset.Muffled
        peak(24_000) // les 0,5 premières secondes
        val half = peak(4_800) // vers 0,6 s : encore une bonne part du son d'avant
        peak(57_600) // jusqu'à 1,9 s
        val after = peak(48_000) // après 2 s : le nouveau son seul
        assertTrue("le fondu est trop court ($before → $half)", half > before * 0.4f)
        assertTrue("le fondu ne finit pas ($after)", after < before * 0.1f)
    }

    /** Deep Bass (3.8.1) : l'octave en dessous apparaît, et le reste baisse quand la basse frappe. */
    @Test fun deepBassAddsTheOctaveBelowAndDucksTheRest() {
        val fs = 48_000
        fun level(signal: (Int) -> Float, probe: Double): Double {
            val chain = EffectChain(AudioPreset.DeepBass, fs)
            val frame = FloatArray(2)
            var re = 0.0
            var im = 0.0
            for (i in 0 until fs * 3) {
                val x = signal(i)
                frame[0] = x
                frame[1] = x
                chain.process(frame)
                if (i >= fs) { // après la première seconde (les filtres et le limiteur posés)
                    re += frame[0] * kotlin.math.cos(2 * PI * probe * i / fs)
                    im += frame[0] * sin(2 * PI * probe * i / fs)
                }
            }
            return kotlin.math.sqrt(re * re + im * im) / (fs * 2)
        }
        val bass = { i: Int -> (0.5 * sin(2 * PI * 64 * i / 48_000.0)).toFloat() }
        val voice = { i: Int -> (0.2 * sin(2 * PI * 1_000 * i / 48_000.0)).toFloat() }
        // Une basse à 64 Hz fait naître du 32 Hz
        assertTrue("pas d'octave en dessous", level(bass, 32.0) > 0.01)
        // Le 1 kHz seul, puis avec la basse : il baisse nettement
        val alone = level(voice, 1_000.0)
        val ducked = level({ voice(it) + bass(it) }, 1_000.0)
        assertTrue("le reste ne baisse pas ($alone → $ducked)", ducked < alone * 0.6)
    }

    @Test fun multichannelIsLeftAlone() {
        val processor = PresetAudioProcessor { AudioPreset.Slowed }
        val out = processor.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT))
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, out)
        assertTrue(!processor.isActive)
    }
}
