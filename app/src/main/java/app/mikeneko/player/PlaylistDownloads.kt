package app.mikeneko.player

import app.mikeneko.data.AlbumArt
import kotlinx.coroutines.flow.drop
import app.mikeneko.settings.AudioQuality
import app.mikeneko.settings.AppSettings
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.SimpleCache
import app.mikeneko.data.NewPipeDownloader
import app.mikeneko.data.Favorites
import app.mikeneko.data.MusicCollection
import app.mikeneko.data.MusicLibrary
import app.mikeneko.data.toTrackJson
import app.mikeneko.data.trackFromJson
import org.json.JSONArray
import org.json.JSONObject
import app.mikeneko.data.Playlists
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.data.YouTubeRest
import app.mikeneko.data.videoIdOf
import app.mikeneko.player.OfflineCache.Store
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Plus un octet reçu : le téléchargement était coincé (compte comme un souci de réseau). */
private class StallException : java.io.IOException("téléchargement coincé")

/**
 * Les playlists perso téléchargées (bouton ⤓ de la playlist), et les albums sauvegardés (4.0.0,
 * id [albumId], musique seulement) : leurs morceaux ou
 * vidéos sont gardés dans l'appli ([OfflineCache], réserves [Store.SavedMusic] / [Store.SavedVideos],
 * jamais effacées d'elles-mêmes) et se lisent sans réseau, sans fichier visible dans le téléphone.
 *
 * Un seul téléchargement à la fois, avec une pause entre deux, pour ménager YouTube. Ce qui a déjà
 * été lu en entier est recopié depuis la sauvegarde de lecture, sans réseau. Un morceau ajouté à une
 * playlist téléchargée se télécharge ; retiré (ou la playlist plus téléchargée), il est effacé.
 *
 * Vérifications et repli (2.11.12) : ce qui compte comme téléchargé est revérifié dans la réserve
 * (une entrée dont les flux ne sont plus entiers est effacée et se retélécharge) ; un échec est
 * réessayé de plus en plus tard (30 s, 2 min, 10 min, 30 min), et tout de suite au retour dans
 * l'appli ; un morceau que YouTube refuse (supprimé, privé, bloqué…) 3 fois de suite, ou qui échoue
 * 5 fois pour une autre raison que le réseau, est marqué [unavailable] : la playlist est alors
 * terminée sans lui (avant, le bouton restait « en cours » pour toujours). Retirer puis remettre le
 * téléchargement de la playlist les réessaie.
 */
@OptIn(UnstableApi::class)
class PlaylistDownloads private constructor(private val audioOnly: Boolean) {
    private val store = if (audioOnly) Store.SavedMusic else Store.SavedVideos
    /** La sauvegarde de lecture du même genre, d'où l'on peut recopier. */
    private val played = if (audioOnly) Store.Music else Store.Videos
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var app: Context? = null

    private val _playlists = MutableStateFlow<Set<String>>(emptySet())
    /** Les playlists à garder hors ligne. */
    val playlists: StateFlow<Set<String>> = _playlists.asStateFlow()

    private val _saved = MutableStateFlow<Set<String>>(emptySet())
    /** Les vidéos (id) entières hors ligne. */
    val saved: StateFlow<Set<String>> = _saved.asStateFlow()

    private val _current = MutableStateFlow<String?>(null)
    /** La vidéo (id) en cours de téléchargement. */
    val current: StateFlow<String?> = _current.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    /** Où en est [current], de 0 à 1 (mis à jour par pas de 2 %, pas à chaque octet). */
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private var worker: Job? = null
    @Volatile private var writer: CacheWriter? = null
    @Volatile private var source: DataSource? = null
    /** Dernier octet reçu : sans rien pendant [STALL_MS], le téléchargement est coincé. */
    @Volatile private var lastProgressAt = 0L
    /** Change quand un téléchargement coincé est abandonné : l'ancien travail, s'il se réveille, s'arrête. */
    @Volatile private var generation = 0
    /** Le morceau de [write] en cours : sa part de la progression (vidéo : l'audio puis l'image). */
    @Volatile private var phase = 0f to 1f
    private val retryAt = ConcurrentHashMap<String, Long>()
    /** Échecs à la suite, par morceau (remis à zéro quand il réussit). */
    private val failures = ConcurrentHashMap<String, Int>()
    /** Le prochain essai des morceaux en attente (le travail, lui, s'arrête en attendant). */
    private var retryJob: Job? = null

