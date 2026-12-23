package app.mikeneko.data

import android.content.Context
import android.content.SharedPreferences
import app.mikeneko.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

/**
 * La synchro avec le compte YouTube (4.3.0), dans les deux sens.
 *
 * MikeTube : les abonnements, les vidéos « J'aime » (LL), « À regarder plus tard » (WL) et les playlists de vidéos.
 * MikeTune : les favoris (les « J'aime » de YouTube Music, LM), les playlists, les albums et les artistes de la
 * bibliothèque.
 *
 * Chaque liste se compare en trois : ce que l'appli a, ce que le compte a, et ce qu'ils avaient en commun à la
 * dernière synchro (la « base », [SyncMerge]). Ce qui manque d'un côté et n'était pas dans la base y a été
 * ajouté : il passe de l'autre ; ce qui manque d'un côté et était dans la base y a été retiré : il est retiré de
 * l'autre. La première fois (pas de base), on réunit les deux, sans rien retirer.
 *
 * - Synchro complète ([syncNow]) : au lancement (toutes les 15 min au plus) et sur « Synchroniser » ; elle lit le
 *   compte.
 * - Envoi ([push]) : peu après un changement dans l'appli, seulement ce qui a changé depuis la base, sans rien
 *   lire du compte.
 * - Garde-fou : plus de la moitié d'une liste à retirer d'un coup (une page mal lue, une liste vide par erreur),
 *   on ne retire rien.
 */
object AccountSync {
    sealed interface Status {
        data object Idle : Status
        data object Running : Status
        data class Done(val at: Long) : Status
        data class Failed(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    private const val PREFS = "compte_youtube_synchro"
    private const val FULL_EVERY_MS = 15 * 60_000L
    private const val PUSH_DELAY_MS = 8_000L
    private const val MAX_PAGES = 40
    private const val CHUNK = 50
    private const val READS = 4

/** Combien d'identifiants de playlists supprimées on retient (les plus récents). */
private const val MAX_ERASED = 500

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var started = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lastSync(context: Context): Long = prefs(context).getLong("derniere", 0L)

    /** Au lancement de l'appli : une synchro complète si la dernière date, puis l'envoi de chaque changement. */
    @OptIn(FlowPreview::class)
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (started) return
            started = true
        }
        if (YouTubeAccount.signedIn && System.currentTimeMillis() - lastSync(app) > FULL_EVERY_MS) syncNow(app)
        scope.launch {
            merge(*watched(app).map { it.drop(1) }.toTypedArray()).debounce(PUSH_DELAY_MS).collect {
                if (YouTubeAccount.signedIn) runCatching { lock.withLock { run(app, full = false) } }
            }
        }
    }

    private fun watched(context: Context): List<StateFlow<*>> =
        if (BuildConfig.MUSIC) listOf(Favorites.get(context).items, Playlists.get(context).items, MusicLibrary.get(context).albums)
        else listOf(SubscriptionStore.get(context).items, VideoLibrary.get(context).liked, VideoLibrary.get(context).later, Playlists.videos(context).items)

    /** Synchro complète maintenant (sans attendre). */
    fun syncNow(context: Context) {
        val app = context.applicationContext
        if (!YouTubeAccount.signedIn) return
        scope.launch {
            lock.withLock {
                _status.value = Status.Running
                _status.value = runCatching { run(app, full = true) }.fold(
                    onSuccess = {
                        val now = System.currentTimeMillis()
                        prefs(app).edit().putLong("derniere", now).apply()
                        Status.Done(now)
                    },
                    onFailure = { Status.Failed(it.message ?: it.javaClass.simpleName) },
                )
            }
        }
    }

    /** Déconnexion : les bases oubliées (un autre compte repartira d'une réunion, sans rien retirer). */
    fun forget(context: Context) {
        prefs(context).edit().clear().apply()
        _status.value = Status.Idle
    }

