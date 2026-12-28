package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ListensMergeTest {
    @Test fun songsFromElsewhereFindTheirPlace() {
        val read = 1_000_000_000L
        val here = mapOf("mine" to read + 50_000, "old" to 7L)
        // « a » jouée ailleurs après « mine », « b » et « old » avant
        assertEquals(listOf(read + 50_001, read + 50_000, read + 2, read + 1), ListensMerge.times(listOf("a", "mine", "b", "old"), here, read))
        // Jamais lu : au-dessus des anciens morceaux sans heure
        assertEquals(listOf(1_002L, 1_001L), ListensMerge.times(listOf("a", "b"), emptyMap(), 0L))
    }
}
