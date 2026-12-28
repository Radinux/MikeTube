package app.mikeneko.data

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import app.mikeneko.BuildConfig
import app.mikeneko.R
import app.mikeneko.cast.Cast
import app.mikeneko.player.AudioPreset
import app.mikeneko.player.AudioSpectrum
import app.mikeneko.player.BeatDetector
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.Repeat
import app.mikeneko.ui.tv.Tv
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Une seule lecture pour tous les appareils du compte (4.13.0 ; 4.12 : chacun la sienne, et on se la passait). Les MikeTune du
 * même réseau, avec le même compte YouTube, montrent tous le même morceau, la même file, au même endroit ; un seul a le son :
 * le dernier où on a dit « ça joue ici ». Les autres le copient ([PlayerHolder.mirror]) et leurs boutons le commandent.
 *
 * - Les paquets sont ceux de [PlayPacket], envoyés à la cantonade par [NearbySync], et lisibles seulement avec le même compte.
 * - Chacun annonce son état (`etat`) à chaque changement et toutes les 5 s ; plus rien depuis 16 s : il a disparu.
 * - Celui qui a le son l'annonce avec `d`, l'heure où il l'a pris. À deux, [soundHolder] départage, pareil sur tous les appareils.
 * - La file : `f` est sa version ; qui ne l'a pas la demande (`vue`), et elle part à la cantonade, en morceaux.
 * - Celui qui a le son disparaît : les autres gardent le morceau, en pause ; il repartira de celui où on appuie sur lecture.
 * - Un morceau lancé d'ici part là-bas avec sa file (`file`) ; un fichier du téléphone ne peut pas : il joue ici.
 */
object NearbyPlay {
    data class Device(
        val id: String,
        val name: String,
        /** `phone`, `tv` ou `pc`. */
        val kind: String,
        val title: String = "",
        val artist: String = "",
        val image: String? = null,
        /** L'identifiant du morceau ; null : rien, ou un fichier à lui (on peut le commander, pas le reprendre ici). */
        val track: String? = null,
        val playing: Boolean = false,
        val positionMs: Long = 0L,
        internal val heardAt: Long = 0L,
        /** 0 : inconnue (un direct). */
        val durationMs: Long = 0L,
        val speed: Float = 1f,
        /** L'heure où il a pris le son ; 0 : il ne l'a pas. */
        val since: Long = 0L,
        /** Il a le son mais ne joue plus depuis longtemps, ou l'a hérité d'un appareil disparu : la lecture repart d'où on la lance. */
        val cold: Boolean = false,
        val loading: Boolean = false,
        val live: Boolean = false,
        /** Sa file : sa version, et la place du morceau dedans. */
        val queue: String = "",
        val index: Int = -1,
        val shuffle: Boolean = false,
        val repeat: Repeat = Repeat.Off,
        val mix: Boolean = false,
        /** 0..1 ; négatif : il ne se règle pas (une TV qui laisse le volume à l'ampli). */
        val volume: Float = -1f,
        /** Une TV (4.15.0) : les touches de volume du téléphone règlent la télé elle-même, cran par cran, comme avec MikeTube. */
        val notches: Boolean = false,
        /** L'effet audio du morceau, et celui gardé pour tous. */
        val effect: AudioPreset = AudioPreset.Normal,
        val keptEffect: AudioPreset = AudioPreset.Normal,
        /** Le recalage des paroles du morceau, réglé là-bas (ms) ; null : il n'en parle pas. */
        val lyricsOffset: Long? = null,
        /** Son lecteur est ouvert : il montre la vague de celui qui a le son. */
        val wave: Boolean = false,
        /** Il copie un autre appareil. */
        val follows: Boolean = false,
        /** Où lui parler tout droit. */
        internal val address: java.net.InetSocketAddress? = null,
    ) {
        val hasSong: Boolean get() = title.isNotEmpty()

        /** Où il en est maintenant : ce qu'il a dit, plus le temps passé depuis. */
        fun positionNow(): Long {
            val at = if (playing && !loading) positionMs + ((SystemClock.elapsedRealtime() - heardAt) * speed).toLong() else positionMs
            return if (durationMs > 0) at.coerceIn(0L, durationMs) else at
        }
    }

    private const val EVERY_MS = 5_000L
    private const val GONE_MS = 16_000L
    /** Les horloges de deux appareils peuvent différer d'autant (secondes). */
    private const val AGE = 120L
    private const val BEFORE = 30
    private const val AFTER = 400
    /** En pause depuis plus longtemps, l'appareil ne retient plus la lecture : elle repart de celui où on la lance. */
    private const val COLD_MS = 10 * 60_000L
    private const val AGAIN_MS = 4_000L
    /** Un morceau vient de partir là-bas : ce que l'appareil dit encore du précédent est ignoré pendant ce temps. */
    private const val HOLD_MS = 2_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()
    /** L'appareil à qui on vient de donner le son. */
    val passing = MutableStateFlow<String?>(null)
    /** Le son vient d'arriver ici. */
    val arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Le son est parti sur un autre appareil. */
    val given = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val _elsewhere = MutableStateFlow<Device?>(null)
    /** L'appareil qui a le son, et qu'on copie ; null : c'est ici (ou personne). */
    val elsewhere: StateFlow<Device?> = _elsewhere.asStateFlow()
    val following: Boolean get() = _elsewhere.value != null

    @Volatile private var key: ByteArray? = null
    private var app: Context? = null
    private var talking: Job? = null
    private var watching = false

    // (tout ce qui suit : sur le fil principal)
    private val known = HashMap<String, Long>()
    /** L'heure où cet appareil a pris le son ; 0 : il ne l'a pas. */
    private var since = 0L
    /** La plus récente entendue : prendre le son, c'est faire mieux. */
    private var latest = 0L
    private var stoppedAt = 0L
    /** Le son est demandé ici, son morceau se charge peut-être encore. */
    private var takingUntil = 0L

    /** Le morceau envoyé à l'appareil copié, et jusqu'à quand l'attendre. */
    private var expected: Pair<String, Long>? = null
    private var movedJob: Job? = null