    private suspend fun run(context: Context, full: Boolean) {
        if (BuildConfig.MUSIC) {
            val favorites = Favorites.get(context)
            sync(context, full, Lists.likedSongs(favorites))
            val library = MusicLibrary.get(context)
            sync(context, full, Lists.albums(library))
            // Plus les artistes (4.4.4) : sur YouTube, suivre un artiste, c'est s'abonner à sa chaîne. Les artistes
            // de MikeTune devenaient des abonnements, qui arrivaient dans ceux de MikeTube (et les chaînes suivies
            // dans MikeTube pouvaient arriver comme artistes). Les artistes restent ceux de MikeTune.
            playlists(context, full, Playlists.get(context), music = true)
        } else {
            sync(context, full, Lists.subscriptions(SubscriptionStore.get(context)))
            val library = VideoLibrary.get(context)
            sync(context, full, Lists.liked(library))
            sync(context, full, Lists.later(library))
            playlists(context, full, Playlists.videos(context), music = false)
        }
    }

    /** Une liste synchronisée : ses éléments par clé, ici et sur le compte, et comment ajouter ou retirer. */
    internal class SyncList<T>(
        val id: String,
        val local: () -> Map<String, T>,
        val remote: suspend () -> Map<String, T>,
        val addLocal: (List<T>) -> Unit,
        val removeLocal: (Set<String>) -> Unit,
        val addRemote: suspend (String, T) -> Unit,
        val removeRemote: suspend (String) -> Unit,
    )

    private suspend fun <T> sync(context: Context, full: Boolean, list: SyncList<T>) {
        val prefs = prefs(context)
        val base = prefs.getString("base:" + list.id, null)?.let(::keySet)
        if (!full && base == null) return // jamais synchronisée : la synchro complète d'abord
        val local = list.local()
        val remote = if (full) list.remote() else null
        val plan = SyncMerge.plan(local.keys, remote?.keys, base)
        if (plan.addLocal.isNotEmpty()) list.addLocal(plan.addLocal.mapNotNull { remote?.get(it) })
        if (plan.removeLocal.isNotEmpty()) list.removeLocal(plan.removeLocal)
        val added = HashSet<String>()
        val removed = HashSet<String>()
        // Le plus récent en dernier : le compte met le dernier « J'aime » en premier
        plan.addRemote.reversed().forEach { key -> if (runCatching { list.addRemote(key, local.getValue(key)) }.isSuccess) added += key; pause() }
        plan.removeRemote.forEach { key -> if (runCatching { list.removeRemote(key) }.isSuccess) removed += key; pause() }
        val next = SyncMerge.nextBase(local.keys, remote?.keys, base, plan, added, removed)
        prefs.edit().putString("base:" + list.id, JSONArray(next.toList()).toString()).apply()
    }

