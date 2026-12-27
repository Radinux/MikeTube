package app.mikeneko.data

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Une playlist faite à la main (musique ou vidéos). [cover] : la photo choisie comme pochette (fichier de
 * l'appli). [sort] : son tri automatique ([TrackTags.Sort], 2.15.0 ; null : l'ordre choisi à la main).
 * [pinned] (3.1.0) : épinglée, elle reste en tête des listes (sur ce téléphone : pas dans la synchro).
 */
data class Playlist(
    val id: String,
    val name: String,
    val items: List<VideoItem>,
    val cover: String? = null,
    val sort: String? = null,
    val pinned: Boolean = false,
)

/** Les épinglées d'abord, chaque groupe dans son ordre habituel (3.1.0). */
fun List<Playlist>.pinnedFirst(): List<Playlist> = if (none { it.pinned }) this else sortedBy { !it.pinned }

/**
 * Les playlists perso, gardées sur le téléphone (comme les favoris). Deux carnets séparés : celles
 * de la musique ([get]) et celles des vidéos ([videos], dans la Bibliothèque).
 * Un changement à la fois (4.7.0) : la synchro et l'écran écrivent en même temps, et l'un effaçait l'autre.
 */
class Playlists private constructor(context: Context, file: String) {
    private val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
    /** « m » musique, « v » vidéos : dans les clés des suppressions ([Deletions]). */
    private val kind = if (file == "playlists") "m" else "v"
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Playlist>> = _items.asStateFlow()

    fun get(id: String): Playlist? = _items.value.firstOrNull { it.id == id }

    /** Nouvelle playlist (en premier), avec un premier morceau si on en donne un. */
    fun create(name: String, first: VideoItem? = null): Playlist {
        val playlist = Playlist(UUID.randomUUID().toString(), name.trim(), listOfNotNull(first))
        update { listOf(playlist) + it }
        return playlist
    }

    /** Plusieurs nouvelles playlists d'un coup, la dernière en premier (4.7.0) : une seule écriture. */
    fun createAll(lists: List<Pair<String, List<VideoItem>>>): List<Playlist> {
        val created = lists.map { (name, items) -> Playlist(UUID.randomUUID().toString(), name.trim(), items) }
        if (created.isNotEmpty()) update { created.reversed() + it }
        return created
    }

    /**
     * Import : une playlist du même nom reçoit les morceaux qui lui manquent, sinon elle est créée.
     * Renvoie true si quelque chose a changé.
     */
    @Synchronized fun merge(name: String, items: List<VideoItem>): Boolean {
        val existing = _items.value.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
        if (existing == null) {
            val playlist = Playlist(UUID.randomUUID().toString(), name.trim(), items.distinctBy { it.url })
            update { it + playlist }
            return true
        }
        // Une passe, une clé par morceau ([trackKey], 4.1.0) : la synchro comparait chaque morceau reçu à chaque
        // morceau de la playlist, expression régulière comprise, sur le fil de l'écran (~0,7 s de gel à 140 titres)
        val known = existing.items.mapTo(HashSet()) { trackKey(it.url) }
        val fresh = items.filter { known.add(trackKey(it.url)) }
        if (fresh.isNotEmpty()) change(existing.id) { it.copy(items = it.items + fresh) }
        return fresh.isNotEmpty()
    }

    fun rename(id: String, name: String) = change(id) { it.copy(name = name.trim()) }

    /** La photo choisie comme pochette (null : retour à la mosaïque des pochettes des morceaux). */
    fun setCover(id: String, path: String?) = change(id) { it.copy(cover = path) }

    fun delete(id: String) {
        val gone = get(id)
        update { list -> list.filterNot { it.id == id } }
        // La playlist de musique qui joue s'arrête avec elle (3.2.2)
        if (kind == "m" && gone != null) app.mikeneko.player.PlayerHolder.playlistDeleted(gone.items)
        if (kind == "v" && gone != null) app.mikeneko.player.PlayerHolder.videoPlaylistDeleted(gone.items)
    }

