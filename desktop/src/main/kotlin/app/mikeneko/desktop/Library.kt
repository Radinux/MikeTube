package app.mikeneko.desktop

import app.mikeneko.data.VideoItem
import app.mikeneko.data.sameTrack
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Les Favoris et les playlists, dans `~/.local/share/MikeTune/library.json`. Une sauvegarde `.mikeneko` faite sur le
 * téléphone (Réglages → Sauvegarde) s'importe : ses playlists musique et ses Favoris.
 */
object Library {
    data class Playlist(val id: String, val name: String, val items: List<VideoItem>)

    // (miketune.data : un autre dossier, pour --snapshot)
    private val dir = System.getProperty("miketune.data")?.let(::File)
        ?: File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.local/share"), "MikeTune")
    private val file = File(dir, "library.json")

    private val _favorites = MutableStateFlow<List<VideoItem>>(emptyList())
    val favorites: StateFlow<List<VideoItem>> = _favorites.asStateFlow()
    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    fun load() {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        _favorites.value = videos(o.optJSONArray("favorites"))
        _playlists.value = objects(o.optJSONArray("playlists")).map { Playlist(it.optString("id"), it.optString("name"), videos(it.optJSONArray("items"))) }
    }

    fun isFavorite(item: VideoItem) = _favorites.value.any { sameTrack(it.url, item.url) }

    /** Ajoute en tête ou retire ; vrai si le morceau est maintenant dans les Favoris. */
    fun toggleFavorite(item: VideoItem): Boolean {
        val added = !isFavorite(item)
        _favorites.value = if (added) listOf(item) + _favorites.value else _favorites.value.filterNot { sameTrack(it.url, item.url) }
        save()
        return added
    }

    fun createPlaylist(name: String, first: VideoItem? = null): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim(), listOfNotNull(first))
        _playlists.value = listOf(p) + _playlists.value
        save()
        return p
    }

    /** Ajoute en tête (le dernier ajouté en premier) ; faux s'il y était déjà. */
    fun addTo(id: String, item: VideoItem): Boolean {
        val p = _playlists.value.firstOrNull { it.id == id } ?: return false
        if (p.items.any { sameTrack(it.url, item.url) }) return false
        change(id) { it.copy(items = listOf(item) + it.items) }
        return true
    }

    fun removeFrom(id: String, item: VideoItem) = change(id) { p -> p.copy(items = p.items.filterNot { it.url == item.url }) }

    fun rename(id: String, name: String) = change(id) { it.copy(name = name.trim()) }

    fun delete(id: String) {
        _playlists.value = _playlists.value.filterNot { it.id == id }
        save()
    }

    private fun change(id: String, block: (Playlist) -> Playlist) {
        _playlists.value = _playlists.value.map { if (it.id == id) block(it) else it }
        save()
    }

    /**
     * Importe une sauvegarde `.mikeneko` : les playlists musique (fusionnées par nom) et les Favoris. Renvoie le
     * nombre de morceaux ajoutés, ou null si le fichier n'en est pas une.
     */
    fun import(bytes: ByteArray): Int? {
        val data = backupData(bytes) ?: return null
        var added = 0
        val favorites = videos(data.optJSONArray("favorites")).filterNot(::isFavorite)
        _favorites.value = _favorites.value + favorites
        added += favorites.size
        val lists = _playlists.value.toMutableList()
        objects(data.optJSONArray("musicPlaylists")).forEach { p ->
            val name = p.optString("name").ifBlank { return@forEach }
            val items = videos(p.optJSONArray("items"))
            val i = lists.indexOfFirst { it.name.equals(name, ignoreCase = true) }
            if (i < 0) {
                lists += Playlist(UUID.randomUUID().toString(), name, items)
                added += items.size
            } else {
                val fresh = items.filterNot { t -> lists[i].items.any { sameTrack(it.url, t.url) } }
                lists[i] = lists[i].copy(items = lists[i].items + fresh)
                added += fresh.size
            }
        }
        _playlists.value = lists
        save()
        return added
    }

    /** Le `data.json` d'une archive `.mikeneko` (voir BackupFile.kt de l'appli). */
    internal fun backupData(bytes: ByteArray): JSONObject? = runCatching {
        var manifest: JSONObject? = null
        var data: JSONObject? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                when (entry.name) {
                    "manifest.json" -> manifest = JSONObject(zip.readBytes().decodeToString())
                    "data.json" -> data = JSONObject(zip.readBytes().decodeToString())
                }
            }
        }
        data.takeIf { manifest?.optString("format") == "mikeneko-backup" }
    }.getOrNull()

    private fun save() {
        val o = JSONObject()
            .put("favorites", JSONArray(_favorites.value.map(::json)))
            .put("playlists", JSONArray(_playlists.value.map { p -> JSONObject().put("id", p.id).put("name", p.name).put("items", JSONArray(p.items.map(::json))) }))
        dir.mkdirs()
        val tmp = File(dir, "library.json.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }

    private fun json(v: VideoItem) = JSONObject().put("url", v.url).put("title", v.title).put("channel", v.channel)
        .put("thumbnail", v.thumbnail).put("duration", v.durationSec).put("album", v.album)
        .put("artistId", v.artistId).put("albumId", v.albumId).put("musicType", v.musicType)

    private fun objects(a: JSONArray?): List<JSONObject> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }

    internal fun videos(a: JSONArray?): List<VideoItem> = objects(a).mapNotNull { v ->
        fun str(key: String) = v.optString(key).takeIf { v.has(key) && !v.isNull(key) && it.isNotEmpty() }
        val url = str("url") ?: return@mapNotNull null
        VideoItem(
            url = url,
            title = str("title").orEmpty(),
            channel = str("channel").orEmpty(),
            thumbnail = str("thumbnail") ?: app.mikeneko.data.videoIdOf(url)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
            durationSec = v.optLong("duration", -1),
            album = str("album"),
            artistId = str("artistId"),
            albumId = str("albumId"),
            musicType = str("musicType"),
        )
    }
}
