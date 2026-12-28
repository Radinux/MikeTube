package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * « Récemment écoutés » (onglet Musique) : les derniers morceaux et directs joués en audio, le plus
 * récent en premier, sans doublon. Gardé sur le téléphone, séparé de l'historique des vidéos.
 */
class MusicHistory private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("musique_recente", Context.MODE_PRIVATE)
    /** Quand chaque morceau (par adresse) a été joué (4.10.0). */
    private val playedAt = HashMap<String, Long>()
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<VideoItem>> = _items.asStateFlow()

    @Synchronized
    fun add(item: VideoItem) {
        playedAt[item.url] = System.currentTimeMillis()
        save(listOf(item) + _items.value.filterNot { sameTrack(it.url, item.url) })
    }

    /** L'heure de chaque morceau, par identifiant YouTube. */
    @Synchronized
    fun times(): Map<String, Long> = _items.value.mapNotNull { item -> videoIdOf(item.url)?.let { it to (playedAt[item.url] ?: 0L) } }.toMap()

    /** Des morceaux joués sur les autres appareils du compte se rangent à leur place. */
    @Synchronized
    fun merge(songs: List<Pair<VideoItem, Long>>) {
        if (songs.isEmpty()) return
        val list = _items.value.toMutableList()
        songs.forEach { (song, at) ->
            val here = list.firstOrNull { sameTrack(it.url, song.url) } ?: song.also { list += it }
            playedAt[here.url] = maxOf(at, playedAt[here.url] ?: 0L)
        }
        save(list.sortedByDescending { playedAt[it.url] ?: 0L })
    }

    private fun save(list: List<VideoItem>) {
        val kept = list.take(MAX)
        playedAt.keys.retainAll(kept.mapTo(HashSet()) { it.url })
        _items.value = kept
        val array = JSONArray()
        kept.forEach { array.put(it.toTrackJson().put("at", playedAt[it.url] ?: 0L)) }
        prefs.edit().putString("liste", array.toString()).apply()
    }

    private fun load(): List<VideoItem> = runCatching {
        val array = JSONArray(prefs.getString("liste", "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            // (noté avant la 4.10.0, sans heure : un numéro qui garde l'ordre, plus vieux que toute heure)
            trackFromJson(o).also { playedAt[it.url] = o.optLong("at", (MAX - i).toLong()) }
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val MAX = 30

        @Volatile private var instance: MusicHistory? = null
        fun get(context: Context): MusicHistory =
            instance ?: synchronized(this) { instance ?: MusicHistory(context.applicationContext).also { instance = it } }
    }
}
