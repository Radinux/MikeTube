package app.mikeneko.player

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

@UnstableApi
class BeatDetectorTempoTest {
    /** [seconds] de grosse caisse (60 Hz qui s'éteint en ~80 ms) sur une basse tenue à [bpm], en mono 16 bits, 48 kHz. */
    private fun play(bpm: Float, seconds: Int, offBeatEvery: Int = 0) {
        val rate = 48_000
        BeatDetector.flush(rate, 1, C.ENCODING_PCM_16BIT)
        val period = (rate * 60f / bpm).toInt()
        val total = rate * seconds
        val chunk = 4_096
        var n = 0
        while (n < total) {
            val b = ByteBuffer.allocate(chunk * 2).order(ByteOrder.nativeOrder())
            repeat(chunk) {
                val i = n + it
                val beat = i / period
                var t = (i % period).toFloat() / rate
                // Une caisse en plus, au milieu, de temps en temps (croches) : le tempo ne change pas
                if (offBeatEvery > 0 && beat % offBeatEvery == 0 && t >= 30f / bpm) t -= 30f / bpm
                val v = 0.8f * sin(2 * PI * 60 * t).toFloat() * exp(-t / 0.03f) + 0.03f * sin(2 * PI * 45 * i / rate).toFloat() // une basse tenue dessous, comme dans un vrai morceau
                b.putShort((v * 32_000).toInt().toShort())
            }
            b.flip()
            BeatDetector.handleBuffer(b)
            n += chunk
        }
    }

    @Test fun findsTheTempoOfASteadyKick() {
        play(128f, 15)
        assertEquals(128f, BeatDetector.tempo, 2f)
    }

    @Test fun slowSongsFoldIntoRangeAndExtraHitsDontChangeIt() {
        play(100f, 15, offBeatEvery = 4)
        assertEquals(100f, BeatDetector.tempo, 2f)
    }
}
