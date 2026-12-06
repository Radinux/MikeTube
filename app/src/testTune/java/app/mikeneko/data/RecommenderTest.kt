package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.2.0 : le tri des suggestions de la Musique. */
class RecommenderTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun id(n: Int) = "id" + n.toString().padStart(9, '0')
    private fun track(n: Int, artist: String) = VideoItem("https://www.youtube.com/watch?v=${id(n)}", "T$n", artist, null)
    private fun entry(n: Int, artist: String, plays: Int = 0, partials: Int = 0, skips: Int = 0, daysAgo: Int = 0) =
        Entry(id(n), track(n, artist).url, "T$n", artist, null, plays = plays, partials = partials, skips = skips, last = now - daysAgo * day)

    @Test fun scoresFadeAndSkipsCount() {
        val loved = Recommender.score(entry(1, "A", plays = 4), now, inPlaylist = false)
        val old = Recommender.score(entry(1, "A", plays = 4, daysAgo = 45), now, inPlaylist = false)
        assertEquals(4.0, loved, 1e-9)
        assertEquals(2.0, old, 1e-9) // moitié après 45 jours
        assertTrue(Recommender.score(entry(2, "B", plays = 1, skips = 3), now, false) < 0)
        assertEquals(1.5, Recommender.score(entry(3, "C"), now, inPlaylist = true), 1e-9)
        assertTrue(Recommender.disliked(entry(4, "D", plays = 1, skips = 3)))
        assertFalse(Recommender.disliked(entry(4, "D", plays = 2, skips = 2)))
    }

    @Test fun seedsKeepTwoPerArtistAndTheLatest() {
        val entries = listOf(
            entry(1, "A", plays = 9), entry(2, "A", plays = 8), entry(3, "A", plays = 7),
            entry(4, "B", plays = 5), entry(5, "C", plays = 1, daysAgo = 0), entry(6, "D", skips = 4),
        )
        val scores = entries.associate { it.key to Recommender.score(it, now, false) }
        val seeds = Recommender.seeds(entries, scores, max = 4).map { it.key }
        assertEquals(2, seeds.count { it in setOf(id(1), id(2), id(3)) })
        assertTrue(id(5) in seeds) // écouté en dernier
        assertFalse(id(6) in seeds) // zappé
    }

    @Test fun rankingPrefersSharedTracksAndVariety() {
        val radio1 = (10..30).map { track(it, "Artist$it") }
        val radio2 = listOf(track(25, "Artist25")) + (40..60).map { track(it, "Artist$it") }
        val sameArtist = (70..75).map { track(it, "Solo") }
        val known = setOf(id(10))
        val journal = mapOf(id(11) to entry(11, "Artist11", plays = 1, skips = 4))
        val ranked = Recommender.rank(listOf(1.0 to radio1, 1.0 to radio2, 1.0 to sameArtist), known, journal, emptyMap(), max = 12)
        val keys = ranked.map { trackKey(it.url) }
        assertEquals(id(25), keys.first()) // dans deux radios
        assertFalse(id(10) in keys) // déjà connu
        assertFalse(id(11) in keys) // zappé plus qu'écouté
        assertEquals(2, ranked.count { it.channel == "Solo" }) // 2 par artiste au plus
        assertEquals(12, ranked.size)
    }

    @Test fun rediscoverIsStableForADay() {
        val items = (1..50).map { track(it, "A$it") to it.toDouble() }
        assertEquals(Recommender.rediscover(items, seed = 7, max = 10), Recommender.rediscover(items, seed = 7, max = 10))
        assertEquals(10, Recommender.rediscover(items, seed = 7, max = 10).size)
    }
}
