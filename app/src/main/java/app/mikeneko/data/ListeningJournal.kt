package app.mikeneko.data

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Le journal d'écoute (4.2.0) : pour chaque morceau joué en audio, combien de fois il a été écouté
 * jusqu'au bout, à moitié, ou zappé, et quand. Les suggestions de la Musique (« Pour toi », mix,
 * Redécouvertes) s'en servent pour savoir ce que tu aimes vraiment, au lieu des 30 derniers morceaux
 * seulement. Gardé sur le téléphone (`files/ecoute.json`), [MAX] morceaux au plus.
 *
 * Chaque écoute est aussi ajoutée à `files/ecoute.log` (une ligne : heure, morceau, temps écouté, résultat),
 * pour les statistiques (temps par semaine, heures de la journée, préférés sur une période) : [events].
 */
class ListeningJournal private constructor(private val file: File) {
    private val log = File(file.parentFile, "ecoute.log")

    data class Entry(
        /** [trackKey] : l'identifiant YouTube, ou l'adresse d'un fichier. */
        val key: String,
        val url: String,
        val title: String,
        val artist: String,
        val thumbnail: String?,
        val durationSec: Long = -1,
        /** Écouté jusqu'au bout (ou presque). */
        val plays: Int = 0,
        /** Écouté en partie. */
        val partials: Int = 0,
        /** Zappé dans les premières secondes. */
        val skips: Int = 0,
        /** La dernière écoute (ms). */
        val last: Long = 0,
        /** Le temps écouté en tout (ms). */
        val totalMs: Long = 0,
    ) {
        fun toItem() = VideoItem(url, title, artist, thumbnail, durationSec = durationSec)
    }

    enum class Outcome(val code: Char) { Complete('c'), Partial('p'), Skip('s'), Ignored('i') }

    /** Une écoute du journal : quand, quel morceau ([trackKey]), combien de temps ; [auto] : amené par le mix automatique (4.16.0), pas choisi. */
    class Event(val at: Long, val key: String, val playedMs: Long, val outcome: Outcome, val auto: Boolean = false)

    private val entries = LinkedHashMap<String, Entry>()

    /** Monte à chaque écoute notée. */
    @Volatile var version = 0
        private set

    /** Note une écoute : [playedMs] vraiment joués (pauses exclues) d'un morceau de [durationMs] (≤ 0 : inconnue). */
    @Synchronized
    fun record(item: VideoItem, playedMs: Long, durationMs: Long, at: Long = System.currentTimeMillis(), auto: Boolean = false): Outcome {
        if (item.isLive) return Outcome.Ignored
        val outcome = outcome(playedMs, durationMs)
        if (outcome == Outcome.Ignored) return outcome
        val key = trackKey(item.url)
        val old = entries.remove(key) ?: Entry(key, item.url, item.title, cleanArtist(item.channel), item.thumbnail)
        entries[key] = old.copy(
            title = item.title.ifBlank { old.title },
            artist = cleanArtist(item.channel).ifBlank { old.artist },
            thumbnail = item.thumbnail ?: old.thumbnail,
            durationSec = if (durationMs > 0) durationMs / 1000 else old.durationSec,
            plays = old.plays + if (outcome == Outcome.Complete) 1 else 0,
            partials = old.partials + if (outcome == Outcome.Partial) 1 else 0,
            skips = old.skips + if (outcome == Outcome.Skip) 1 else 0,
            last = at,
            totalMs = old.totalMs + playedMs,
        )
        // Le plus ancien part en premier (l'ordre d'insertion suit la dernière écoute)
        while (entries.size > MAX) entries.remove(entries.keys.first())
        version++
        save()
        runCatching {
            log.appendText("$at;$key;$playedMs;${outcome.code}${if (auto) ";a" else ""}\n")
            // Au-delà de MAX_EVENTS écoutes, on garde les plus récentes
            if (log.length() > MAX_LOG_BYTES) {
                val lines = log.readLines()
                log.writeText(lines.takeLast(MAX_EVENTS).joinToString("\n", postfix = "\n"))
            }
        }
        return outcome
    }