    /** Ajoute en tête (2.11.2 : le dernier ajouté en premier). Renvoie false si le morceau y était déjà. */
    @Synchronized fun add(id: String, item: VideoItem): Boolean {
        val playlist = get(id) ?: return false
        if (playlist.items.any { sameTrack(it.url, item.url) }) return false
        change(id) { it.copy(items = listOf(item) + it.items) }
        return true
    }

    fun remove(id: String, index: Int) = change(id) { p ->
        if (index !in p.items.indices) p else p.copy(items = p.items.toMutableList().apply { removeAt(index) })
    }

    /** Épingle (ou désépingle) les playlists [ids] : elles passent en tête des listes (3.1.0). */
    fun setPinned(ids: Set<String>, pinned: Boolean) =
        update(track = false) { list -> list.map { if (it.id in ids) it.copy(pinned = pinned) else it } }

    /** Le tri automatique (null : retour à l'ordre fait à la main). */
    fun setSort(id: String, sort: String?) = change(id) { it.copy(sort = sort) }

    /** Retire le morceau [url] (où qu'il soit : la liste affichée peut être triée autrement). */
    fun removeTrack(id: String, url: String) = change(id) { p -> p.copy(items = p.items.filterNot { it.url == url }) }

    /** Remplace les morceaux (le nouvel ordre après un déplacement, 2.11.13). */
    fun setItems(id: String, items: List<VideoItem>) = change(id) { it.copy(items = items) }

    /**
     * L'ordre de la synchro du compte (4.5.0), avec les morceaux qu'elle apporte et sans ceux qu'elle retire.
     * Déplacée ici depuis la lecture ([from]) : seuls les nouveaux morceaux y entrent, l'ordre d'ici reste. Les
     * morceaux sans clé (fichiers du téléphone) restent après leur voisin.
     */
    fun arrange(id: String, from: List<String>, order: List<String>, added: List<VideoItem>, removed: Set<String>, key: (VideoItem) -> String?) = change(id) { p ->
        fun name(item: VideoItem) = key(item) ?: item.url
        val items = p.items.filter { name(it) !in removed }
        val now = items.map(::name).distinct()
        val pool = LinkedHashMap<String, VideoItem>()
        (items + added).forEach { pool.putIfAbsent(name(it), it) }
        val wanted = order.filter { it in pool }
        val result = if (SyncOrder.changed(now, from)) SyncOrder.merge(now, wanted) else SyncOrder.merge(wanted, now)
        p.copy(items = result.mapNotNull(pool::get))
    }

    /** Les durées retrouvées (4.4.0, [TrackDurations]) : posées sur les morceaux qui n'en avaient pas. */
    fun fillDurations(durations: Map<String, Long>) {
        fun needs(t: VideoItem) = t.durationSec <= 0 && (durations[trackKey(t.url)] ?: 0L) > 0
        if (_items.value.none { p -> p.items.any(::needs) }) return
        update(track = false) { list ->
            list.map { p ->
                if (p.items.none(::needs)) p else p.copy(items = p.items.map { t -> if (needs(t)) t.copy(durationSec = durations.getValue(trackKey(t.url))) else t })
            }
        }
    }

    private fun change(id: String, block: (Playlist) -> Playlist) =
        update { list -> list.map { if (it.id == id) block(it) else it } }

    @Synchronized private fun update(track: Boolean = true, block: (List<Playlist>) -> List<Playlist>) {
        val before = _items.value
        val after = block(before)
        _items.value = after
        save()
        if (track) track(before, after)
        if (kind == "m") {
            // La file lancée depuis une playlist suit ce qu'on en retire (4.6.1)
            val now = after.associateBy { it.id }
            for (p in before) {
                val next = now[p.id] ?: continue
                if (next.items !== p.items) app.mikeneko.player.PlayerHolder.removedFromList(p.items, next.items)
            }
        }
    }

    // ---- les suppressions, pour la synchro (2.23.0, voir Deletions)

    private fun listKey(name: String) = "p:$kind:" + name.trim().lowercase()
    private fun itemKey(name: String, url: String) = "i:$kind:" + name.trim().lowercase() + SEP + Deletions.video(url)
    private fun keys(list: List<Playlist>): Set<String> =
        HashSet<String>().apply { list.forEach { p -> add(listKey(p.name)); p.items.forEach { add(itemKey(p.name, it.url)) } } }

