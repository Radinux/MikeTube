package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LikedSongsTest {
    private val music = mapOf("audio" to "MUSIC_VIDEO_TYPE_ATV", "clip" to "MUSIC_VIDEO_TYPE_OMV", "mine" to "MUSIC_VIDEO_TYPE_OMV", "hand" to "MUSIC_VIDEO_TYPE_ATV")

    @Test
    fun songsLeaveButNotWhatWasLikedHere() {
        val local = setOf("audio", "clip", "mine", "hand", "video")
        assertEquals(setOf("audio", "clip"), LikedSongs.toDrop(local, music, came = setOf("clip", "video"), byHand = setOf("hand")))
    }

    /** Sortis d'ici et de la base : le compte garde son « J'aime », et rien ne revient. */
    @Test
    fun theAccountKeepsThem() {
        val base = setOf("audio", "video") - "audio"
        val local = setOf("video")
        val push = SyncMerge.plan(local, null, base)
        assertTrue(push.removeRemote.isEmpty() && push.addRemote.isEmpty())
        val seen = setOf("audio", "video", "new").filterTo(HashSet()) { LikedSongs.comes(it, music.keys, local, base) }
        val full = SyncMerge.plan(local, seen, base)
        assertEquals(setOf("new"), full.addLocal)
        assertTrue(full.removeRemote.isEmpty() && full.removeLocal.isEmpty())
    }

    /** Un clip aimé puis retiré dans MikeTube est bien retiré du compte. */
    @Test
    fun aClipUnlikedHereIsUnlikedThere() {
        val base = setOf("mine", "video")
        val local = setOf("video")
        val seen = setOf("mine", "video").filterTo(HashSet()) { LikedSongs.comes(it, music.keys, local, base) }
        assertEquals(setOf("mine"), SyncMerge.plan(local, seen, base).removeRemote)
    }
}
