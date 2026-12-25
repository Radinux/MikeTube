package app.mikeneko.player

import app.mikeneko.data.LoudnessReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoudnessTest {
    @Test fun sameLevelForEverything() {
        // Une vidéo à -14 LUFS et une à -8 finissent toutes les deux à -23
        assertEquals(-23f, -14f + Loudness.gainDb(0f, music = false), 0.01f)
        assertEquals(-23f, -8f + Loudness.gainDb(6f, music = false), 0.01f)
        assertEquals(-14f, -8f + Loudness.gainDb(6f, music = true), 0.01f)
    }

    @Test fun neverLouderThanTheOriginal() {
        assertEquals(0f, Loudness.gainDb(-15f, music = false), 0f)
        assertEquals(0f, Loudness.gainDb(-3f, music = true), 0f)
    }

    @Test fun usualLevelWithoutMeasure() {
        assertEquals(-9f, Loudness.gainDb(null, music = false), 0f)
        assertEquals(-5f, Loudness.gainDb(null, music = true), 0f)
    }

    @Test fun readsTheMeasureOfTheWholeVideoFirst() {
        val streams = "\"streamingData\":{\"adaptiveFormats\":[{\"itag\":251,\"loudnessDb\":2.5}]}"
        val details = "\"videoDetails\":{\"videoId\":\"aqz-KE-bpKQ\",\"title\":\"x\"}"
        assertEquals("aqz-KE-bpKQ" to 5.21f, LoudnessReader.find("{$streams,$details,\"playerConfig\":{\"audioConfig\":{\"loudnessDb\":5.21,\"perceptualLoudnessDb\":-8.79}}}"))
        assertEquals("aqz-KE-bpKQ" to 2.5f, LoudnessReader.find("{$streams,$details}"))
        assertNull(LoudnessReader.find("{$details}"))
    }
}