    /**
     * Ce qui a disparu est marqué retiré, ce qui est revenu est marqué remis. Une playlist supprimée (ou
     * renommée : son ancien nom) laisse une seule marque, pas une par morceau.
     */
    private fun track(before: List<Playlist>, after: List<Playlist>) {
        val old = keys(before)
        val new = keys(after)
        if (old == new) return
        val alive = after.mapTo(HashSet()) { listKey(it.name) }
        Deletions.gone((old - new).filter { !it.startsWith("i:") || ("p:" + it.substring(2).substringBefore(SEP)) in alive })
        Deletions.back(new - old)
    }

    /** La synchro : ce qui a été retiré sur un autre appareil est retiré ici aussi (pas dans les playlists [except]). */
    fun dropGone(except: Set<String> = emptySet()) = update(track = false) { list ->
        list.filterNot { it.id !in except && Deletions.isGone(listKey(it.name)) }.map { p ->
            if (p.id in except) return@map p
            val kept = p.items.filterNot { Deletions.isGone(itemKey(p.name, it.url)) }
            if (kept.size == p.items.size) p else p.copy(items = kept)
        }
    }

    /** Ce que la synchro peut reprendre d'une playlist d'un autre appareil : null si elle a été supprimée ici. */
    fun withoutGone(name: String, items: List<VideoItem>): List<VideoItem>? =
        if (Deletions.isGone(listKey(name))) null else items.filterNot { Deletions.isGone(itemKey(name, it.url)) }

    private fun load(): List<Playlist> = runCatching {
        val array = JSONArray(prefs.getString("liste", "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            val tracks = o.getJSONArray("items")
            Playlist(o.getString("id"), o.optString("name"), (0 until tracks.length()).map { trackFromJson(tracks.getJSONObject(it)) }, o.optString("cover").ifEmpty { null }, o.optString("sort").ifEmpty { null }, o.optBoolean("pinned"))
        }
    }.getOrDefault(emptyList())

    private fun save() {
        val array = JSONArray()
        _items.value.forEach { p ->
            val tracks = JSONArray()
            p.items.forEach { tracks.put(it.toTrackJson()) }
            array.put(JSONObject().put("id", p.id).put("name", p.name).put("items", tracks).put("cover", p.cover ?: "").put("sort", p.sort ?: "").put("pinned", p.pinned))
        }
        prefs.edit().putString("liste", array.toString()).apply()
    }

    companion object {
        private const val SEP = "\u0001"
        @Volatile private var instance: Playlists? = null
        @Volatile private var videoInstance: Playlists? = null

        /** Les playlists de la musique. */
        fun get(context: Context): Playlists =
            instance ?: synchronized(this) { instance ?: Playlists(context.applicationContext, "playlists").also { instance = it } }

        /** Les playlists de vidéos (Bibliothèque). */
        fun videos(context: Context): Playlists =
            videoInstance ?: synchronized(this) { videoInstance ?: Playlists(context.applicationContext, "playlists_videos").also { videoInstance = it } }
    }
}

internal fun VideoItem.toTrackJson(): JSONObject = JSONObject()
    .put("url", url).put("title", title).put("channel", channel)
    .put("thumbnail", thumbnail ?: "").put("live", isLive).put("duration", durationSec).put("short", isShort)
    .apply {
        // Les infos de YouTube Music (4.0.0), seulement quand on les a
        album?.let { put("album", it) }
        artistId?.let { put("artistId", it) }
        albumId?.let { put("albumId", it) }
        musicType?.let { put("musicType", it) }
    }

internal fun trackFromJson(o: JSONObject) = VideoItem(
    url = o.getString("url"),
    title = o.optString("title"),
    channel = o.optString("channel"),
    thumbnail = o.optString("thumbnail").ifEmpty { null },
    isLive = o.optBoolean("live"),
    durationSec = o.optLong("duration", -1),
    isShort = o.optBoolean("short"),
    album = o.optString("album").ifEmpty { null },
    artistId = o.optString("artistId").ifEmpty { null },
    albumId = o.optString("albumId").ifEmpty { null },
    musicType = o.optString("musicType").ifEmpty { null },
)
