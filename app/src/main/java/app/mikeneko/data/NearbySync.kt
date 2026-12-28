package app.mikeneko.data

import android.content.Context
import android.net.wifi.WifiManager
import app.mikeneko.BuildConfig
import app.mikeneko.player.PlayerHolder
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * « Ça a changé » (4.11.0) : les MikeTune et MikeTube d'un même réseau, avec le même compte YouTube, se préviennent quand ils
 * viennent d'envoyer un changement au compte. Les autres le relisent tout de suite, sans attendre leur tour : YouTube, lui, ne
 * prévient jamais. Le même message dans `linux/core/src/nearby.rs`.
 *
 * - Un petit message à la cantonade, de la forme d'une annonce mDNS (`224.0.0.251:5353`) : les pare-feu les laissent passer.
 * - Il dit seulement quel genre de chose a changé. Ni nom, ni morceau, ni identifiant : `1 <secondes> <hasard> <sujet> <signature>`.
 * - La clé de la signature vient de l'identifiant du compte, que seuls les appareils connectés à ce compte connaissent. Mal signé,
 *   vieux ou déjà entendu : ignoré. Au pire, un faux ferait relire le compte une fois de trop : le contenu vient toujours de YouTube.
 */
object NearbySync {
    private const val GROUP = "224.0.0.251"
    private const val PORT = 5353
    val LISTS = if (BuildConfig.MUSIC) "music" else "video"
    val HISTORY = "$LISTS-history"
    /** Des changements qui se suivent ne font qu'un message. */
    private const val PAUSE_MS = 800L
    /** L'historique montre un morceau quelques secondes après : redit à ce moment-là. */
    private const val LATER_MS = 6_000L
    /** Pas plus de messages suivis en 5 min (deux appareils qui se répondraient sans fin). */
    private const val HEEDED = 20
    /** La musique en pause, l'appli derrière : on peut encore la reprendre d'ailleurs pendant ce temps. */
    private const val MUSIC_KEPT_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()
    @Volatile private var key: ByteArray? = null
    private val known = ArrayDeque<String>()
    private val waiting = HashMap<String, Job>()
    private var listening: Job? = null

    /** Le compte connecté (`datasyncId`), ou aucun. */
    fun setAccount(id: String?) {
        key = id?.takeIf { it.isNotEmpty() }?.let(NearbyMessage::key)
        NearbyPlay.setAccount(id)
        update()
    }

    private fun remember(nonce: String): Boolean = synchronized(known) {
        if (nonce in known) return false
        known.addLast(nonce)
        if (known.size > 200) known.removeFirst()
        true
    }

