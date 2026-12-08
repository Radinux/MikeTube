package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.2.5 : le clip d'un morceau qu'on a déjà n'est pas proposé une deuxième fois (avec une autre pochette). */
class SongVersionsTest {
    private fun item(id: String, title: String, artist: String, seconds: Long, type: String? = null) =
        VideoItem("https://www.youtube.com/watch?v=$id", title, artist, null, durationSec = seconds, musicType = type)

    private val song = item("MVNij6w8dJ4", "ループザルーム (avec Hatsune Miku)", "rusino", 135, YTMusic.ATV)

    @Test
    fun theClipOfAKnownSongIsAnotherVersion() {
        val versions = SongVersions(listOf(song))
        // Titre écrit autrement : reconnu à l'artiste et à la durée
        assertTrue(versions.otherVersion(item("aaaaaaaaaaa", "rusino - Looping the Rooms (feat. Hatsune Miku)", "rusino / ルシノ", 135)))
        // Même titre, autre envoi
        assertTrue(versions.otherVersion(item("bbbbbbbbbbb", "ループザルーム", "rusino", 140)))
        // Le morceau lui-même n'est pas « une autre version »
        assertFalse(versions.otherVersion(song))
        // Un autre morceau officiel du même artiste, même s'il dure pareil
        assertFalse(versions.otherVersion(item("1MWG3-MWaas", "ネオンドール - Neon Doll (avec KASANE TETO)", "rusino", 135, YTMusic.ATV)))
        // Un autre artiste
        assertFalse(versions.otherVersion(item("ccccccccccc", "Looping", "TAK", 135)))
    }

    @Test
    fun sameSongKeyAcrossVersions() {
        assertEquals(
            SongVersions.key(item("x", "ループザルーム (avec Hatsune Miku)", "rusino", 135)),
            SongVersions.key(item("y", "rusino - ループザルーム (feat. 初音ミク)", "rusino / ルシノ", 135)),
        )
    }
}
