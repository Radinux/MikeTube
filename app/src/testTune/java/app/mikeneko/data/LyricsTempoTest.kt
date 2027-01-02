package app.mikeneko.data

import app.mikeneko.data.LyricsTempo.Take
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTempoTest {
    /** Une chanson de 80 s, une ligne toutes les 2,9 s environ, avec un refrain qui revient. */
    private val song = (0 until 26).map { LyricLine(900L + it * 2_870L + (it % 3) * 210L, if (it % 4 == 3) "chorus" else "line $it") }
    private fun at(speed: Double) = song.map { it.copy(timeMs = (it.timeMs / speed).toLong()) }

    private val original = Take(80.0, null, song)
    private val slowed = Take(80 / 0.89, "slowed", at(0.89))
    private val ultra = Take(80 / 0.79, "ultra slowed", at(0.79))
    /** L'originale qui porte les temps de la « Slowed » (vu chez YouTube Music). */
    private val wrong = Take(80.0, null, at(0.89))

    @Test fun `the speed is read in the title`() {
        assertEquals("slowed", LyricsTempo.speedOf("Song (Slowed)"))
        assertEquals("ultra slowed", LyricsTempo.speedOf("Song (Ultra Slowed)"))
        assertEquals("slowed", LyricsTempo.speedOf("Song - slowed + reverb"))
        assertEquals("spedup", LyricsTempo.speedOf("Song (Sped Up Version)"))
        assertNull(LyricsTempo.speedOf("Slow Dancing"))
        assertEquals("Song", LyricsTempo.baseOf("Song (Ultra Slowed)"))
        assertEquals("Song", LyricsTempo.baseOf("Song - slowed + reverb"))
        assertEquals("Song (Remix)", LyricsTempo.baseOf("Song (Remix)"))
        assertEquals("Nightcore", LyricsTempo.baseOf("Nightcore"))
    }

    @Test fun `right times are kept`() {
        assertEquals(1, LyricsTempo.agreement(original, slowed))
        assertTrue(LyricsTempo.intruders(original, listOf(slowed, slowed, ultra)).isEmpty())
        // Une « Slowed » mise en ligne avec les temps de l'originale ne la fait pas douter, même en deux exemplaires
        val bad = Take(slowed.seconds, "slowed", song)
        assertTrue(LyricsTempo.intruders(original, listOf(bad)).isEmpty())
        assertTrue(LyricsTempo.intruders(original, listOf(bad, bad, Take(79.0, null, song))).isEmpty())
        // Un autre montage de la même chanson (fin plus longue) a les mêmes temps : rien d'anormal
        assertTrue(LyricsTempo.intruders(original, listOf(Take(110.0, null, song), Take(110.0, null, song))).isEmpty())
    }

    @Test fun `the slowed times on the original are found and put right`() {
        assertEquals(2, LyricsTempo.intruders(wrong, listOf(slowed, slowed)).size)
        val fixed = LyricsTempo.at(80.0, slowed)
        fixed.zip(song).forEach { (a, b) -> assertEquals(b.timeMs.toDouble(), a.timeMs.toDouble(), 5.0) }
    }

    @Test fun `a version without times takes them from the surest one`() {
        assertSame(slowed.lines, LyricsTempo.surest(listOf(wrong, slowed), listOf(Take(slowed.seconds, "slowed", slowed.lines)))!!.lines)
        val fixed = LyricsTempo.at(ultra.seconds, slowed)
        assertEquals(ultra.lines.last().timeMs.toDouble(), fixed.last().timeMs.toDouble(), 5.0)
        assertNull(LyricsTempo.surest(emptyList(), emptyList()))
    }
}
