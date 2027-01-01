package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Entry
import app.mikeneko.data.ListeningJournal.Event
import app.mikeneko.data.ListeningJournal.Outcome
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.16.0 : le moteur de « Pour toi » et du mix automatique. */
class TasteEngineTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun id(n: Int) = "id" + n.toString().padStart(9, '0')
    private fun track(n: Int, artist: String) = VideoItem("https://www.youtube.com/watch?v=${id(n)}", "T$n", artist, null, durationSec = 200)
    private fun heard(n: Int, ago: Long) = Event(now - ago, id(n), 200_000, Outcome.Complete)
    private fun skipped(n: Int, ago: Long) = Event(now - ago, id(n), 5_000, Outcome.Skip)

    private fun profile(artists: Map<Int, String>, events: List<Event>, liked: Set<String> = emptySet()): TasteProfile {
        val entries = artists.map { (n, artist) ->
            val own = events.filter { it.key == id(n) }
            Entry(
                id(n), track(n, artist).url, "T$n", artist, null, 200,
                plays = own.count { it.outcome == Outcome.Complete }, partials = own.count { it.outcome == Outcome.Partial },
                skips = own.count { it.outcome == Outcome.Skip }, last = own.maxOfOrNull { it.at } ?: 0,
            )
        }
        return TasteProfile(entries, events, liked, now)
    }

    private fun build(profile: TasteProfile, radios: List<TasteEngine.Radio>, library: List<VideoItem> = emptyList(), ignored: Map<String, Int> = emptyMap(), seed: Int = 1) =
        TasteEngine.build(profile, radios, library, ignored, { false }, { it.title }, Random(seed))

    @Test fun memoryFadesWithoutErasing() {
        val p = profile(mapOf(1 to "A", 2 to "B", 3 to "C"), listOf(heard(1, hour), heard(2, 7 * day), heard(3, 365 * day)))
        val (a, b, c) = listOf(1, 2, 3).map { p.songs.getValue(id(it)).activation }
        assertTrue(a > b && b > c && c > 0.01)
        // Coupé avant 30 s : ce n'est pas une écoute
        assertEquals(0.0, profile(mapOf(1 to "A"), listOf(skipped(1, hour))).songs.getValue(id(1)).activation, 0.0)
    }

    @Test fun theFirstArtistCounts() {
        assertEquals("gorillaz", TasteProfile.artistKey("Gorillaz et De La Soul"))
        assertEquals(TasteProfile.artistKey("Tyler, The Creator"), TasteProfile.artistKey("Tyler, The Creator & A"))
        assertEquals("bring me the horizon", TasteProfile.artistKey("Bring Me The Horizon - Topic"))
    }

    @Test fun aLoopIsNotAThousandVotes() {
        val loop = profile(mapOf(1 to "A"), (0 until 20).map { heard(1, 5 * day + it * 200_000L) })
        val three = profile(mapOf(1 to "A"), (0 until 3).map { heard(1, 5 * day + it * 200_000L) })
        assertEquals(three.songs.getValue(id(1)).activation, loop.songs.getValue(id(1)).activation, 0.01)
    }

    @Test fun anArtistAlwaysSkippedIsRefused() {
        // « Non » : un zap par jour, 8 jours de suite, au milieu de morceaux gardés
        val artists = (1..8).associateWith { "Non" } + (11..30).associateWith { "Oui$it" }
        val events = (1..8).map { skipped(it, it * day) } + (11..30).map { heard(it, (it - 10) * day / 2 + hour) }
        val p = profile(artists, events)
        assertTrue(p.refused(id(99), "Non"))
        assertFalse(p.refused(id(98), "Oui11"))
        // Une rafale de « suivant » cherche, elle ne juge pas
        val burst = profile(artists, (1..8).map { skipped(it, day + it * 4_000L) } + (11..30).map { heard(it, (it - 10) * day / 2 + hour) })
        assertFalse(burst.refused(id(99), "Non"))
        // Un morceau à toi reste proposé
        assertFalse(TasteProfile(p.entries.values.toList(), events, setOf(id(99)), now).refused(id(99), "Non"))
    }

    @Test fun seedsComeFromSeveralMoments() {
        val artists = (1..40).associateWith { "A${it / 2}" }
        val events = (1..3).map { heard(it, it * 10 * 60_000L) } + (10..40).map { heard(it, it * day) }
        val p = profile(artists, events)
        val seeds = TasteEngine.seeds(p, (30..40).map(::id), { artists.entries.first { e -> id(e.key) == it }.value }, emptySet(), Random(3))
        assertEquals(12, seeds.size)
        assertTrue(seeds.any { it in (1..3).map(::id) }) // la séance en cours
        assertTrue(seeds.any { it in (30..40).map(::id) }) // les coups de cœur
        assertTrue(seeds.groupBy { s -> artists.entries.first { id(it.key) == s }.value }.values.all { it.size <= 2 })
    }

    @Test fun theRowMixesItsSources() {
        val artists = (1..10).associateWith { "Aimé$it" } + (11..16).associateWith { "Ancien$it" }
        val events = (1..10).flatMap { listOf(heard(it, 3 * day + it * hour), heard(it, 5 * day + it * hour)) } + (11..16).flatMap { listOf(heard(it, 90 * day), heard(it, 100 * day)) }
        val p = profile(artists, events)
        val radios = (1..10).map { s -> TasteEngine.Radio(id(s), 1.0, (0 until 20).map { track(1000 + s * 50 + it, if (it % 5 == 0) "Aimé$s" else "Neuf${s * 50 + it}") }) }
        val row = build(p, radios)
        assertEquals(30, row.size)
        assertEquals(Lane.entries.toSet(), row.map { it.lane }.toSet())
        assertTrue(row.groupBy { it.item.channel }.values.all { it.size <= 2 })
        row.windowed(4).forEach { w -> assertEquals(4, w.map { it.item.channel }.toSet().size) }
        assertEquals(30, row.map { it.item.url }.toSet().size)
        // Une autre fois, une autre rangée ; mais la même tant qu'on tire pareil
        assertFalse(build(p, radios, seed = 2).map { it.item.url } == row.map { it.item.url })
        assertEquals(build(p, radios).map { it.item.url }, row.map { it.item.url })
    }

    @Test fun ignoredAndJustHeardStepBack() {
        val p = profile(mapOf(1 to "A", 2 to "B"), listOf(heard(1, 2 * hour), heard(2, 3 * day)))
        val radio = listOf(TasteEngine.Radio(id(2), 1.0, (100..160).map { track(it, "N$it") }))
        assertTrue(build(p, radio).none { it.item.url == track(1, "A").url }) // entendu il y a 2 h
        val before = build(p, radio).first { it.item.url == track(100, "N100").url }.score
        val shown = TasteEngine.build(p, radio, emptyList(), mapOf(id(100) to 6), { false }, { it.title }, Random(1)).firstOrNull { it.item.url == track(100, "N100").url }
        assertTrue(shown == null || shown.score < before - 0.8)
    }

    @Test fun aSongSeveralRadiosGiveComesFirst() {
        val p = profile(mapOf(1 to "A", 2 to "B"), listOf(heard(1, 2 * day), heard(2, 3 * day)))
        val shared = track(500, "Commun")
        val radios = listOf(
            TasteEngine.Radio(id(1), 1.0, (100..120).map { track(it, "N$it") } + shared),
            TasteEngine.Radio(id(2), 1.0, (200..203).map { track(it, "N$it") } + shared),
        )
        assertEquals(shared.url, build(p, radios).filter { it.lane == Lane.Related }.maxByOrNull { it.score }?.item?.url ?: build(p, radios).maxByOrNull { it.score }!!.item.url)
    }

    @Test fun askingForOthersBringsOthers() {
        val p = profile((1..6).associateWith { "A$it" }, (1..6).map { heard(it, (1 + it) * day) })
        val radios = (1..6).map { s -> TasteEngine.Radio(id(s), 1.0, (0 until 20).map { track(1000 + s * 50 + it, "Neuf${s * 50 + it}") }) }
        val shown = build(p, radios).mapTo(HashSet()) { trackKey(it.item.url) }
        fun again(radios: List<TasteEngine.Radio>) = TasteEngine.build(p, radios, emptyList(), emptyMap(), { false }, { it.title }, Random(1), skip = shown)
        val others = again(radios)
        assertTrue(others.size >= 15)
        assertTrue(others.none { trackKey(it.item.url) in shown })
        // Presque rien d'autre : ce qui a été montré revient, mais après le reste, et une seule fois
        val few = radios.map { r -> TasteEngine.Radio(r.seed, r.weight, r.tracks.filter { trackKey(it.url) in shown }) } + TasteEngine.Radio(id(1), 1.0, (1..4).map { track(5000 + it, "Seul$it") })
        val row = again(few).map { trackKey(it.item.url) }
        assertTrue(row.size > 4 && row.take(4).none { it in shown })
        assertEquals(row.size, row.toSet().size)
    }

    @Test fun theMixLeavesOutWhatWasTurnedDown() {
        val artists = mapOf(1 to "Zappé", 2 to "Zappé", 3 to "Gardé", 4 to "Gardé")
        val p = profile(artists, listOf(heard(3, hour), heard(4, 50 * 60_000L), skipped(1, 10 * 60_000L), skipped(2, 5 * 60_000L)))
        val radio = (10..14).map { track(it, "Zappé") } + (20..29).map { track(it, "N$it") } + track(3, "Gardé") + (40..49).map { track(it, "Solo") }
        val kept = TasteEngine.tuneMix(p, radio) { false }
        assertTrue(kept.none { it.channel == "Zappé" }) // zappé deux fois dans la séance
        assertTrue(kept.none { it.url == track(3, "Gardé").url }) // entendu il y a une heure
        assertEquals(4, kept.count { it.channel == "Solo" })
        assertEquals((20..29).map { track(it, "N$it").url }, kept.take(10).map { it.url }) // l'ordre reste
        // La radio entière d'un artiste zappé : la musique continue quand même
        assertEquals(5, TasteEngine.tuneMix(p, (10..14).map { track(it, "Zappé") }) { false }.size)
    }

    @Test fun aLargeJournalStaysFast() {
        val random = Random(5)
        val artists = (1..3000).associateWith { "A${it % 400}" }
        val entries = artists.map { (n, a) -> Entry(id(n), track(n, a).url, "T$n", a, null, 200, plays = 2, last = now - n * hour) }
        val events = (0 until 30_000).map { heard(1 + random.nextInt(3000), it * hour / 4 + 2 * day) }
        val start = System.nanoTime()
        val p = TasteProfile(entries, events, emptySet(), now)
        val radios = (1..120).map { s -> TasteEngine.Radio(id(s), 1.0, (0 until 30).map { track(5000 + random.nextInt(4000), "B${random.nextInt(900)}") }) }
        assertEquals(30, build(p, radios).size)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("grand journal : $ms ms")
        assertTrue("$ms ms", ms < 3_000)
    }
}