    private fun networks(): List<NetworkInterface> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { card ->
            card.isUp && !card.isLoopback && !card.isPointToPoint && card.supportsMulticast() && card.inetAddresses.toList().any { it is Inet4Address }
        }
    }.getOrDefault(emptyList())

    /** Un changement est parti sur le compte : les autres appareils le savent, un instant après le dernier. */
    fun changed(topic: String) {
        if (key == null) return
        synchronized(waiting) {
            waiting[topic]?.cancel()
            waiting[topic] = scope.launch {
                delay(PAUSE_MS)
                runCatching { send(topic) }
                if (topic == HISTORY) {
                    delay(LATER_MS)
                    runCatching { send(topic) }
                }
            }
        }
    }

    private suspend fun send(topic: String) {
        val key = key ?: return
        val nonce = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        remember(nonce)
        val bytes = NearbyMessage.packet(NearbyMessage.write(key, System.currentTimeMillis() / 1000, nonce, topic))
        multicast(bytes)
    }

    /**
     * La prise des messages directs (4.14.0) : à la cantonade, le Wi-Fi garde un paquet jusqu'à son prochain réveil des appareils
     * (et en perd) ; adressé à un seul, il part tout de suite. Son port est dans l'état de chaque appareil.
     */
    @Volatile private var direct: DatagramSocket? = null
    internal val directPort: Int get() = direct?.localPort ?: 0

    /** Un paquet de [NearbyPlay] : tout droit aux appareils connus ([to]), et à la cantonade ([copies] fois ; les doublons sont ignorés). */
    internal fun cast(bytes: ByteArray, to: List<InetSocketAddress> = emptyList(), copies: Int = 2) {
        scope.launch {
            val socket = direct
            if (socket != null) to.forEach { runCatching { socket.send(DatagramPacket(bytes, bytes.size, it)) } }
            runCatching { multicast(bytes, copies) }
        }
    }

    private suspend fun multicast(bytes: ByteArray, copies: Int = 2) {
        val packet = DatagramPacket(bytes, bytes.size, InetAddress.getByName(GROUP), PORT)
        MulticastSocket().use { socket ->
            // (deux fois : le Wi-Fi en perd ; le second est ignoré si le premier est arrivé)
            repeat(copies) { copy ->
                if (copy > 0) delay(150)
                networks().forEach { card ->
                    runCatching {
                        socket.networkInterface = card
                        socket.send(packet)
                    }
                }
            }
        }
    }

    private var app: Context? = null
    /** L'appli est devant. */
    @Volatile private var front = false
    /** De la musique joue, ou vient de s'arrêter : les autres appareils peuvent la commander (4.12.0). */
    private var music = false
    private var watching: Job? = null

    /** L'appli passe devant ([on]) ou derrière. Derrière et sans musique, rien n'écoute : rien ne réveille le téléphone. */
    fun listen(context: Context, on: Boolean) {
        synchronized(this) {
            app = context.applicationContext
            front = on
            if (watching == null && BuildConfig.MUSIC) watching = scope.launch {
                combine(PlayerHolder.playRequested, NearbyPlay.elsewhere) { playing, from -> playing && from == null }.distinctUntilChanged().collectLatest { playing ->
                    if (!playing) delay(MUSIC_KEPT_MS)
                    music = playing
                    update()
                }
            }
        }
        update()
    }

    private fun update() = synchronized(this) {
        val app = app ?: return
        val on = key != null && (front || music)
        if (on == (listening != null)) return
        listening?.cancel()
        listening = null
        NearbyPlay.run(app, on)
        if (!on) return
        listening = scope.launch {
            // Sans ce verrou, le Wi-Fi d'Android jette les messages à la cantonade
            val lock = runCatching {
                app.getSystemService(WifiManager::class.java)?.createMulticastLock("mikeneko-sync")?.apply { setReferenceCounted(false); acquire() }
            }.getOrNull()
            launch { runCatching { hearDirect { isActive } } }
            try {
                while (isActive) {
                    runCatching { hear(app) { isActive } }
                    delay(5_000)
                }
            } finally {
                runCatching { lock?.release() }
            }
        }
    }

    private fun hearDirect(active: () -> Boolean) = DatagramSocket().use { socket ->
        socket.soTimeout = 1_000
        direct = socket
        try {
            val packet = DatagramPacket(ByteArray(1500), 1500)
            while (active()) {
                packet.length = 1500
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: java.net.PortUnreachableException) {
                    continue
                }
                NearbyPlay.heard(packet.data.copyOf(packet.length), packet.address)
            }
        } finally {
            if (direct === socket) direct = null
        }
    }

    private fun hear(context: Context, active: () -> Boolean) {
        val group = InetSocketAddress(InetAddress.getByName(GROUP), PORT)
        val lately = ArrayDeque<Long>()
        MulticastSocket(null).use { socket ->
            socket.reuseAddress = true // (le port est aussi celui du service mDNS d'Android)
            socket.bind(InetSocketAddress(PORT))
            socket.soTimeout = 1_000
            val joined = HashSet<String>()
            var looked = 0L
            val packet = DatagramPacket(ByteArray(1500), 1500)
            while (active()) {
                val now = System.currentTimeMillis()
                if (now - looked > 20_000) {
                    looked = now
                    val cards = networks()
                    joined.retainAll(cards.mapTo(HashSet()) { it.name })
                    cards.forEach { if (it.name !in joined && runCatching { socket.joinGroup(group, it) }.isSuccess) joined += it.name }
                }
                packet.length = 1500
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                if (NearbyPlay.heard(packet.data.copyOf(packet.length), packet.address) || !front) continue
                val key = key ?: continue
                val text = NearbyMessage.text(packet.data.copyOf(packet.length)) ?: continue
                val (nonce, topic) = NearbyMessage.read(key, text, now / 1000) ?: continue
                if (!remember(nonce) || (topic != LISTS && topic != HISTORY)) continue
                while (lately.isNotEmpty() && now - lately.first() > 300_000) lately.removeFirst()
                if (lately.size >= HEEDED) continue
                lately.addLast(now)
                AccountSync.called(context, history = topic == HISTORY)
            }
        }
    }
}

/** Le message lui-même (à part, pour les tests). */
internal object NearbyMessage {
    /** Les horloges de deux appareils peuvent différer d'autant (secondes). */
    private const val AGE = 120L

    /** Une réponse mDNS avec un seul texte, à ne pas garder (durée 0) : son début, jusqu'à la longueur du texte. */
    private val HEAD = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0, 13) + "mikeneko-sync".toByteArray() + 5 + "local".toByteArray() +
        byteArrayOf(0, 0, 16, 0, 1, 0, 0, 0, 0, 0)

    fun key(account: String): ByteArray = MessageDigest.getInstance("SHA-256").digest("mikeneko nearby 1 $account".toByteArray())

    private fun signature(key: ByteArray, words: String): String =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(words.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    fun write(key: ByteArray, at: Long, nonce: String, topic: String): String = "1 $at $nonce $topic".let { "$it ${signature(key, it)}" }

    /** Le numéro et le sujet d'un message de ce compte, envoyé à l'instant. */
    fun read(key: ByteArray, text: String, now: Long): Pair<String, String>? {
        val words = text.substringBeforeLast(' ', "")
        if (words.isEmpty() || signature(key, words) != text.substringAfterLast(' ')) return null
        val parts = words.split(' ')
        val at = parts.getOrNull(1)?.toLongOrNull() ?: return null
        if (parts.size != 4 || parts[0] != "1" || abs(now - at) > AGE) return null
        return parts[2] to parts[3]
    }

    fun packet(text: String): ByteArray = HEAD + byteArrayOf((text.length + 1).toByte(), text.length.toByte()) + text.toByteArray()

    fun text(packet: ByteArray): String? {
        if (packet.size < HEAD.size + 2 || !packet.copyOf(HEAD.size).contentEquals(HEAD)) return null
        val length = packet[HEAD.size + 1].toInt() and 0xFF
        val start = HEAD.size + 2
        return if (packet.size < start + length) null else String(packet, start, length)
    }
}