    private val _albumTracks = MutableStateFlow<Map<String, List<VideoItem>>>(emptyMap())
    /**
     * Les morceaux des albums téléchargés (id [albumId]), gardés ici : la page de l'album s'ouvre sans
     * réseau, et ce qui est à télécharger ne dépend pas de YouTube Music.
     */
    val albumTracks: StateFlow<Map<String, List<VideoItem>>> = _albumTracks.asStateFlow()

    private val _unavailable = MutableStateFlow<Set<String>>(emptySet())
    /** Les morceaux (id) qui ne peuvent pas être téléchargés : la playlist est terminée sans eux. */
    val unavailable: StateFlow<Set<String>> = _unavailable.asStateFlow()

    private val _working = MutableStateFlow(false)
    /** Un téléchargement tourne en ce moment (sinon : fini, ou en attente d'un nouvel essai). */
    val working: StateFlow<Boolean> = _working.asStateFlow()

    /** Un téléchargement est en cours (l'appli ne se vide pas en arrière-plan). */
    val busy: Boolean get() = worker?.isActive == true

    private fun playlistStore(context: Context) = if (audioOnly) Playlists.get(context) else Playlists.videos(context)

    /** La playlist « Favoris » (3.8.0, musique) : ses morceaux, si elle est à garder hors ligne. */
    private fun favoriteItems(context: Context): List<VideoItem> =
        if (audioOnly && Favorites.PLAYLIST_ID in _playlists.value) Favorites.get(context).items.value else emptyList()

    private fun prefs(context: Context) = context.getSharedPreferences(
        if (audioOnly) "playlists_telechargees_musique" else "playlists_telechargees_videos",
        Context.MODE_PRIVATE,
    )

    private fun init(context: Context) {
        val c = context.applicationContext
        app = c
        _playlists.value = prefs(c).getStringSet("ids", emptySet()).orEmpty().toSet()
        // Ceux d'avant 4.17.0 ont pu être marqués pendant un blocage de YouTube : une deuxième chance, une fois
        if (!prefs(c).getBoolean("indisponibles_revus", false)) prefs(c).edit().remove("indisponibles").putBoolean("indisponibles_revus", true).apply()
        _unavailable.value = prefs(c).getStringSet("indisponibles", emptySet()).orEmpty().toSet()
        if (audioOnly) _albumTracks.value = loadAlbumTracks(c)
        scope.launch {
            _saved.value = OfflineCache.ids(c, store).filter { OfflineCache.entry(c, store, it) != null }.toSet()
            // La qualité des téléchargements change (3.2.0) : les morceaux déjà là se refont
            if (audioOnly) launch { AppSettings.downloadQuality.drop(1).collect { sync() } }
            // Une playlist modifiée (morceau ajouté, retiré, playlist supprimée) : on se met à jour
            if (audioOnly) launch { Favorites.get(c).items.drop(1).collect { sync() } } // un favori ajouté, retiré
            if (audioOnly) launch { MusicLibrary.get(c).albums.drop(1).collect { sync() } } // un album retiré
            playlistStore(c).items.collect { sync() }
        }
    }

    /**
     * Télécharger un album sauvegardé (ou ne plus le garder) : [tracks], ses morceaux tels que la page
     * de l'album les a chargés (avec leur artiste et leur album de YouTube Music).
     */
    fun setAlbumDownloaded(album: MusicCollection, tracks: List<VideoItem>, on: Boolean) {
        val c = app ?: return
        val id = albumId(album.url)
        if (on) updateAlbumTracks(c, id, tracks)
        setDownloaded(id, on)
        if (!on) updateAlbumTracks(c, id, null)
    }

