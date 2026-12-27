package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpNextTest {
    private fun url(id: String) = "https://www.youtube.com/watch?v=" + id.padEnd(11, '0')
    private fun video(id: String, channel: String = id, short: Boolean = false) = VideoItem(url(id), id, channel, null, isShort = short)
    private fun titles(list: List<VideoItem>) = list.map { it.title }

    @Test
    fun theSourcesTakeTurns() {
        val list = UpNext.mix(
            url("now"),
            listOf(video("now"), video("a"), video("b"), video("c")),
            UpNext.Extras(listOf(video("f"), video("a")), listOf(video("s"))),
        )
        assertEquals(listOf("a", "b", "f", "s", "c"), titles(list))
    }

    @Test
    fun aChannelDoesNotFillTheList() {
        val related = (1..5).map { video("x$it", "same") } + video("y")
        assertEquals(listOf("x1", "x2", "y", "x3", "x4", "x5"), titles(UpNext.mix(url("now"), related, UpNext.Extras())))
    }

    @Test
    fun watchedVideosAndShortsAreLeftOut() {
        val watched = setOf("a".padEnd(11, '0'))
        val related = listOf(video("a"), video("b", short = true), video("c"))
        assertEquals(listOf("c"), titles(UpNext.mix(url("now"), related, UpNext.Extras(watched = watched))))
        // Tout vu : les suggestions quand même
        assertEquals(listOf("a"), titles(UpNext.mix(url("now"), related.take(2), UpNext.Extras(watched = watched))))
    }

    @Test
    fun shortsComeFromTheVideoThenTheFeed() {
        val list = UpNext.shorts(listOf(video("a"), video("b", short = true)), listOf(video("b", short = true), video("c", short = true)))
        assertEquals(listOf("b", "c"), titles(list))
        assertTrue(list.all { it.isShort })
    }
}