    /** Les playlists : chacune liée à la sienne sur le compte (identifiant d'ici → identifiant YouTube). */
    private suspend fun playlists(context: Context, full: Boolean, store: Playlists, music: Boolean) {
        val prefs = prefs(context)
        val prefix = if (music) "m" else "v"
        val links = prefs.getString("liens:$prefix", null)?.let(::stringMap) ?: LinkedHashMap()
        val synced = prefs.getString("listes:$prefix", null)?.let(::keySet) ?: emptySet()
        // Les playlists supprimées d'ici (4.4.3) : jamais réimportées. Le compte les liste parfois encore un moment
        // après leur suppression (ou la suppression n'a pas pris) ; avant, elles revenaient à la synchro suivante.
        val erased = prefs.getString("effacees:$prefix", null)?.let(::keySet)?.let { LinkedHashSet(it) } ?: LinkedHashSet()
        // Les playlists du compte que MikeTune laisse de côté (4.4.3) : celles de vidéos, et celles retirées d'ici
        // sans les supprimer du compte. Jamais importées (le compte ne distingue pas musique et vidéos).
        val ignored = prefs.getString("ignorees:$prefix", null)?.let(::keySet)?.let { LinkedHashSet(it) } ?: LinkedHashSet()
        if (!full && prefs.getString("listes:$prefix", null) == null) return
        val remote = if (full) Remote.ownPlaylists() else null
        // Garde-fou : plus de la moitié des playlists liées absentes du compte d'un coup (une page mal lue), on
        // ne touche à rien plutôt que de les supprimer ici
        if (remote != null) {
            val missing = links.values.count { it in synced && it !in remote }
            if (missing > 1 && missing * 2 > synced.size) return
        }
        val now = HashSet(synced)
        fun nameOf(rid: String) = prefs.getString("nom:$rid", null)
        val edit = prefs.edit()
        // Les playlists liées, lues quelques-unes à la fois (4.5.1) : une par une, la synchro était longue
        val pages = coroutineScope {
            val gate = Semaphore(READS)
            links.filter { (local, rid) -> remote != null && rid in remote && store.get(local) != null }.values.distinct()
                .map { rid -> async { rid to gate.withPermit { runCatching { Remote.playlistPage(rid, music) }.getOrNull() } } }.awaitAll().toMap()
        }

        // Les playlists d'ici
        for (playlist in store.items.value) {
            var rid = links[playlist.id]
            if (rid != null && remote != null && rid !in remote) {
                // Supprimée sur le compte : supprimée ici aussi (si elle avait déjà été synchronisée)
                if (rid in synced) {
                    store.delete(playlist.id)
                    links.remove(playlist.id)
                    now -= rid
                    continue
                }
                rid = null
            }
            if (rid == null) {
                // Pas encore sur le compte : la même (par le nom) si elle y est et n'est liée à rien, sinon créée
                val twin = remote?.entries?.firstOrNull { (id, name) -> name.equals(playlist.name, ignoreCase = true) && id !in links.values }?.key
                rid = twin ?: runCatching { Remote.createPlaylist(playlist.name, videoIds(playlist.items)) }.getOrNull() ?: continue
                links[playlist.id] = rid
                if (twin == null) {
                    val sent = JSONArray(videoIds(playlist.items)).toString()
                    edit.putString("base:pl:$rid", sent).putString("ordre:$rid", sent).putString("nom:$rid", playlist.name)
                    now += rid
                    continue
                }
            }
            val id = rid
            // Le nom : celui qui a changé depuis la base gagne (ici d'abord)
            val baseName = nameOf(id)
            val remoteName = remote?.get(id)
            var name = playlist.name
            if (remoteName != null && baseName != null && name == baseName && remoteName != baseName) {
                store.rename(playlist.id, remoteName)
                name = remoteName
            } else if (baseName != null && name != baseName) {
                runCatching { Remote.renamePlaylist(id, name) }
            }
            edit.putString("nom:$id", name)
            // Les morceaux
            edit.apply()
            songs(prefs, full, store, playlist.id, id, music, pages[id])
            now += id
        }

        // Les playlists du compte qui ne sont liées à rien ici
        val gone = links.filterKeys { store.get(it) == null }
        gone.forEach { (localId, rid) ->
            // Dans MikeTune, une playlist de vidéos (importée avant 4.4.3) est seulement retirée d'ici : elle reste
            // sur le compte (et dans MikeTube)
            if (music) {
                val items = runCatching { Remote.playlistItems(rid, music = true) }.getOrNull() ?: return@forEach
                if (items.isNotEmpty() && !musical(items)) {
                    links.remove(localId)
                    now -= rid
                    ignored += rid
                    edit.remove("base:pl:$rid").remove("ordre:$rid").remove("nom:$rid")
                    return@forEach
                }
            }
            // Supprimée ici : supprimée sur le compte
            if (runCatching { Remote.deletePlaylist(rid) }.isSuccess) {
                links.remove(localId)
                now -= rid
                erased += rid
                edit.remove("base:pl:$rid").remove("ordre:$rid").remove("nom:$rid")
            }
        }
        remote?.forEach { (rid, name) ->
            if (rid in links.values) return@forEach
            if (rid in erased) {
                // Supprimée d'ici mais toujours sur le compte : on la supprime encore, sans la réimporter
                runCatching { Remote.deletePlaylist(rid) }
                return@forEach
            }
            if (rid in synced) return@forEach // déjà vue, puis supprimée ici : déjà retirée plus haut
            if (rid in ignored) return@forEach
            val items = runCatching { Remote.playlistItems(rid, music) }.getOrNull() ?: return@forEach
            if (music && !musical(items)) {
                // Des vidéos, ou vide (elle sera regardée à nouveau à la prochaine synchro) : pas dans MikeTune
                if (items.isNotEmpty()) ignored += rid
                return@forEach
            }
            val created = store.create(name)
            store.setItems(created.id, items)
            links[created.id] = rid
            val read = JSONArray(items.mapNotNull { videoIdOf(it.url) }).toString()
            edit.putString("base:pl:$rid", read).putString("ordre:$rid", read).putString("nom:$rid", name)
            now += rid
        }
        edit.putString("liens:$prefix", JSONObject(links as Map<*, *>).toString())
            .putString("listes:$prefix", JSONArray(now.toList()).toString())
            .putString("effacees:$prefix", JSONArray(erased.toList().takeLast(MAX_ERASED)).toString())
            .putString("ignorees:$prefix", JSONArray(ignored.toList().takeLast(MAX_ERASED)).toString())
            .apply()
    }