    /** La page d'un album téléchargé a rechargé ses morceaux : la liste gardée suit (morceau ajouté…). */
    fun refreshAlbum(album: MusicCollection, tracks: List<VideoItem>) {
        val c = app ?: return
        val id = albumId(album.url)
        if (id !in _playlists.value || tracks.isEmpty() || _albumTracks.value[id] == tracks) return
        updateAlbumTracks(c, id, tracks)
        scope.launch { sync() }
    }

    private fun updateAlbumTracks(c: Context, id: String, tracks: List<VideoItem>?) {
        _albumTracks.value = if (tracks == null) _albumTracks.value - id else _albumTracks.value + (id to tracks)
        val json = JSONObject()
        _albumTracks.value.forEach { (key, list) -> json.put(key, JSONArray().apply { list.forEach { put(it.toTrackJson()) } }) }
        prefs(c).edit().putString("albums", json.toString()).apply()
    }

    private fun loadAlbumTracks(c: Context): Map<String, List<VideoItem>> = runCatching {
        val json = JSONObject(prefs(c).getString("albums", null) ?: return emptyMap())
        json.keys().asSequence().associateWith { key ->
            val array = json.getJSONArray(key)
            (0 until array.length()).map { trackFromJson(array.getJSONObject(it)) }
        }
    }.getOrDefault(emptyMap())

    fun setDownloaded(id: String, on: Boolean) {
        val c = app ?: return
        _playlists.value = if (on) _playlists.value + id else _playlists.value - id
        prefs(c).edit().putStringSet("ids", _playlists.value).apply()
        if (on) {
            // Remis (ou mis) en téléchargement : tout est réessayé, les indisponibles compris
            val items = when {
                audioOnly && id == Favorites.PLAYLIST_ID -> Favorites.get(c).items.value
                id.startsWith(ALBUM) -> _albumTracks.value[id].orEmpty()
                else -> playlistStore(c).items.value.firstOrNull { it.id == id }?.items.orEmpty()
            }
            val ids = items.mapNotNull { videoIdOf(it.url) }.toSet()
            ids.forEach {
                retryAt.remove(it)
                failures.remove(it)
            }
            setUnavailable(c, _unavailable.value - ids)
        }
        scope.launch { sync() }
    }

    /** Ce qui doit être hors ligne : les éléments des playlists et albums téléchargés (sans les directs). */
    private fun wanted(c: Context): List<Pair<String, VideoItem>> =
        (playlistStore(c).items.value.filter { it.id in _playlists.value }.flatMap { it.items } + favoriteItems(c) +
            _albumTracks.value.filterKeys { it in _playlists.value }.values.flatten())
            .filter { !it.isLive }
            .mapNotNull { item -> videoIdOf(item.url)?.let { it to item } }
            .distinctBy { it.first }

    @Synchronized
    private fun sync() {
        val c = app ?: return
        // Une playlist supprimée n'est plus à télécharger
        // Un album n'est téléchargé que tant qu'il est sauvegardé dans la bibliothèque
        val savedAlbums = if (audioOnly) MusicLibrary.get(c).albums.value.map { albumId(it.url) }.toSet() else emptySet()
        val existing = playlistStore(c).items.value.map { it.id }.toSet() + savedAlbums + if (audioOnly) setOf(Favorites.PLAYLIST_ID) else emptySet()
        if (!existing.containsAll(_playlists.value)) {
            _playlists.value = _playlists.value intersect existing
            prefs(c).edit().putStringSet("ids", _playlists.value).apply()
        }
        _albumTracks.value.keys.filter { it !in _playlists.value }.forEach { updateAlbumTracks(c, it, null) }
        val wantedIds = wanted(c).map { it.first }.toSet()
        // Plus téléchargé : effacé de la réserve. La sauvegarde de lecture le garde, mais elle ne se
        // lit pas sans réseau (OfflineCache.playable) : il n'est donc plus lisible hors ligne.
        val listed = OfflineCache.ids(c, store)
        (listed - wantedIds).forEach { OfflineCache.forget(c, store, it) }
        _current.value?.let { if (it !in wantedIds) writer?.cancel() }
        // Vérification : listé mais plus entier dans la réserve (coupé, abîmé) → effacé, il se retélécharge
        val whole = (listed intersect wantedIds).filter { OfflineCache.entry(c, store, it) != null }.toSet()
        ((listed intersect wantedIds) - whole - setOfNotNull(_current.value)).forEach { OfflineCache.forget(c, store, it) }
        _saved.value = whole
        // Les indisponibles qui ne sont plus dans une playlist téléchargée sont oubliés
        if (!wantedIds.containsAll(_unavailable.value)) setUnavailable(c, _unavailable.value intersect wantedIds)
        if (worker?.isActive != true && pending(c).isNotEmpty()) {
            val gen = generation
            worker = scope.launch { work(c, gen) }
        }
    }

