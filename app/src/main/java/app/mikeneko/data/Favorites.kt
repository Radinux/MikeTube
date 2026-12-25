package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Les radios en favori (le cœur du grand lecteur), gardées sur le téléphone. */
class Favorites private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("favoris", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<VideoItem>> = _items.asStateFlow()

    fun contains(url: String) = _items.value.any { it.url == url }

    /** Ajoute (en premier) ou retire. Renvoie true si c'est maintenant en favori. */
    @Synchronized fun toggle(item: VideoItem): Boolean {
        val added = !contains(item.url)
        val before = _items.value
        _items.value = if (added) listOf(item) + _items.value else _items.value.filterNot { it.url == item.url }
        save()
        if (added) Deletions.back(key(item.url)) else Deletions.gone(key(item.url))
        if (!added) app.mikeneko.player.PlayerHolder.removedFromList(before, _items.value) // la file lancée depuis les favoris suit (4.6.1)
        return added
    }

    /** Import : ajoute à la fin ce qui manque (en tête avec [atTop] : la synchro du compte). Renvoie le nombre ajouté. */
    @Synchronized fun addAll(list: List<VideoItem>, atTop: Boolean = false): Int {
        val known = _items.value.mapTo(HashSet()) { it.url }
        val fresh = list.filter { known.add(it.url) }
        if (fresh.isNotEmpty()) {
            _items.value = if (atTop) fresh + _items.value else _items.value + fresh
            save()
            Deletions.back(fresh.map { key(it.url) })
        }
        return fresh.size
    }

    /** Retire d'un coup ceux que [gone] désigne (la synchro du compte, 4.7.0). */
    @Synchronized fun removeAll(gone: (VideoItem) -> Boolean) {
        val before = _items.value
        val (out, kept) = before.partition(gone)
        if (out.isEmpty()) return
        _items.value = kept
        save()
        Deletions.gone(out.map { key(it.url) })
        app.mikeneko.player.PlayerHolder.removedFromList(before, kept)
    }

    /** Les durées retrouvées (4.4.0, [TrackDurations]) : posées sur les morceaux qui n'en avaient pas. */
    @Synchronized fun fillDurations(durations: Map<String, Long>) {
        fun needs(t: VideoItem) = t.durationSec <= 0 && (durations[trackKey(t.url)] ?: 0L) > 0
        if (_items.value.none(::needs)) return
        _items.value = _items.value.map { t -> if (needs(t)) t.copy(durationSec = durations.getValue(trackKey(t.url))) else t }
        save()
    }

    // ---- les suppressions, pour la synchro (2.23.0, voir Deletions)
    fun key(url: String) = "f:" + Deletions.video(url)

    /** La synchro : ce qui a été retiré sur un autre appareil est retiré ici aussi. */
    @Synchronized fun dropGone() {
        val kept = _items.value.filterNot { Deletions.isGone(key(it.url)) }
        val before = _items.value
        if (kept.size == before.size) return
        _items.value = kept
        save()
        app.mikeneko.player.PlayerHolder.removedFromList(before, kept)
    }

    private fun load(): List<VideoItem> = runCatching {
        val array = JSONArray(prefs.getString("liste", "[]"))
        (0 until array.length()).map { i ->
            trackFromJson(array.getJSONObject(i))
        }
    }.getOrDefault(emptyList())

    private fun save() {
        val array = JSONArray()
        _items.value.forEach {
            array.put(it.toTrackJson())
        }
        prefs.edit().putString("liste", array.toString()).apply()
    }

    companion object {
        /**
         * La playlist « Favoris » (3.8.0) : les favoris montrés comme une playlist, créée d'office et qu'on
         * ne peut pas supprimer. Cet identifiant réservé sert à sa page et à son téléchargement hors ligne.
         */
        const val PLAYLIST_ID = "favoris"

        @Volatile private var instance: Favorites? = null
        fun get(context: Context): Favorites =
            instance ?: synchronized(this) { instance ?: Favorites(context.applicationContext).also { instance = it } }
    }
}
