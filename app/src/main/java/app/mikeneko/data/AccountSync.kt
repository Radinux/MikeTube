package app.mikeneko.data

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import app.mikeneko.BuildConfig
import app.mikeneko.update.SyncWorker
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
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
 * - Synchro complète ([syncNow]) : à chaque retour dans l'appli, toutes les 5 min devant, et sur « Synchroniser » ;
 *   elle lit le compte. Une playlist qu'on ouvre est relue seule, tout de suite ([freshen]).
 * - Envoi ([flush]) : peu après un changement dans l'appli, seulement ce qui a changé depuis la base. Ce qui n'a pas
 *   pu partir est retenu et part plus tard, même appli fermée ([SyncWorker]).
 * - YouTube montre un envoi avec un peu de retard : [SyncRecent] évite de le prendre pour un changement.
 * - Garde-fous : beaucoup de retraits vus d'un coup sur le compte doivent l'être à deux synchros de suite ; un côté
 *   vide d'un coup ne retire rien de l'autre.
 * - L'historique des vidéos (4.6.0 de MikeTube) : [AccountHistory] ; les morceaux écoutés (4.10.0 de MikeTune) : [AccountListens].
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
    /**
     * Devant : une synchro complète toutes les 2 min ; au retour, si la dernière a plus de 30 s. Entre deux, l'historique et la
     * playlist ouverte sont relus toutes les 30 s (4.10.0) : YouTube ne prévient pas de ce qui change, il faut lui demander.
     */
    private const val FULL_EVERY_MS = 2 * 60_000L
    private const val QUICK_MS = 30_000L
    private const val MIN_GAP_MS = 30_000L
    private const val CALLED_GAP_MS = 5_000L
    /** Une playlist ouverte n'est pas relue plus souvent que ça. */
    private const val FRESH_MS = 20_000L
    private const val PUSH_DELAY_MS = 2_000L
    /** Plus de retraits que ça vus d'un coup sur le compte : relu une seconde fois avant de les croire. */
    private const val SURE_REMOVALS = 2
    /** Au-delà, il faut deux synchros d'accord. */
    private const val MANY_REMOVALS = 10
    /** Plus de la moitié d'une liste (au-delà de ce nombre) : pareil. */
    private const val HALF_REMOVALS = 5
    private const val DOUBT_MS = 60_000L
    private const val MAX_PAGES = 40
    private const val CHUNK = 50
    private const val READS = 6

