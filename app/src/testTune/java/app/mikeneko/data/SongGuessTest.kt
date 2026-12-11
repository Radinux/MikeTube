package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** L'artiste et le titre donnés aux paroles (LRCLIB, Genius). */
class SongGuessTest {
    @Test fun uploadIsSplitAtTheDash() =
        assertEquals(SongGuess("Artist", "Song"), guessSong("Artist - Song (Official Video)", "ArtistVEVO"))

    @Test fun officialTrackKeepsItsTitle() =
        assertEquals(SongGuess("Artist", "Song - Remastered 2011"), guessSong("Song - Remastered 2011", "Artist", official = true))
}

/** La recherche sans filtre : les morceaux officiels d'abord. */
class OfficialFirstTest {
    private fun item(n: Int, type: String?) = VideoItem(url = "https://www.youtube.com/watch?v=abcdefghij$n", title = "t$n", channel = "c", thumbnail = null, musicType = type)

    @Test fun atvComesFirstInOrder() {
        val list = listOf(item(0, "MUSIC_VIDEO_TYPE_UGC"), item(1, YTMusic.ATV), item(2, "MUSIC_VIDEO_TYPE_OMV"), item(3, YTMusic.ATV))
        assertEquals(listOf(1, 3, 0, 2), YTMusicParser.officialFirst(list).map { it.title.drop(1).toInt() })
    }
}
