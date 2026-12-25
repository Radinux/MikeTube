package app.mikeneko.data

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsSearchTest {
    private fun short(id: String, title: String) = """{"shortsLockupViewModel":{"onTap":{"innertubeCommand":{"reelWatchEndpoint":{"videoId":"$id",
        "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/$id/frame0.jpg","width":1080,"height":1920}]}}}},
        "overlayMetadata":{"primaryText":{"content":"$title"},"secondaryText":{"content":"8.6M views"}}}}"""

    @Test fun readsTheShortsShelves() {
        val json = """{"contents":[{"gridShelfViewModel":{"contents":[${short("aaaaaaaaaaa", "One")},${short("bbbbbbbbbbb", "Two")}]}},
            {"videoRenderer":{"videoId":"ccccccccccc"}},{"gridShelfViewModel":{"contents":[${short("aaaaaaaaaaa", "One")},{"shortsLockupViewModel":{}}]}}]}"""
        val found = ShortsSearch.read(JsonParser.`object`().from(json))
        assertEquals(listOf("One", "Two"), found.map { it.title })
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/frame0.jpg", found[0].thumbnail)
        assertTrue(found.all { it.isShort })
        assertEquals("bbbbbbbbbbb", videoIdOf(found[1].url))
    }
}