    /**
     * Les morceaux d'une playlist liée, et leur ordre (4.5.0, [SyncOrder]) : un ajout fait ici est en tête sur le
     * compte aussi, un déplacement passe d'un côté à l'autre. Au simple envoi, la playlist n'est lue sur le compte
     * que si quelque chose a été ajouté ou déplacé ici.
     */
    private suspend fun songs(prefs: SharedPreferences, full: Boolean, store: Playlists, localId: String, id: String, music: Boolean, already: Remote.Page?) {
        val base = prefs.getString("base:pl:$id", null)?.let(::keySet)
        if (!full && base == null) return // jamais synchronisée : la synchro complète d'abord
        val kept = prefs.getString("ordre:$id", null)?.let { keySet(it).toList() }
        fun ids() = store.get(localId)?.items.orEmpty().mapNotNull { youTubeId(it.url) }.distinct()
        val local = ids()
        val read = full || kept == null || SyncOrder.changed(local, kept) || local.any { it !in base!! }
        val page = if (read) already ?: Remote.playlistPage(id, music) else null
        val remote = page?.items?.associateBy { videoIdOf(it.url)!! }
        val plan = SyncMerge.plan(local.toSet(), remote?.keys, base).let {
            // La première fois depuis 4.5.1 : les suggestions prises avant pour des morceaux s'en vont, même si elles
            // font plus de la moitié d'une petite playlist
            if (kept == null && music && !remote.isNullOrEmpty()) SyncMerge.release(it, local.toSet() - remote.keys) else it
        }

        // Le plus récent en dernier, comme ajoutés un par un
        val sent = LinkedHashSet<String>()
        val places = HashMap(page?.places.orEmpty())
        for (key in local.reversed()) {
            if (key !in plan.addRemote) continue
            runCatching { Remote.append(id, key) }.onSuccess { place -> sent += key; place?.let { places[key] = it } }
            pause()
        }
        val removed = HashSet<String>()
        plan.removeRemote.forEach { key -> if (runCatching { Remote.removeFromPlaylist(id, key) }.isSuccess) removed += key; pause() }

        val edit = prefs.edit()
        if (remote != null) {
            val here = local.filter { it !in plan.removeLocal }
            val hereSet = here.toHashSet()
            val there = remote.keys.filter { it !in removed }
            // Sans ce qui reste à retirer du compte
            val wanted = SyncOrder.target(here, there.filter { it in hereSet || it in plan.addLocal }, kept, plan.addLocal)
            if (wanted != local) store.arrange(localId, local, wanted, plan.addLocal.mapNotNull { remote[it] }, plan.removeLocal) { youTubeId(it.url) }
            val now = there + sent
            val onAccount = now.toHashSet()
            val order = Remote.reorder(id, now, SyncOrder.merge(wanted.filter { it in onAccount }, now), places)
            edit.putString("ordre:$id", JSONArray(order).toString())
        }
        val next = SyncMerge.nextBase(local.toSet(), remote?.keys, base, plan, sent, removed)
        edit.putString("base:pl:$id", JSONArray(next.toList()).toString()).apply()
    }

