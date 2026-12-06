package app.mikeneko.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Une pochette à afficher : son adresse, et la clé sous laquelle Coil la garde (mémoire et disque).
 * Même clé = même image partout (liste, capsule, lecteur, couleur du fond), même si l'adresse diffère
 * un peu d'un endroit à l'autre. Chargée par `ui/components/ArtworkFetcher.kt`.
 */
data class Artwork(val url: String, val key: String)

/**
 * La pochette d'un morceau (4.0.0) : celle de **son album** sur YouTube Music (`MPREb_…`) dès qu'on la
 * connaît, en carré 544 px. Avant, la même chanson avait l'image du résultat de recherche dans la liste
 * (souvent une image de clip en 16:9), une autre taille dans la capsule, et la vignette de la vidéo YouTube
 * dans le lecteur.
 *
 * Les pochettes d'album apprises (recherche d'albums, page d'album, page d'artiste, morceaux officiels
 * ATV) sont gardées sur le téléphone. Pour un morceau dont l'album est connu mais pas encore sa pochette,
 * [want] la demande à YouTube Music (une page d'album à la fois, sans rafale).
 */
object AlbumArt {
    /** La taille demandée aux serveurs d'images de YouTube Music : 544 × 544, recadrée au carré. */
    private const val SQUARE = "=w544-h544-l90-rj"
    private const val MAX = 4_000
    private val GOOGLE = Regex("^https?://[^/]*(googleusercontent\\.com|ggpht\\.com)/")

    private val _covers = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Les pochettes connues, par identifiant d'album. */
    val covers: StateFlow<Map<String, String>> = _covers.asStateFlow()

    private var prefs: SharedPreferences? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saving: Job? = null
    private val asking = Mutex()
    /** Les albums déjà demandés pendant cette session (trouvés ou non) : pas deux fois. */
    private val asked = ConcurrentHashMap.newKeySet<String>()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("pochettes_albums", Context.MODE_PRIVATE)
        prefs = p
        scope.launch {
            val loaded = runCatching {
                val json = JSONObject(p.getString("pochettes", null) ?: return@runCatching emptyMap())
                json.keys().asSequence().associateWith { json.getString(it) }
            }.getOrDefault(emptyMap())
            _covers.value = loaded + _covers.value
        }
    }

    /** Une image des serveurs de YouTube Music (pochettes, photos) : on peut en demander la taille. */
    fun isGoogleImage(url: String?): Boolean = url != null && GOOGLE.containsMatchIn(url)

    /** Une pochette des serveurs de YouTube Music en carré 544 px ; une autre adresse reste telle quelle. */
    fun square(url: String): String = if (isGoogleImage(url)) url.substringBefore('=') + SQUARE else url

    /**
     * Retient la pochette de l'album [albumId]. [sure] : elle vient de l'album lui-même (recherche
     * d'albums, sa page) et remplace ce qu'on avait ; sinon (image d'un morceau officiel), elle ne sert
     * que tant qu'on n'a rien de mieux.
     */
    fun learn(albumId: String?, url: String?, sure: Boolean = true) {
        if (albumId == null || !isGoogleImage(url)) return
        val cover = square(url!!)
        val now = _covers.value
        if (now[albumId] == cover || (!sure && albumId in now)) return
        _covers.value = (now - albumId) + (albumId to cover)
        save()
    }

    fun coverOf(albumId: String?): String? = albumId?.let { _covers.value[it] }

    /**
     * La pochette à afficher pour [url] (l'image connue d'un morceau ou d'un album), avec sa clé de cache :
     * - l'album a une pochette connue → elle, clé `album:<MPREb_…>` ;
     * - une image de YouTube Music avec un album → c'est sa pochette, même clé ;
     * - sinon l'image du morceau, clé `video:<id>` (ou l'adresse, sans identifiant).
     */
    fun of(url: String?, albumId: String?, videoId: String?): Artwork? {
        coverOf(albumId)?.let { return Artwork(it, "album:$albumId") }
        val u = url?.ifBlank { null } ?: return null
        val shown = square(u)
        if (albumId != null && isGoogleImage(u)) return Artwork(shown, "album:$albumId")
        return Artwork(shown, videoId?.let { "video:$it" } ?: shown)
    }

    fun of(track: VideoItem): Artwork? =
        of(track.thumbnail, track.albumId, if (LocalMusic.isLocal(track.url)) null else videoIdOf(track.url))

    fun of(album: MusicCollection): Artwork? = of(album.thumbnail, album.albumId, null)

    /** L'adresse de la pochette d'un morceau (lecteur, notification, sauvegardes). */
    fun urlOf(track: VideoItem): String? = of(track)?.url ?: track.thumbnail

    /**
     * La pochette de cet album n'est pas connue : on la demande à YouTube Music, sa page d'album (une
     * page à la fois, une courte pause entre deux, une seule demande par album et par session).
     */
    fun want(albumId: String?) {
        if (albumId == null || coverOf(albumId) != null || !asked.add(albumId)) return
        scope.launch {
            asking.withLock {
                if (coverOf(albumId) == null) runCatching { YTMusic.album(albumId) } // la page apprend sa pochette
                delay(250)
            }
        }
    }

    private fun save() {
        val p = prefs ?: return
        saving?.cancel()
        saving = scope.launch {
            delay(1_500) // plusieurs pochettes apprises d'un coup : une seule écriture
            val all = _covers.value
            val kept = if (all.size > MAX) all.entries.drop(all.size - MAX).associate { it.key to it.value } else all
            if (kept.size != all.size) _covers.value = kept
            p.edit().putString("pochettes", JSONObject(kept).toString()).apply()
        }
    }
}