/** Combien d'identifiants de playlists supprimées on retient (les plus récents). */
private const val MAX_ERASED = 500

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var started = false
    private val running = AtomicBoolean(false)
    private var visibleJob: Job? = null
    private val freshAt = ConcurrentHashMap<String, Long>()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lastSync(context: Context): Long = prefs(context).getLong("derniere", 0L)

    /** Au lancement de l'appli : l'envoi de chaque changement (la lecture du compte : [foreground]). */
    @OptIn(FlowPreview::class)
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (started) return
            started = true
        }
        scope.launch {
            val changes = merge(*watched(app).map { it.drop(1) }.toTypedArray()).onEach {
                // Noté et programmé tout de suite : si l'appli est tuée avant l'envoi, il partira quand même
                if (YouTubeAccount.signedIn && !pending(app)) {
                    setPending(app, true)
                    SyncWorker.enqueue(app, delaySeconds = 10)
                }
            }
            changes.debounce(PUSH_DELAY_MS).collect { if (!flush(app)) SyncWorker.enqueue(app) }
        }
    }

    private fun pending(context: Context) = prefs(context).getBoolean("attente", false)
    private fun setPending(context: Context, on: Boolean) {
        if (pending(context) != on) prefs(context).edit().putBoolean("attente", on).apply()
    }

    /** Envoie ce qui attend. Renvoie false s'il faudra réessayer (pas de réseau, YouTube occupé). */
    suspend fun flush(context: Context): Boolean = scope.async { // (à part : un appel annulé ne coupe pas l'envoi en deux)
        if (!YouTubeAccount.signedIn || !pending(context)) return@async true
        lock.withLock {
            setPending(context, false) // (avant de lire les listes : un changement pendant l'envoi le remet)
            val problem = run(context, full = false)
            if (problem != null) setPending(context, true)
            problem == null
        }
    }.await()

    /**
     * L'appli passe devant ou en sort (4.7.0) : devant, le compte est relu tout de suite, puis de temps en temps.
     * Avant, seulement au démarrage : une appli gardée en mémoire ne voyait jamais les changements d'un autre appareil.
     */
    fun foreground(context: Context, visible: Boolean) {
        val app = context.applicationContext
        visibleJob?.cancel()
        visibleJob = null
        NearbySync.listen(app, visible && YouTubeAccount.signedIn)
        if (!YouTubeAccount.signedIn) return
        if (!visible) {
            if (AccountHistory.waiting(app) || AccountListens.waiting(app)) setPending(app, true)
            if (pending(app)) SyncWorker.enqueue(app)
            return
        }
        visibleJob = scope.launch {
            var next = lastSync(app) + MIN_GAP_MS
            while (true) {
                if (System.currentTimeMillis() >= next) {
                    syncNow(app)
                    next = System.currentTimeMillis() + FULL_EVERY_MS
                } else {
                    flush(app)
                    quick(app)
                }
                delay(QUICK_MS)
            }
        }
    }

    private var calledJob: Job? = null

    /** Un autre appareil du réseau vient de changer le compte ([NearbySync]) : relu tout de suite, mais pas coup sur coup. */
    fun called(context: Context, history: Boolean) {
        val app = context.applicationContext
        if (history) {
            scope.launch { quick(app) }
            return
        }
        calledJob?.cancel()
        calledJob = scope.launch {
            delay((lastSync(app) + CALLED_GAP_MS - System.currentTimeMillis()).coerceIn(0L, CALLED_GAP_MS))
            while (running.get()) delay(300)
            syncNow(app)
        }
    }

    /** L'historique seul (une demande ou deux), si aucune synchro n'est en route. */
    private suspend fun quick(context: Context) {
        if (!lock.tryLock()) return
        try {
            attempt { if (BuildConfig.MUSIC) AccountListens.sync(context, full = true) else AccountHistory.sync(context, full = true) }
        } finally {
            lock.unlock()
        }
    }

    /** La page d'une playlist (ou des favoris) est ouverte : relue tout de suite, puis toutes les 30 s, l'appli devant. */
    suspend fun follow(context: Context, localId: String) {
        while (true) {
            if (visibleJob?.isActive == true) freshen(context, localId)
            delay(QUICK_MS)
        }
    }

    /** Les playlists d'ici (leur identifiant) qui sont aussi sur le compte : c'est lui qui fait foi pour elles (4.9.0). */
    fun linked(context: Context, music: Boolean): Set<String> =
        if (!YouTubeAccount.signedIn || music != BuildConfig.MUSIC) emptySet()
        else prefs(context).getString("liens:" + if (music) "m" else "v", null)?.let(::stringMap)?.keys.orEmpty()

    private fun watched(context: Context): List<StateFlow<*>> =
        if (BuildConfig.MUSIC) listOf(Favorites.get(context).items, Playlists.get(context).items, MusicLibrary.get(context).albums)
        else listOf(SubscriptionStore.get(context).items, VideoLibrary.get(context).liked, VideoLibrary.get(context).later, Playlists.videos(context).items)

    /** Synchro complète maintenant (sans attendre). */
    fun syncNow(context: Context) {
        val app = context.applicationContext
        if (!YouTubeAccount.signedIn) return
        if (!running.compareAndSet(false, true)) return // déjà en route
        scope.launch {
            try {
                lock.withLock {
                    _status.value = Status.Running
                    setPending(app, false)
                    val problem = run(app, full = true)
                    if (problem == null) {
                        val now = System.currentTimeMillis()
                        prefs(app).edit().putLong("derniere", now).apply()
                        _status.value = Status.Done(now)
                    } else {
                        setPending(app, true)
                        _status.value = Status.Failed(problem.message ?: problem.javaClass.simpleName)
                    }
                }
            } finally {
                running.set(false)
            }
        }
    }

    /** Une playlist (ou les favoris, [Favorites.PLAYLIST_ID]) s'ouvre : elle seule est relue, tout de suite (4.7.0). */
    suspend fun freshen(context: Context, localId: String) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        if (!YouTubeAccount.signedIn || running.get()) return@withContext
        val music = BuildConfig.MUSIC
        val now = SystemClock.elapsedRealtime()
        if (now - (freshAt[localId] ?: -FRESH_MS) < FRESH_MS) return@withContext
        freshAt[localId] = now
        // Hors de l'écran : quitter la page au milieu ne coupe pas la synchro en deux
        scope.launch {
            runCatching {
                lock.withLock {
                    if (music && localId == Favorites.PLAYLIST_ID) {
                        sync(app, true, Lists.likedSongs(Favorites.get(app)))
                        return@withLock
                    }
                    val prefs = prefs(app)
                    val id = prefs.getString("liens:" + if (music) "m" else "v", null)?.let(::stringMap)?.get(localId) ?: return@withLock
                    if (prefs.getString("base:pl:$id", null) == null) return@withLock
                    songs(prefs, true, if (music) Playlists.get(app) else Playlists.videos(app), localId, id, music, null)
                }
            }
        }.join()
    }

    /** Déconnexion : les bases oubliées (un autre compte repartira d'une réunion, sans rien retirer). */
    fun forget(context: Context) {
        prefs(context).edit().clear().apply()
        freshAt.clear()
        _status.value = Status.Idle
    }

    /**
     * Toutes les listes, en même temps (4.7.0) ; un souci sur l'une n'arrête plus les autres. Renvoie le premier souci,
     * ou null si tout est passé.
     */
    private suspend fun run(context: Context, full: Boolean): Throwable? = coroutineScope {
        val jobs = ArrayList<suspend () -> Unit>()
        // La photo, la bannière et le nom : un raté ne fait pas rater la synchro
        if (full) launch { attempt { YouTubeAccount.refreshProfile() } }
        if (BuildConfig.MUSIC) {
            jobs += { sync(context, full, Lists.likedSongs(Favorites.get(context))) }
            jobs += { sync(context, full, Lists.albums(MusicLibrary.get(context))) }
            // Plus les artistes (4.4.4) : sur YouTube, suivre un artiste, c'est s'abonner à sa chaîne. Les artistes
            // de MikeTune devenaient des abonnements, qui arrivaient dans ceux de MikeTube (et les chaînes suivies
            // dans MikeTube pouvaient arriver comme artistes). Les artistes restent ceux de MikeTune.
            jobs += { playlists(context, full, Playlists.get(context), music = true) }
            jobs += { AccountListens.sync(context, full) }
        } else {
            val library = VideoLibrary.get(context)
            jobs += { sync(context, full, Lists.subscriptions(SubscriptionStore.get(context))) }
            jobs += { likedVideos(context, full, library) }
            jobs += { sync(context, full, Lists.later(library)) }
            jobs += { playlists(context, full, Playlists.videos(context), music = false) }
            jobs += { AccountHistory.sync(context, full) }
        }
        jobs.map { job -> async { attempt { job() } } }.awaitAll().firstNotNullOfOrNull { it }
    }

    /** [block], et son erreur s'il en a une (l'annulation, elle, passe). */
    private suspend fun attempt(block: suspend () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }

    /**
     * Les envois d'une liste. YouTube refuse un élément (une vidéo supprimée…) : on passe au suivant. Le réseau
     * manque : on n'insiste pas, [check] le signale une fois retenu ce qui est déjà parti.
     */
    private class Sender {
        private var problem: Throwable? = null

        suspend fun send(block: suspend () -> Unit): Boolean {
            if (problem != null) return false
            return when (val e = attempt(block)) {
                null -> true
                is IOException, is YouTubeAccount.NotSignedIn -> { problem = e; false }
                else -> false
            }
        }

        val failed: Boolean get() = problem != null

        fun check() { problem?.let { throw it } }
    }

    /**
     * Les vidéos « J'aime » de MikeTube (4.4.1). Un cœur mis dans MikeTune est un « J'aime » du compte, et YouTube les
     * mélange tous dans la même liste : les favoris de MikeTune arrivaient ici. Ceux que YouTube Music compte comme de la
     * musique ne viennent plus, et ceux déjà venus sortent (d'ici seulement : le compte n'est pas touché).
     */
    private suspend fun likedVideos(context: Context, full: Boolean, library: VideoLibrary) {
        if (!full) return sync(context, false, Lists.liked(library) { error("pas de lecture") })
        val prefs = prefs(context)
        var first: Read<Map<String, VideoItem>>? = Remote.liked("LL", music = false)
        val music = Remote.liked("LM", music = true).items // (après l'autre : un cœur tout juste mis est dans les deux)
        val local = library.liked.value.mapNotNullTo(HashSet()) { videoIdOf(it.url) }
        // Au premier passage : ceux jamais regardés dans MikeTube n'y ont pas été aimés
        val came = prefs.getString("jaime:morceaux", null)?.let(::keySet) ?: run {
            val watched = WatchHistory.get(context).snapshot().mapNotNullTo(HashSet()) { videoIdOf(it.url) }
            ((local intersect music.keys) - watched).also { prefs.edit().putString("jaime:morceaux", JSONArray(it.toList()).toString()).apply() }
        }
        val songs = LikedSongs.toDrop(local, music.mapValues { it.value.musicType }, came, library.likedByHand)
        if (songs.isNotEmpty()) {
            // La base d'abord, et sur le disque : l'inverse passerait pour des « J'aime » retirés ici, à enlever du compte
            val base = prefs.getString("base:jaime", null)?.let(::keySet)
            if (base == null || prefs.edit().putString("base:jaime", JSONArray((base - songs).toList()).toString()).commit()) library.dropLiked(songs)
        }
        val base = prefs.getString("base:jaime", null)?.let(::keySet).orEmpty()
        sync(context, true, Lists.liked(library) {
            val read = first ?: Remote.liked("LL", music = false)
            first = null
            val here = library.liked.value.mapNotNullTo(HashSet()) { videoIdOf(it.url) }
            Read(read.items.filterKeys { LikedSongs.comes(it, music.keys, here, base) }, read.complete)
        })
    }

    /** Ce qu'une lecture du compte a donné ; [complete] : jusqu'au bout. */
    internal class Read<T>(val items: T, val complete: Boolean)

    /** Une liste synchronisée : ses éléments par clé, ici et sur le compte, et comment ajouter ou retirer. */
    internal class SyncList<T>(
        val id: String,
        val local: () -> Map<String, T>,
        val remote: suspend () -> Read<Map<String, T>>,
        val addLocal: (List<T>) -> Unit,
        val removeLocal: (Set<String>) -> Unit,
        val addRemote: suspend (String, T) -> Unit,
        val removeRemote: suspend (String) -> Unit,
    )

    private suspend fun <T> sync(context: Context, full: Boolean, list: SyncList<T>) {
        val prefs = prefs(context)
        val base = prefs.getString("base:" + list.id, null)?.let(::keySet)
        if (!full && base == null) return // jamais synchronisée : la synchro complète d'abord
        val recent = SyncRecent(prefs.getString("envois:" + list.id, null), System.currentTimeMillis())
        var read = if (full) list.remote() else null
        // Des éléments d'ici absents du compte : relu une fois, une réponse à trous ne doit rien retirer
        if (read != null && base != null) {
            val first = read.items
            if (list.local().keys.count { it in base && it !in first } > SURE_REMOVALS) {
                val again = list.remote()
                read = Read(first + again.items, read.complete && again.complete)
            }
        }
        val local = list.local()
        val remote = read?.items
        val there = remote?.let {
            val missing = local.keys.count { key -> base != null && key in base && key !in it }
            recent.settle(it.keys, base, local.keys, complete = read.complete && !doubtful(prefs, list.id, missing, base?.size ?: 0))
        }
        remote?.let { recent.confirm(it.keys) }
        val plan = SyncMerge.plan(local.keys, there, base)
        if (plan.addLocal.isNotEmpty()) list.addLocal(remote!!.filterKeys { it in plan.addLocal }.values.toList())
        if (plan.removeLocal.isNotEmpty()) list.removeLocal(plan.removeLocal)
        val added = HashSet<String>()
        val removed = HashSet<String>()
        val sender = Sender()
        // Le plus récent en dernier : le compte met le dernier « J'aime » en premier
        local.keys.filter { it in plan.addRemote }.reversed().forEach { key -> if (sender.send { list.addRemote(key, local.getValue(key)); pause() }) added += key }
        plan.removeRemote.forEach { key -> if (sender.send { list.removeRemote(key); pause() }) removed += key }
        recent.added(added)
        recent.removed(removed)
        val next = SyncMerge.nextBase(local.keys, there, base, plan, added, removed)
        prefs.edit().putString("base:" + list.id, JSONArray(next.toList()).toString()).putString("envois:" + list.id, recent.json()).apply()
        sender.check()
    }

    /**
     * Beaucoup de retraits d'un coup sur le compte ([missing]) : crus seulement s'ils y sont encore à une synchro
     * suivante, [DOUBT_MS] après au moins (4.7.0). Une page coupée retirait sinon toute la fin d'une playlist.
     */
    private fun doubtful(prefs: SharedPreferences, id: String, missing: Int, of: Int): Boolean {
        val key = "doute:$id"
        val since = prefs.getLong(key, 0L)
        val now = System.currentTimeMillis()
        if (missing <= MANY_REMOVALS && (missing <= HALF_REMOVALS || missing * 2 <= of)) {
            if (since != 0L) prefs.edit().remove(key).apply()
            return false
        }
        if (since == 0L) prefs.edit().putLong(key, now).apply()
        return since == 0L || now - since < DOUBT_MS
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
        val sender = Sender()
        // Une playlist créée à l'instant peut manquer dans la liste du compte : elle y est
        val fresh = SyncRecent(prefs.getString("envois:$prefix", null), System.currentTimeMillis())
        val listed = if (full) Remote.ownPlaylists() else null
        val remote = listed?.plus(links.values.filter { it !in listed && fresh.isAdded(it) }.associateWith { prefs.getString("nom:$it", null).orEmpty() })
        // Garde-fou : plus de la moitié des playlists liées absentes du compte d'un coup (une page mal lue), on
        // ne touche à rien plutôt que de les supprimer ici
        if (remote != null) {
            val missing = links.values.count { it in synced && it !in remote }
            if (missing > 1 && missing * 2 > synced.size) return
        }
        val now = HashSet(synced)
        fun nameOf(rid: String) = prefs.getString("nom:$rid", null)
        val edit = prefs.edit()
        // Retenu au fur et à mesure (4.7.0) : coupée au milieu, la synchro recréait des playlists en double
        fun keep() = edit.putString("liens:$prefix", JSONObject(links as Map<*, *>).toString())
            .putString("listes:$prefix", JSONArray(now.toList()).toString())
            .putString("effacees:$prefix", JSONArray(erased.toList().takeLast(MAX_ERASED)).toString())
            .putString("ignorees:$prefix", JSONArray(ignored.toList().takeLast(MAX_ERASED)).toString())
            .putString("envois:$prefix", fresh.json())
            .apply()
        // Les playlists liées, lues quelques-unes à la fois (4.5.1) : une par une, la synchro était longue
        val pages = coroutineScope {
            val gate = Semaphore(READS)
            // Celles à importer aussi (4.7.0)
            val linked = links.filter { (local, rid) -> remote != null && rid in remote && store.get(local) != null }.values
            val new = remote?.keys.orEmpty().filter { it !in links.values && it !in erased && it !in synced && it !in ignored }
            (linked + new).distinct()
                .map { rid ->
                    async {
                        rid to gate.withPermit {
                            var page: Remote.Page? = null
                            sender.send { page = Remote.playlistPage(rid, music) }
                            page
                        }
                    }
                }.awaitAll().toMap()
        }

        // Les playlists d'ici
        for (playlist in store.items.value) {
            var rid = links[playlist.id]
            if (rid != null && remote != null && rid !in remote) {
                // Supprimée sur le compte : supprimée ici aussi (si elle avait déjà été synchronisée). Vérifié d'abord
                // (4.7.0) : si ses morceaux se lisent encore, c'est la liste du compte qui était incomplète
                if (rid in synced) {
                    val gone = rid
                    var alive = false
                    sender.send { alive = Remote.playlistPage(gone, music).items.isNotEmpty() }
                    if (alive || sender.failed) continue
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
                val ids = videoIds(playlist.items)
                var created: String? = null
                if (twin == null) sender.send { created = Remote.createPlaylist(playlist.name, ids.take(CHUNK)) }
                rid = twin ?: created ?: continue
                links[playlist.id] = rid
                if (twin == null) {
                    val target = rid
                    val there = ids.take(CHUNK) + ids.drop(CHUNK).chunked(CHUNK).flatMap { Remote.appendAll(target, it, sender).keys }
                    val sent = JSONArray(there).toString()
                    SyncRecent(null, System.currentTimeMillis()).let { it.added(there); edit.putString("envois:$rid", it.json()) }
                    fresh.added(listOf(rid))
                    edit.putString("base:pl:$rid", sent).putString("ordre:$rid", sent).putString("nom:$rid", playlist.name)
                    now += rid
                    keep()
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
                if (!sender.send { Remote.renamePlaylist(id, name) }) name = baseName // (réessayé la prochaine fois)
            }
            edit.putString("nom:$id", name)
            now += id
            keep()
            // Les morceaux (illisibles cette fois : la prochaine)
            if (full && remote != null && id in pages && pages[id] == null) continue
            sender.send { songs(prefs, full, store, playlist.id, id, music, pages[id]) }
        }

        // Les playlists du compte qui ne sont liées à rien ici
        val gone = links.filterKeys { store.get(it) == null }
        gone.forEach { (localId, rid) ->
            // Dans MikeTune, une playlist de vidéos (importée avant 4.4.3) est seulement retirée d'ici : elle reste
            // sur le compte (et dans MikeTube)
            if (music) {
                var items: List<VideoItem> = emptyList()
                if (!sender.send { items = Remote.playlistItems(rid, music = true) }) return@forEach
                if (items.isNotEmpty() && !musical(items)) {
                    links.remove(localId)
                    now -= rid
                    ignored += rid
                    edit.remove("base:pl:$rid").remove("ordre:$rid").remove("nom:$rid")
                    return@forEach
                }
            }
            // Supprimée ici : supprimée sur le compte
            if (sender.send { Remote.deletePlaylist(rid) }) {
                links.remove(localId)
                now -= rid
                erased += rid
                edit.remove("base:pl:$rid").remove("ordre:$rid").remove("nom:$rid")
            }
        }
        val imported = ArrayList<Triple<String, String, List<VideoItem>>>()
        remote?.forEach { (rid, name) ->
            if (rid in links.values) return@forEach
            if (rid in erased) {
                // Supprimée d'ici mais toujours sur le compte : on la supprime encore, sans la réimporter
                sender.send { Remote.deletePlaylist(rid) }
                return@forEach
            }
            if (rid in synced) return@forEach // déjà vue, puis supprimée ici : déjà retirée plus haut
            if (rid in ignored) return@forEach
            val items = pages[rid]?.items ?: return@forEach
            if (music && !musical(items)) {
                // Des vidéos, ou vide (elle sera regardée à nouveau à la prochaine synchro) : pas dans MikeTune
                if (items.isNotEmpty()) ignored += rid
                return@forEach
            }
            imported += Triple(rid, name, items)
        }
        // Toutes en une écriture : une par une, tout le fichier des playlists était réécrit deux fois par playlist
        store.createAll(imported.map { (_, name, items) -> name to items }).zip(imported).forEach { (created, from) ->
            val (rid, name, items) = from
            links[created.id] = rid
            val read = JSONArray(items.mapNotNull { videoIdOf(it.url) }).toString()
            edit.putString("base:pl:$rid", read).putString("ordre:$rid", read).putString("nom:$rid", name)
            now += rid
        }
        listed?.let { fresh.confirm(it.keys) }
        keep()
        sender.check()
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
        val before = ids()
        val read = full || kept == null || SyncOrder.changed(before, kept) || before.any { it !in base!! }
        var page = if (read) already ?: Remote.playlistPage(id, music) else null
        if (page != null && base != null) {
            val first = page
            // Des morceaux d'ici absents du compte : relu une fois, une réponse à trous ne doit rien retirer
            if (before.count { it in base && it !in first.keys } > SURE_REMOVALS) page = first + Remote.playlistPage(id, music)
        }
        val local = ids()
        val now = System.currentTimeMillis()
        val recent = SyncRecent(prefs.getString("envois:$id", null), now)
        val hidden = page?.places?.keys.orEmpty()
        val present = page?.let {
            val missing = local.count { key -> base != null && key in base && key !in it.keys && key !in hidden }
            recent.settle(it.keys, base, local.toSet(), hidden, it.complete && !doubtful(prefs, "pl:$id", missing, base?.size ?: 0))
        }
        // Ce que le compte montre, sans les retraits qui viennent de partir
        val remote = page?.items?.associateBy { videoIdOf(it.url)!! }?.filterKeys { it in present!! }
        page?.let { recent.confirm(it.keys) }
        // Première fois, et pas lue jusqu'au bout : ce qui manque passerait pour des morceaux d'ici
        if (base == null && page?.complete == false) return
        val plan = SyncMerge.plan(local.toSet(), present, base).let { if (base == null && present != null) SyncMerge.follow(it, local.toSet(), present) else it }

        // Le plus récent en dernier, comme ajoutés un par un
        val sent = LinkedHashSet<String>()
        val places = HashMap(page?.places.orEmpty())
        val sender = Sender()
        local.reversed().filter { it in plan.addRemote }.chunked(CHUNK).forEach { keys ->
            Remote.appendAll(id, keys, sender).forEach { (key, place) -> sent += key; place?.let { places[key] = it } }
        }
        val removed = HashSet<String>()
        plan.removeRemote.chunked(CHUNK).forEach { removed += Remote.removeAll(id, it, sender) }
        recent.added(sent)
        recent.removed(removed)

        val edit = prefs.edit()
        if (remote != null) {
            val here = local.filter { it !in plan.removeLocal }
            val hereSet = here.toHashSet()
            // L'ordre qu'on vient d'envoyer, tant que le compte peut encore montrer l'ancien
            val shown = remote.keys.filter { it !in removed }
            val justMoved = kept != null && now - prefs.getLong("ordonnee:$id", 0L) in 0 until SyncRecent.TTL_MS
            val there = if (justMoved) shown.toHashSet().let { k -> SyncOrder.merge(kept!!.filter(k::contains), shown) } else shown
            // Sans ce qui reste à retirer du compte
            val wanted = SyncOrder.target(here, there.filter { it in hereSet || it in plan.addLocal }, kept, plan.addLocal)
            if (wanted != local) store.arrange(localId, local, wanted, plan.addLocal.mapNotNull { remote[it] }, plan.removeLocal) { youTubeId(it.url) }
            val current = there + sent.filter { it !in remote }
            val onAccount = current.toHashSet()
            val order = Remote.reorder(id, current, SyncOrder.merge(wanted.filter { it in onAccount }, current), places)
            if (order != current) edit.putLong("ordonnee:$id", now)
            // Ce que le compte ne montre pas encore garde sa place dans l'ordre retenu
            val unseen = present!!.filterTo(HashSet()) { it !in onAccount }
            val whole = if (unseen.isEmpty() || kept == null) order else SyncOrder.merge(order, kept.filter { it in onAccount || it in unseen })
            edit.putString("ordre:$id", JSONArray(whole).toString())
        }
        val next = SyncMerge.nextBase(local.toSet(), present, base, plan, sent, removed)
        edit.putString("base:pl:$id", JSONArray(next.toList()).toString()).putString("envois:$id", recent.json()).apply()
        sender.check()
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

    private fun <T> Read<List<T>>.keyed(key: (T) -> String): Read<Map<String, T>> = Read(items.associateBy(key), complete)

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
            remote = { Remote.subscriptions().keyed { it.channelId } },
            addLocal = { store.addAll(it) },
            removeLocal = { keys -> keys.forEach(store::remove) },
            addRemote = { key, _ -> Remote.subscribe(key, true) },
            removeRemote = { key -> Remote.subscribe(key, false) },
        )

        fun liked(library: VideoLibrary, read: suspend () -> Read<Map<String, VideoItem>>) = SyncList(
            id = "jaime",
            local = { library.liked.value.filter { videoIdOf(it.url) != null }.associateBy { videoIdOf(it.url)!! } },
            remote = read,
            addLocal = { library.addLiked(it) },
            removeLocal = { keys -> library.liked.value.filter { videoIdOf(it.url) in keys }.forEach { library.removeLiked(it.url) } },
            addRemote = { key, _ -> Remote.like(key, true, music = false) },
            removeRemote = { key -> Remote.like(key, false, music = false) },
        )

        fun later(library: VideoLibrary) = SyncList(
            id = "plus_tard",
            local = { library.later.value.filter { videoIdOf(it.url) != null }.associateBy { videoIdOf(it.url)!! } },
            remote = { Remote.liked("WL", music = false) },
            addLocal = { library.addLater(it) },
            removeLocal = { keys -> library.later.value.filter { videoIdOf(it.url) in keys }.forEach { library.removeLater(it.url) } },
            addRemote = { key, _ -> Remote.addToPlaylist("WL", listOf(key)) },
            removeRemote = { key -> Remote.removeFromPlaylist("WL", key) },
        )

        fun likedSongs(favorites: Favorites) = SyncList(
            id = "favoris",
            local = { favorites.items.value.filter { youTubeId(it.url) != null }.associateBy { youTubeId(it.url)!! } },
            remote = { Remote.liked("LM", music = true) },
            addLocal = { favorites.addAll(it, atTop = true) }, // 4.4.9 : en tête, comme un cœur mis ici (« J'aime » : le plus récent d'abord)
            removeLocal = { keys -> favorites.removeAll { youTubeId(it.url) in keys } },
            addRemote = { key, _ -> Remote.like(key, true, music = true) },
            removeRemote = { key -> Remote.like(key, false, music = true) },
        )

        /** Les albums (pas les playlists sauvegardées) : par leur identifiant MPREb_. */
        fun albums(library: MusicLibrary) = SyncList(
            id = "albums",
            local = { library.albums.value.filter { it.albumId?.startsWith("MPREb_") == true }.associateBy { it.albumId!! } },
            remote = { Remote.savedAlbums().keyed { it.albumId!! } },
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

        suspend fun subscriptions(): Read<List<Subscription>> = pages(music = false, first = JSONObject().put("browseId", "FEchannels")) { AccountParser.channels(it) }

        class Page(val items: List<VideoItem>, val places: Map<String, String>, val complete: Boolean) {
            val keys: Set<String> = items.mapNotNullTo(LinkedHashSet()) { videoIdOf(it.url) }

            /** Deux lectures de la même playlist : ce que l'une des deux a vu y est. */
            operator fun plus(other: Page) = Page((items + other.items).distinctBy { it.url }, other.places + places, complete && other.complete)
        }

        /** Une liste de vidéos, par identifiant. */
        suspend fun liked(id: String, music: Boolean): Read<Map<String, VideoItem>> =
            playlistPage(id, music).let { page -> Read(page.items.associateBy { videoIdOf(it.url)!! }, page.complete) }

        suspend fun playlistItems(id: String, music: Boolean): List<VideoItem> = playlistPage(id, music).items

        /** Les vidéos d'une playlist, et la place de chacune (`setVideoId`, pour les déplacer). */
        suspend fun playlistPage(id: String, music: Boolean): Page {
            val places = HashMap<String, String>()
            val list: (JSONObject) -> JSONObject = if (music) AccountParser::shelf else { it -> it }
            val read = pages(music, JSONObject().put("browseId", "VL$id"), list) { root ->
                AccountParser.places(root).forEach { (video, place) -> places.putIfAbsent(video, place) }
                if (music) AccountParser.find(root, "musicResponsiveListItemRenderer").mapNotNull { YTMusicParser.song(it) }
                // Sans place dans la playlist alors que d'autres en ont une : une suggestion
                else AccountParser.videos(root).filter { places.isEmpty() || videoIdOf(it.url) in places }
            }
            return Page(read.items.filter { videoIdOf(it.url) != null }.distinctBy { it.url }, places, read.complete)
        }

        suspend fun savedAlbums(): Read<List<MusicCollection>> =
            pages(music = true, JSONObject().put("browseId", "FEmusic_liked_albums")) { root ->
                AccountParser.find(root, "musicTwoRowItemRenderer").mapNotNull { MusicAccountParser.album(it) } +
                    AccountParser.find(root, "musicResponsiveListItemRenderer").mapNotNull { YTMusicParser.album(it) }
            }.let { read -> Read(read.items.filter { it.albumId != null }, read.complete) }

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
                JSONObject().put("title", name).put("privacyStatus", "PRIVATE").put("videoIds", JSONArray(videoIds)),
            )
            return AccountParser.createdPlaylist(root) ?: error("playlist non créée")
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

        /**
         * Ajoute [keys] à la fin, en un seul envoi (4.7.0 ; un par un avant), et donne la place de ceux qui y sont. Si
         * YouTube refuse le lot (une vidéo supprimée dedans), un par un.
         */
        suspend fun appendAll(id: String, keys: List<String>, sender: Sender): Map<String, String?> {
            val out = LinkedHashMap<String, String?>()
            if (keys.size > 1) {
                val done = sender.send {
                    val root = edit(id, *keys.map { JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", it) }.toTypedArray())
                    val places = AccountParser.addedPlaces(root)
                    keys.forEach { out[it] = places[it] }
                }
                pause()
                if (done || sender.failed) return out
            }
            keys.forEach { key -> sender.send { out[key] = append(id, key) }; pause() }
            return out
        }

        /** Retire [keys] en un seul envoi (un par un si YouTube refuse le lot) ; renvoie ceux qui sont partis. */
        suspend fun removeAll(id: String, keys: List<String>, sender: Sender): Set<String> {
            if (keys.size > 1) {
                val done = sender.send { edit(id, *keys.map { JSONObject().put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID").put("removedVideoId", it) }.toTypedArray()) }
                pause()
                if (done) return keys.toSet()
                if (sender.failed) return emptySet()
            }
            return keys.filterTo(HashSet()) { key -> sender.send { removeFromPlaylist(id, key) }.also { pause() } }
        }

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
        private suspend fun <T> pages(music: Boolean, first: JSONObject, list: (JSONObject) -> JSONObject = { it }, read: (JSONObject) -> List<T>): Read<List<T>> {
            val out = ArrayList<T>()
            var root = YouTubeAccount.call("browse", first, music)
            repeat(MAX_PAGES) {
                val part = list(root)
                val found = read(part)
                out += found
                // Une suite sans rien de nouveau (les suggestions sous une playlist) : la fin
                val token = AccountParser.continuation(part)?.takeIf { found.isNotEmpty() } ?: return Read(out, true)
                root = YouTubeAccount.call(
                    "browse",
                    JSONObject().put("continuation", token),
                    music,
                    query = if (music) "&ctoken=$token&continuation=$token&type=next" else "",
                )
            }
            return Read(out, false)
        }
    }
}

/** Les morceaux de MikeTune dans les « J'aime » du compte, vus de MikeTube (4.4.1 ; à part, pour les tests). */
internal object LikedSongs {
    /**
     * Ceux à sortir des « J'aime » d'ici ([local]) : dans la musique aimée du compte ([music], avec le type de chacun), jamais
     * aimés à la main ici, et soit la version audio d'un album (pas une vidéo), soit [came], venus par la synchro.
     */
    fun toDrop(local: Set<String>, music: Map<String, String?>, came: Set<String>, byHand: Set<String>): Set<String> =
        local.filterTo(HashSet()) { it in music && it !in byHand && (it in came || music[it] == "MUSIC_VIDEO_TYPE_ATV") }

    /**
     * Un « J'aime » du compte compte-t-il ici ? Pas la musique, sauf si elle est déjà ici, ou l'était ([base]) : retirée ici
     * depuis, elle doit être vue pour être retirée du compte.
     */
    fun comes(key: String, music: Set<String>, local: Set<String>, base: Set<String>): Boolean = key !in music || key in local || key in base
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
        /** Les retraits mis de côté par le garde-fou (un côté vide). */
        val held: Set<String> = emptySet(),
    )

    /** Un côté vide alors que la base avait plus d'éléments que ça : on ne retire rien. */
    private const val SAFE_REMOVALS = 5

    fun plan(local: Set<String>, remote: Set<String>?, base: Set<String>?): Plan {
        if (remote == null) {
            if (base == null) return Plan(emptySet(), emptySet(), emptySet(), emptySet())
            val removeRemote = base - local
            val held = if (emptied(local, base)) removeRemote else emptySet()
            return Plan(emptySet(), emptySet(), local - base, removeRemote - held, held)
        }
        if (base == null) return Plan(remote - local, emptySet(), local - remote, emptySet())
        var removeLocal = (local - remote).intersect(base)
        var removeRemote = (remote - local).intersect(base)
        val held = HashSet<String>()
        if (emptied(remote, base)) { held += removeLocal; removeLocal = emptySet() }
        if (emptied(local, base)) { held += removeRemote; removeRemote = emptySet() }
        return Plan(remote - local - base, removeLocal, local - remote - base, removeRemote, held)
    }

    /**
     * Une liste jamais synchronisée d'ici, dont la plupart des morceaux sont déjà sur le compte : une vieille copie (celle
     * d'un autre appareil, ou d'avant une déconnexion). C'est la liste du compte qui compte (4.9.0) : les réunir ramenait
     * sur tous les appareils ce qui avait été retiré depuis.
     */
    fun follow(plan: Plan, local: Set<String>, there: Set<String>): Plan =
        if (local.count { it in there } * 2 <= local.size) plan
        else Plan(plan.addLocal, plan.addRemote, emptySet(), plan.removeRemote, plan.held)

    /**
     * Seul un côté soudain vide est mis en doute (un fichier ou une page mal lus). Avant 4.9.0, retirer plus de la moitié
     * d'une liste ne passait jamais. Les retraits vus sur le compte ont déjà été relus, ou confirmés par une autre synchro.
     */
    private fun emptied(side: Set<String>, base: Set<String>) = side.isEmpty() && base.size > SAFE_REMOVALS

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