    /** Ce qui reste à télécharger (sans les indisponibles), dont les morceaux à refaire dans une autre qualité. */
    private fun pending(c: Context) = wanted(c).filter { (id, _) -> (id !in _saved.value || outdated(c, id)) && id !in _unavailable.value }

    /**
     * Téléchargé dans une autre qualité que celle choisie maintenant (3.2.0) : il se retélécharge. L'ancien
     * reste lisible hors ligne jusqu'à ce que le nouveau le remplace.
     */
    private fun outdated(c: Context, id: String): Boolean =
        audioOnly && OfflineCache.quality(c, store, id).let { it != null && it != AppSettings.downloadQuality.value }

    private fun setUnavailable(c: Context, ids: Set<String>) {
        _unavailable.value = ids
        prefs(c).edit().putStringSet("indisponibles", ids).apply()
    }

    /**
     * Un essai raté : réessayé de plus en plus tard. Refusé par YouTube 3 fois (supprimé, privé,
     * bloqué dans le pays…), ou raté 5 fois pour autre chose que le réseau : indisponible. Le réseau
     * seul (pas de connexion, coupure) n'épuise jamais les essais.
     */
    private fun failed(c: Context, id: String, error: Throwable) {
        // YouTube bloque ce réseau (4.17.0) : le morceau n'y est pour rien. Avant, trois refus le marquaient indisponible
        if (YouTubeRest.refused(error)) {
            retryAt[id] = YouTubeRest.until
            return
        }
        val n = (failures[id] ?: 0) + 1
        failures[id] = n
        val refused = error.chain().any { it is ExtractionException }
        val network = !refused && error.chain().any { it.isNetwork() }
        if ((refused && n >= 3) || (!refused && !network && n >= 5)) {
            retryAt.remove(id)
            failures.remove(id)
            setUnavailable(c, _unavailable.value + id)
            return
        }
        retryAt[id] = System.currentTimeMillis() + BACKOFF_MS[minOf(n - 1, BACKOFF_MS.lastIndex)]
    }

    private fun Throwable.chain(): Sequence<Throwable> = generateSequence(this) { it.cause?.takeIf { cause -> cause !== it } }.take(8)

    private fun Throwable.isNetwork() = this is UnknownHostException || this is ConnectException || this is SocketTimeoutException ||
        this is NoRouteToHostException || this is SocketException || this is SSLException || this is InterruptedIOException ||
        this is StallException

    /** Les morceaux en attente d'un nouvel essai : on revient au plus tôt d'entre eux. */
    private fun scheduleRetry(c: Context) {
        val waiting = pending(c)
        val next = (if (YouTubeRest.active() && waiting.isNotEmpty()) YouTubeRest.until else waiting.mapNotNull { (id, _) -> retryAt[id] }.minOrNull()) ?: return
        retryJob?.cancel()
        retryJob = scope.launch {
            delay((next - System.currentTimeMillis()).coerceAtLeast(1_000))
            sync()
        }
    }

