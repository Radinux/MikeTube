package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueSourceTest {
    private fun url(id: String) = "https://www.youtube.com/watch?v=" + id.padEnd(11, '_')
    private fun key(id: String) = id.padEnd(11, '_')
    private val list = listOf("a", "b", "c", "d").map(::url)
    private val source = list.mapTo(HashSet(), QueueSource::keyOf)

    @Test fun `a song removed from the playing list leaves the queue`() =
        assertEquals(setOf(key("b")), QueueSource.gone(source, list, list - url("b")))

    @Test fun `songs added since the start don't break the link`() =
        assertEquals(setOf(key("c")), QueueSource.gone(source, list + url("e"), list + url("e") - url("c")))

    @Test fun `a new order removes nothing`() = assertEquals(emptySet<String>(), QueueSource.gone(source, list, list.reversed()))

    @Test fun `another list doesn't touch the queue`() =
        assertEquals(emptySet<String>(), QueueSource.gone(setOf(key("a"), key("z")), list, list - url("a")))

    @Test fun `an album that is a small part of a playlist stays whole`() =
        assertEquals(emptySet<String>(), QueueSource.gone(setOf(key("a")), list, list - url("a")))
}
