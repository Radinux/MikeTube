package app.mikeneko.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le tri des playlists du compte pour MikeTune : musique ou vidéos (4.4.3). */
class MusicalPlaylistTest {
    private fun item(n: Int, type: String?) = VideoItem(url = "https://www.youtube.com/watch?v=abcdefghij$n", title = "t$n", channel = "c", thumbnail = null, musicType = type)

    @Test fun officialTracksAreMusic() =
        assertTrue(AccountSync.musical(listOf(item(0, "MUSIC_VIDEO_TYPE_ATV"), item(1, "MUSIC_VIDEO_TYPE_OMV"))))

    @Test fun aQuarterOfOfficialTracksIsEnough() =
        assertTrue(AccountSync.musical(listOf(item(0, "MUSIC_VIDEO_TYPE_ATV")) + (1..3).map { item(it, "MUSIC_VIDEO_TYPE_UGC") }))

    @Test fun uploadsOnlyAreVideos() =
        assertFalse(AccountSync.musical((0..5).map { item(it, "MUSIC_VIDEO_TYPE_UGC") }))

    @Test fun emptyIsNotMusic() = assertFalse(AccountSync.musical(emptyList()))
}