    private suspend fun work(c: Context, gen: Int) {
        val watchdog = scope.launch { watch(c, gen) }
        _working.value = true
        try {
            var asked = 0
            while (gen == generation) {
                if (YouTubeRest.active()) break // tout attend la fin du repos
                val now = System.currentTimeMillis()
                val (id, item) = pending(c).firstOrNull { (id, _) -> (retryAt[id] ?: 0L) <= now } ?: break
                lastProgressAt = System.currentTimeMillis()
                _progress.value = 0f
                _current.value = id
                val result = runCatching {
                    val network = download(c, id, item)
                    // Vérifié : l'entrée est là et ses flux sont entiers
                    checkNotNull(OfflineCache.entry(c, store, id)) { "pas entier après téléchargement : $id" }
                    network
                }
                if (gen != generation) break // abandonné pendant qu'il était coincé : un autre a pris la suite
                _current.value = null
                result.onFailure { failed(c, id, it) }
                val network = result.getOrNull()
                if (network != null) {
                    retryAt.remove(id)
                    failures.remove(id)
                    // Retiré entre-temps ? On l'efface, sinon il compte comme hors ligne
                    if (wanted(c).none { it.first == id }) OfflineCache.forget(c, store, id) else _saved.value = _saved.value + id
                }
                delay(if (network == false) 200 else if (++asked < QUICK) PAUSE_MS else LONG_PAUSE_MS)
            }
        } finally {
            watchdog.cancel()
            if (gen == generation) {
                _current.value = null
                _working.value = false
                scheduleRetry(c)
            }
        }
    }

    /**
     * Surveille le téléchargement : l'appli quittée au milieu (le système la fige), la connexion peut
     * rester pendue sans jamais finir ni échouer, et la marque « en cours » tournait alors pour
     * toujours. Sans un octet pendant [STALL_MS] : on coupe la connexion ; toujours rien
     * [ABANDON_MS] plus tard, on laisse tomber ce travail et on repart (le morceau est réessayé plus tard).
     */
    private suspend fun watch(c: Context, gen: Int) {
        var cutAt = 0L
        while (gen == generation) {
            delay(5_000)
            val id = _current.value ?: continue
            val now = System.currentTimeMillis()
            if (now - lastProgressAt < STALL_MS) {
                cutAt = 0L
                continue
            }
            if (cutAt == 0L) {
                cutAt = now
                writer?.cancel()
                // Fermer depuis un autre fil débloque une lecture pendue ; dans un fil à part, au cas
                // où la fermeture elle-même attendrait
                source?.let { s -> Thread { runCatching { s.close() } }.start() }
            } else if (now - cutAt >= ABANDON_MS) {
                failed(c, id, StallException())
                generation = gen + 1
                _current.value = null
                writer = null
                source = null
                worker = null // l'ancien reste bloqué : sync en lance un nouveau
                scope.launch { sync() }
                return
            }
        }
    }

    /**
     * L'appli revient au premier plan : un téléchargement figé pendant qu'elle était quittée repart,
     * et ce qui attendait un nouvel essai est réessayé tout de suite (le réseau est peut-être revenu).
     */
    private fun resume() {
        if (_current.value != null) lastProgressAt = minOf(lastProgressAt, System.currentTimeMillis() - STALL_MS + 10_000)
        retryAt.clear()
        scope.launch { sync() }
    }

