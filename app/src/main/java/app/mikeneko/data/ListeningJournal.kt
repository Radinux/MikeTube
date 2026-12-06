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
 */
class ListeningJournal private constructor(private val file: File) {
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
    ) {
        fun toItem() = VideoItem(url, title, artist, thumbnail, durationSec = durationSec)
    }

    enum class Outcome { Complete, Partial, Skip, Ignored }

    private val entries = LinkedHashMap<String, Entry>()

    /** Monte à chaque écoute notée. */
    @Volatile var version = 0
        private set

    /** Note une écoute : [playedMs] vraiment joués (pauses exclues) d'un morceau de [durationMs] (≤ 0 : inconnue). */
    @Synchronized
    fun record(item: VideoItem, playedMs: Long, durationMs: Long, at: Long = System.currentTimeMillis()): Outcome {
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
        )
        // Le plus ancien part en premier (l'ordre d'insertion suit la dernière écoute)
        while (entries.size > MAX) entries.remove(entries.keys.first())
        version++
        save()
        return outcome
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.values.toList()

    private fun save() = runCatching {
        val array = JSONArray()
        entries.values.forEach { e ->
            array.put(
                JSONObject()
                    .put("k", e.key).put("u", e.url).put("t", e.title).put("a", e.artist).put("i", e.thumbnail ?: "")
                    .put("d", e.durationSec).put("p", e.plays).put("h", e.partials).put("s", e.skips).put("l", e.last),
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
                o.optLong("d", -1), o.optInt("p"), o.optInt("h"), o.optInt("s"), o.optLong("l"),
            )
            entries[e.key] = e
        }
    }

    companion object {
        const val MAX = 3000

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
                            journal.record(item, playedMs = 60_000, durationMs = 60_000, at = now - (30 - i) * 60_000L)
                        }
                    } else {
                        journal.load()
                    }
                    instance = journal
                }
            }
        }
    }
}
