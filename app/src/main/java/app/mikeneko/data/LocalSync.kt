package app.mikeneko.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * La synchro entre Mikeneko sur un même réseau privé (2.17.0), sans compte ni serveur.
 *
 * - **Lier deux appareils** : l'un affiche un PIN tiré au hasard ([showPin]), l'autre le tape
 *   ([joinWithPin]). Ils gardent alors un secret commun : ils sont **liés** ([links]).
 * - **Ensuite, tout seuls** : tant que l'appli tourne, chaque appareil lié ouvre sa porte et
 *   s'annonce sur le réseau ([start]) ; quand deux appareils liés se retrouvent sur le même réseau
 *   (n'importe lequel : maison, partage de connexion…), ils se resynchronisent sans PIN, puis
 *   régulièrement tant qu'ils restent ensemble. « Arrêter la synchro » ([unlink]) défait le lien ;
 *   l'autre appareil le défait aussi à la rencontre suivante.
 * - **Ce qui passe** : chacun envoie sa sauvegarde (celle de Réglages › Sauvegarde, [MikenekoBackup])
 *   et fusionne celle de l'autre sans rien effacer.
 *
 * L'idée vient de LocalSend (projet libre) : s'annoncer sur le réseau local et se parler directement.
 *
 * Sécurité : une clé d'échange à usage unique (ECDH P-256) de chaque côté ; la clé de chiffrement
 * (AES-GCM) vient du secret commun de l'échange ET du PIN (ou, une fois liés, du secret gardé).
 * Quelqu'un qui écoute le réseau ne lit rien ; un mauvais PIN ne déchiffre rien ; 5 essais ratés et un
 * nouveau PIN est tiré. Le seul risque connu : pendant la minute de l'appairage, un attaquant actif
 * placé entre les deux appareils pourrait deviner le PIN (comme tout appairage par code court sans
 * échange spécial, dit PAKE). Une fois liés, plus de PIN : le secret gardé fait 256 bits.
 */
object LocalSync {
    private const val SERVICE_TYPE = "_mikeneko._tcp."
    private const val PROTOCOL = 2
    private const val DOOR_PORT = 53_318
    private val GOODBYE = "mikeneko-adieu".toByteArray()
    private const val MAX_FRAME = 64 * 1024 * 1024
    private const val MAX_TRIES = 5
    /** Deux appareils liés ensemble : pas plus d'une synchro toutes les 5 min, et une toutes les 15 min. */
    private const val MIN_GAP_MS = 5 * 60_000L
    private const val PERIOD_MS = 15 * 60_000L
    /** Une TV dont l'appli est gelée accepte la connexion sans jamais répondre : on n'attend pas une minute. */
    private const val TV_TIMEOUT_MS = 6_000

    /** Un Mikeneko trouvé sur le réseau. [waitingPin] : il affiche un PIN en ce moment. [tv] : MikeTube sur une TV (4.2.0). */
    data class Peer(val id: String, val name: String, val host: String, val port: Int, val waitingPin: Boolean, val tv: Boolean = false)

    /** Une vidéo envoyée par un appareil lié (4.2.0) : la TV la lance, à [positionMs]. */
    data class CastRequest(
        val url: String,
        val positionMs: Long,
        val from: String,
        /** La playlist du téléphone (4.3.0) : la TV l'enchaîne. */
        val list: List<VideoItem> = emptyList(),
        val listTitle: String? = null,
    )

    /**
     * Un appareil lié. [lastSync] : la dernière synchro réussie (ms), 0 si jamais. [host] / [port] : où on
     * l'a joint la dernière fois (essayé quand la découverte ne le montre pas : réseaux qui bloquent mDNS).
     */
    data class Link(val id: String, val name: String, val secret: String, val lastSync: Long, val host: String? = null, val port: Int = 0)

    sealed interface State {
        data object Idle : State
        /** On attend l'autre appareil : il doit taper [pin]. [address] : à taper à la main si la liste ne le montre pas. */
        data class Waiting(val pin: String, val name: String, val address: String?) : State
        data object Syncing : State
        /** Ce que la synchro a apporté ici. */
        data class Done(val added: MikenekoBackup.Added, val peer: String) : State
        data class Failed(val reason: Reason) : State
    }

    enum class Reason { WrongPin, Network }

    private val _state = MutableStateFlow<State>(State.Idle)
    /** L'appairage par PIN en cours (l'écran de synchro). */
    val state: StateFlow<State> = _state.asStateFlow()

    private val _links = MutableStateFlow<List<Link>>(emptyList())
    val links: StateFlow<List<Link>> = _links.asStateFlow()

    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    /** Les Mikeneko vus sur le réseau en ce moment. */
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()
    private val syncing = Mutex()
    private var appContext: Context? = null
    private var server: ServerSocket? = null
    private var serverJob: Job? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var loopJob: Job? = null
    /** Le PIN affiché en ce moment (null : on n'appaire pas). */
    @Volatile private var pin: String? = null
    /** Le PIN est affiché par une TV pour se connecter à YouTube (4.2.0) : elle accepte le compte que le téléphone envoie. */
    @Volatile private var accountWanted = false
    /** Cet appareil est une TV (MikeTube, ui/tv) : il le dit dans son annonce, les téléphones liés peuvent lui envoyer des vidéos. */
    @Volatile private var isTv = false

    /** Cette TV montre MikeTube en ce moment (4.3.1) : elle ne s'annonce que là (gelée derrière une autre appli, elle ne répondrait pas). */
    @Volatile private var tvShown = false
    /** Combien d'écrans du téléphone cherchent une TV (le bouton cast, le sélecteur). */
    private var tvWatchers = 0

    private val _castLinks = MutableStateFlow<List<Link>>(emptyList())
    /** Liés pour le cast seulement (4.3.1, le code tapé une fois) : rien n'est synchronisé avec eux. */
    val castLinks: StateFlow<List<Link>> = _castLinks.asStateFlow()

    /** Un téléphone demande à caster pour la première fois : le code que la TV montre, et son nom. */
    data class CastPin(val code: String, val from: String)
    private val _castPin = MutableStateFlow<CastPin?>(null)
    val castPin: StateFlow<CastPin?> = _castPin.asStateFlow()
    private var castPinJob: Job? = null
    private var castPinTries = 0

    private val _castRequests = kotlinx.coroutines.flow.MutableSharedFlow<CastRequest>(extraBufferCapacity = 4)
    /** Les vidéos envoyées ici par un téléphone lié (la TV les lance). */
    val castRequests: kotlinx.coroutines.flow.SharedFlow<CastRequest> = _castRequests
    private var wrongTries = 0
    /** Ce qui garde la porte ouverte : des appareils liés, l'écran de synchro. */
    private var screenOpen = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("synchro", Context.MODE_PRIVATE)

    /** L'identifiant de cet appareil pour la synchro (tiré une fois). */
    fun deviceId(context: Context): String {
        val p = prefs(context)
        return p.getString("id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
    }

    /** Le nom de cet appareil, montré à l'autre : le pseudo du profil (2.18.0), sinon le modèle du téléphone. */
    fun deviceName(): String =
        // Une TV : son nom à elle (« Salon »…), pas le pseudo, le même que sur le téléphone
        appContext?.takeIf { isTv }?.let { android.provider.Settings.Global.getString(it.contentResolver, android.provider.Settings.Global.DEVICE_NAME) }?.takeIf { it.isNotBlank() }
            ?: ProfileStore.profile.value.pseudo.takeIf { it.isNotBlank() }
            ?: Build.MODEL?.takeIf { it.isNotBlank() } ?: "Mikeneko"

    private fun loadLinks(context: Context) {
        _links.value = runCatching {
            val array = JSONArray(prefs(context).getString("liens", "[]"))
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                Link(o.getString("id"), o.optString("nom"), o.getString("secret"), o.optLong("derniere"), o.optString("hote").ifEmpty { null }, o.optInt("port"))
            }
        }.getOrDefault(emptyList())
        _castLinks.value = runCatching {
            val array = JSONArray(prefs(context).getString("liens_cast", "[]"))
            (0 until array.length()).map { array.getJSONObject(it) }.map { Link(it.getString("id"), it.optString("nom"), it.getString("secret"), 0L) }
        }.getOrDefault(emptyList())
    }

    private fun saveCastLinks(context: Context, list: List<Link>) = synchronized(this) {
        _castLinks.value = list
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("id", it.id).put("nom", it.name).put("secret", it.secret)) }
        prefs(context).edit().putString("liens_cast", array.toString()).apply()
    }

    private fun saveLinks(context: Context, list: List<Link>) {
        _links.value = list
        val array = JSONArray()
        list.forEach {
            array.put(JSONObject().put("id", it.id).put("nom", it.name).put("secret", it.secret).put("derniere", it.lastSync).put("hote", it.host ?: "").put("port", it.port))
        }
        prefs(context).edit().putString("liens", array.toString()).apply()
    }

    private fun upsertLink(context: Context, link: Link) =
        synchronized(this) { saveLinks(context, _links.value.filterNot { it.id == link.id } + link) }

    private fun touchLink(context: Context, id: String, host: String?, port: Int) = synchronized(this) {
        saveLinks(context, _links.value.map {
            if (it.id != id) it else it.copy(lastSync = System.currentTimeMillis(), host = host ?: it.host, port = if (host != null) port else it.port)
        })
    }

    /**
     * « Arrêter la synchro » avec cet appareil. S'il est joignable, on le prévient tout de suite (un
     * « au revoir » chiffré avec le secret du lien : seul le vrai partenaire peut le dire) ; sinon il le
     * saura à la rencontre suivante.
     */
    fun unlink(context: Context, id: String) {
        val app = context.applicationContext
        val link = _links.value.firstOrNull { it.id == id }
        val peer = _peers.value.firstOrNull { it.id == id }
            ?: link?.host?.takeIf { link.port > 0 }?.let { Peer(link.id, link.name, it, link.port, waitingPin = false) }
        forget(app, id)
        if (link != null && peer != null) {
            scope.launch {
                runCatching { connect(app, peer.host, peer.port) { exchange(app, it, asHost = false, mode = Mode.Goodbye(link)) } }
            }
        }
    }

    private fun forget(context: Context, id: String) {
        synchronized(this) { saveLinks(context, _links.value.filterNot { it.id == id }) }
        prefs(context).edit().remove("vu_$id").apply()
        refresh(context)
    }

    // ------------------------------------------------------------------ cycle de vie

    /** Au démarrage de l'appli : s'il y a des appareils liés, on ouvre la porte et on les cherche. */
    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        ProfileStore.load(app) // le pseudo est le nom montré aux autres
        loadLinks(app)
        refresh(app)
        // Un autre réseau (une autre box, un partage de connexion…) : on s'y annonce et on y cherche à nouveau
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) = restartSoon(app)
                override fun onLinkPropertiesChanged(network: android.net.Network, properties: android.net.LinkProperties) = restartSoon(app)
            })
        }
    }

    private var restartJob: Job? = null

    private fun restartSoon(context: Context) {
        restartJob?.cancel()
        restartJob = scope.launch {
            delay(2_000) // le temps que le réseau soit vraiment là
            stopBrowsing(context)
            unannounce(context)
            refresh(context)
        }
    }

    /** Ouvre ou ferme la porte, l'annonce et la recherche selon ce qui en a besoin. */
    private fun refresh(context: Context) {
        val needed = _links.value.isNotEmpty() || screenOpen || tvShown
        if (needed) {
            openDoor(context)
            announce(context)
            browse(context)
            if (loopJob?.isActive != true) loopJob = scope.launch { autoLoop(context) }
        } else {
            loopJob?.cancel()
            loopJob = null
            // Sans rien de lié, le téléphone cherche quand même les TV pour le bouton cast
            if (tvWatchers > 0) browse(context) else stopBrowsing(context)
            unannounce(context)
            closeDoor()
        }
    }

    /** L'écran de synchro est ouvert : on se montre et on cherche, même sans appareil lié. */
    fun screenOpened(context: Context) {
        screenOpen = true
        appContext = context.applicationContext
        loadLinks(context)
        refresh(context.applicationContext)
    }

    fun screenClosed(context: Context) {
        screenOpen = false
        pin = null
        accountWanted = false
        _state.value = State.Idle
        refresh(context.applicationContext)
    }

    // ------------------------------------------------------------------ appairage par PIN

    private fun newPin(): String = (random.nextInt(900_000) + 100_000).toString()

    /**
     * Cet appareil attend l'autre : un PIN, valable tant que l'écran est ouvert. [account] : la TV attend aussi
     * un compte YouTube du téléphone ([qrCode], [joinForAccount]).
     */
    fun showPin(context: Context, account: Boolean = false) {
        val app = context.applicationContext
        screenOpened(app)
        wrongTries = 0
        accountWanted = account
        val code = newPin()
        pin = code
        _state.value = State.Waiting(code, deviceName(), localAddress(app)?.let { a -> server?.localPort?.let { "$a:$it" } })
        announce(app) // « j'attends un PIN » dans l'annonce
    }

    // ------------------------------------------------------------------ envoyer une vidéo à la TV (4.2.0)

    /** MikeTube est affiché sur cette TV ([shown], TvRoot) ou ne l'est plus : les téléphones la voient seulement alors. */
    fun showTv(context: Context, shown: Boolean) {
        val app = context.applicationContext
        appContext = app
        isTv = true
        tvShown = shown
        refresh(app)
    }

    /** Un écran du téléphone montre les TV où MikeTube est ouvert ([on]), ou ne les montre plus. */
    fun watchTvs(context: Context, on: Boolean) {
        tvWatchers = (tvWatchers + if (on) 1 else -1).coerceAtLeast(0)
        val app = context.applicationContext
        if (on) browse(app) else refresh(app)
    }

    /** Lié (synchro ou cast seulement) : le secret à utiliser avec la TV [id]. */
    private fun castLink(id: String): Link? =
        _links.value.firstOrNull { it.id == id } ?: _castLinks.value.firstOrNull { it.id == id }

    enum class PairResult { Ok, WrongPin, Network }

    /** Première fois avec cette TV (4.3.1) : elle affiche un code. Faux si elle ne répond pas. */
    suspend fun askTvCode(context: Context, host: String, port: Int): Boolean = runCatching {
        connect(context, host, port, TV_TIMEOUT_MS) { exchange(context.applicationContext, it, asHost = false, mode = Mode.AskCode) }
    }.getOrElse { Outcome.Error } == Outcome.Played

    /** Le code affiché par la TV, tapé ici : les deux gardent un secret, pour le cast seulement (aucune donnée échangée). */
    suspend fun pairTv(context: Context, host: String, port: Int, code: String): PairResult {
        val outcome = runCatching {
            connect(context, host, port, TV_TIMEOUT_MS) { exchange(context.applicationContext, it, asHost = false, mode = Mode.PairTv(code)) }
        }.getOrElse { Outcome.Error }
        return when (outcome) {
            Outcome.Played -> PairResult.Ok
            Outcome.WrongPin -> PairResult.WrongPin
            else -> PairResult.Network
        }
    }

    /** La TV montre un code (2 min au plus) à [from], qui veut caster. */
    private fun showCastPin(from: String) {
        castPinTries = 0
        _castPin.value = CastPin(newPin(), from.take(40))
        castPinJob?.cancel()
        castPinJob = scope.launch {
            delay(120_000)
            _castPin.value = null
        }
    }

    fun hideCastPin() {
        castPinJob?.cancel()
        _castPin.value = null
    }

    /** Une conversation chiffrée avec un appareil lié, ouverte tant que dure la session (4.3.0). */
    interface Pipe {
        /** Envoie un message (jamais depuis le fil principal). */
        fun send(message: JSONObject)
        /** Attend le message suivant ; une exception quand la conversation est finie. */
        fun receive(): JSONObject
        fun close()
    }

    /**
     * Ouvre une session de télécommande avec la TV liée [id] ([app.mikeneko.cast.TvReceiver] lui répond) et la
     * donne à [block], jusqu'à ce qu'il finisse. Là où la découverte voit la TV maintenant, sinon à [host].
     */
    suspend fun openRemote(context: Context, id: String, host: String, port: Int, block: suspend (Pipe) -> Unit) {
        val app = context.applicationContext
        val link = castLink(id) ?: return
        val seen = _peers.value.firstOrNull { it.id == id }
        val at = (seen?.host ?: host) to (seen?.port ?: port)
        try {
            val outcome = connect(app, at.first, at.second, TV_TIMEOUT_MS) { exchange(app, it, asHost = false, mode = Mode.Remote(link, block), via = at) }
            // La TV ne nous connaît plus (réinstallée…) : le prochain essai redemandera un code
            if (outcome == Outcome.Unknown) {
                saveCastLinks(app, _castLinks.value.filterNot { it.id == id })
                if (_links.value.any { it.id == id }) forget(app, id)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // (injoignable, ou coupée : celui qui l'a ouverte voit que [block] n'a pas commencé, ou a fini)
        }
    }

    /** Une vidéo à lancer sur cette TV ([castRequests]). */
    fun requestCast(request: CastRequest) {
        _castRequests.tryEmit(request)
    }

    private fun pipe(socket: Socket, channel: Channel, crypto: Crypto) = object : Pipe {
        // Le compteur du chiffrement et l'écriture vont ensemble : un message à la fois
        @Synchronized override fun send(message: JSONObject) = channel.send(crypto.seal(message.toString().toByteArray()))
        override fun receive() = JSONObject(String(crypto.open(channel.receive()) ?: error("message illisible")))
        override fun close() { runCatching { socket.close() } }
    }

    // ------------------------------------------------------------------ connecter une TV (4.2.0)

    private const val QR_PREFIX = "mikeneko-tv:"

    /** Ce que montre le QR code de la TV : son adresse, sa porte et son PIN (« mikeneko-tv:192.168.1.33:53318:123456 »). */
    fun qrCode(waiting: State.Waiting): String? = waiting.address?.let { QR_PREFIX + it + ":" + waiting.pin }

    /** Un QR code de TV lu par le téléphone : (adresse, porte, PIN), ou null si ce n'en est pas un. */
    fun parseQrCode(text: String): Triple<String, Int, String>? {
        if (!text.startsWith(QR_PREFIX)) return null
        val parts = text.removePrefix(QR_PREFIX).split(':')
        if (parts.size != 3) return null
        val port = parts[1].toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null
        if (parts[0].isBlank() || parts[2].length != 6 || !parts[2].all(Char::isDigit)) return null
        return Triple(parts[0], port, parts[2])
    }

    /**
     * Le téléphone connecte la TV : appairage par le PIN du QR code (les deux sont liés et synchronisés comme
     * d'habitude) et, dans le même échange chiffré, les cookies d'une connexion à YouTube faite pour la TV
     * ([cookieHeader]). Renvoie vrai si l'échange a réussi (la TV vérifie le compte de son côté et l'affiche).
     */
    suspend fun joinForAccount(context: Context, host: String, port: Int, code: String, cookieHeader: String): Boolean {
        val app = context.applicationContext
        val outcome = syncing.withLock {
            runCatching { connect(app, host, port) { exchange(app, it, asHost = false, mode = Mode.Pin(code, cookieHeader), via = host to port) } }.getOrElse { Outcome.Error }
        }
        return outcome is Outcome.Synced
    }

    /** Se connecte à l'autre appareil avec le PIN qu'il affiche. */
    fun joinWithPin(context: Context, host: String, port: Int, code: String) {
        val app = context.applicationContext
        _state.value = State.Syncing
        scope.launch {
            val outcome = syncing.withLock {
                runCatching { connect(app, host, port) { exchange(app, it, asHost = false, mode = Mode.Pin(code.trim()), via = host to port) } }.getOrElse { Outcome.Error }
            }
            when (outcome) {
                is Outcome.Synced -> _state.value = State.Done(outcome.added, outcome.peer)
                Outcome.WrongPin -> _state.value = State.Failed(Reason.WrongPin)
                else -> _state.value = State.Failed(Reason.Network)
            }
        }
    }

    // ------------------------------------------------------------------ appareils liés

    /**
     * Synchronise maintenant avec l'appareil lié [id] : là où la découverte le voit, sinon à sa dernière
     * adresse connue. Renvoie false si on ne sait pas où le trouver.
     */
    fun syncNow(context: Context, id: String): Boolean {
        val link = _links.value.firstOrNull { it.id == id } ?: return false
        val peer = _peers.value.firstOrNull { it.id == id }
            ?: link.host?.takeIf { link.port > 0 }?.let { Peer(link.id, link.name, it, link.port, waitingPin = false) }
            ?: return false
        scope.launch { syncLinked(context.applicationContext, peer) }
        return true
    }

    /**
     * Quelque chose a changé ici (2.19.2, [AutoSync]) : une synchro avec chaque appareil lié présent sur le
     * réseau (pas plus d'une toutes les 15 s avec le même).
     */
    fun syncPresent(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        _peers.value.forEach { peer ->
            val link = _links.value.firstOrNull { it.id == peer.id } ?: return@forEach
            if (now - link.lastSync > 15_000) scope.launch { syncLinked(app, peer) }
        }
    }

    /** Les appareils liés vus sur le réseau : une synchro quand on les retrouve, puis toutes les 15 min. */
    private suspend fun autoLoop(context: Context) {
        while (true) {
            val me = deviceId(context)
            val now = System.currentTimeMillis()
            for (peer in _peers.value) {
                val link = _links.value.firstOrNull { it.id == peer.id } ?: continue
                val since = now - link.lastSync
                // Un seul des deux lance la synchro (le plus petit identifiant) ; l'autre en secours
                val turn = me < peer.id || since > 2 * PERIOD_MS
                if (turn && since > MIN_GAP_MS && (link.lastSync == 0L || since > PERIOD_MS || peerJustSeen(peer.id))) syncLinked(context, peer)
            }
            seenNow.clear()
            delay(30_000)
        }
    }

    /** Les appareils qui viennent d'apparaître sur le réseau (on vient de se retrouver). */
    private val seenNow = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private fun peerJustSeen(id: String) = id in seenNow

    private suspend fun syncLinked(context: Context, peer: Peer) {
        val link = _links.value.firstOrNull { it.id == peer.id } ?: return
        syncing.withLock {
            val outcome = runCatching { connect(context, peer.host, peer.port) { exchange(context, it, asHost = false, mode = Mode.Linked(link), via = peer.host to peer.port) } }
                .getOrElse { Outcome.Error }
            if (outcome == Outcome.Unknown) forget(context, peer.id) // l'autre a coupé la synchro
        }
    }

    // ------------------------------------------------------------------ la porte (serveur)

    private fun openDoor(context: Context) {
        if (server?.isClosed == false) return
        // Toujours la même porte si elle est libre (une adresse tapée à la main reste bonne), sinon une au hasard
        val socket = runCatching { ServerSocket(DOOR_PORT) }.getOrNull() ?: runCatching { ServerSocket(0) }.getOrNull() ?: return
        server = socket
        serverJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                // (sans le verrou des synchros sortantes : si les deux appareils se lançaient en même
                // temps, chacun attendrait l'autre jusqu'au délai d'attente)
                launch {
                    client.use {
                        it.soTimeout = 60_000
                        val outcome = runCatching { exchange(context, it, asHost = true, mode = null) }.getOrElse { Outcome.Error }
                        onHosted(context, outcome)
                    }
                }
            }
        }
    }

    private fun onHosted(context: Context, outcome: Outcome) {
        when (outcome) {
            is Outcome.Synced -> if (outcome.byPin) {
                pin = null
                _state.value = State.Done(outcome.added, outcome.peer)
                announce(context)
            }
            Outcome.WrongPin -> {
                val code = pin ?: return
                // Trop d'essais : un nouveau PIN (on ne devine pas un code qui change)
                if (++wrongTries >= MAX_TRIES) {
                    wrongTries = 0
                    pin = newPin()
                }
                val shown = _state.value as? State.Waiting
                _state.value = State.Waiting(pin ?: code, deviceName(), shown?.address)
            }
            else -> Unit
        }
    }

    private fun closeDoor() {
        serverJob?.cancel()
        serverJob = null
        runCatching { server?.close() }
        server = null
    }

    // ------------------------------------------------------------------ l'annonce et la recherche (mDNS)

    private fun nsd(context: Context) = context.getSystemService(NsdManager::class.java)

    private fun announce(context: Context) {
        val port = server?.localPort ?: return
        val manager = nsd(context) ?: return
        registration?.let { runCatching { manager.unregisterService(it) } }
        registration = null
        if (isTv && !tvShown) return
        val id = deviceId(context)
        val info = NsdServiceInfo().apply {
            serviceName = "mikeneko-" + id.take(8)
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("id", id)
            setAttribute("nom", deviceName())
            setAttribute("pin", if (pin != null) "1" else "0")
            if (isTv) setAttribute("tv", "1")
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        registration = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun unannounce(context: Context) {
        registration?.let { listener -> runCatching { nsd(context)?.unregisterService(listener) } }
        registration = null
    }

    private fun browse(context: Context) {
        if (discovery != null) return
        val manager = nsd(context) ?: return
        val me = deviceId(context)
        val pending = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        val byService = mutableMapOf<String, Peer>()

        fun publish() {
            _peers.value = synchronized(byService) { byService.values.toList() }
        }

        fun next() {
            if (resolving) return
            val info = synchronized(pending) { pending.removeFirstOrNull() } ?: return
            resolving = true
            @Suppress("DEPRECATION")
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                    resolving = false
                    next()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    resolving = false
                    @Suppress("DEPRECATION")
                    val host = info.host?.hostAddress
                    val attributes = info.attributes
                    val id = attributes["id"]?.let { String(it) }
                    if (host != null && id != null && id != me) {
                        val peer = Peer(
                            id, attributes["nom"]?.let { String(it) } ?: info.serviceName, host, info.port,
                            waitingPin = attributes["pin"]?.let { String(it) } == "1",
                            tv = attributes["tv"]?.let { String(it) } == "1",
                        )
                        val known = synchronized(byService) { byService.put(info.serviceName, peer) }
                        if (known == null) seenNow.add(id)
                        publish()
                    }
                    next()
                }
            })
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                synchronized(pending) { pending.addLast(info) }
                next()
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(byService) { byService.remove(info.serviceName) }
                publish()
            }
        }
        discovery = listener
        runCatching { manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { discovery = null }
    }

    private fun stopBrowsing(context: Context) {
        discovery?.let { listener -> runCatching { nsd(context)?.stopServiceDiscovery(listener) } }
        discovery = null
        _peers.value = emptyList()
    }

    /** L'adresse IPv4 de cet appareil sur le réseau local (pour la taper à la main). */
    private fun localAddress(context: Context): String? = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: return null
        manager.getLinkProperties(network)?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    // ------------------------------------------------------------------ l'échange

    private sealed interface Mode {
        /** [account] : les cookies YouTube à donner à une TV qui les attend (sinon null). */
        data class Pin(val code: String, val account: String? = null) : Mode
        data class Linked(val link: Link) : Mode
        /** Demander à la TV d'afficher un code, puis le lui donner (4.3.1) : liés pour le cast seulement. */
        data object AskCode : Mode
        data class PairTv(val code: String) : Mode
        /** On coupe la synchro : on le dit à l'autre, sans rien échanger. */
        data class Goodbye(val link: Link) : Mode
        /** Commander la TV liée (4.3.0) : une session, sans sauvegardes. */
        data class Remote(val link: Link, val block: suspend (Pipe) -> Unit) : Mode
    }

    private sealed interface Outcome {
        data class Synced(val added: MikenekoBackup.Added, val peer: String, val byPin: Boolean) : Outcome
        data object WrongPin : Outcome
        /** La TV a reçu la vidéo. */
        data object Played : Outcome
        /** L'autre ne nous connaît plus (il a coupé la synchro). */
        data object Unknown : Outcome
        data object Error : Outcome
    }

    private suspend fun <T> connect(context: Context, host: String, port: Int, timeoutMs: Int = 60_000, block: suspend (Socket) -> T): T =
        withContext(Dispatchers.IO) {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), minOf(8_000, timeoutMs))
                socket.soTimeout = timeoutMs
                block(socket)
            }
        }

    private class Channel(socket: Socket) {
        val input = DataInputStream(socket.getInputStream().buffered())
        val output = DataOutputStream(socket.getOutputStream().buffered())

        fun send(bytes: ByteArray) {
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }

        fun receive(): ByteArray {
            val size = input.readInt()
            require(size in 0..MAX_FRAME) { "taille" }
            return ByteArray(size).also { input.readFully(it) }
        }
    }

    /** Le bonjour : « mikeneko-sync », version, façon (pin / lien), identifiant, nom, puis la clé publique. */
    private class Hello(val mode: String, val id: String, val name: String, val key: ByteArray)

    private fun hello(mode: String, id: String, key: ByteArray): ByteArray {
        val header = listOf("mikeneko-sync", PROTOCOL.toString(), mode, id, Base64.encodeToString(deviceName().toByteArray(), Base64.NO_WRAP))
            .joinToString("|") + "|"
        return header.toByteArray(Charsets.US_ASCII) + key
    }

    private fun parse(bytes: ByteArray): Hello? {
        // L'en-tête est en ASCII (le nom est en base64) : 5 champs, puis la clé
        var bars = 0
        var end = -1
        for (i in bytes.indices) {
            if (bytes[i] == '|'.code.toByte() && ++bars == 5) {
                end = i
                break
            }
        }
        if (end < 0) return null
        val parts = String(bytes, 0, end, Charsets.US_ASCII).split('|')
        if (parts.size != 5 || parts[0] != "mikeneko-sync" || parts[1].toIntOrNull() != PROTOCOL) return null
        val name = runCatching { String(Base64.decode(parts[4], Base64.NO_WRAP)) }.getOrDefault("Mikeneko")
        return Hello(parts[2], parts[3], name, bytes.copyOfRange(end + 1, bytes.size))
    }

    /**
     * 1. bonjour dans les deux sens (celui qui se connecte dit s'il vient avec un PIN ou un lien) ;
     * 2. la clé de chiffrement = HKDF(secret ECDH, PIN ou secret du lien) ; celui qui se connecte envoie
     *    une preuve chiffrée, l'autre répond « ok » chiffré (sinon « non » ou « inconnu », en clair) ;
     * 3. les deux sauvegardes, chiffrées, puis chacun fusionne. Par PIN, les deux gardent un lien.
     */
    private suspend fun exchange(context: Context, socket: Socket, asHost: Boolean, mode: Mode?, via: Pair<String, Int>? = null): Outcome {
        val channel = Channel(socket)
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val mine = keys.public.encoded
        val me = deviceId(context)

        val peer: Hello
        val secretInput: String
        val byPin: Boolean
        if (asHost) {
            peer = parse(channel.receive()) ?: return Outcome.Error
            channel.send(hello("hote", me, mine))
            when (peer.mode) {
                "pin" -> {
                    secretInput = "pin|" + (pin ?: run { channel.send("non".toByteArray()); return Outcome.Error })
                    byPin = true
                }
                // Un téléphone veut caster (4.3.1) : le code s'affiche ici, il reviendra avec
                "demande" -> {
                    if (!tvShown) return Outcome.Error
                    showCastPin(peer.name)
                    channel.send("ok".toByteArray())
                    return Outcome.Played
                }
                "codecast" -> {
                    secretInput = "cast|" + (_castPin.value?.code ?: run { channel.send("non".toByteArray()); return Outcome.Error })
                    byPin = false
                }
                "lien", "lecture", "telecommande" -> {
                    val link = (if (peer.mode == "telecommande") castLink(peer.id) else _links.value.firstOrNull { it.id == peer.id })
                        ?: run { channel.send("inconnu".toByteArray()); return Outcome.Error }
                    secretInput = "lien|" + link.secret
                    byPin = false
                }
                else -> return Outcome.Error
            }
        } else {
            val kind = when (mode) {
                is Mode.Pin -> "pin"
                is Mode.Remote -> "telecommande"
                is Mode.AskCode -> "demande"
                is Mode.PairTv -> "codecast"
                else -> "lien"
            }
            channel.send(hello(kind, me, mine))
            peer = parse(channel.receive()) ?: return Outcome.Error
            if (mode is Mode.AskCode) return if (String(channel.receive()) == "ok") Outcome.Played else Outcome.Error
            secretInput = when (mode) {
                is Mode.PairTv -> "cast|" + mode.code
                is Mode.AskCode -> return Outcome.Error
                is Mode.Pin -> "pin|" + mode.code
                is Mode.Linked -> "lien|" + mode.link.secret
                is Mode.Goodbye -> "lien|" + mode.link.secret
                is Mode.Remote -> "lien|" + mode.link.secret
                null -> return Outcome.Error
            }
            byPin = mode is Mode.Pin
        }

        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(keys.private)
        agreement.doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer.key)), true)
        val shared = agreement.generateSecret()
        // Le sel : les deux clés publiques dans un ordre fixe (celle de l'hôte d'abord)
        val salt = MessageDigest.getInstance("SHA-256").digest(if (asHost) mine + peer.key else peer.key + mine)
        val crypto = Crypto(hkdf(shared, salt, "mikeneko-sync|$secretInput".toByteArray(), 32), asHost)

        if (asHost) {
            val proof = crypto.open(channel.receive())
            if (proof == null || String(proof) != "preuve") {
                // Trop d'essais : le code disparaît, il faut en redemander un
                if (peer.mode == "codecast" && ++castPinTries >= MAX_TRIES) hideCastPin()
                channel.send("non".toByteArray())
                return if (byPin) Outcome.WrongPin else Outcome.Error
            }
            channel.send(crypto.seal("ok".toByteArray()))
            if (byPin) _state.value = State.Syncing
        } else {
            channel.send(crypto.seal("preuve".toByteArray()))
            val answer = channel.receive()
            if (String(answer) == "inconnu") return Outcome.Unknown
            if (crypto.open(answer)?.let(::String) != "ok") return if (byPin || mode is Mode.PairTv) Outcome.WrongPin else Outcome.Error
        }

        // Le bon code : un secret commun, pour le cast seulement
        if (mode is Mode.PairTv || (asHost && peer.mode == "codecast")) {
            val secret = Base64.encodeToString(hkdf(shared, salt, "mikeneko-cast|$secretInput".toByteArray(), 32), Base64.NO_WRAP)
            saveCastLinks(context, _castLinks.value.filterNot { it.id == peer.id } + Link(peer.id, peer.name, secret, 0L))
            if (asHost) hideCastPin()
            return Outcome.Played
        }

        // Commander la TV (4.3.0) : elle dit qu'elle est prête, puis la conversation dure le temps du cast
        if (mode is Mode.Remote || (asHost && peer.mode == "telecommande")) {
            val pipe = pipe(socket, channel, crypto)
            // Chacun parle au moins toutes les 4 s : 15 s de silence, l'autre n'est plus là
            socket.soTimeout = 15_000
            socket.tcpNoDelay = true
            if (mode is Mode.Remote) {
                if (!pipe.receive().optBoolean("pret")) return Outcome.Error
                mode.block(pipe)
            } else {
                pipe.send(JSONObject().put("pret", isTv))
                if (!isTv) return Outcome.Error
                app.mikeneko.cast.TvReceiver.serve(context, peer.name, pipe)
            }
            return Outcome.Played
        }
        // Une vidéo envoyée par un MikeTube d'avant la 4.3.0 : la commande, un accusé de réception, et c'est tout
        if (asHost && peer.mode == "lecture") {
            val command = crypto.open(channel.receive())?.let { JSONObject(String(it)) } ?: return Outcome.Error
            val url = command.optString("url").takeIf { isTv && it.startsWith("https://") } ?: run {
                channel.send(crypto.seal("non".toByteArray()))
                return Outcome.Error
            }
            _castRequests.tryEmit(CastRequest(url, command.optLong("pos").coerceAtLeast(0L), peer.name))
            channel.send(crypto.seal("ok".toByteArray()))
            return Outcome.Played
        }

        if (mode is Mode.Goodbye) {
            channel.send(crypto.seal(GOODBYE))
            return Outcome.Error
        }

        // Les sauvegardes : celui qui se connecte envoie la sienne d'abord
        val ours = ByteArrayOutputStream().also { MikenekoBackup.export(context, it, appVersion(context)) }.toByteArray()
        val received: ByteArray
        if (asHost) {
            received = crypto.open(channel.receive()) ?: return Outcome.Error
            // L'autre a coupé la synchro : on défait le lien aussi
            if (!byPin && received.contentEquals(GOODBYE)) {
                forget(context, peer.id)
                return Outcome.Error
            }
            channel.send(crypto.seal(ours))
        } else {
            channel.send(crypto.seal(ours))
            received = crypto.open(channel.receive()) ?: return Outcome.Error
        }
        // En plus (2.19.0) : la clé du coffre GitHub, pour que l'autre synchronise aussi hors du réseau.
        // Un Mikeneko plus ancien ne l'envoie ni ne la lit : on passe sans rien dire.
        runCatching {
            val mine = JSONObject().put("cle", GitHubSync.keyToShare(context) ?: "")
            // Le compte YouTube pour la TV (4.2.0) : seulement de celui qui l'a scannée, par PIN
            (mode as? Mode.Pin)?.account?.let { mine.put("compte", it) }
            channel.send(crypto.seal(mine.toString().toByteArray()))
            val extras = crypto.open(channel.receive())?.let { JSONObject(String(it)) }
            GitHubSync.receiveKey(context, extras?.optString("cle")?.ifEmpty { null })
            // …accepté seulement par une TV qui affiche son QR code de connexion
            val account = extras?.optString("compte")?.ifEmpty { null }
            if (asHost && byPin && accountWanted && account != null && YouTubeAccount.completeSignIn(context, account)) {
                accountWanted = false
                AccountSync.syncNow(context)
            }
        }
        // L'autre n'a rien changé depuis notre dernière synchro avec lui : rien à fusionner (la fusion se fait
        // sur le fil principal et figeait toute l'appli jusqu'à 0,7 s, 3.1.0)
        val seen = AutoSync.digest(received)
        val seenKey = "vu_" + peer.id
        val added = if (!byPin && seen == prefs(context).getString(seenKey, null)) {
            MikenekoBackup.Added(0, 0, 0, 0)
        } else {
            val content = MikenekoBackup.read(String(received, Charsets.UTF_8))
            withContext(Dispatchers.Main) { MikenekoBackup.import(context, content, sync = true) }
                .also { prefs(context).edit().putString(seenKey, seen).apply() }
        }

        // Appairés par PIN : les deux gardent le même secret (tiré de cet échange), et seront liés
        if (byPin) {
            val secret = Base64.encodeToString(hkdf(shared, salt, "mikeneko-lien|$secretInput".toByteArray(), 32), Base64.NO_WRAP)
            upsertLink(context, Link(peer.id, peer.name, secret, System.currentTimeMillis(), via?.first, via?.second ?: 0))
        } else {
            touchLink(context, peer.id, via?.first, via?.second ?: 0)
        }
        // Ce qu'on a maintenant, l'autre l'a aussi : pas de synchro « en retour » pour ce qu'on vient de recevoir
        AutoSync.markLocal(context)
        return Outcome.Synced(added, peer.name, byPin)
    }

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    /** AES-GCM, un compteur par sens (l'hôte et l'autre n'utilisent jamais le même nonce). */
    private class Crypto(key: ByteArray, asHost: Boolean) {
        private val secret = SecretKeySpec(key, "AES")
        private val sendDirection: Byte = if (asHost) 1 else 2
        private val receiveDirection: Byte = if (asHost) 2 else 1
        private var sent = 0L
        private var received = 0L

        private fun nonce(direction: Byte, counter: Long) = ByteArray(12).also {
            it[0] = direction
            for (i in 0 until 8) it[4 + i] = (counter ushr (8 * (7 - i))).toByte()
        }

        fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(128, nonce(sendDirection, sent++)))
            return cipher.doFinal(plain)
        }

        /** null : pas chiffré avec la même clé (mauvais PIN), ou abîmé. */
        fun open(sealed: ByteArray): ByteArray? = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, nonce(receiveDirection, received)))
            cipher.doFinal(sealed).also { received++ }
        }.getOrNull()
    }

    /** HKDF-SHA256 (RFC 5869). */
    private fun hkdf(input: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt, "HmacSHA256")) }.doFinal(input)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(extract, "HmacSHA256")) }
        val out = ByteArrayOutputStream()
        var previous = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            mac.reset()
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            out.write(previous)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }
}