    /** Télécharge une vidéo / un morceau dans la réserve. Renvoie true si le réseau a servi. */
    private suspend fun download(c: Context, id: String, item: VideoItem): Boolean {
        val target = OfflineCache.cache(c, store)
        val quality = AppSettings.downloadQuality.value
        // Ce qui était là avant (une autre qualité) : ses fichiers partent une fois le nouveau en place
        val old = OfflineCache.entry(c, store, id)
        fun dropOld(keep: Set<String>) {
            listOfNotNull(old?.audioKey, old?.videoKey).filter { it !in keep }.forEach { runCatching { target.removeResource(it) } }
        }
        // Déjà lu en entier (dans la qualité voulue) : recopié depuis la sauvegarde de lecture
        OfflineCache.entry(c, played, id)?.takeIf { !audioOnly || it.quality == quality }?.let { entry ->
            val from = OfflineCache.factory(OfflineCache.cache(c, played), null)
            val keys = listOfNotNull(entry.audioKey, entry.videoKey)
            keys.forEachIndexed { i, key ->
                phase = i.toFloat() / keys.size to 1f / keys.size
                write(target, from, "mikeneko-hors-ligne://$key", key)
            }
            OfflineCache.remember(c, store, entry.copy(store = store))
            dropOld(keys.toSet())
            return false
        }
        val info = YouTubeRepository.stream(item.url)
        // La musique dans la qualité choisie pour les téléchargements (3.2.0)
        val plan = MediaSources.downloadPlan(info, audioOnly, if (audioOnly) null else VIDEO_HEIGHT, quality)
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(NewPipeDownloader.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)
        val upstream = ChunkedDataSource.Factory(http)
        val withVideo = plan.videoUrl != null && plan.videoKey != null
        phase = 0f to (if (withVideo) 0.2f else 1f)
        write(target, upstream, plan.audioUrl, plan.audioKey)
        if (withVideo) {
            phase = 0.2f to 0.8f
            write(target, upstream, plan.videoUrl!!, plan.videoKey!!)
        }
        OfflineCache.remember(
            c,
            store,
            OfflineCache.Entry(
                videoId = id, // l'id demandé (celui de la playlist), même si YouTube en renvoie un autre
                url = info.url,
                // La musique garde ses infos à elle (titre, artiste, pochette de YouTube Music, 4.0.0)
                title = item.title.takeIf { audioOnly && it.isNotBlank() } ?: info.name,
                channel = item.channel.takeIf { audioOnly && it.isNotBlank() } ?: info.uploaderName.orEmpty(),
                thumbnail = (if (audioOnly) AlbumArt.urlOf(item) else null) ?: info.thumbnails.maxByOrNull { it.height }?.url,
                audioKey = plan.audioKey,
                videoKey = plan.videoKey,
                height = plan.height,
                store = store,
                quality = if (audioOnly) quality else AudioQuality.High,
            ),
        )
        dropOld(setOfNotNull(plan.audioKey, plan.videoKey))
        return true
    }

    private fun write(target: SimpleCache, upstream: DataSource.Factory, uri: String, key: String) {
        if (OfflineCache.complete(target, key)) return
        val (start, share) = phase
        var shown = -1
        val ds = OfflineCache.factory(target, upstream).createDataSource()
        val w = CacheWriter(ds, DataSpec.Builder().setUri(uri).setKey(key).build(), null) { length, cached, _ ->
            lastProgressAt = System.currentTimeMillis()
            if (length > 0) {
                val step = (cached * 50 / length).toInt() // pas de 2 %
                if (step != shown) {
                    shown = step
                    _progress.value = start + share * step / 50f
                }
            }
        }
        writer = w
        source = ds
        try {
            w.cache()
        } finally {
            writer = null
            source = null
        }
        check(OfflineCache.complete(target, key)) { "incomplet : $key" }
    }

    companion object {
        /** Entre deux téléchargements : YouTube n'aime pas les rafales. */
        private const val PAUSE_MS = 2_500L
        /** Les premiers à la suite, puis plus doucement (4.17.0) : YouTube bloque le réseau vers 300 morceaux par heure. */
        private const val QUICK = 30
        private const val LONG_PAUSE_MS = 10_000L
        /** Un échec : le prochain essai, de plus en plus tard. */
        private val BACKOFF_MS = longArrayOf(30_000L, 2 * 60_000L, 10 * 60_000L, 30 * 60_000L)
        /** Les vidéos téléchargées : 720p au plus (la place compte, sur un téléphone). */
        private const val VIDEO_HEIGHT = 720
        /** Plus un octet depuis 45 s : la connexion est pendue. */
        private const val STALL_MS = 45_000L
        /** Toujours rien 20 s après l'avoir coupée : on abandonne ce travail. */
        private const val ABANDON_MS = 20_000L

        /** Un album téléchargé : « album: » + son adresse (celle qui le range dans la bibliothèque). */
        private const val ALBUM = "album:"
        fun albumId(url: String) = ALBUM + url

        val music = PlaylistDownloads(audioOnly = true)
        val videos = PlaylistDownloads(audioOnly = false)

        fun init(context: Context) {
            music.init(context)
            videos.init(context)
        }

        val busy: Boolean get() = music.busy || videos.busy

        /** Au retour au premier plan (voir [resume]). */
        fun resume() {
            music.resume()
            videos.resume()
        }
    }
}
