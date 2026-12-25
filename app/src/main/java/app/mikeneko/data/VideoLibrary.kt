package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * La Bibliothèque sans compte : « À regarder plus tard », « Vidéos J'aime » et « Tes shorts » (2.3.0,
 * à part des vidéos), gardées sur le téléphone (la plus récente en premier). Les playlists de vidéos
 * sont dans [Playlists.videos].
 */
class VideoLibrary private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("bibliotheque", Context.MODE_PRIVATE)

    private val _later = MutableStateFlow(load("plus_tard"))
    val later: StateFlow<List<VideoItem>> = _later.asStateFlow()

    private val _liked = MutableStateFlow(load("jaime"))
    val liked: StateFlow<List<VideoItem>> = _liked.asStateFlow()

    /** Les shorts gardés (bouton « Garder » du lecteur Shorts). */
    private val _shorts = MutableStateFlow(load("shorts").map { it.copy(isShort = true) })
    val shorts: StateFlow<List<VideoItem>> = _shorts.asStateFlow()

    /** Ajoute (en premier) ou retire. Renvoie true si la vidéo est maintenant dans la liste. */
    fun toggleLater(video: VideoItem): Boolean = toggle(_later, "plus_tard", video)
    fun toggleLiked(video: VideoItem): Boolean = toggle(_liked, "jaime", video).also { on -> noteHand(video.url, on) }
    fun toggleShort(video: VideoItem): Boolean = toggle(_shorts, "shorts", video.copy(isShort = true))

    /** Import : ajoute à la fin ce qui manque. Renvoie le nombre ajouté. */
    fun addLater(list: List<VideoItem>) = addMissing(_later, "plus_tard", list)
    fun addLiked(list: List<VideoItem>) = addMissing(_liked, "jaime", list)
    fun addShorts(list: List<VideoItem>) = addMissing(_shorts, "shorts", list.map { it.copy(isShort = true) })

    @Synchronized private fun addMissing(flow: MutableStateFlow<List<VideoItem>>, key: String, list: List<VideoItem>): Int {
        // Une passe (4.1.0) : avant, chaque vidéo reçue était comparée à toute la liste
        val known = flow.value.mapTo(HashSet()) { trackKey(it.url) }
        val fresh = list.filter { known.add(trackKey(it.url)) }
        if (fresh.isNotEmpty()) {
            flow.value = flow.value + fresh
            save(key, flow.value)
            Deletions.back(fresh.map { markKey(key, it.url) })
        }
        return fresh.size
    }

    fun removeLater(url: String) = remove(_later, "plus_tard", url)
    fun removeLiked(url: String) = remove(_liked, "jaime", url)
    fun removeShort(url: String) = remove(_shorts, "shorts", url)

    @Synchronized private fun toggle(flow: MutableStateFlow<List<VideoItem>>, key: String, video: VideoItem): Boolean {
        val there = flow.value.any { sameTrack(it.url, video.url) }
        flow.value = if (there) flow.value.filterNot { sameTrack(it.url, video.url) } else listOf(video) + flow.value
        save(key, flow.value)
        if (there) Deletions.gone(markKey(key, video.url)) else Deletions.back(markKey(key, video.url))
        return !there
    }

    @Synchronized private fun remove(flow: MutableStateFlow<List<VideoItem>>, key: String, url: String) {
        flow.value = flow.value.filterNot { sameTrack(it.url, url) }
        save(key, flow.value)
        Deletions.gone(markKey(key, url))
    }

    /** Les vidéos aimées à la main dans MikeTube (4.4.1) : la synchro ne les prend jamais pour des morceaux de MikeTune. */
    val likedByHand: Set<String> get() = prefs.getStringSet("jaime_main", null).orEmpty()

    @Synchronized private fun noteHand(url: String, on: Boolean) {
        val id = videoIdOf(url) ?: return
        prefs.edit().putStringSet("jaime_main", if (on) likedByHand + id else likedByHand - id).apply()
    }

    /**
     * Sort des « J'aime » des vidéos qui n'avaient rien à y faire (4.4.1). Sans marque de suppression : un autre appareil
     * la prendrait pour un « J'aime » retiré, et l'enlèverait du compte (donc des favoris de MikeTune).
     */
    @Synchronized fun dropLiked(ids: Set<String>) {
        _liked.value = _liked.value.filterNot { videoIdOf(it.url) in ids }
        save("jaime", _liked.value)
    }

    // ---- les suppressions, pour la synchro (2.23.0, voir Deletions)
    private fun markKey(list: String, url: String) = when (list) { "plus_tard" -> "l:"; "jaime" -> "k:"; else -> "h:" } + Deletions.video(url)
    fun laterKey(url: String) = markKey("plus_tard", url)
    fun likedKey(url: String) = markKey("jaime", url)
    fun shortKey(url: String) = markKey("shorts", url)

    /** La synchro : ce qui a été retiré sur un autre appareil est retiré ici aussi. */
    @Synchronized fun dropGone() {
        for ((flow, list) in listOf(_later to "plus_tard", _liked to "jaime", _shorts to "shorts")) {
            val kept = flow.value.filterNot { Deletions.isGone(markKey(list, it.url)) }
            if (kept.size != flow.value.size) {
                flow.value = kept
                save(list, kept)
            }
        }
    }

    private fun load(key: String): List<VideoItem> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        (0 until array.length()).map { trackFromJson(array.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun save(key: String, list: List<VideoItem>) {
        val array = JSONArray()
        list.forEach { array.put(it.toTrackJson()) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    companion object {
        @Volatile private var instance: VideoLibrary? = null
        fun get(context: Context): VideoLibrary =
            instance ?: synchronized(this) { instance ?: VideoLibrary(context.applicationContext).also { instance = it } }
    }
}

/** La miniature d'une vidéo d'après son identifiant (pour l'historique, qui ne la garde pas). */
fun thumbnailFor(url: String): String? = videoIdOf(url)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
