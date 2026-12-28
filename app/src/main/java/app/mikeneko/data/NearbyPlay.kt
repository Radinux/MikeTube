package app.mikeneko.data

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import app.mikeneko.BuildConfig
import app.mikeneko.R
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.tv.Tv
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * La musique d'un appareil à l'autre (4.12.0) : les MikeTune du même réseau, avec le même compte YouTube, se disent ce qu'ils
 * jouent. On peut mettre l'autre en pause, reprendre ici là où il en est, ou lui envoyer ce qu'on écoute, file comprise.
 *
 * - Les paquets sont ceux de [PlayPacket], envoyés à la cantonade par [NearbySync], et lisibles seulement avec le même compte.
 * - Chacun annonce son état à chaque changement et toutes les 5 s ; plus rien depuis 16 s : il a disparu.
 * - Passer la musique : celui qui la donne envoie sa file en morceaux (`file`), l'autre redemande ce qui manque (`manque`), la
 *   lance et répond `recu`. C'est seulement là que le premier se met en pause : si rien n'arrive, il continue.
 * - Un fichier du téléphone ne peut pas passer : l'autre ne l'a pas.
 */
object NearbyPlay {
    data class Device(
        val id: String,
        val name: String,
        /** `phone`, `tv` ou `pc`. */
        val kind: String,
        val title: String,
        val artist: String,
        val image: String?,
        /** L'identifiant du morceau ; null : rien, ou un fichier à lui (on peut le mettre en pause, pas le reprendre). */
        val track: String?,
        val playing: Boolean,
        val positionMs: Long,
        internal val heardAt: Long,
        /** 0 : inconnue (un direct, ou une version d'avant la 4.12.1). */
        val durationMs: Long = 0L,
        val speed: Float = 1f,
    ) {
        val hasSong: Boolean get() = title.isNotEmpty()

        /** Où il en est maintenant : ce qu'il a dit, plus le temps passé depuis. */
        fun positionNow(): Long {
            val at = if (playing) positionMs + ((SystemClock.elapsedRealtime() - heardAt) * speed).toLong() else positionMs
            return if (durationMs > 0) at.coerceIn(0L, durationMs) else at
        }
    }

    private const val EVERY_MS = 5_000L
    private const val GONE_MS = 16_000L
    /** Les horloges de deux appareils peuvent différer d'autant (secondes). */
    private const val AGE = 120L
    private const val BEFORE = 30
    private const val AFTER = 150

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()
    /** L'appareil avec qui la musique est en train de passer. */
    val passing = MutableStateFlow<String?>(null)
    /** De la musique vient d'arriver d'un autre appareil. */
    val arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** La musique d'ici est partie sur un autre appareil. */
    val given = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var shown: String? = null