    /** Le morceau vers lequel la pochette glisse encore, et ce que l'appareil a dit entre-temps. */
    private var sliding: Pair<String, Long>? = null
    private var held: Device? = null

    private class Sending(val number: String, val to: String, val parts: List<String>, val at: Long) { var received = false }
    private var sending: Sending? = null
    private var sendJob: Job? = null

    private class Receiving(val number: String, val from: String, count: Int) {
        val parts = arrayOfNulls<String>(count)
        var asked = 0
        var waiting: Job? = null
    }
    private var receiving: Receiving? = null
    /** La file de l'appareil qu'on copie, en train d'arriver. */
    private var viewing: Receiving? = null
    /** La version de la file copiée ici. */
    private var seen = ""
    private var viewJob: Job? = null
    private val done = ArrayDeque<String>()
    private var askJob: Job? = null

    /** La file d'ici telle qu'on l'annonce : autour du morceau en cours, sans les fichiers de l'appareil. */
    private class Window(val of: List<VideoItem>, val plain: List<VideoItem>?, val items: List<VideoItem>, val version: String) {
        val parts: List<String> by lazy {
            val list = JSONArray()
            items.forEach { list.put(NearbyQueue.write(it, videoIdOf(it.url).orEmpty())) }
            PlayPacket.split(JSONObject().put("q", list).put("u", plainOrder(items, plain)).toString())
        }
    }
    private var window: Window? = null
    private var windowSentAt = 0L

    /** Un compte est là : les autres MikeTune du compte peuvent être trouvés. */
    val ready: Boolean get() = key != null

    /** Cet appareil de la liste est-il celui que le cast a trouvé à [host] sous ce [name] ? */
    fun Device.isAt(host: String, name: String): Boolean = this.name == name || address?.address?.hostAddress == host

    fun setAccount(id: String?) {
        key = id?.takeIf { it.isNotEmpty() && BuildConfig.MUSIC }?.let(PlayPacket::key)
        if (key == null) scope.launch {
            _devices.value = emptyList()
            decide()
        }
    }

    /** Parle tant que [NearbySync] écoute. Sinon, tout reste tel quel : au retour, l'autre redit où il en est. */
    internal fun run(context: Context, on: Boolean) {
        if (!BuildConfig.MUSIC) return
        app = context.applicationContext
        watch()
        scope.launch {
            talking?.cancel()
            talking = null
            if (!on) return@launch
            talking = scope.launch {
                send(JSONObject().put("k", "qui"))
                combine(
                    combine(PlayerHolder.nowPlaying, PlayerHolder.playRequested, PlayerHolder.loading, PlayerHolder.isPlaying, LyricsOffsets.changes) { now, playing, loading, heard, lyrics -> listOf(now?.url, playing, loading, heard, lyrics) },
                    combine(PlayerHolder.queue, PlayerHolder.queueIndex) { queue, index -> queue to index },
                    combine(PlayerHolder.shuffle, PlayerHolder.repeat, PlayerHolder.autoMix) { shuffle, repeat, mix -> Triple(shuffle, repeat, mix) },
                    combine(PlayerHolder.audioPreset, PlayerHolder.keptPreset, waveShown) { effect, kept, wave -> Triple(effect, kept, wave) },
                    _elsewhere.map { it?.id }.distinctUntilChanged(),
                ) { song, queue, modes, effects, from -> listOf(song, queue, modes, effects, from) }.distinctUntilChanged().collectLatest {
                    delay(150) // (un changement de morceau passe par plusieurs états)
                    // Redit une fois le son bien parti : sa place exacte n'est pas connue dans le premier instant (4.14.1)
                    sayState()
                    delay(1_000)
                    while (true) {
                        sayState()
                        delay(EVERY_MS)
                        val now = SystemClock.elapsedRealtime()
                        _devices.value = _devices.value.filter { now - it.heardAt < GONE_MS }
                        decide()
                    }
                }
            }
        }
    }

    /** De la musique lancée ici, quand personne d'autre n'a le son : il est à nous. */
    private fun watch() {
        if (watching) return
        watching = true
        scope.launch {
            combine(PlayerHolder.playRequested, PlayerHolder.loading, _elsewhere) { playing, loading, from -> from == null && (playing || loading) }
                .distinctUntilChanged()
                .collect { on ->
                    if (following) return@collect
                    if (!on) {
                        stoppedAt = SystemClock.elapsedRealtime()
                    } else if (PlayerHolder.nowPlaying.value?.audioOnly != false) {
                        claim()
                        decide()
                    }
                }
        }
    }

    private fun claim() {
        since = maxOf(System.currentTimeMillis(), latest + 1)
        latest = since
    }

    /** [once] : un paquet perdu n'est pas grave, un autre suit. */
    private fun send(message: JSONObject, to: String? = null, once: Boolean = false) {
        val key = key ?: return
        val context = app ?: return
        message.put("i", LocalSync.deviceId(context)).put("s", System.currentTimeMillis() / 1000)
        if (to != null) message.put("a", to)
        val direct = _devices.value.filter { to == null || it.id == to }.mapNotNull { it.address }
        NearbySync.cast(PlayPacket.write(key, message.toString()), direct, copies = if (once) 1 else 2)
    }

    /** Le nom de l'appareil lui-même, celui de ses réglages (4.12.1) : le pseudo est le même partout, il ne dit pas où ça joue. */
    fun ownName(context: Context): String =
        runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"

    private fun playingHere(): Boolean =
        !following && (PlayerHolder.playRequested.value || PlayerHolder.loading.value || SystemClock.elapsedRealtime() < takingUntil)

    private fun coldHere(): Boolean =
        !playingHere() && (PlayerHolder.parked != null || SystemClock.elapsedRealtime() - stoppedAt > COLD_MS)