    private fun videoIds(items: List<VideoItem>) = items.mapNotNull { youTubeId(it.url) }

    /**
     * Une playlist de musique (4.4.3) : au moins un quart de morceaux officiels (ceux d'un album, clips officiels).
     * Les remix, versions slowed et autres mises en ligne de particuliers sont des vidéos comme les autres pour
     * YouTube : le quart laisse leur place à une playlist qui en est pleine, tant qu'elle a aussi des morceaux.
     */
    internal fun musical(items: List<VideoItem>): Boolean =
        items.isNotEmpty() && items.count { it.musicType in MUSIC_TYPES } * 4 >= items.size

    private val MUSIC_TYPES = setOf("MUSIC_VIDEO_TYPE_ATV", "MUSIC_VIDEO_TYPE_OMV", "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC")

    /** L'identifiant YouTube d'un morceau (pas les fichiers du téléphone). */
    private fun youTubeId(url: String): String? = videoIdOf(url)?.takeIf { it.length == 11 }

    private suspend fun pause() = delay(150)

    private fun keySet(json: String): Set<String> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) }
    }.getOrDefault(emptySet())

    private fun stringMap(json: String): LinkedHashMap<String, String> = runCatching {
        val o = JSONObject(json)
        o.keys().asSequence().associateWithTo(LinkedHashMap()) { o.getString(it) }
    }.getOrDefault(LinkedHashMap())

    /** Les listes de chaque appli. */
    private object Lists {
        fun subscriptions(store: SubscriptionStore) = SyncList(
            id = "abonnements",
            local = { store.items.value.associateBy { it.channelId } },
            remote = { Remote.subscriptions().associateBy { it.channelId } },
            addLocal = { store.addAll(it) },
            removeLocal = { keys -> keys.forEach(store::remove) },
            addRemote = { key, _ -> Remote.subscribe(key, true) },
            removeRemote = { key -> Remote.subscribe(key, false) },
        )

        fun liked(library: VideoLibrary) = SyncList(
            id = "jaime",
            local = { library.liked.value.filter { videoIdOf(it.url) != null }.associateBy { videoIdOf(it.url)!! } },
            remote = { Remote.playlistItems("LL", music = false).associateBy { videoIdOf(it.url)!! } },
            addLocal = { library.addLiked(it) },
            removeLocal = { keys -> library.liked.value.filter { videoIdOf(it.url) in keys }.forEach { library.removeLiked(it.url) } },
            addRemote = { key, _ -> Remote.like(key, true, music = false) },
            removeRemote = { key -> Remote.like(key, false, music = false) },
        )

        fun later(library: VideoLibrary) = SyncList(
            id = "plus_tard",
            local = { library.later.value.filter { videoIdOf(it.url) != null }.associateBy { videoIdOf(it.url)!! } },
            remote = { Remote.playlistItems("WL", music = false).associateBy { videoIdOf(it.url)!! } },
            addLocal = { library.addLater(it) },
            removeLocal = { keys -> library.later.value.filter { videoIdOf(it.url) in keys }.forEach { library.removeLater(it.url) } },
            addRemote = { key, _ -> Remote.addToPlaylist("WL", listOf(key)) },
            removeRemote = { key -> Remote.removeFromPlaylist("WL", key) },
        )

        fun likedSongs(favorites: Favorites) = SyncList(
            id = "favoris",
            local = { favorites.items.value.filter { youTubeId(it.url) != null }.associateBy { youTubeId(it.url)!! } },
            remote = { Remote.playlistItems("LM", music = true).associateBy { videoIdOf(it.url)!! } },
            addLocal = { favorites.addAll(it, atTop = true) }, // 4.4.9 : en tête, comme un cœur mis ici (« J'aime » : le plus récent d'abord)
            removeLocal = { keys -> favorites.items.value.filter { youTubeId(it.url) in keys }.forEach { favorites.toggle(it) } },
            addRemote = { key, _ -> Remote.like(key, true, music = true) },
            removeRemote = { key -> Remote.like(key, false, music = true) },
        )

        /** Les albums (pas les playlists sauvegardées) : par leur identifiant MPREb_. */
        fun albums(library: MusicLibrary) = SyncList(
            id = "albums",
            local = { library.albums.value.filter { it.albumId?.startsWith("MPREb_") == true }.associateBy { it.albumId!! } },
            remote = { Remote.savedAlbums().associateBy { it.albumId!! } },
            addLocal = { library.addAll(it, emptyList()) },
            removeLocal = { keys -> library.remove(library.albums.value.filter { it.albumId in keys }.mapTo(HashSet()) { library.albumKey(it) }) },
            addRemote = { _, album -> Remote.saveAlbum(album, true) },
            removeRemote = { key -> library.albums.value.firstOrNull { it.albumId == key }.let { Remote.saveAlbum(it ?: MusicCollection(url = "", title = "", artist = "", thumbnail = null, albumId = key), false) } },
        )
    }

    /** Ce qu'on lit et écrit sur le compte. */
    private object Remote {
        /** Une vidéo quelconque, pour demander la fenêtre « Enregistrer dans… » (la liste des playlists du compte). */
        private const val ANY_VIDEO = "jNQXAC9IVRw"

        suspend fun subscriptions(): List<Subscription> = pages(music = false, first = JSONObject().put("browseId", "FEchannels")) { AccountParser.channels(it) }.distinctBy { it.channelId }

        class Page(val items: List<VideoItem>, val places: Map<String, String>)

        suspend fun playlistItems(id: String, music: Boolean): List<VideoItem> = playlistPage(id, music).items

        /** Les vidéos d'une playlist, et la place de chacune (`setVideoId`, pour les déplacer). */
        suspend fun playlistPage(id: String, music: Boolean): Page {
            val places = HashMap<String, String>()
            val list: (JSONObject) -> JSONObject = if (music) AccountParser::shelf else { it -> it }
            val items = pages(music, JSONObject().put("browseId", "VL$id"), list) { root ->
                AccountParser.places(root).forEach { (video, place) -> places.putIfAbsent(video, place) }
                if (music) AccountParser.find(root, "musicResponsiveListItemRenderer").mapNotNull { YTMusicParser.song(it) }
                // Sans place dans la playlist alors que d'autres en ont une : une suggestion
                else AccountParser.videos(root).filter { places.isEmpty() || videoIdOf(it.url) in places }
            }.filter { videoIdOf(it.url) != null }.distinctBy { it.url }
            return Page(items, places)
        }

        suspend fun savedAlbums(): List<MusicCollection> =
            pages(music = true, JSONObject().put("browseId", "FEmusic_liked_albums")) { root ->
                AccountParser.find(root, "musicTwoRowItemRenderer").mapNotNull { MusicAccountParser.album(it) } +
                    AccountParser.find(root, "musicResponsiveListItemRenderer").mapNotNull { YTMusicParser.album(it) }
            }.filter { it.albumId != null }.distinctBy { it.albumId }

        suspend fun ownPlaylists(): Map<String, String> =
            AccountParser.ownPlaylists(YouTubeAccount.call("playlist/get_add_to_playlist", JSONObject().put("videoIds", JSONArray().put(ANY_VIDEO))))

        suspend fun like(videoId: String, on: Boolean, music: Boolean) {
            YouTubeAccount.call(if (on) "like/like" else "like/removelike", JSONObject().put("target", JSONObject().put("videoId", videoId)), music)
        }

        suspend fun subscribe(channelId: String, on: Boolean) {
            YouTubeAccount.call(if (on) "subscription/subscribe" else "subscription/unsubscribe", JSONObject().put("channelIds", JSONArray().put(channelId)))
        }

        /** Un album se sauvegarde en « aimant » sa playlist (OLAK5uy_…). */
        suspend fun saveAlbum(album: MusicCollection, on: Boolean) {
            val playlistId = Regex("list=([\\w-]+)").find(album.url)?.groupValues?.get(1)
                ?: album.albumId?.let { id -> Regex("list=([\\w-]+)").find(YTMusic.album(id).collection.url)?.groupValues?.get(1) }
                ?: error("album sans playlist")
            YouTubeAccount.call(if (on) "like/like" else "like/removelike", JSONObject().put("target", JSONObject().put("playlistId", playlistId)), music = true)
        }

        suspend fun createPlaylist(name: String, videoIds: List<String>): String {
            val root = YouTubeAccount.call(
                "playlist/create",
                JSONObject().put("title", name).put("privacyStatus", "PRIVATE").put("videoIds", JSONArray(videoIds.take(CHUNK))),
            )
            val id = AccountParser.createdPlaylist(root) ?: error("playlist non créée")
            videoIds.drop(CHUNK).chunked(CHUNK).forEach { addToPlaylist(id, it); pause() }
            return id
        }

        suspend fun deletePlaylist(id: String) {
            YouTubeAccount.call("playlist/delete", JSONObject().put("playlistId", id))
        }

        suspend fun renamePlaylist(id: String, name: String) = edit(id, JSONObject().put("action", "ACTION_SET_PLAYLIST_NAME").put("playlistName", name))

        suspend fun addToPlaylist(id: String, videoIds: List<String>) =
            edit(id, *videoIds.map { JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", it) }.toTypedArray())

        suspend fun removeFromPlaylist(id: String, videoId: String) =
            edit(id, JSONObject().put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID").put("removedVideoId", videoId))

        /** Ajoute une vidéo (à la fin : YouTube fait ainsi) et donne sa place. */
        suspend fun append(id: String, videoId: String): String? =
            AccountParser.find(edit(id, JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", videoId)), "playlistEditVideoAddedResultData")
                .firstOrNull()?.optString("setVideoId")?.ifEmpty { null }

        /** Met la playlist ([now]) dans l'ordre [wanted] ; renvoie l'ordre qu'elle a à la fin. */
        suspend fun reorder(id: String, now: List<String>, wanted: List<String>, places: Map<String, String>): List<String> {
            val moves = SyncOrder.moves(now, wanted)
            // Une place inconnue : des déplacements tomberaient ailleurs, on laisse ça à la prochaine synchro
            if (moves.any { it.key !in places || (it.before != null && it.before !in places) }) return now
            var order = now
            for (chunk in moves.chunked(CHUNK)) {
                val actions = chunk.map { (key, before) ->
                    JSONObject().put("action", "ACTION_MOVE_VIDEO_BEFORE").put("setVideoId", places[key])
                        .apply { if (before != null) put("movedSetVideoIdSuccessor", places[before]) }
                }
                if (runCatching { edit(id, *actions.toTypedArray()) }.isFailure) break
                order = SyncOrder.moved(order, chunk)
                pause()
            }
            return order
        }

        private suspend fun edit(id: String, vararg actions: JSONObject): JSONObject {
            val root = YouTubeAccount.call("browse/edit_playlist", JSONObject().put("playlistId", id).put("actions", JSONArray(actions.toList())))
            check(root.optString("status") != "STATUS_FAILED") { "playlist $id : refusé" }
            return root
        }

        /** Une page et ses suites (au plus [MAX_PAGES]). */
        private suspend fun <T> pages(music: Boolean, first: JSONObject, list: (JSONObject) -> JSONObject = { it }, read: (JSONObject) -> List<T>): List<T> {
            val out = ArrayList<T>()
            var root = YouTubeAccount.call("browse", first, music)
            repeat(MAX_PAGES) {
                val part = list(root)
                val found = read(part)
                out += found
                // Une suite sans rien de nouveau (les suggestions sous une playlist) : la fin
                val token = AccountParser.continuation(part)?.takeIf { found.isNotEmpty() } ?: return out
                pause()
                root = YouTubeAccount.call(
                    "browse",
                    JSONObject().put("continuation", token),
                    music,
                    query = if (music) "&ctoken=$token&continuation=$token&type=next" else "",
                )
            }
            return out
        }
    }
}

/**
 * La comparaison en trois d'une liste synchronisée (à part, pour les tests) : les clés d'ici, celles du compte
 * (null : pas lues, simple envoi) et la base (null : jamais synchronisée).
 */
internal object SyncMerge {
    class Plan(
        val addLocal: Set<String>,
        val removeLocal: Set<String>,
        val addRemote: Set<String>,
        val removeRemote: Set<String>,
        /** Les retraits mis de côté par le garde-fou (plus de la moitié de la liste). */
        val held: Set<String> = emptySet(),
    )

    /** Au-delà de ce nombre de retraits, plus de la moitié de la base : on ne retire rien. */
    private const val SAFE_REMOVALS = 5

    fun plan(local: Set<String>, remote: Set<String>?, base: Set<String>?): Plan {
        if (remote == null) {
            if (base == null) return Plan(emptySet(), emptySet(), emptySet(), emptySet())
            val removeRemote = base - local
            val held = if (tooMany(removeRemote, base)) removeRemote else emptySet()
            return Plan(emptySet(), emptySet(), local - base, removeRemote - held, held)
        }
        if (base == null) return Plan(remote - local, emptySet(), local - remote, emptySet())
        var removeLocal = (local - remote).intersect(base)
        var removeRemote = (remote - local).intersect(base)
        val held = HashSet<String>()
        if (tooMany(removeLocal, base)) { held += removeLocal; removeLocal = emptySet() }
        if (tooMany(removeRemote, base)) { held += removeRemote; removeRemote = emptySet() }
        return Plan(remote - local - base, removeLocal, local - remote - base, removeRemote, held)
    }

    /** Une page de suggestions : pas plus que ça. */
    private const val SUGGESTIONS = 12

    /** [plan] avec ses retraits d'ici mis de côté, s'ils peuvent être une page de suggestions. */
    fun release(plan: Plan, gone: Set<String>): Plan {
        val held = plan.held.intersect(gone)
        if (held.isEmpty() || held.size > SUGGESTIONS) return plan
        return Plan(plan.addLocal, plan.removeLocal + held, plan.addRemote, plan.removeRemote, plan.held - held)
    }

    private fun tooMany(removals: Set<String>, base: Set<String>) = removals.size > SAFE_REMOVALS && removals.size * 2 > base.size

    /**
     * La base après la synchro : ce qui est maintenant des deux côtés, plus ce qui reste à retirer du compte (un
     * retrait qui a échoué, ou mis de côté : on réessaiera) et les retraits d'ici mis de côté.
     */
    fun nextBase(local: Set<String>, remote: Set<String>?, base: Set<String>?, plan: Plan, added: Set<String>, removed: Set<String>): Set<String> {
        if (remote == null) return (base.orEmpty() + added - removed) + (plan.removeRemote - removed) + plan.held
        val localNow = local + plan.addLocal - plan.removeLocal
        val remoteNow = remote + added - removed
        return localNow.intersect(remoteNow) + (plan.removeRemote - removed) + plan.held
    }
}

/** Les albums de la bibliothèque de YouTube Music (cartes `musicTwoRowItemRenderer`). */
internal object MusicAccountParser {
    fun album(item: JSONObject): MusicCollection? {
        val browseId = item.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPREb_") } ?: return null
        val title = item.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.ifEmpty { null } ?: return null
        val runs = item.optJSONObject("subtitle")?.optJSONArray("runs")
        val artistRuns = (0 until (runs?.length() ?: 0)).mapNotNull { runs!!.optJSONObject(it) }
            .filter { it.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.startsWith("UC") == true }
        val thumbs = item.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val cover = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")?.ifEmpty { null }?.let(YTMusicParser::large)
        val playlistId = AccountParser.find(item, "watchPlaylistEndpoint").map { it.optString("playlistId") }.firstOrNull { it.startsWith("OLAK") }
        return MusicCollection(
            url = playlistId?.let { "https://www.youtube.com/playlist?list=$it" } ?: "https://music.youtube.com/browse/$browseId",
            title = title,
            artist = artistRuns.joinToString(", ") { it.optString("text") },
            thumbnail = cover,
            albumId = browseId,
            artistId = artistRuns.firstOrNull()?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId"),
        )
    }
}