    /** L'appareil dont la capsule montre la musique (4.12.1) ; null : la capsule montre celle d'ici. */
    val elsewhere: StateFlow<Device?> = combine(_devices, PlayerHolder.playRequested) { list, here ->
        deviceToShow(list, here, shown).also { shown = it?.id }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    @Volatile private var key: ByteArray? = null
    private var app: Context? = null
    private var talking: Job? = null

    // (tout ce qui suit : sur le fil principal)
    private val known = HashMap<String, Long>()

    private class Sending(val number: String, val to: String, val parts: List<String>, val at: Long) { var received = false }
    private var sending: Sending? = null
    private var sendJob: Job? = null
    /** Le dernier « donne » vers un autre appareil : redemandé alors que c'est fait, il ne repart pas. */
    private var passed = ""

    private class Receiving(val number: String, val from: String, count: Int) {
        val parts = arrayOfNulls<String>(count)
        var asked = 0
        var waiting: Job? = null
    }
    private var receiving: Receiving? = null
    private val done = ArrayDeque<String>()
    private var askJob: Job? = null

    fun setAccount(id: String?) {
        key = id?.takeIf { it.isNotEmpty() && BuildConfig.MUSIC }?.let(PlayPacket::key)
        if (key == null) _devices.value = emptyList()
    }

    /** Parle tant que [NearbySync] écoute. */
    internal fun run(context: Context, on: Boolean) {
        if (!BuildConfig.MUSIC) return
        app = context.applicationContext
        scope.launch {
            talking?.cancel()
            talking = null
            if (!on) {
                _devices.value = emptyList()
                return@launch
            }
            talking = scope.launch {
                send(JSONObject().put("k", "qui"))
                combine(PlayerHolder.nowPlaying, PlayerHolder.playRequested) { now, playing -> now?.url to playing }.collectLatest {
                    delay(150) // (un changement de morceau passe par plusieurs états)
                    while (true) {
                        sayState()
                        delay(EVERY_MS)
                        val now = SystemClock.elapsedRealtime()
                        _devices.value = _devices.value.filter { now - it.heardAt < GONE_MS }
                    }
                }
            }
        }
    }

    private fun send(message: JSONObject, to: String? = null) {
        val key = key ?: return
        val context = app ?: return
        message.put("i", LocalSync.deviceId(context)).put("s", System.currentTimeMillis() / 1000)
        if (to != null) message.put("a", to)
        NearbySync.cast(PlayPacket.write(key, message.toString()))
    }

    /** Le nom de l'appareil lui-même, celui de ses réglages (4.12.1) : le pseudo est le même partout, il ne dit pas où ça joue. */
    fun ownName(context: Context): String =
        runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"

    private fun sayState() {
        val context = app ?: return
        val now = PlayerHolder.nowPlaying.value?.takeIf { it.audioOnly }
        val item = PlayerHolder.queue.value.getOrNull(PlayerHolder.queueIndex.value)?.takeIf { sameTrack(it.url, now?.url) }
        val message = JSONObject()
            .put("k", "etat")
            .put("nom", ownName(context).take(60))
            .put("g", if (Tv.detect(context)) "tv" else "phone")
        if (now != null) {
            message.put("t", now.title.take(120)).put("c", now.channel.take(80))
                .put("m", (item?.thumbnail ?: now.thumbnail)?.takeIf { it.startsWith("https://") && it.length < 400 } ?: "")
                .put("v", if (LocalMusic.isLocal(now.url)) "" else videoIdOf(now.url) ?: "")
                .put("p", PlayerHolder.progress().first).put("j", PlayerHolder.playRequested.value)
                .put("l", if (now.live) 0L else PlayerHolder.progress().second).put("r", PlayerHolder.speed.value.toDouble())
        }
        send(message)
    }

    /** Un paquet du réseau. Faux : ce n'en est pas un des nôtres. */
    internal fun heard(packet: ByteArray): Boolean {
        val (nonce, text) = PlayPacket.read(key ?: return false, packet) ?: return false
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return true
        scope.launch { receive(nonce, message) }
        return true
    }

    private fun receive(nonce: String, message: JSONObject) {
        val context = app ?: return
        if (talking == null) return
        val seconds = System.currentTimeMillis() / 1000
        val from = message.optString("i")
        val me = LocalSync.deviceId(context)
        if (from.isEmpty() || from == me || abs(seconds - message.optLong("s")) > AGE) return
        known.values.removeAll { seconds - it > 2 * AGE }
        if (known.put(nonce, seconds) != null) return
        val to = message.optString("a")
        if (to.isNotEmpty() && to != me) return
        when (message.optString("k")) {
            "qui" -> scope.launch {
                delay(Random.nextLong(300))
                sayState()
            }
            "etat" -> {
                val device = Device(
                    from, message.optString("nom").ifBlank { "MikeTune" }, message.optString("g"),
                    message.optString("t"), message.optString("c"), message.optString("m").takeIf { it.startsWith("https://") },
                    message.optString("v").takeIf(ID::matches), message.optBoolean("j"), message.optLong("p").coerceAtLeast(0L), SystemClock.elapsedRealtime(),
                    message.optLong("l").coerceAtLeast(0L), message.optDouble("r", 1.0).toFloat().takeIf { it in 0.1f..8f } ?: 1f,
                )
                _devices.value = (_devices.value.filter { it.id != from } + device).sortedBy { it.name.lowercase() }
            }
            // (tout le reste est adressé : jamais d'ordre à la cantonade)
            else -> if (to == me) obey(context, from, message)
        }
    }

    private fun obey(context: Context, from: String, message: JSONObject) {
        when (message.optString("k")) {
            "ordre" -> when (message.optString("o")) {
                "pause" -> PlayerHolder.pause()
                "lire" -> if (!PlayerHolder.playRequested.value) PlayerHolder.togglePlay()
                "suivant" -> PlayerHolder.launchPlayback { PlayerHolder.next(context) }
                "precedent" -> {
                    PlayerHolder.launchPlayback { PlayerHolder.previous(context) }
                    sayMoved()
                }
                "va" -> {
                    PlayerHolder.seekTo(message.optLong("p").coerceAtLeast(0L))
                    sayMoved()
                }
                // À celui qui demande, ou (4.12.2) à un autre appareil choisi dans sa liste
                "donne" -> {
                    val to = message.optString("vers").ifEmpty { from }
                    val number = message.optString("n")
                    val again = number.isNotEmpty() && number == passed && sending?.received == true
                    passed = number
                    if (!again) give(to)
                }
            }
            "manque" -> sending?.takeIf { it.number == message.optString("n") && it.to == from }?.let { transfer ->
                val wanted = message.optJSONArray("l") ?: return
                scope.launch { sendParts(transfer, (0 until wanted.length()).map { wanted.optInt(it, -1) }.filter { it in transfer.parts.indices }) }
            }
            "recu" -> sending?.takeIf { it.number == message.optString("n") && it.to == from && !it.received }?.let {
                it.received = true
                PlayerHolder.pause()
                given.tryEmit(Unit)
            }
            "file" -> part(context, from, message)
        }
    }

    // ---- commander un autre appareil

    fun pause(device: Device) = order(device, "pause").also { expect(device.at(device.positionNow(), playing = false)) }
    fun play(device: Device) = order(device, "lire").also { expect(device.at(device.positionNow(), playing = true)) }
    fun next(device: Device) = order(device, "suivant")
    fun previous(device: Device) = order(device, "precedent")
    fun seek(device: Device, positionMs: Long) = order(device, "va", positionMs).also { expect(device.at(positionMs, device.playing)) }

    private fun Device.at(position: Long, playing: Boolean) = copy(positionMs = position, playing = playing, heardAt = SystemClock.elapsedRealtime())

    /** La musique en cours (celle que montre la capsule, d'ici ou d'ailleurs) joue sur [device] (4.12.2). Vrai : c'est déjà fait. */
    fun playOn(device: Device): Boolean {
        val from = elsewhere.value
        when {
            from?.id == device.id -> { if (!device.playing) play(device); return true }
            from != null -> pass(from, device)
            PlayerHolder.nowPlaying.value?.audioOnly == true -> give(device)
            device.hasSong -> { play(device); return true }
            else -> return true
        }
        return false
    }

    /** La musique en cours joue ici (4.12.2). Vrai : elle y est déjà. */
    fun playHere(): Boolean {
        val from = elsewhere.value ?: return true
        if (from.track == null) fileOnly() else take(from)
        return false
    }

    /** De [from] à [to], sans passer par ici. */
    private fun pass(from: Device, to: Device) {
        if (from.track == null) return fileOnly()
        val number = java.util.UUID.randomUUID().toString().take(8)
        askJob?.cancel()
        askJob = scope.launch {
            passing.value = to.id
            try {
                repeat(5) {
                    send(JSONObject().put("k", "ordre").put("o", "donne").put("vers", to.id).put("n", number), from.id)
                    repeat(6) {
                        delay(200)
                        val now = _devices.value
                        if (now.any { it.id == to.id && it.playing } && now.none { it.id == from.id && it.playing }) {
                            given.tryEmit(Unit)
                            return@launch
                        }
                    }
                }
                failed(to.name)
            } finally {
                passing.value = null
            }
        }
    }

    private fun fileOnly() {
        app?.let { Toast.makeText(it, it.getString(R.string.nearby_file_only), Toast.LENGTH_SHORT).show() }
    }

    private fun order(device: Device, name: String, position: Long? = null) =
        send(JSONObject().put("k", "ordre").put("o", name).apply { if (position != null) put("p", position) }, device.id)

    /** Le même morceau, à un autre endroit : dit tout de suite (sinon, dans 5 s au plus). */
    private fun sayMoved() {
        scope.launch {
            delay(300)
            sayState()
        }
    }

    /** L'écran répond tout de suite ; l'appareil confirme (ou corrige) avec son état. */
    private fun expect(device: Device) {
        _devices.value = _devices.value.map { if (it.id == device.id) device else it }
    }

    /** Reprend ici ce que joue [device], là où il en est. */
    fun take(device: Device) {
        askJob?.cancel()
        askJob = scope.launch {
            passing.value = device.id
            try {
                val before = done.lastOrNull()
                repeat(5) {
                    // Rien n'est encore venu : redemandé (le Wi-Fi perd des messages)
                    if (receiving?.from != device.id) order(device, "donne")
                    delay(1_200)
                    if (done.lastOrNull() != before) return@launch
                }
                failed(device.name)
            } finally {
                passing.value = null
            }
        }
    }

    // ---- donner

    /** Envoie à [device] ce qu'on écoute ici, file comprise. */
    fun give(device: Device) {
        if (!give(device.id)) {
            fileOnly()
            return
        }
        val transfer = sending ?: return
        askJob?.cancel()
        askJob = scope.launch {
            passing.value = device.id
            try {
                repeat(5) {
                    delay(1_200)
                    if (transfer.received) return@launch
                    // (le premier morceau suffit à le réveiller : il redemandera les autres)
                    sendParts(transfer, listOf(0))
                }
                if (!transfer.received) failed(device.name)
            } finally {
                passing.value = null
            }
        }
    }

    private fun failed(name: String) {
        val context = app ?: return
        Toast.makeText(context, context.getString(R.string.nearby_no_answer, name), Toast.LENGTH_SHORT).show()
    }

    /** Faux : rien à donner. */
    private fun give(to: String): Boolean {
        val now = PlayerHolder.nowPlaying.value?.takeIf { it.audioOnly && !LocalMusic.isLocal(it.url) } ?: return false
        val id = videoIdOf(now.url) ?: return false
        // La même demande, répétée : le même envoi
        val again = sending?.takeIf { it.to == to && !it.received && SystemClock.elapsedRealtime() - it.at < 8_000 }
        val transfer = again ?: run {
            val queue = PlayerHolder.queue.value
            val index = PlayerHolder.queueIndex.value
            val here = queue.getOrNull(index)?.takeIf { sameTrack(it.url, now.url) }
                ?: VideoItem(now.url, now.title, now.channel, now.thumbnail, isLive = now.live, album = now.album, albumId = now.albumId, artistId = now.artistId)
            val before = if (index in queue.indices) queue.subList((index - BEFORE).coerceAtLeast(0), index).filter { videoIdOf(it.url) != null && !LocalMusic.isLocal(it.url) } else emptyList()
            val after = if (index in queue.indices) queue.drop(index + 1).take(AFTER).filter { videoIdOf(it.url) != null && !LocalMusic.isLocal(it.url) } else emptyList()
            val list = JSONArray()
            (before + here + after).forEach { list.put(NearbyQueue.write(it, videoIdOf(it.url) ?: id)) }
            val whole = JSONObject().put("i", before.size).put("p", if (now.live) 0L else PlayerHolder.progress().first).put("x", PlayerHolder.autoMix.value).put("q", list)
            Sending(java.util.UUID.randomUUID().toString().take(8), to, PlayPacket.split(whole.toString()), SystemClock.elapsedRealtime())
        }
        sending = transfer
        sendJob?.cancel()
        sendJob = scope.launch { sendParts(transfer, transfer.parts.indices.toList()) }
        return true
    }

    private suspend fun sendParts(transfer: Sending, which: List<Int>) = which.forEach { at ->
        send(JSONObject().put("k", "file").put("n", transfer.number).put("p", at).put("de", transfer.parts.size).put("d", transfer.parts[at]), transfer.to)
        delay(12) // (pas tout d'un coup : le Wi-Fi en perdrait)
    }

    // ---- recevoir

    private fun part(context: Context, from: String, message: JSONObject) {
        val number = message.optString("n")
        val count = message.optInt("de")
        val at = message.optInt("p", -1)
        if (number.isEmpty() || count !in 1..200 || at !in 0 until count) return
        if (number in done) { // (il n'a pas entendu notre réponse)
            if (at == 0) send(JSONObject().put("k", "recu").put("n", number), from)
            return
        }
        val transfer = receiving?.takeIf { it.number == number && it.from == from && it.parts.size == count }
            ?: Receiving(number, from, count).also { receiving?.waiting?.cancel(); receiving = it }
        transfer.parts[at] = message.optString("d")
        transfer.waiting?.cancel()
        if (transfer.parts.any { it == null }) {
            transfer.waiting = scope.launch {
                while (transfer.asked++ < 8) {
                    delay(350)
                    val missing = JSONArray()
                    transfer.parts.forEachIndexed { index, part -> if (part == null && missing.length() < 60) missing.put(index) }
                    send(JSONObject().put("k", "manque").put("n", number).put("l", missing), from)
                }
                if (receiving === transfer) receiving = null
            }
            return
        }
        receiving = null
        val whole = PlayPacket.join(transfer.parts.filterNotNull())?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        val list = whole.optJSONArray("q") ?: return
        val items = (0 until list.length()).mapNotNull { index -> list.optJSONArray(index)?.let(NearbyQueue::read) }
        val start = whole.optInt("i")
        if (items.size != list.length() || start !in items.indices) return
        done.addLast(number)
        if (done.size > 20) done.removeFirst()
        send(JSONObject().put("k", "recu").put("n", number), from)
        PlayerHolder.launchPlayback(onError = {
            Toast.makeText(context, context.getString(R.string.error_play_video, it.message.orEmpty()), Toast.LENGTH_SHORT).show()
        }) { PlayerHolder.resumeQueue(context, items, start, whole.optLong("p").coerceAtLeast(0L), whole.optBoolean("x")) }
        arrived.tryEmit(Unit)
    }

    private val ID = Regex("[A-Za-z0-9_-]{11}")
}

/** Un morceau de la file, en court : identifiant, titre, artiste, pochette, durée, album, ids de l'album et de l'artiste, type, direct. */
internal object NearbyQueue {
    private val ID = Regex("[A-Za-z0-9_-]{11}")