    /** La file d'ici, à la même version tant qu'elle ne change pas (et tant que le morceau reste dans la même tranche). */
    private fun window(): Window {
        val queue = PlayerHolder.queue.value
        val plain = PlayerHolder.plainOrder
        val index = PlayerHolder.queueIndex.value.coerceAtLeast(0)
        val first = ((index - BEFORE) / BEFORE * BEFORE).coerceAtLeast(0)
        val part = queue.subList(first.coerceAtMost(queue.size), (first + 2 * BEFORE + AFTER).coerceAtMost(queue.size))
        window?.takeIf { it.of == part && it.plain === plain }?.let { return it }
        val items = part.filter { videoIdOf(it.url) != null && !LocalMusic.isLocal(it.url) }
        val version = "%08x%x".format(items.joinToString(" ") { videoIdOf(it.url).orEmpty() }.hashCode() * 31 + plainOrder(items, plain).toString().hashCode(), items.size)
        return Window(part.toList(), plain, items, version).also { window = it }
    }

    private fun sayState(leaving: Boolean = false) {
        val context = app ?: return
        val message = JSONObject().put("k", "etat").put("nom", ownName(context).take(50)).put("g", if (Tv.detect(context)) "tv" else "phone").put("u", NearbySync.directPort)
        if (following) {
            send(message.put("suit", true).put("on", waveShown.value))
            return
        }
        val queued = PlayerHolder.queue.value.getOrNull(PlayerHolder.queueIndex.value)
        val now = PlayerHolder.nowPlaying.value?.takeIf { it.audioOnly }
        // Un morceau qui se charge est déjà celui qui joue : les autres n'attendent pas que son flux soit là
        val coming = queued?.takeIf { PlayerHolder.loading.value && !sameTrack(it.url, now?.url) }
        val item = queued?.takeIf { coming != null || sameTrack(it.url, now?.url) }
        if (since > 0 && (now != null || coming != null)) {
            val url = coming?.url ?: now?.url.orEmpty()
            val (at, length) = if (coming == null) PlayerHolder.progress() else (0L to coming.durationSec.coerceAtLeast(0L) * 1000)
            val live = if (coming != null) coming.isLive else now?.live == true
            val window = window()
            message.put("t", (coming?.title ?: now?.title.orEmpty()).take(100)).put("c", (coming?.channel ?: now?.channel.orEmpty()).take(60))
                .put("m", (item?.thumbnail ?: now?.thumbnail)?.takeIf { it.startsWith("https://") && it.length < 300 } ?: "")
                .put("v", if (LocalMusic.isLocal(url)) "" else videoIdOf(url) ?: "")
                .put("p", at).put("j", playingHere() && !leaving).put("l", if (live) 0L else length).put("r", (PlayerHolder.speed.value * if (live || Cast.active) 1f else PlayerHolder.audioPreset.value.speed).toDouble())
                .put("d", since).put("f", window.version).put("x", window.items.indexOfFirst { sameTrack(it.url, url) })
                .put("h", PlayerHolder.shuffle.value).put("b", PlayerHolder.repeat.value.name).put("w", PlayerHolder.autoMix.value)
                .put("e", volumeHere()?.let { (it * 100).roundToInt() } ?: -1)
                .put("fx", PlayerHolder.audioPreset.value.id).put("fk", PlayerHolder.keptPreset.value.id)
            if (coldHere() || leaving) message.put("z", true)
            // Demandé mais pas encore entendu (le son se charge) : sa place n'avance pas. Avant, les autres la comptaient déjà,
            // et leurs paroles étaient en avance (4.14.1)
            if (PlayerHolder.loading.value || (PlayerHolder.playRequested.value && !PlayerHolder.isPlaying.value)) message.put("o", true)
            if (Tv.detect(context) && !Cast.active) message.put("cr", true)
            app?.let { message.put("y", LyricsOffsets.get(it, now?.url ?: url)) }
            if (live) message.put("dir", true)
        }
        if (leaving) message.put("fin", true)
        send(message)
    }

    /** Le morceau d'ici a changé d'endroit : dit sans attendre 5 s (une fois le doigt posé). */
    internal fun moved() {
        if (talking == null || following || since == 0L) return
        movedJob?.cancel()
        movedJob = scope.launch {
            delay(300)
            sayState()
        }
    }

    /** L'appli se ferme : les autres gardent le morceau, en pause, sans attendre 16 s. */
    fun leave() {
        if (talking != null && !following && since > 0) sayState(leaving = true)
        since = 0L
    }

    /** Un paquet du réseau. Faux : ce n'en est pas un des nôtres. */
    internal fun heard(packet: ByteArray, address: java.net.InetAddress): Boolean {
        val (nonce, text) = PlayPacket.read(key ?: return false, packet) ?: return false
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return true
        scope.launch { receive(nonce, message, address) }
        return true
    }