    /** Toutes les écoutes notées depuis [since] (ms), de la plus ancienne à la plus récente. Lit le fichier : hors du fil de l'écran. */
    fun events(since: Long = 0): List<Event> = runCatching {
        log.readLines().mapNotNull { line ->
            val parts = line.split(';')
            if (parts.size < 4) return@mapNotNull null
            val at = parts[0].toLongOrNull() ?: return@mapNotNull null
            if (at < since) return@mapNotNull null
            Event(at, parts[1], parts[2].toLongOrNull() ?: 0, Outcome.entries.firstOrNull { it.code == parts[3].firstOrNull() } ?: Outcome.Partial, auto = parts.getOrNull(4) == "a")
        }
    }.getOrDefault(emptyList())

    /** Un morceau de « Récemment écoutés », au premier lancement : une écoute, sans temps ni ligne de statistiques. */
    @Synchronized
    private fun seed(item: VideoItem, at: Long) {
        if (item.isLive) return
        val key = trackKey(item.url)
        entries[key] = Entry(key, item.url, item.title, cleanArtist(item.channel), item.thumbnail, item.durationSec, plays = 1, last = at)
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.values.toList()

    private fun save() = runCatching {
        val array = JSONArray()
        entries.values.forEach { e ->
            array.put(
                JSONObject()
                    .put("k", e.key).put("u", e.url).put("t", e.title).put("a", e.artist).put("i", e.thumbnail ?: "")
                    .put("d", e.durationSec).put("p", e.plays).put("h", e.partials).put("s", e.skips).put("l", e.last).put("m", e.totalMs),
            )
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(array.toString())
        tmp.renameTo(file)
    }

    private fun load() = runCatching {
        val array = JSONArray(file.readText())
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            val e = Entry(
                o.getString("k"), o.getString("u"), o.optString("t"), o.optString("a"), o.optString("i").ifEmpty { null },
                o.optLong("d", -1), o.optInt("p"), o.optInt("h"), o.optInt("s"), o.optLong("l"), o.optLong("m"),
            )
            entries[e.key] = e
        }
    }

    companion object {
        const val MAX = 3000
        private const val MAX_EVENTS = 100_000
        private const val MAX_LOG_BYTES = 6_000_000L

        /** Ce que vaut une écoute. Moins d'une seconde : rien (un morceau passé en vitesse, une erreur). */
        fun outcome(playedMs: Long, durationMs: Long): Outcome = when {
            playedMs < 1_000 -> Outcome.Ignored
            durationMs > 0 && (playedMs >= durationMs * 0.8 || (durationMs >= 60_000 && durationMs - playedMs <= 20_000)) -> Outcome.Complete
            durationMs <= 0 && playedMs >= 120_000 -> Outcome.Complete
            playedMs < 30_000 && (durationMs <= 0 || playedMs < durationMs / 2) -> Outcome.Skip
            else -> Outcome.Partial
        }

        @Volatile private var instance: ListeningJournal? = null

        /** Lit le fichier : à appeler hors du fil de l'écran la première fois. */
        fun get(context: Context): ListeningJournal = instance ?: synchronized(this) {
            instance ?: run {
                val file = File(context.applicationContext.filesDir, "ecoute.json")
                val fresh = !file.exists()
                ListeningJournal(file).also { journal ->
                    if (fresh) {
                        // Premier lancement avec le journal : « Récemment écoutés » sert de point de départ
                        val now = System.currentTimeMillis()
                        MusicHistory.get(context).items.value.asReversed().forEachIndexed { i, item ->
                            journal.seed(item, at = now - (30 - i) * 60_000L)
                        }
                        journal.save()
                    } else {
                        journal.load()
                    }
                    instance = journal
                }
            }
        }
    }
}