    fun write(item: VideoItem, id: String): JSONArray = JSONArray()
        .put(id).put(item.title).put(item.channel).put(item.thumbnail?.takeIf { it.startsWith("https://") } ?: "").put(item.durationSec)
        .put(item.album ?: "").put(item.albumId ?: "").put(item.artistId ?: "").put(item.musicType ?: "").put(if (item.isLive) 1 else 0)

    fun read(from: JSONArray): VideoItem? {
        fun text(at: Int) = from.optString(at).ifEmpty { null }
        val id = text(0)?.takeIf(ID::matches) ?: return null
        return VideoItem(
            "https://www.youtube.com/watch?v=$id", text(1).orEmpty(), text(2).orEmpty(), text(3)?.takeIf { it.startsWith("https://") },
            durationSec = from.optLong(4, -1), isLive = from.optInt(9) == 1,
            album = text(5), albumId = text(6), artistId = text(7), musicType = text(8),
        )
    }
}

/**
 * L'appareil que montre la capsule : rien si la musique joue ici ([here]) ; sinon celui qu'elle montre déjà ([shown]) tant qu'il
 * joue, ou un autre qui joue. En pause, il reste : on peut le relancer d'ici.
 */
internal fun deviceToShow(devices: List<NearbyPlay.Device>, here: Boolean, shown: String?): NearbyPlay.Device? {
    if (here) return null
    val others = devices.filter { it.hasSong }
    val last = others.firstOrNull { it.id == shown }
    return last?.takeIf { it.playing } ?: others.firstOrNull { it.playing } ?: last
}