    private fun receive(nonce: String, message: JSONObject, address: java.net.InetAddress) {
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
                // Une heure dans le futur (une horloge déréglée) ne doit pas garder le son pour toujours
                val since = message.optLong("d").coerceIn(0L, System.currentTimeMillis() + AGE * 1000)
                latest = maxOf(latest, since)
                val said = Device(
                    from, message.optString("nom").ifBlank { "MikeTune" }, message.optString("g"),
                    message.optString("t"), message.optString("c"), message.optString("m").takeIf { it.startsWith("https://") },
                    message.optString("v").takeIf(ID::matches), message.optBoolean("j"), message.optLong("p").coerceAtLeast(0L), SystemClock.elapsedRealtime(),
                    message.optLong("l").coerceAtLeast(0L), message.optDouble("r", 1.0).toFloat().takeIf { it in 0.1f..8f } ?: 1f,
                    since = since, cold = message.optBoolean("z"), loading = message.optBoolean("o"), live = message.optBoolean("dir"),
                    queue = message.optString("f"), index = message.optInt("x", -1),
                    shuffle = message.optBoolean("h"), repeat = Repeat.entries.firstOrNull { it.name == message.optString("b") } ?: Repeat.Off,
                    mix = message.optBoolean("w"), volume = message.optInt("e", -1).let { if (it in 0..100) it / 100f else -1f },
                    effect = AudioPreset.of(message.optString("fx")), keptEffect = AudioPreset.of(message.optString("fk")),
                    notches = message.optBoolean("cr"),
                    lyricsOffset = if (message.has("y")) message.optLong("y").coerceIn(-LyricsOffsets.LIMIT, LyricsOffsets.LIMIT) else null,
                    follows = message.optBoolean("suit"), wave = message.optBoolean("on"),
                    address = message.optInt("u").takeIf { it in 1..65535 }?.let { java.net.InetSocketAddress(address, it) },
                )
                // La pochette glisse encore vers le morceau demandé : l'écran change quand elle arrive
                if (from == _elsewhere.value?.id && !message.optBoolean("fin") && sliding?.let { SystemClock.elapsedRealtime() < it.second } == true) held = said
                else take(said, leaving = message.optBoolean("fin"))
            }
            "vue" -> if (from == _elsewhere.value?.id) viewPart(from, message)
            "onde" -> if (from == _elsewhere.value?.id && message.optString("v") == _elsewhere.value?.track) runCatching {
                val at = message.getLong("p")
                val hits = message.optJSONArray("c") ?: JSONArray()
                NearbyWave.take(at, java.util.Base64.getDecoder().decode(message.getString("b")), (0 until hits.length()).map { hits.getJSONArray(it).let { hit -> at + hit.getLong(0) to hit.getInt(1) / 100f } })
            }
            // (tout le reste est adressé : jamais d'ordre à la cantonade)
            else -> if (to == me) obey(context, from, message)
        }
    }

    private fun take(said: Device, leaving: Boolean) {
        val awaited = expected?.takeIf { said.id == _elsewhere.value?.id }
        if (awaited != null) {
            if (said.since > 0 && !leaving && said.track != awaited.first && SystemClock.elapsedRealtime() < awaited.second) return
            expected = null
        }
        val others = _devices.value.filter { it.id != said.id }
        _devices.value = if (leaving) others else (others + said).sortedBy { it.name.lowercase() }
        // (il ferme en laissant le morceau : on le garde là où il l'a laissé)
        if (leaving && _elsewhere.value?.id == said.id) _elsewhere.value = said
        decide()
    }

    // ---- qui a le son

    /** À chaque nouvelle : ici, ou qui on copie. */
    private fun decide() {
        sendWave()
        val context = app ?: return
        val here = if (since > 0 && !following) Device(LocalSync.deviceId(context), "", "", title = "-", playing = playingHere(), since = since, cold = coldHere()) else null
        val holder = soundHolder(_devices.value, here)
        val before = _elsewhere.value
        when {
            holder != null -> follow(holder)
            before != null -> {
                val said = _devices.value.firstOrNull { it.id == before.id }
                when {
                    // Il l'a donné à un autre, pas encore entendu
                    said?.follows == true -> return
                    // Tout a été arrêté là-bas
                    said != null && !said.hasSong -> {
                        since = 0L
                        PlayerHolder.unfollow(null)
                        _elsewhere.value = null
                    }
                    // Disparu : le morceau reste, en pause, et il repartira d'ici
                    else -> {
                        since = before.since
                        stoppedAt = 0L
                        PlayerHolder.unfollow(before.positionNow() to before.durationMs)
                        _elsewhere.value = null
                    }
                }
                seen = ""
            }
        }
    }

    private fun follow(holder: Device) {
        val before = _elsewhere.value
        val context = app ?: return
        _elsewhere.value = holder
        since = 0L
        takingUntil = 0L
        if (before == null) PlayerHolder.follow()
        if (before?.id != holder.id) {
            seen = ""
            expected = null
            sliding = null
            held = null
            NearbyWave.clear()
            given.tryEmit(Unit)
        }
        if (passing.value == holder.id) passing.value = null
        PlayerHolder.mirror(context, holder, inQueue = seen == holder.queue)
        if (holder.queue.isNotEmpty() && holder.queue != seen) askView(holder)
        sendWave()
    }

    /** Le son vient ici ; la lecture, elle, reste où elle en était ([PlayerHolder.parked]). */
    internal fun takeOver() {
        val from = _elsewhere.value ?: return
        claim()
        takingUntil = SystemClock.elapsedRealtime() + 3_000
        _elsewhere.value = null
        seen = ""
        PlayerHolder.unfollow(from.positionNow() to from.durationMs, still = true)
        arrived.tryEmit(Unit)
        scope.launch { sayState() }
    }

    /** La musique en cours joue ici. */
    fun playHere(): Boolean {
        val context = app ?: return true
        val from = _elsewhere.value ?: return true
        if (from.track == null) {
            fileOnly()
            return false
        }
        takeOver()
        PlayerHolder.resumeParked(context)
        return true
    }

    /** La musique en cours joue sur [device]. Vrai : c'est déjà fait. */
    fun playOn(device: Device): Boolean {
        val from = _elsewhere.value
        when {
            from?.id == device.id -> {
                if (!from.playing) command("lire")
                return true
            }
            from != null && from.track == null -> fileOnly()
            from == null && LocalMusic.isLocal(PlayerHolder.nowPlaying.value?.url.orEmpty()) -> fileOnly()
            PlayerHolder.nowPlaying.value?.audioOnly == true -> hand(device, fresh = false)
            else -> return true
        }
        return false
    }

    private fun fileOnly() {
        app?.let { Toast.makeText(it, it.getString(R.string.nearby_file_only), Toast.LENGTH_SHORT).show() }
    }

    private fun failed(name: String) {
        val context = app ?: return
        Toast.makeText(context, context.getString(R.string.nearby_no_answer, name), Toast.LENGTH_SHORT).show()
    }

    // ---- commander l'appareil qui a le son

    private fun command(name: String, more: JSONObject.() -> Unit = {}) {
        val to = _elsewhere.value ?: return
        send(JSONObject().put("k", "ordre").put("o", name).apply(more), to.id)
    }

    /** L'écran répond tout de suite ; l'appareil confirme (ou corrige) avec son état. */
    private fun expect(change: Device.() -> Device) {
        val context = app ?: return
        val now = _elsewhere.value ?: return
        val then = now.copy(positionMs = now.positionNow(), heardAt = SystemClock.elapsedRealtime()).change()
        _elsewhere.value = then
        _devices.value = _devices.value.map { if (it.id == then.id) then else it }
        PlayerHolder.mirror(context, then, inQueue = seen == then.queue)
    }

    /** Lecture ou pause. Vrai : c'est ici que ça repart (l'appareil ne joue plus depuis longtemps). */
    internal fun toggle(): Boolean {
        val from = _elsewhere.value ?: return false
        if (from.playing) {
            pause()
        } else if (from.cold && from.track != null) {
            playHere()
            return true
        } else {
            command("lire")
            expect { copy(playing = true) }
        }
        return false
    }

    internal fun pause() {
        command("pause")
        expect { copy(playing = false) }
    }

    internal fun seek(positionMs: Long) {
        command("va") { put("p", positionMs) }
        expect { copy(positionMs = positionMs) }
    }

    // Un autre morceau de sa file (4.14.0) : affiché tout de suite, sans attendre qu'il réponde

    /** Le morceau [at] de la file copiée va y jouer. */
    private fun predict(at: Int) {
        val item = PlayerHolder.queue.value.getOrNull(at) ?: return
        val id = videoIdOf(item.url) ?: return
        expected = id to SystemClock.elapsedRealtime() + HOLD_MS
        expect {
            copy(
                title = item.title, artist = item.channel, image = item.thumbnail, track = id, index = at, playing = true, loading = true,
                positionMs = 0L, durationMs = item.durationSec.coerceAtLeast(0L) * 1000, live = item.isLive, effect = keptEffect, lyricsOffset = null,
            )
        }
    }

    /** Le voisin du morceau en cours, quand on sait lequel ce sera (sur ordinateur, l'aléatoire le tire au sort). */
    private fun neighbour(by: Int): Int? {
        val holder = _elsewhere.value ?: return null
        val queue = PlayerHolder.queue.value
        val at = PlayerHolder.queueIndex.value + by
        if (seen != holder.queue || at !in queue.indices || videoIdOf(queue[at].url) == null) return null
        return at.takeIf { holder.kind != "pc" || (!holder.shuffle && holder.repeat != Repeat.One) }
    }

    internal fun next() {
        val at = neighbour(1)
        command("suivant") { if (at != null) put("v", videoIdOf(PlayerHolder.queue.value[at].url)) }
        if (at != null) predict(at)
    }

    private var previousAt = -AGAIN_MS

    /** Comme chez lui : d'abord au début du morceau, puis celui d'avant. */
    internal fun previous(restartFirst: Boolean) {
        val holder = _elsewhere.value ?: return
        val now = SystemClock.elapsedRealtime()
        val again = now - previousAt < AGAIN_MS
        previousAt = now
        if (restartFirst && !again && !holder.live && holder.positionNow() > 500) return seek(0L)
        val at = neighbour(-1)
        command("precedent") { put("r", false); if (at != null) put("v", videoIdOf(PlayerHolder.queue.value[at].url)) }
        if (at != null) predict(at)
    }

    internal fun choose(item: VideoItem) {
        if (land(item)) return
        command("choisir") { put("v", videoIdOf(item.url).orEmpty()) }
        predict(PlayerHolder.queue.value.indexOf(item))
    }

    /** La pochette lâchée glisse vers [item] : l'ordre part déjà ; l'écran suivra à son arrivée ([choose]). */
    fun slide(item: VideoItem) {
        val holder = _elsewhere.value ?: return
        val id = videoIdOf(item.url) ?: return
        if (holder.cold || PlayerHolder.queue.value.none { it.url == item.url }) return
        command("choisir") { put("v", id) }
        sliding = id to SystemClock.elapsedRealtime() + 1_500
        held = null
    }

    private fun land(item: VideoItem): Boolean {
        val id = sliding?.first
        sliding = null
        val said = held
        held = null
        if (id == null || id != videoIdOf(item.url)) return false
        predict(PlayerHolder.queue.value.indexOf(item))
        if (said != null) take(said, leaving = false)
        return true
    }

    internal fun queueNext(item: VideoItem) = command("ensuite") { put("q", NearbyQueue.write(item, videoIdOf(item.url).orEmpty())) }
    internal fun queueLast(item: VideoItem) = command("ajoute") { put("q", NearbyQueue.write(item, videoIdOf(item.url).orEmpty())) }
    internal fun remove(item: VideoItem) = command("retire") { put("v", videoIdOf(item.url).orEmpty()) }
    /** [item] va à la place de [at] (le déplacement se dit en morceaux : la file de là-bas a pu bouger). */
    internal fun move(item: VideoItem, at: VideoItem) = command("deplace") { put("v", videoIdOf(item.url).orEmpty()).put("w", videoIdOf(at.url).orEmpty()) }
    internal fun shuffle(on: Boolean) { command("melange") { put("j", on) }; expect { copy(shuffle = on) } }
    internal fun repeat(mode: Repeat) { command("repete") { put("b", mode.name) }; expect { copy(repeat = mode) } }
    internal fun mix(on: Boolean) { command("mix") { put("j", on) }; expect { copy(mix = on) } }
    internal fun stop() = command("arret")
    internal fun effect(preset: AudioPreset, keep: Boolean) {
        command("effet") { put("v", preset.id).put("j", keep) }
        expect { copy(effect = preset, keptEffect = if (keep) preset else keptEffect) }
    }

    /** Les paroles recalées ici : gardées par l'appareil qui a le son, et montrées pareil partout. */
    fun shiftLyrics(ms: Long) {
        command("paroles") { put("y", ms) }
        expect { copy(lyricsOffset = ms) }
    }

    // ---- la vague du son, pour les lecteurs ouverts sur les autres appareils

    private val waveShown = MutableStateFlow(false)
    private var waveJob: Job? = null

    /** Le lecteur montre sa vague (ou plus) : si le son est ailleurs, l'appareil qui l'a l'apprend. */
    fun showWave(on: Boolean) {
        waveShown.value = on
    }

    /**
     * Tant qu'un autre appareil la montre : 20 images par seconde des 40 bandes, et les coups de basse, envoyées quatre fois par
     * seconde. Le son lu d'avance par le lecteur (celui qui attend encore dans le haut-parleur) laisse le temps du voyage.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun sendWave() {
        val wanted = !following && since > 0 && talking != null && _devices.value.any { it.follows && it.wave }
        if (!wanted) {
            waveJob?.cancel()
            waveJob = null
            AudioSpectrum.sending = false
            return
        }
        if (waveJob?.isActive == true) return
        AudioSpectrum.sending = true
        waveJob = scope.launch {
            val analyser = AudioSpectrum.Analyser()
            val bands = FloatArray(NearbyWave.BANDS)
            var epoch = -1
            var playhead = 0.0
            var next = 0L
            var last = SystemClock.elapsedRealtime()
            while (true) {
                delay(80)
                val now = SystemClock.elapsedRealtime()
                val passed = (now - last) / 1000.0
                last = now
                val id = PlayerHolder.nowPlaying.value?.url?.let(::videoIdOf)
                if (id == null || Cast.active || !PlayerHolder.isPlaying.value) continue
                val rate = AudioSpectrum.sampleRate.toDouble()
                val written = AudioSpectrum.written
                // Ce qu'on entend, une demi-seconde derrière le dernier son lu (comme la vague de l'écran)
                val behind = rate * 0.5
                playhead += passed * rate * PlayerHolder.playbackSpeed()
                if (AudioSpectrum.epoch != epoch) {
                    epoch = AudioSpectrum.epoch
                    playhead = written - behind
                    next = written
                }
                if (playhead > written) playhead = written.toDouble()
                if (playhead < written - 2.4 * behind) playhead = written - behind
                if (next < playhead) next = playhead.toLong()
                val hop = rate * NearbyWave.EVERY / 1000
                val count = ((written - rate * 0.06 - next) / hop).toInt().coerceAtMost(8)
                if (count < 4) continue
                val at = PlayerHolder.progress().first + ((next - playhead) / rate * 1000).toLong()
                val bytes = ByteArray(count * NearbyWave.BANDS)
                for (i in 0 until count) {
                    if (!analyser.at(next + (i * hop).toLong(), bands)) continue
                    for (band in bands.indices) bytes[i * NearbyWave.BANDS + band] = (bands[band] * 255).roundToInt().toByte()
                }
                val hits = JSONArray()
                val end = next + (count * hop).toLong()
                BeatDetector.between(next, end).forEach { (place, hard) -> hits.put(JSONArray().put(((place - next) / rate * 1000).toInt()).put((hard * 100).roundToInt())) }
                next = end
                send(JSONObject().put("k", "onde").put("v", id).put("p", at).put("b", java.util.Base64.getEncoder().encodeToString(bytes)).put("c", hits), once = true)
            }
        }
    }

    private var volumeJob: Job? = null

    /** Le volume de l'appareil qui a le son (0..1). */
    fun setVolume(level: Float) {
        val target = level.coerceIn(0f, 1f)
        expect { copy(volume = target) }
        if (volumeJob?.isActive == true) return
        volumeJob = scope.launch {
            var sent = -1
            while (true) {
                val wanted = ((_elsewhere.value?.volume ?: return@launch) * 100).roundToInt()
                if (wanted == sent || wanted < 0) break
                sent = wanted
                command("volume") { put("e", wanted) }
                delay(200) // (le doigt sur la barre en demande des dizaines)
            }
        }
    }

    /** Une TV qui a le son : le volume de la musique, dans l'appli. */
    fun adjustOwn(by: Float) {
        PlayerHolder.setGain(PlayerHolder.gain.value + by)
        moved()
    }

    /** Les touches de volume viennent de régler l'autre appareil : son niveau se montre un instant. */
    val volumeTouched = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var notchAt = 0L

    fun adjustVolume(by: Float): Boolean {
        val there = _elsewhere.value ?: return false
        if (there.notches) {
            volumeTouched.tryEmit(Unit)
            // (touche tenue : la télé monterait encore après qu'on l'a lâchée)
            val at = SystemClock.elapsedRealtime()
            if (at - notchAt >= 100) {
                notchAt = at
                command("cran") { put("d", if (by > 0) 1 else -1) }
            }
            return true
        }
        val now = _elsewhere.value?.volume?.takeIf { it >= 0f } ?: return false
        volumeTouched.tryEmit(Unit)
        setVolume(now + by)
        return true
    }

    private fun audio(): AudioManager? = app?.getSystemService(AudioManager::class.java)

    private fun volumeHere(): Float? {
        if (Cast.active) return Cast.volume.value
        // Une TV (4.14.0) : son volume système reste à fond en HDMI, quoi qu'on demande ; la musique baisse dans l'appli
        if (app?.let(Tv::detect) == true) return PlayerHolder.gain.value
        val audio = audio()?.takeIf { !it.isVolumeFixed } ?: return null
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: return null
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / most
    }

    private fun setVolumeHere(level: Float) {
        if (Cast.active) return Cast.setVolume(level)
        if (app?.let(Tv::detect) == true) return PlayerHolder.setGain(level)
        val audio = audio()?.takeIf { !it.isVolumeFixed } ?: return
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0) }
    }

    /** Un cran sur la télé ou l'ampli : en HDMI, Android leur passe la touche ; un niveau précis, lui, n'y arrive pas. */
    private fun notch(direction: Int) {
        if (Cast.active) return Cast.adjustVolume(direction * 0.05f)
        val step = if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        runCatching { audio()?.adjustStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI) }
    }

    /** L'ordre d'un autre appareil. */
    private fun obey(context: Context, from: String, message: JSONObject) {
        when (message.optString("k")) {
            "ordre" -> {
                // Pas (ou plus) le son : ce n'est pas à nous qu'on parle, il va l'apprendre
                if (following) return sayState()
                fun place(name: String) = message.optString(name).takeIf(ID::matches)?.let { id -> PlayerHolder.queue.value.indexOfFirst { videoIdOf(it.url) == id } } ?: -1
                fun item() = message.optJSONArray("q")?.let(NearbyQueue::read)
                when (message.optString("o")) {
                    "pause" -> PlayerHolder.pause()
                    "lire" -> if (!PlayerHolder.playRequested.value) PlayerHolder.togglePlay()
                    "suivant" -> PlayerHolder.launchPlayback { place("v").let { if (it >= 0) PlayerHolder.chooseInQueue(context, it, quick = true) else PlayerHolder.next(context) } }
                    "precedent" -> PlayerHolder.launchPlayback { place("v").let { if (it >= 0) PlayerHolder.chooseInQueue(context, it, quick = true) else PlayerHolder.previous(context, restartFirst = message.optBoolean("r", true)) } }
                    "va" -> PlayerHolder.seekTo(message.optLong("p").coerceAtLeast(0L))
                    "choisir" -> place("v").takeIf { it >= 0 }?.let { at -> PlayerHolder.launchPlayback { PlayerHolder.chooseInQueue(context, at, quick = true) } }
                    "ensuite" -> item()?.let(PlayerHolder::playNext)
                    "ajoute" -> item()?.let(PlayerHolder::addToQueue)
                    "retire" -> place("v").takeIf { it >= 0 }?.let(PlayerHolder::removeFromQueue)
                    "deplace" -> PlayerHolder.moveInQueue(place("v"), place("w"))
                    "melange" -> if (PlayerHolder.shuffle.value != message.optBoolean("j")) PlayerHolder.setShuffle(message.optBoolean("j"))
                    "repete" -> Repeat.entries.firstOrNull { it.name == message.optString("b") }?.let(PlayerHolder::setRepeat)
                    "mix" -> if (PlayerHolder.autoMix.value != message.optBoolean("j")) PlayerHolder.setAutoMix(message.optBoolean("j"))
                    "cran" -> notch(message.optInt("d"))
                    "volume" -> message.optInt("e", -1).takeIf { it in 0..100 }?.let { setVolumeHere(it / 100f) }
                    "arret" -> PlayerHolder.stop()
                    "effet" -> AudioPreset.of(message.optString("v")).let { if (message.optBoolean("j")) PlayerHolder.keepAudioPreset(it) else PlayerHolder.setAudioPreset(it) }
                    "paroles" -> PlayerHolder.nowPlaying.value?.let { LyricsOffsets.set(context, it.url, message.optLong("y")) }
                    "vue" -> return sendView(message.optJSONArray("l"))
                    else -> return
                }
                // Le même morceau à un autre endroit, un volume : dit tout de suite (sinon, dans 5 s au plus)
                scope.launch {
                    delay(300)
                    sayState()
                }
            }
            "manque" -> sending?.takeIf { it.number == message.optString("n") && it.to == from }?.let { transfer ->
                val wanted = message.optJSONArray("l") ?: return
                scope.launch { sendParts(transfer, (0 until wanted.length()).map { wanted.optInt(it, -1) }.filter { it in transfer.parts.indices }) }
            }
            "recu" -> sending?.takeIf { it.number == message.optString("n") && it.to == from }?.received = true
            "file" -> part(context, from, message)
        }
    }

    // ---- la file de l'appareil qui a le son

    /** À la cantonade : tous ceux qui copient la prennent. [only] : ce qui manque à l'un d'eux. */
    private fun sendView(only: JSONArray?) {
        val window = window()
        val parts = window.parts
        val now = SystemClock.elapsedRealtime()
        if (only == null && now - windowSentAt < 700 && viewJob?.isActive == true) return // (demandée par deux appareils à la fois)
        windowSentAt = now
        val which = if (only == null) parts.indices.toList() else (0 until only.length()).map { only.optInt(it, -1) }.filter { it in parts.indices }
        viewJob = scope.launch {
            which.forEach { at ->
                send(JSONObject().put("k", "vue").put("n", window.version).put("p", at).put("de", parts.size).put("d", parts[at]))
                delay(12)
            }
        }
    }

    private fun askView(holder: Device) {
        if (viewing?.number == holder.queue) return
        viewing?.waiting?.cancel()
        val wanted = Receiving(holder.queue, holder.id, 0)
        viewing = wanted
        wanted.waiting = scope.launch {
            repeat(6) {
                command("vue")
                delay(1_200)
            }
            if (viewing === wanted) viewing = null // (redemandée à son prochain état)
        }
    }

    private fun viewPart(from: String, message: JSONObject) {
        val holder = _elsewhere.value ?: return
        val version = message.optString("n")
        val count = message.optInt("de")
        val at = message.optInt("p", -1)
        if (version != holder.queue || version == seen || count !in 1..200 || at !in 0 until count) return
        val transfer = viewing?.takeIf { it.number == version && it.from == from && it.parts.size == count }
            ?: Receiving(version, from, count).also { viewing?.waiting?.cancel(); viewing = it }
        transfer.parts[at] = message.optString("d")
        transfer.waiting?.cancel()
        if (transfer.parts.any { it == null }) {
            transfer.waiting = scope.launch {
                while (transfer.asked++ < 8) {
                    delay(350)
                    command("vue") { put("l", transfer.missing()) }
                }
                if (viewing === transfer) viewing = null
            }
            return
        }
        viewing = null
        val whole = PlayPacket.join(transfer.parts.filterNotNull())?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        val items = readItems(whole) ?: return
        seen = version
        PlayerHolder.mirrorQueue(items, holder.index, readPlain(whole, items))
        app?.let { PlayerHolder.mirror(it, holder, inQueue = true) }
    }

    private fun Receiving.missing() = JSONArray().also { missing -> parts.forEachIndexed { index, part -> if (part == null && missing.length() < 60) missing.put(index) } }

    private fun readItems(whole: JSONObject): List<VideoItem>? {
        val list = whole.optJSONArray("q") ?: return null
        return (0 until list.length()).mapNotNull { index -> list.optJSONArray(index)?.let(NearbyQueue::read) }.takeIf { it.size == list.length() }
    }

    private fun readPlain(whole: JSONObject, items: List<VideoItem>): List<VideoItem>? {
        val order = whole.optJSONArray("u") ?: return null
        return (0 until order.length()).mapNotNull { items.getOrNull(order.optInt(it, -1)) }.takeIf { it.isNotEmpty() }
    }

    // ---- donner une file à jouer

    /**
     * Un morceau lancé ici alors que le son est ailleurs : il part là-bas, avec sa file (celle de [PlayerHolder], déjà en place).
     * Faux : c'est à cet appareil de jouer.
     */
    internal fun playThere(): Boolean {
        val holder = _elsewhere.value ?: return false
        val item = PlayerHolder.queue.value.getOrNull(PlayerHolder.queueIndex.value)
        if (holder.cold || item == null || LocalMusic.isLocal(item.url) || videoIdOf(item.url) == null) {
            takeOver()
            return false
        }
        hand(holder, fresh = true)
        expected = videoIdOf(item.url)?.let { it to SystemClock.elapsedRealtime() + HOLD_MS }
        expect {
            copy(
                title = item.title, artist = item.channel, image = item.thumbnail, track = videoIdOf(item.url), playing = true, loading = true,
                positionMs = 0L, durationMs = item.durationSec.coerceAtLeast(0L) * 1000, live = item.isLive,
            )
        }
        return true
    }

    /** Envoie à [device] la file d'ici : [fresh], son morceau part du début ; sinon, il continue où il en est. */
    private fun hand(device: Device, fresh: Boolean) {
        val queue = PlayerHolder.queue.value
        val index = PlayerHolder.queueIndex.value
        val now = PlayerHolder.nowPlaying.value
        val current = queue.getOrNull(index)?.takeIf { fresh || sameTrack(it.url, now?.url) }
            ?: now?.let { VideoItem(it.url, it.title, it.channel, it.thumbnail, isLive = it.live, album = it.album, albumId = it.albumId, artistId = it.artistId) }
            ?: return
        val id = videoIdOf(current.url) ?: return fileOnly()
        fun List<VideoItem>.sendable() = filter { videoIdOf(it.url) != null && !LocalMusic.isLocal(it.url) }
        val before = if (index in queue.indices) queue.subList((index - BEFORE).coerceAtLeast(0), index).sendable() else emptyList()
        val after = if (index in queue.indices) queue.drop(index + 1).take(AFTER).sendable() else emptyList()
        val items = before + current + after
        val list = JSONArray()
        items.forEach { list.put(NearbyQueue.write(it, videoIdOf(it.url) ?: id)) }
        val whole = JSONObject().put("i", before.size).put("p", if (fresh || current.isLive) 0L else PlayerHolder.progress().first)
            .put("x", PlayerHolder.autoMix.value).put("h", PlayerHolder.shuffle.value).put("b", PlayerHolder.repeat.value.name)
            .put("u", plainOrder(items, PlayerHolder.plainOrder)).put("q", list)
            // (un effet choisi pour un seul morceau ne suit pas le suivant)
            .put("fx", (if (fresh) PlayerHolder.keptPreset.value else PlayerHolder.audioPreset.value).id).put("fk", PlayerHolder.keptPreset.value.id)
        val transfer = Sending(java.util.UUID.randomUUID().toString().take(8), device.id, PlayPacket.split(whole.toString()), SystemClock.elapsedRealtime())
        sending = transfer
        sendJob?.cancel()
        sendJob = scope.launch { sendParts(transfer, transfer.parts.indices.toList()) }
        askJob?.cancel()
        askJob = scope.launch {
            if (!fresh) passing.value = device.id
            try {
                repeat(5) {
                    repeat(6) {
                        delay(200)
                        if (transfer.received) return@launch
                    }
                    // (le premier morceau suffit à le réveiller : il redemandera les autres)
                    sendParts(transfer, listOf(0))
                }
                if (!transfer.received) failed(device.name)
            } finally {
                if (passing.value == device.id) passing.value = null
            }
        }
    }

    private suspend fun sendParts(transfer: Sending, which: List<Int>) = which.forEach { at ->
        send(JSONObject().put("k", "file").put("n", transfer.number).put("p", at).put("de", transfer.parts.size).put("d", transfer.parts[at]), transfer.to)
        delay(12) // (pas tout d'un coup : le Wi-Fi en perdrait)
    }

    /** Un bout de la file à jouer ici. Entière : elle part, et le son est à nous. */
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
                    send(JSONObject().put("k", "manque").put("n", number).put("l", transfer.missing()), from)
                }
                if (receiving === transfer) receiving = null
            }
            return
        }
        receiving = null
        val whole = PlayPacket.join(transfer.parts.filterNotNull())?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        val items = readItems(whole) ?: return
        val start = whole.optInt("i")
        if (start !in items.indices) return
        done.addLast(number)
        if (done.size > 20) done.removeFirst()
        send(JSONObject().put("k", "recu").put("n", number), from)
        if (following) takeOver() else {
            claim()
            takingUntil = SystemClock.elapsedRealtime() + 3_000
            arrived.tryEmit(Unit)
        }
        if (whole.has("h")) PlayerHolder.takeModes(whole.optBoolean("h"), Repeat.entries.firstOrNull { it.name == whole.optString("b") } ?: Repeat.Off)
        if (whole.has("fx")) PlayerHolder.takeEffects(AudioPreset.of(whole.optString("fx")), AudioPreset.of(whole.optString("fk")), items[start].url)
        PlayerHolder.launchPlayback(onError = {
            Toast.makeText(context, context.getString(R.string.error_play_video, it.message.orEmpty()), Toast.LENGTH_SHORT).show()
        }) { PlayerHolder.resumeQueue(context, items, start, whole.optLong("p").coerceAtLeast(0L), whole.optBoolean("x"), readPlain(whole, items)) }
    }

    private val ID = Regex("[A-Za-z0-9_-]{11}")
}

/** L'ordre d'avant l'aléatoire, en places dans [items] ; vide : la file n'est pas mélangée. */
internal fun plainOrder(items: List<VideoItem>, plain: List<VideoItem>?): JSONArray {
    val order = JSONArray()
    if (plain == null) return order
    val places = HashMap<String, Int>()
    items.forEachIndexed { at, item -> places[item.url] = at }
    plain.forEach { item -> places[item.url]?.let(order::put) }
    return order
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
 * L'appareil qui a le son, parmi [devices] et celui-ci ([here]) ; null : c'est ici, ou personne. Le même choix sur tous les
 * appareils : celui qui joue, puis celui qui a pris le son en dernier, puis celui qui l'avait vraiment ; à égalité, l'identifiant.
 */
internal fun soundHolder(devices: List<NearbyPlay.Device>, here: NearbyPlay.Device?): NearbyPlay.Device? {
    val order = compareBy<NearbyPlay.Device>({ it.playing }, { it.since }, { !it.cold }, { it.id })
    val best = devices.filter { it.since > 0 && it.hasSong }.maxWithOrNull(order) ?: return null
    return best.takeIf { here == null || order.compare(best, here) > 0 }
}
