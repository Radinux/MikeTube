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

/** La recherche : chaque clip officiel sous son morceau (4.4.5). */
class WithClipsTest {
    private fun item(id: String, title: String, artist: String, sec: Long, type: String) =
        VideoItem(url = "https://www.youtube.com/watch?v=$id", title = title, channel = artist, thumbnail = null, durationSec = sec, musicType = type)

    @Test fun clipGoesUnderItsSongByDurationEvenWithAnotherTitle() {
        val song = item("MVNij6w8dJ4", "ループザルーム (avec Hatsune Miku)", "rusino", 135, YTMusic.ATV)
        val other = item("_JeLNAjjBHw", "Confessions of a Rotten Girl", "SAWTOWNE", 207, YTMusic.ATV)
        val clip = item("icBDYkfxpMs", "Looping the Rooms (feat. Hatsune Miku)", "rusino", 135, YTMusic.OMV)
        val cover = item("ZbfTzlfIISg", "Looping the Rooms ENG Cover", "shuu sakurai", 135, "MUSIC_VIDEO_TYPE_UGC")
        assertEquals(listOf("MVNij6w8dJ4", "icBDYkfxpMs", "_JeLNAjjBHw"), YTMusicParser.withClips(listOf(song, other), listOf(cover, clip)).map { videoIdOf(it.url) })
    }

    @Test fun clipsWithoutSongComeLast() {
        val song = item("aaaaaaaaaaa", "A", "X", 100, YTMusic.ATV)
        val alone = item("bbbbbbbbbbb", "B", "Y", 200, YTMusic.OMV)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), YTMusicParser.withClips(listOf(song), listOf(alone)).map { videoIdOf(it.url) })
    }
}

/** La photo d'un artiste : celle de sa chaîne YouTube (4.4.5). */
class ChannelAvatarTest {
    @Test fun channelMetadataAvatarIn544() {
        val root = org.json.JSONObject().put(
            "metadata",
            org.json.JSONObject().put(
                "channelMetadataRenderer",
                org.json.JSONObject().put("avatar", org.json.JSONObject().put("thumbnails", org.json.JSONArray().put(org.json.JSONObject().put("url", "https://yt3.googleusercontent.com/abc=s900-c-k-c0x00ffffff-no-rj")))),
            ),
        )
        assertEquals("https://yt3.googleusercontent.com/abc=s544-c-k-c0x00ffffff-no-rj", YTMusicParser.channelAvatar(root))
    }
}
