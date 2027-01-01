package app.mikeneko.data

import android.content.Context
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Ce qu'on sait d'un morceau en plus de YouTube (2.15.0) : son tempo ([bpm]), sa tonalité sur la roue
 * Camelot ([camelot], « 8A » = la mineur…) et son [album]. Le tempo et la tonalité viennent de
 * l'analyse du son dans l'appli (player/TrackAnalysis.kt), l'album de la fiche YouTube du morceau.
 */
data class TrackTag(
    val bpm: Int? = null,
    val camelot: String? = null,
    val album: String? = null,
    /** L'analyse du son a été faite (même sans résultat : on ne la refait pas). */
    val analyzed: Boolean = false,
    /** La fiche YouTube a été lue pour l'album (même sans album trouvé). */
    val albumChecked: Boolean = false,
)

/** La clé d'un morceau : son identifiant YouTube, ou l'adresse d'un fichier téléchargé. */
fun trackKey(url: String): String = videoIdOf(url) ?: url

/** Le numéro (1–12) et la lettre (A mineur, B majeur) d'une case de la roue Camelot. */
fun camelotParts(code: String?): Pair<Int, Char>? {
    val c = code?.trim()?.uppercase() ?: return null
    val number = c.dropLast(1).toIntOrNull() ?: return null
    val letter = c.lastOrNull() ?: return null
    return if (number in 1..12 && (letter == 'A' || letter == 'B')) number to letter else null
}

object TrackTags {
    private val _tags = MutableStateFlow<Map<String, TrackTag>>(emptyMap())
    val tags: StateFlow<Map<String, TrackTag>> = _tags.asStateFlow()
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("tags_morceaux", Context.MODE_PRIVATE)

    fun load(context: Context): StateFlow<Map<String, TrackTag>> {
        synchronized(this) {
            if (!loaded) {
                loaded = true
                _tags.value = prefs(context).all.mapNotNull { (key, raw) ->
                    runCatching {
                        val o = JSONObject(raw as String)
                        key to TrackTag(
                            bpm = o.optInt("bpm", 0).takeIf { it > 0 },
                            camelot = o.optString("camelot").ifEmpty { null },
                            album = o.optString("album").ifEmpty { null },
                            analyzed = o.optBoolean("analyse"),
                            albumChecked = o.optBoolean("album_lu"),
                        )
                    }.getOrNull()
                }.toMap()
            }
        }
        return tags
    }

    fun get(context: Context, url: String): TrackTag? = load(context).value[trackKey(url)]

    private fun change(context: Context, url: String, block: (TrackTag) -> TrackTag) {
        load(context)
        val key = trackKey(url)
        val next = block(_tags.value[key] ?: TrackTag())
        synchronized(this) { _tags.value = _tags.value + (key to next) }
        prefs(context).edit().putString(key, json(next)).apply()
    }

    private fun json(tag: TrackTag) = JSONObject()
        .put("bpm", tag.bpm ?: 0)
        .put("camelot", tag.camelot ?: "")
        .put("album", tag.album ?: "")
        .put("analyse", tag.analyzed)
        .put("album_lu", tag.albumChecked)
        .toString()

    /** Le résultat de l'analyse du son (null : pas trouvé, mais c'est fait). */
    fun setAnalysis(context: Context, url: String, bpm: Int?, camelot: String?) =
        change(context, url) { it.copy(bpm = bpm ?: it.bpm, camelot = camelot ?: it.camelot, analyzed = true) }

    /** L'album lu sur la fiche YouTube (null : il n'y en a pas). */
    fun setAlbum(context: Context, url: String, album: String?) =
        change(context, url) { it.copy(album = album?.takeIf { a -> a.isNotBlank() } ?: it.album, albumChecked = true) }

    /** Les albums que YouTube Music a déjà donnés avec les morceaux (4.17.0), en une seule fois. */
    private fun setAlbums(context: Context, albums: Map<String, String>) {
        load(context)
        val edit = prefs(context).edit()
        synchronized(this) {
            val next = HashMap(_tags.value)
            albums.forEach { (key, album) -> next[key] = (next[key] ?: TrackTag()).copy(album = album, albumChecked = true).also { edit.putString(key, json(it)) } }
            _tags.value = next
        }
        edit.apply()
    }

    // ---- L'album des morceaux des playlists, lu doucement en fond ----

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val albumQueue = LinkedHashSet<String>()
    private var albumJob: Job? = null

