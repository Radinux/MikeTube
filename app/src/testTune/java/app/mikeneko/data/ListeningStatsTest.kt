package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Entry
import app.mikeneko.data.ListeningJournal.Event
import app.mikeneko.data.ListeningJournal.Outcome
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.2.0 : les statistiques d'écoute. */
class ListeningStatsTest {
    private val zone = ZoneOffset.UTC
    private val now = LocalDateTime.of(2026, 12, 7, 20, 0).toInstant(zone).toEpochMilli()
    private fun at(daysAgo: Long, hour: Int) = LocalDateTime.of(2026, 12, 7, hour, 0).minusDays(daysAgo).toInstant(zone).toEpochMilli()
    private fun entry(key: String, artist: String) = Entry(key, "https://www.youtube.com/watch?v=$key", "T$key", artist, null)

    private val entries = listOf(entry("aaaaaaaaaaa", "A"), entry("bbbbbbbbbbb", "B"), entry("ccccccccccc", "C")).associateBy { it.key }
    private val events = listOf(
        Event(at(0, 9), "aaaaaaaaaaa", 200_000, Outcome.Complete),
        Event(at(0, 9), "aaaaaaaaaaa", 200_000, Outcome.Complete),
        Event(at(1, 22), "bbbbbbbbbbb", 60_000, Outcome.Partial),
        Event(at(2, 22), "ccccccccccc", 5_000, Outcome.Skip),
        Event(at(3, 22), "ccccccccccc", 4_000, Outcome.Skip),
        Event(at(100, 12), "bbbbbbbbbbb", 300_000, Outcome.Complete), // hors des 4 semaines
    )

    private fun compute(period: ListeningStats.Period) = ListeningStats.compute(
        events, entries, period, now, zone,
        genreOf = { if (it == "A") listOf(GenreFamily.Rap) else emptyList() },
        bpmOf = { if (it == "aaaaaaaaaaa") 140 else null },
        keyOf = { if (it == "aaaaaaaaaaa") "8A" else null },
    )

    @Test fun fourWeeks() {
        val s = compute(ListeningStats.Period.Weeks4)
        assertEquals(469_000L, s.totalMs)
        assertEquals(5, s.listens)
        assertEquals(28, s.bars.size)
        assertEquals(ChronoUnit.DAYS, s.unit)
        assertEquals(400_000L, s.bars.last().ms) // aujourd'hui
        assertEquals(400_000L, s.hours[9])
        assertEquals(69_000L, s.hours[22])
        assertEquals("A", s.topArtists.first().item)
        assertEquals("aaaaaaaaaaa", s.topTracks.first().item.key)
        assertEquals(2, s.topTracks.first().count)
        assertTrue(s.topTracks.none { it.item.key == "ccccccccccc" }) // seulement zappé
        assertEquals("ccccccccccc", s.skipped.single().item.key)
        assertEquals(GenreFamily.Rap, s.topGenres.single().item)
        assertEquals(1, s.artistsWithGenre)
        assertEquals(140, s.averageBpm)
        assertEquals("8A", s.topKeys.single().item)
    }

    @Test fun allTime() {
        val s = compute(ListeningStats.Period.All)
        assertEquals(769_000L, s.totalMs)
        assertEquals(ChronoUnit.MONTHS, s.unit)
        assertEquals(s.totalMs, s.bars.sumOf { it.ms })
        assertEquals(listOf("A", "B", "C"), s.topArtists.map { it.item }) // 400 000, 360 000, 9 000 ms
    }
}
