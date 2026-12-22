package app.mikeneko.cast

import app.mikeneko.data.VideoItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que le téléphone et MikeTube sur la TV se disent (4.3.0). */
class TvReceiverTest {
    private fun state(pos: Long, moving: Boolean = true, url: String = "https://a") = JSONObject()
        .put("url", url).put("pos", pos).put("joue", moving).put("avance", moving).put("vit", 1.0).put("vol", 0.5).put("n", 1L)

    @Test fun playingAlongSaysNothingNew() = assertFalse(TvReceiver.changed(state(10_000), state(10_400), 400))

    @Test fun seekPauseAndOtherVideoAreToldAtOnce() {
        assertTrue(TvReceiver.changed(state(10_000), state(60_000), 200))
        assertTrue(TvReceiver.changed(state(10_000), state(10_200, moving = false), 200))
        assertTrue(TvReceiver.changed(state(10_000), state(10_200, url = "https://b"), 200))
        assertFalse(TvReceiver.changed(state(10_000, moving = false), state(10_000, moving = false), 900))
    }

    @Test fun playlistRoundTrip() {
        val list = listOf(
            VideoItem("https://www.youtube.com/watch?v=aaaaaaaaaaa", "Un « titre »", "Chaîne", null, durationSec = 61),
            VideoItem("https://www.youtube.com/watch?v=bbbbbbbbbbb", "Deux", "Autre", "https://i/x.jpg"),
        )
        val command = JSONObject().also { TvReceiver.writeList(it, list) }
        assertEquals(list, TvReceiver.readList(JSONObject(command.toString())))
    }

    @Test fun refusesOtherAddresses() {
        val command = JSONObject("""{"liste":[{"u":"file:///data/x","t":"x"}]}""")
        assertTrue(TvReceiver.readList(command).isEmpty())
    }
}
