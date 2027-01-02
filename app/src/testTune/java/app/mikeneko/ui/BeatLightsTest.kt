package app.mikeneko.ui

import app.mikeneko.ui.screens.BeatLights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatLightsTest {
    private val bands = FloatArray(48) { 0.5f }
    private var now = 1L
    private fun play(seconds: Float, beat: Float = 0f) {
        now += 16_666_667
        BeatLights.feed(bands, true, now, beat)
        repeat((seconds * 60).toInt()) { now += 16_666_667; BeatLights.feed(bands, true, now) }
    }

    @Test fun `a beat's light spreads past the cover, fades slowly and goes out`() {
        BeatLights.calm()
        assertEquals(0f, BeatLights.glowAt(1f), 0f)
        play(0.1f, beat = 1f)
        val near = BeatLights.glowAt(1f)
        assertTrue(near > BeatLights.glowAt(1.5f) && BeatLights.glowAt(1.5f) > 0.05f)
        val far = BeatLights.glowAt(2.2f)
        play(0.4f)
        assertTrue(BeatLights.glowAt(2.2f) > far) // elle avance
        assertTrue(BeatLights.glowAt(1f) in 0.1f..near) // et s'éteint doucement
        assertEquals(0f, BeatLights.glowAt(BeatLights.WAVE_FAR), 0.001f)
        play(1.7f)
        assertEquals(0f, BeatLights.glowAt(1f), 0.01f)
    }

    @Test fun `the next beat never cuts the light of the one before`() {
        BeatLights.calm()
        repeat(6) {
            val before = BeatLights.glowAt(2f)
            play(0f, beat = 0.9f)
            assertTrue("$before → ${BeatLights.glowAt(2f)}", BeatLights.glowAt(2f) >= before - 0.05f)
            play(0.45f)
        }
    }
}
