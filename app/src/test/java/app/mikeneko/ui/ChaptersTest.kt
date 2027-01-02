package app.mikeneko.ui

import app.mikeneko.data.Chapter
import app.mikeneko.data.at
import app.mikeneko.ui.components.chapterCuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaptersTest {
    private val chapters = listOf(Chapter("Intro", 0), Chapter("Forest", 60_000), Chapter("River", 180_000))

    @Test
    fun `the chapter follows the position`() {
        assertEquals("Intro", chapters.at(0)?.title)
        assertEquals("Intro", chapters.at(59_999)?.title)
        assertEquals("Forest", chapters.at(60_000)?.title)
        assertEquals("River", chapters.at(999_000)?.title)
        assertEquals("Late", listOf(Chapter("Late", 5_000)).at(0)?.title)
        assertNull(emptyList<Chapter>().at(0))
    }

    @Test
    fun `the bar is cut between chapters, not at its ends`() {
        assertEquals(listOf(100f, 300f), chapterCuts(listOf(0f, 0.25f, 0.75f, 1f), width = 400f, minPart = 6f))
        assertTrue(chapterCuts(emptyList(), width = 400f, minPart = 6f).isEmpty())
    }

    @Test
    fun `too many chapters do not turn the bar into dots`() {
        val cuts = chapterCuts(List(300) { it / 300f }, width = 400f, minPart = 6f)
        assertTrue(cuts.zipWithNext().all { (a, b) -> b - a >= 6f })
        assertTrue(cuts.size in 30..66)
    }
}
