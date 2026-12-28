package app.mikeneko.ui.tv

import app.mikeneko.data.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Test

class TvRowsTest {
    private fun video(id: String, channel: String = id, short: Boolean = false) =
        VideoItem("https://www.youtube.com/watch?v=" + id.padEnd(11, '0'), id, channel, null, isShort = short)
    private fun titles(list: List<VideoItem>) = list.map { it.title }

    @Test
    fun aRowSkipsShortsUsedVideosAndTooMuchOfAChannel() {
        val list = listOf(video("a"), video("a"), video("s", short = true), video("b")) + (1..5).map { video("x$it", "same") }
        assertEquals(listOf("a", "x1", "x2", "x3"), titles(TvRows.pick(list, setOf("b".padEnd(11, '0')))))
    }

    @Test
    fun videosAlreadyShownLeaveTheRows() {
        val row = TvShelf("row", listOf("a", "b", "c", "d", "e").map { video(it) })
        val small = TvShelf("small", listOf("a", "f", "g", "h").map { video(it) })
        val left = TvRows.without(listOf(row, small), listOf(video("a")))
        assertEquals(listOf("row"), left.map { it.title })
        assertEquals(listOf("b", "c", "d", "e"), titles(left.single().videos))
    }
}
