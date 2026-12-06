package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Entry
import app.mikeneko.data.ListeningJournal.Event
import app.mikeneko.data.ListeningJournal.Outcome
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

/**
 * Les statistiques d'écoute (4.2.0), tirées des écoutes du journal ([ListeningJournal.events]) : sans réseau ni
 * Android, testées dans `ListeningStatsTest`.
 */
internal object ListeningStats {
    enum class Period { Weeks4, Months6, All }

    /** Un bâton du graphique : le début de sa période (jour, semaine ou mois) et le temps écouté. */
    class Bar(val start: LocalDate, val ms: Long)

    class Ranked<T>(val item: T, val ms: Long, val count: Int)

    class Stats(
        val totalMs: Long,
        val listens: Int,
        val tracks: Int,
        val artists: Int,
        /** Par jour (4 semaines), par semaine (6 mois) ou par mois (tout). */
        val bars: List<Bar>,
        val unit: ChronoUnit,
        /** Le temps écouté à chaque heure de la journée (0 → 23). */
        val hours: LongArray,
        val topArtists: List<Ranked<String>>,
        val topTracks: List<Ranked<Entry>>,
        val topGenres: List<Ranked<GenreFamily>>,
        /** Les artistes dont on connaît le genre, parmi ceux écoutés. */
        val artistsWithGenre: Int,
        val skipped: List<Ranked<Entry>>,
        /** Le tempo moyen (BPM) des morceaux analysés, pondéré par le temps écouté, et la répartition. */
        val averageBpm: Int?,
        val bpmBuckets: List<Pair<String, Long>>,
        val topKeys: List<Ranked<String>>,
    ) {
        val empty: Boolean get() = listens == 0
    }

    fun since(period: Period, now: Long, zone: ZoneId): Long = when (period) {
        Period.Weeks4 -> Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(27).atStartOfDay(zone).toInstant().toEpochMilli()
        Period.Months6 -> Instant.ofEpochMilli(now).atZone(zone).toLocalDate().with(DayOfWeek.MONDAY).minusWeeks(25).atStartOfDay(zone).toInstant().toEpochMilli()
        Period.All -> 0L
    }

    fun compute(
        events: List<Event>,
        entries: Map<String, Entry>,
        period: Period,
        now: Long,
        zone: ZoneId,
        genreOf: (String) -> List<GenreFamily>,
        bpmOf: (String) -> Int?,
        keyOf: (String) -> String?,
    ): Stats {
        val from = since(period, now, zone)
        val listened = events.filter { it.at >= from && it.outcome != Outcome.Ignored && entries.containsKey(it.key) }
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

        val unit: ChronoUnit
        val starts: List<LocalDate>
        when (period) {
            Period.Weeks4 -> {
                unit = ChronoUnit.DAYS
                starts = (27 downTo 0).map { today.minusDays(it.toLong()) }
            }
            Period.Months6 -> {
                unit = ChronoUnit.WEEKS
                val monday = today.with(DayOfWeek.MONDAY)
                starts = (25 downTo 0).map { monday.minusWeeks(it.toLong()) }
            }
            Period.All -> {
                unit = ChronoUnit.MONTHS
                val first = listened.minOfOrNull { it.at }?.let { day(it) } ?: today
                val firstMonth = first.with(TemporalAdjusters.firstDayOfMonth())
                val months = ChronoUnit.MONTHS.between(firstMonth, today.with(TemporalAdjusters.firstDayOfMonth())).toInt().coerceAtMost(35)
                starts = (months downTo 0).map { today.with(TemporalAdjusters.firstDayOfMonth()).minusMonths(it.toLong()) }
            }
        }
        val barMs = LongArray(starts.size)
        val hours = LongArray(24)
        listened.forEach { e ->
            val d = day(e.at)
            val start = when (unit) {
                ChronoUnit.DAYS -> d
                ChronoUnit.WEEKS -> d.with(DayOfWeek.MONDAY)
                else -> d.with(TemporalAdjusters.firstDayOfMonth())
            }
            val i = starts.indexOf(start)
            if (i >= 0) barMs[i] += e.playedMs
            hours[Instant.ofEpochMilli(e.at).atZone(zone).hour] += e.playedMs
        }

        val byTrack = listened.groupBy { it.key }
        val artistOf = { key: String -> entries[key]?.artist.orEmpty() }
        val byArtist = listened.filter { artistOf(it.key).isNotBlank() }.groupBy { artistOf(it.key) }
        val topArtists = byArtist.map { (artist, list) -> Ranked(artist, list.sumOf { it.playedMs }, list.count { it.outcome != Outcome.Skip }) }
            .sortedByDescending { it.ms }.take(TOP)
        val topTracks = byTrack.mapNotNull { (key, list) ->
            val heard = list.count { it.outcome != Outcome.Skip }
            if (heard == 0) null else Ranked(entries.getValue(key), list.sumOf { it.playedMs }, heard)
        }.sortedWith(compareByDescending<Ranked<Entry>> { it.count }.thenByDescending { it.ms }).take(TOP)
        val skipped = byTrack.mapNotNull { (key, list) ->
            val skips = list.count { it.outcome == Outcome.Skip }
            if (skips < 2) null else Ranked(entries.getValue(key), 0L, skips)
        }.sortedByDescending { it.count }.take(5)

        val genreMs = LinkedHashMap<GenreFamily, Long>()
        var withGenre = 0
        byArtist.forEach { (artist, list) ->
            val families = genreOf(artist)
            if (families.isNotEmpty()) withGenre++
            val ms = list.sumOf { it.playedMs }
            // Deux familles : le temps est partagé
            families.forEach { genreMs[it] = (genreMs[it] ?: 0L) + ms / families.size }
        }
        val topGenres = genreMs.map { Ranked(it.key, it.value, 0) }.sortedByDescending { it.ms }.take(TOP)

        var bpmWeight = 0L
        var bpmSum = 0.0
        val buckets = LongArray(BPM_LABELS.size)
        val keys = HashMap<String, Long>()
        byTrack.forEach { (key, list) ->
            val ms = list.sumOf { it.playedMs }
            bpmOf(key)?.takeIf { it > 0 }?.let { bpm ->
                bpmSum += bpm.toDouble() * ms
                bpmWeight += ms
                buckets[BPM_LIMITS.indexOfFirst { bpm < it }.let { if (it < 0) BPM_LIMITS.size else it }] += ms
            }
            keyOf(key)?.let { keys[it] = (keys[it] ?: 0L) + ms }
        }
        return Stats(
            totalMs = listened.sumOf { it.playedMs },
            listens = listened.size,
            tracks = byTrack.size,
            artists = byArtist.size,
            bars = starts.mapIndexed { i, d -> Bar(d, barMs[i]) },
            unit = unit,
            hours = hours,
            topArtists = topArtists,
            topTracks = topTracks,
            topGenres = topGenres,
            artistsWithGenre = withGenre,
            skipped = skipped,
            averageBpm = if (bpmWeight > 0) (bpmSum / bpmWeight).toInt() else null,
            bpmBuckets = BPM_LABELS.mapIndexed { i, label -> label to buckets[i] },
            topKeys = keys.map { Ranked(it.key, it.value, 0) }.sortedByDescending { it.ms }.take(3),
        )
    }

    private const val TOP = 10
    private val BPM_LIMITS = listOf(90, 110, 130, 150)
    private val BPM_LABELS = listOf("< 90", "90–110", "110–130", "130–150", "150+")
}
