package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La vague d'un autre appareil : à sa place dans le morceau, et à plat quand plus rien n'arrive. */
class NearbyWaveTest {
    @Test fun atItsPlaceInTheSong() {
        NearbyWave.clear()
        val out = FloatArray(NearbyWave.BANDS)
        val loud = ByteArray(4 * NearbyWave.BANDS) { 255.toByte() }
        NearbyWave.take(10_000, loud, listOf(10_040L to 0.8f))
        assertEquals(0f, NearbyWave.beat(10_100))
        assertEquals(0.8f, NearbyWave.beat(10_180))
        assertEquals(0f, NearbyWave.beat(10_200))
        repeat(20) { NearbyWave.bandsAt(10_180, out, 1f) }
        assertTrue(out.all { it > 0.95f })
        // La suite arrive, puis plus rien
        NearbyWave.take(10_200, loud, emptyList())
        NearbyWave.bandsAt(10_400, out, 1f)
        assertTrue(out.all { it > 0.95f })
        repeat(60) { NearbyWave.bandsAt(12_000, out, 1f) }
        assertTrue(out.all { it < 0.05f })
    }

    @Test fun aJumpForgetsTheRest() {
        NearbyWave.clear()
        val quiet = ByteArray(NearbyWave.BANDS)
        NearbyWave.take(60_000, quiet, listOf(60_000L to 1f))
        NearbyWave.take(5_000, quiet, emptyList())
        assertEquals(0f, NearbyWave.beat(60_130))
    }
}
