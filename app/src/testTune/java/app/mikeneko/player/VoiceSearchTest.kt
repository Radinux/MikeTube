package app.mikeneko.player

import app.mikeneko.data.VideoItem
import app.mikeneko.data.folded
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** « Mets … sur MikeTune » : un morceau de la bibliothèque reconnu à son titre, et à son artiste s'il est dit (4.4.9). */
class VoiceSearchTest {
    private val song = VideoItem(url = "https://www.youtube.com/watch?v=abcdefghijk", title = "Looping the Rooms", channel = "rusino", thumbnail = null)

    @Test fun titleAlone() = assertTrue(VoiceSearch.matches(song, folded("looping the rooms")))
    @Test fun titleAndArtist() = assertTrue(VoiceSearch.matches(song, folded("Looping the Rooms rusino")))
    @Test fun anotherArtistIsNotIt() = assertFalse(VoiceSearch.matches(song, folded("looping the rooms will stetson")))
    @Test fun aWordOfTheTitleIsNotEnough() = assertFalse(VoiceSearch.matches(song, folded("rooms")))
}