    /** Les morceaux de [tracks] dont l'album n'a pas encore été cherché : leur fiche est lue, un à la fois. */
    fun fillAlbums(context: Context, tracks: List<VideoItem>) {
        val app = context.applicationContext
        val known = load(app).value
        val (said, wanted) = tracks.filter { !LocalMusic.isLocal(it.url) && known[trackKey(it.url)]?.albumChecked != true }
            .partition { !it.album.isNullOrBlank() }
        // (YouTube Music l'a déjà dit avec le morceau : rien à demander)
        if (said.isNotEmpty()) scope.launch { setAlbums(app, said.associate { trackKey(it.url) to it.album!! }) }
        if (wanted.isEmpty()) return
        synchronized(albumQueue) { wanted.forEach { albumQueue.add(it.url) } }
        if (albumJob?.isActive == true) return
        albumJob = scope.launch {
            while (true) {
                val url = synchronized(albumQueue) { albumQueue.firstOrNull()?.also { albumQueue.remove(it) } } ?: break
                if (get(app, url)?.albumChecked == true) continue
                // YouTube bloque ce réseau : la suite à la prochaine ouverture d'une playlist (4.17.0)
                if (YouTubeRest.active()) {
                    synchronized(albumQueue) { albumQueue.clear() }
                    break
                }
                val album = runCatching {
                    albumNameFrom(YouTubeRepository.stream(url, background = true).description?.content.orEmpty())
                }
                // Une erreur (réseau, YouTube) : on réessaiera la prochaine fois, sans le marquer
                album.onSuccess { setAlbum(app, url, it) }
                // Doucement : une fiche par morceau, et YouTube bloque le réseau vers 300 par heure. Toutes les 4 s
                // (avant 4.17.0), une grande playlist ouverte suffisait à ne plus rien pouvoir lire
                delay(if (album.isSuccess) 30_000 else 60_000)
            }
        }
    }

    // ---- Tri ----

    /** Les tris automatiques d'une playlist ([Playlist.sort]). */
    enum class Sort(val id: String) {
        Title("titre"), Artist("artiste"), Album("album"), Genre("genre"), Bpm("bpm"), Camelot("camelot");

        companion object {
            fun of(id: String?): Sort? = entries.firstOrNull { it.id == id }
        }
    }

    /** [items] rangés selon [sort] (null : l'ordre de la playlist). Ce qui n'est pas encore connu va à la fin. */
    private fun albumOf(v: VideoItem, tag: TrackTag?): String? = v.album ?: tag?.album

    /** [genre] : le rang de la famille de genre de l'artiste (4.2.0, MikeTune), null si inconnue. */
    fun sorted(items: List<VideoItem>, sort: Sort?, tags: Map<String, TrackTag>, genre: (VideoItem) -> Int? = { null }): List<VideoItem> {
        if (sort == null) return items
        val collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
        val byTitle = Comparator<VideoItem> { a, b -> collator.compare(a.title, b.title) }
        val byArtist = Comparator<VideoItem> { a, b -> collator.compare(cleanArtist(a.channel), cleanArtist(b.channel)) }
        fun tag(v: VideoItem) = tags[trackKey(v.url)]
        val comparator: Comparator<VideoItem> = when (sort) {
            Sort.Title -> byTitle
            Sort.Artist -> byArtist.then(byTitle)
            // L'album de YouTube Music d'abord (4.0.0) ; deux albums du même nom restent séparés par leur
            // identifiant (MPREb_…), ou à défaut par l'artiste
            Sort.Album -> compareBy<VideoItem> { albumOf(it, tag(it)) == null }
                .then { a, b -> collator.compare(albumOf(a, tag(a)).orEmpty(), albumOf(b, tag(b)).orEmpty()) }
                .thenBy { it.albumId.orEmpty() }
                .then(byArtist)
            // Par genre (4.2.0), puis par artiste ; les genres pas encore connus à la fin
            Sort.Genre -> compareBy<VideoItem> { genre(it) == null }.thenBy { genre(it) ?: 0 }.then(byArtist).then(byTitle)
            Sort.Bpm -> compareBy<VideoItem> { tag(it)?.bpm == null }.thenBy { tag(it)?.bpm ?: 0 }.then(byTitle)
            // La roue dans l'ordre : 1A, 1B, 2A, 2B… (deux cases voisines s'enchaînent bien), puis le tempo
            Sort.Camelot -> compareBy<VideoItem> { camelotParts(tag(it)?.camelot) == null }
                .thenBy { camelotParts(tag(it)?.camelot)?.first ?: 0 }
                .thenBy { camelotParts(tag(it)?.camelot)?.second ?: 'A' }
                .thenBy { tag(it)?.bpm ?: 0 }
        }
        return items.sortedWith(comparator) // (tri stable : à égalité, l'ordre de la playlist)
    }
}
