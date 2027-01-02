package app.mikeneko.data.room

import app.mikeneko.data.VideoItem
import app.mikeneko.data.sameTrack
import app.mikeneko.data.videoIdOf
import app.mikeneko.player.AudioPreset
import app.mikeneko.player.NowPlaying
import app.mikeneko.player.Repeat
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Ce que la salle fait savoir à la personne. */
enum class RoomNote { Joined, Left, YouLead, Closed, FileOnly, Failed }

/** Où en est une salle. */
enum class RoomPhase {
    /** Les relais ne répondent pas encore. */
    Connecting,
    /** Entré, mais personne ne mène cette salle (pas encore là, ou un mauvais code). */
    Empty,
    Live,
    /** Ce téléphone s'est mis en pause tout seul (appel, notification…) : la salle continue sans lui. */
    Apart,
}

data class Room(val code: String, val phase: RoomPhase, val members: List<RoomMember>, val host: String, val me: String, val open: Boolean) {
    val leading: Boolean get() = host == me
    val hostName: String get() = members.firstOrNull { it.key == host }?.name.orEmpty()
    val others: List<RoomMember> get() = members.filter { it.key != me }
}

/** Le fil par où passent les messages : [RoomRelays], ou celui d'un test. */
interface RoomLine {
    val connected: StateFlow<Int>
    fun send(content: String)
    fun close()
}

/** Le lecteur de ce téléphone, vu de la salle : [app.mikeneko.player.PlayerHolder], ou celui d'un test. */
interface RoomPlayer {
    val nowPlaying: StateFlow<NowPlaying?>
    val isPlaying: StateFlow<Boolean>
    val playRequested: StateFlow<Boolean>
    val loading: StateFlow<Boolean>
    val buffering: StateFlow<Boolean>
    val queue: StateFlow<List<VideoItem>>
    val queueIndex: MutableStateFlow<Int>
    val shuffle: StateFlow<Boolean>
    val repeat: StateFlow<Repeat>
    val autoMix: StateFlow<Boolean>
    val audioPreset: StateFlow<AudioPreset>
    val keptPreset: StateFlow<AudioPreset>
    val speed: StateFlow<Float>
    val plainOrder: List<VideoItem>?
    /** Le son est sur un autre appareil du même compte. */
    val following: Boolean
    val playingHere: Boolean
    /** Le morceau affiché est vraiment chargé (ici, ou sur l'appareil qu'on copie) : il suffit de le faire jouer. */
    val ready: Boolean
    /** Le morceau est allé au bout et rien ne l'a suivi. */
    val ended: Boolean

    fun ownName(): String
    fun say(note: RoomNote, about: String = "")
    fun progress(): Pair<Long, Long>

    // Ce que fait une personne (ici, ou à distance chez celui qui mène)
    fun seekTo(positionMs: Long)
    fun togglePlay()
    fun launchPlayback(onError: (Throwable) -> Unit = {}, block: suspend () -> Unit): Job
    suspend fun chooseInQueue(position: Int, quick: Boolean)
    suspend fun next()
    suspend fun resumeQueue(items: List<VideoItem>, start: Int, atMs: Long, mix: Boolean, plain: List<VideoItem>?)
    fun playNext(item: VideoItem)
    fun addToQueue(item: VideoItem)
    fun removeFromQueue(index: Int)
    fun moveInQueue(from: Int, to: Int)
    fun setShuffle(on: Boolean)
    fun setRepeat(mode: Repeat)
    fun setAutoMix(on: Boolean)
    fun setAudioPreset(preset: AudioPreset)
    fun keepAudioPreset(preset: AudioPreset)
    fun takeModes(shuffled: Boolean, mode: Repeat)

    // Ce que la salle fait faire
    fun launchForRoom(onError: (Throwable) -> Unit = {}, block: suspend () -> Unit): Job
    suspend fun joinTrack(index: Int, atMs: Long, going: Boolean)
    fun pauseForRoom()
    fun playForRoom(atMs: Long?)
    fun roomPace(pace: Float?)
    fun mirrorQueue(items: List<VideoItem>, index: Int, plain: List<VideoItem>?)
    fun mirrorModes(shuffled: Boolean, mode: Repeat, mix: Boolean)
    fun takeEffects(preset: AudioPreset, kept: AudioPreset, url: String)
    fun effectThere(preset: AudioPreset, keep: Boolean)
}

/**
 * Une salle « Écouter ensemble » vue d'un téléphone (voir [app.mikeneko.data.Together], qui la pose sur le vrai lecteur). Tout se
 * passe sur le fil de [scope].
 */
internal class RoomSession(
    private val player: RoomPlayer,
    private val scope: CoroutineScope,
    /** Une horloge qui n'avance que vers l'avant (ms). */
    private val clockMs: () -> Long,
    /** L'heure du monde (ms), pour reconnaître un vieux message. */
    private val worldMs: () -> Long = System::currentTimeMillis,
    private val slow: kotlin.coroutines.CoroutineContext = Dispatchers.Default,
    private val open: (tag: String, key: Schnorr.Key, onWord: (String, String) -> Unit) -> RoomLine,
) {
    private val _room = MutableStateFlow<Room?>(null)
    /** La salle où on est ; null : aucune. */
    val room: StateFlow<Room?> = _room.asStateFlow()

    val active: Boolean get() = _room.value != null
    /** Quelqu'un d'autre mène, et on le suit. */
    val guest: Boolean get() = _room.value?.let { !it.leading && it.host.isNotEmpty() } == true


    private var session: Job? = null
    private var line: RoomLine? = null
    private var seal: RoomSeal? = null
    private var me = ""
    private var number = 0L
    private val heardNumbers = LinkedHashSet<String>()

    /** Qui on a entendu, et quand (l'ordre : celui d'arrivée). */
    private class Someone(var name: String, var at: Long, var obeyed: Long = 0L, var asked: Long = 0L)
    private val people = LinkedHashMap<String, Someone>()

    private var turn = 0
    private var state: RoomState? = null
    private var stateNumber = 0L
    private var hostAt = 0L
    private val clock = ClockGap()
    private val lock = PositionLock()
    private var parts = RoomParts()

    private var order = 0L
    private var orderAt = 0L
    private var queue: RoomSongs.Queue? = null
    private var queueVersion = ""
    /** La version de la file posée dans le lecteur ; vide : à (re)poser. */
    private var queueShown = ""
    private var queueAskedAt = 0L
    private var starting: Job? = null
    private var startingTrack = ""
    /** Le morceau qu'on essaie de charger, combien de fois, et pas avant quand la prochaine : YouTube refuse parfois un instant. */
    private var triedTrack = ""
    private var tries = 0
    private var retryAt = 0L
    private var failureSaid = false
    /** Ce que la salle a demandé à ce lecteur en dernier : s'il est en pause alors qu'elle l'a fait jouer, c'est quelqu'un d'ici. */
    private var playingAsked = false
    private var quiet = false

    private fun clockNow() = clockMs()

    // ---- Entrer, sortir

    fun create() = enter(RoomCode.fresh(), leading = true)

    fun join(code: String) {
        if (_room.value?.code != code) enter(code, leading = false)
    }

    private fun enter(code: String, leading: Boolean) {
        leave()
        val key = Schnorr.Key()
        me = key.public
        turn = if (leading) 1 else 0
        people[me] = Someone(player.ownName(), clockNow())
        _room.value = Room(code, RoomPhase.Connecting, listOf(RoomMember(me, player.ownName())), if (leading) me else "", me, open = true)
        session = scope.launch {
            val made = withContext(slow) { RoomSeal.of(code) }
            seal = made
            val opened = open(made.tag, key) { sender, content ->
                val text = made.open(content, sender) ?: return@open
                scope.launch { if (seal === made) runCatching { JSONObject(text) }.getOrNull()?.let { heard(sender, it) } }
            }
            line = opened
            launch { opened.connected.collect { count -> if (count > 0) greet(); refresh() } }
            launch { broadcast() }
            launch { follow() }
            launch { keepPresent() }
        }
    }

    /** Quitter la salle : la musique continue ici, pour soi. Celui qui mène passe la main. */
    fun leave() {
        val now = _room.value ?: return
        val heir = if (now.leading) heir() else null
        send(JSONObject().put("k", "parti").apply { if (heir != null) put("a", heir).put("e", turn + 1) })
        session?.cancel()
        session = null
        starting?.cancel()
        starting = null
        line?.close()
        line = null
        seal = null
        _room.value = null
        people.clear()
        heardNumbers.clear()
        state = null
        stateNumber = 0L
        hostAt = 0L
        clock.clear()
        lock.restart(clockNow())
        parts = RoomParts()
        order = 0L
        orderAt = 0L
        queue = null
        queueVersion = ""
        queueShown = ""
        queueAskedAt = 0L
        startingTrack = ""
        triedTrack = ""
        playingAsked = false
        player.roomPace(null)
    }

    /** Tout le monde choisit la musique, ou seulement celui qui mène. */
    fun setOpen(open: Boolean) {
        val now = _room.value?.takeIf { it.leading } ?: return
        _room.value = now.copy(open = open)
        scope.launch { sayState() }
    }

    // ---- Parler

    private fun send(message: JSONObject) {
        val seal = seal ?: return
        number = maxOf(number + 1, worldMs())
        line?.send(seal.seal(message.put("n", number).toString(), me))
    }

    private fun here() = send(JSONObject().put("k", "ici").put("m", people[me]?.name.orEmpty()).put("h", clockNow()))

    /** Plusieurs fois : la meilleure des réponses donne l'écart entre les horloges. */
    private fun greet() {
        if (_room.value?.leading == true) { sayState(); return }
        scope.launch {
            repeat(5) {
                if (clock.count >= 5) return@launch
                here()
                delay(450)
            }
        }
    }

    private suspend fun keepPresent() {
        while (true) {
            delay(1_000)
            val now = clockNow()
            val room = _room.value ?: return
            people[me]?.at = now
            if (now / HERE_MS != (now - 1_000) / HERE_MS && !room.leading) here()
            val before = people.size
            people.entries.removeAll { (key, one) -> key != me && now - one.at > GONE_MS }
            if (people.size != before && room.leading) sayState()
            // Celui qui mène a disparu (appli tuée, plus de réseau), et nous, on entend encore les relais
            if (guest && (line?.connected?.value ?: 0) > 0 && hostAt > 0 && now - hostAt > LOST_MS) {
                people.remove(room.host)
                if (heir() == me) lead(turn + 1) else if (now - hostAt > LOST_MS + GONE_MS) lead(turn + 1)
            }
            refresh()
        }
    }

    /** Qui prend la suite : le plus ancien de la salle encore là, à part celui qui mène. */
    private fun heir(): String? {
        val host = _room.value?.host
        val known = state?.members?.map { it.key }.orEmpty().ifEmpty { people.keys.toList() }
        return known.firstOrNull { it != host && people.containsKey(it) }
    }

    /** C'est nous qui menons, à partir de ce que ce téléphone joue. */
    private fun lead(next: Int) {
        val room = _room.value ?: return
        turn = next
        state = null
        queueVersion = ""
        sentQueue = ""
        player.roomPace(null)
        _room.value = room.copy(host = me, phase = RoomPhase.Live)
        refresh()
        sayState()
        player.say(RoomNote.YouLead)
    }

    private fun refresh() {
        val room = _room.value ?: return
        val connected = (line?.connected?.value ?: 0) > 0
        val list = if (room.leading) listOf(me) + people.keys.filter { it != me } else state?.members?.map { it.key }.orEmpty().ifEmpty { listOf(me) }
        val members = list.map { key -> RoomMember(key, people[key]?.name ?: state?.members?.firstOrNull { it.key == key }?.name.orEmpty()) }
        val phase = when {
            !connected -> RoomPhase.Connecting
            room.leading -> RoomPhase.Live
            room.host.isEmpty() -> RoomPhase.Empty
            room.phase == RoomPhase.Apart -> RoomPhase.Apart
            else -> RoomPhase.Live
        }
        val next = room.copy(members = members, phase = phase)
        if (next != room) _room.value = next
    }

    // ---- Écouter

    private fun heard(sender: String, message: JSONObject) {
        val room = _room.value ?: return
        val count = message.optLong("n")
        // (un relais peut redonner un vieux message, ou deux relais le même)
        if (abs(worldMs() - count) > OLD_MS || !heardNumbers.add("$sender$count")) return
        if (heardNumbers.size > 500) heardNumbers.remove(heardNumbers.first())
        val now = clockNow()
        when (message.optString("k")) {
            "ici" -> {
                val name = RoomState.name(message.optString("m"))
                val known = people[sender]
                if (known == null) {
                    if (people.size >= RoomState.MAX_MEMBERS) return
                    people[sender] = Someone(name, now)
                } else {
                    known.at = now
                    known.name = name
                }
                if (room.leading) {
                    send(JSONObject().put("k", "echo").put("a", sender).put("t", message.optLong("h")).put("h", clockNow()))
                    if (known == null) {
                        player.say(RoomNote.Joined, name)
                        sayState()
                        scope.launch { sayQueue(force = true) }
                    }
                }
                refresh()
            }
            "echo" -> if (!room.leading && message.optString("a") == me) {
                clock.heard(message.optLong("t"), message.optLong("h"), now)
            }
            "etat" -> RoomState.read(message)?.let { take(sender, count, it) }
            "file" -> if (sender == room.host) part(sender, message)
            "ordre" -> if (room.leading) {
                people[sender]?.at = now
                obey(sender, message)
            }
            "parti" -> {
                val name = people.remove(sender)?.name ?: return
                if (sender == room.host) {
                    if (message.optString("a") == me) lead(maxOf(turn + 1, message.optInt("e")))
                } else if (room.leading) sayState()
                player.say(RoomNote.Left, name)
                refresh()
            }
        }
    }

    private fun take(sender: String, count: Long, said: RoomState) {
        val room = _room.value ?: return
        if (sender == room.host) {
            if (count < stateNumber) return
        } else {
            // Un autre mène : le dernier à avoir pris la suite l'emporte (à égalité, le même choix partout)
            if (said.turn < turn || (said.turn == turn && room.host.isNotEmpty() && sender > room.host)) {
                if (room.leading) sayState()
                return
            }
            clock.clear()
            queueVersion = ""
            queue = null
            turn = said.turn
            playingAsked = player.playRequested.value
            _room.value = room.copy(host = sender, phase = if (room.phase == RoomPhase.Apart) RoomPhase.Apart else RoomPhase.Live)
            greet()
        }
        val before = state?.takeIf { sender == room.host && sameTrack(it.track?.url, said.track?.url) }
        val jumped = before != null && abs(before.positionAt(said.at) - said.positionMs) > 1_000
        turn = said.turn
        stateNumber = count
        hostAt = clockNow()
        said.members.forEach { one -> if (one.key != me) people.getOrPut(one.key) { Someone(one.name, clockNow()) }.also { if (one.key == sender) { it.at = clockNow(); it.name = one.name } } }
        state = said
        _room.value = _room.value?.copy(open = said.open)
        refresh()
        if (said.queue != queueVersion && clockNow() - queueAskedAt > 2_500) {
            queueAskedAt = clockNow()
            // (celui qui mène l'envoie à chaque changement : on ne la redemande que si elle n'est pas venue)
            scope.launch {
                delay(1_200)
                if (state?.queue != queueVersion) ask("file", counted = false)
            }
        }
        // (une demande d'ici qui n'a pas été suivie : la file redevient celle de la salle)
        if (queueShown != queueVersion && queueVersion == said.queue) mirrorQueue()
        mirror()
        if (jumped) land()
        tick()
    }

    /** La salle vient d'aller ailleurs dans le morceau : tout de suite, sans attendre que l'écart se confirme. */
    private fun land() {
        val said = state ?: return
        if (!guest || !clock.known || waiting() || _room.value?.phase == RoomPhase.Apart || starting?.isActive == true) return
        if (said.track?.isLive != false || !sameTrack(player.nowPlaying.value?.url, said.track.url)) return
        val now = clockNow()
        quietly { player.seekTo(said.positionAt(now + clock.ms) + if (said.playing) LANDING_MS else 0L) }
        lock.restart(now)
    }

    /** Ce qu'on a demandé n'est pas encore fait là-bas : son état d'avant ne doit pas défaire ce qu'on montre déjà. */
    private fun waiting(): Boolean = (state?.obeyed?.get(me) ?: 0L) < order && clockNow() - orderAt < OBEY_MS

    private fun part(sender: String, message: JSONObject) {
        val text = parts.take(sender, message.optString("f"), message.optInt("c"), message.optInt("i", -1), message.optString("d")) ?: return
        queue = RoomSongs.readQueue(text) ?: return
        queueVersion = message.optString("f").substringBefore('/')
        queueShown = ""
        mirrorQueue()
    }

    // ---- Suivre celui qui mène

    private fun mirrorQueue() {
        val queue = queue ?: return
        if (!guest || waiting() || _room.value?.phase == RoomPhase.Apart || player.following) return
        queueShown = queueVersion
        val current = state?.track?.url?.takeIf { starting?.isActive == true } ?: player.nowPlaying.value?.url ?: state?.track?.url
        player.mirrorQueue(queue.items, queue.items.indexOfFirst { sameTrack(it.url, current) }, queue.plain)
    }

    private fun mirror() {
        val said = state ?: return
        if (!guest || waiting() || _room.value?.phase == RoomPhase.Apart) return
        player.mirrorModes(said.shuffle, Repeat.entries.firstOrNull { it.name == said.repeat } ?: Repeat.Off, said.mix)
        val now = player.nowPlaying.value?.url
        if (now != null && sameTrack(now, said.track?.url)) {
            val effect = AudioPreset.of(said.effect)
            if (effect != player.audioPreset.value) lock.restart(clockNow(), 3_500) // (la vitesse glisse pendant 2 s)
            if (player.following) {
                if (effect != player.audioPreset.value) player.effectThere(effect, keep = said.effect == said.keptEffect)
            } else {
                player.takeEffects(effect, AudioPreset.of(said.keptEffect), now)
            }
        }
    }

    private suspend fun follow() {
        while (true) {
            delay(TICK_MS)
            if (guest) tick()
        }
    }

    private fun tick() {
        val said = state ?: return
        if (!guest || !clock.known || waiting()) return
        if (_room.value?.phase == RoomPhase.Apart) {
            // « Lecture » dans la notification, au casque : on revient avec les autres
            if (player.playRequested.value && player.playingHere) rejoin()
            return
        }
        val now = clockNow()
        val theirs = said.track
        if (theirs == null) {
            if (player.playRequested.value) player.pauseForRoom()
            playingAsked = false
            return
        }
        val target = said.positionAt(now + clock.ms)
        val going = said.playing && !said.loading
        val mine = player.nowPlaying.value?.takeIf { it.audioOnly }
        val id = RoomSongs.idOf(theirs).orEmpty()
        if (!sameTrack(mine?.url, theirs.url)) {
            if (starting?.isActive == true && startingTrack == id || !mayTry(id, now)) return
            val (at, length) = player.progress()
            val songs = player.queue.value
            val here = songs.indexOfFirst { sameTrack(it.url, mine?.url) }
            val there = songs.indexOfFirst { sameTrack(it.url, theirs.url) }
            // L'enchaînement tombe presque en même temps : celui qui est en avance attend, celui qui est en retard finit
            if (here >= 0 && there >= 0 && player.isPlaying.value && going) {
                if (here == there + 1 && said.durationMs > 0 && target > said.durationMs - 2_500) return
                if (there == here + 1 && length > 0 && length - at < 700 && target < 2_000) return
            }
            start(theirs, there, if (theirs.isLive) 0L else target, going)
            return
        }
        if (starting?.isActive == true || player.loading.value) return
        // Affiché mais pas chargé (copié d'un appareil qui n'est plus là, ou son flux refusé) : « lecture » n'y ferait rien
        if (!player.ready) {
            if (mayTry(id, now)) start(theirs, player.queue.value.indexOfFirst { sameTrack(it.url, theirs.url) }, if (theirs.isLive) 0L else target, going)
            return
        }
        // Le son de celui qui mène hésite un instant (un saut, le réseau) : on ne coupe pas le nôtre pour si peu
        if (said.playing && said.loading && said.positionMs > 3_000 && player.playRequested.value && now - hostAt < 2_000) return
        val queued = player.queue.value
        if (!sameTrack(queued.getOrNull(player.queueIndex.value)?.url, theirs.url)) queued.indexOfFirst { sameTrack(it.url, theirs.url) }.let { if (it >= 0) player.queueIndex.value = it }
        if (!going) {
            if (player.playRequested.value) player.pauseForRoom()
            playingAsked = false
            if (!theirs.isLive && abs(player.progress().first - target) > 400) quietly { player.seekTo(target) }
            return
        }
        if (!player.playRequested.value) {
            val over = player.ended
            if (over && (said.durationMs <= 0 || target > said.durationMs - 3_000)) return // (un peu en avance : il attend le morceau suivant)
            if (playingAsked && !over) return stepAside()
            playingAsked = true
            player.playForRoom(if (theirs.isLive) null else target + LANDING_MS)
            lock.restart(now, 900)
            return
        }
        playingAsked = true
        if (player.isPlaying.value && now > retryAt + PROVEN_MS) triedTrack = "" // (il tient : un ennui plus tard repart de zéro)
        if (theirs.isLive || !player.isPlaying.value) return lock.restart(now, 500)
        val (at, length) = player.progress()
        var drift = target - at
        // En boucle sur le morceau : la fin touche le début
        if (said.repeat == Repeat.One.name && length > 0 && abs(drift) > length / 2) drift -= if (drift > 0) length else -length
        val pace = said.speed / AudioPreset.of(said.effect).speed
        if (player.following) {
            // (le son est sur un autre appareil : on ne sait pas mieux qu'à la seconde, et on ne change pas sa vitesse)
            if (abs(drift) < 2_000) return lock.restart(now, 0)
            if (lock.look(drift, now) == PositionLock.Act.Seek) quietly { player.seekTo(target + LANDING_MS) }
            return
        }
        when (val act = lock.look(drift, now)) {
            PositionLock.Act.Keep -> player.roomPace(pace)
            is PositionLock.Act.Speed -> player.roomPace(pace * act.factor)
            PositionLock.Act.Seek -> {
                player.roomPace(pace)
                quietly { player.seekTo(target + LANDING_MS) }
            }
        }
    }

    /** Peut-on (re)charger ce morceau maintenant ? De plus en plus espacé, et pas sans fin. */
    private fun mayTry(id: String, now: Long) = id != triedTrack || (now >= retryAt && tries < TRIES)

    private fun start(track: VideoItem, place: Int, at: Long, going: Boolean) {
        startingTrack = RoomSongs.idOf(track).orEmpty()
        if (startingTrack != triedTrack) {
            triedTrack = startingTrack
            tries = 0
            failureSaid = false
        }
        retryAt = clockNow() + (RETRY_MS shl tries++)
        playingAsked = going
        starting?.cancel()
        lock.restart(clockNow(), 1_500)
        val known = queue?.takeIf { queueVersion == state?.queue }
        starting = player.launchForRoom(onError = {
            if (!failureSaid) player.say(RoomNote.Failed, it.message.orEmpty())
            failureSaid = true
        }) {
            when {
                place >= 0 && !player.following -> player.joinTrack(place, at, going)
                else -> {
                    val items = known?.items?.takeIf { all -> all.any { sameTrack(it.url, track.url) } } ?: listOf(track)
                    val index = items.indexOfFirst { sameTrack(it.url, track.url) }
                    player.mirrorQueue(items, index, known?.plain)
                    player.joinTrack(index, at, going)
                }
            }
            mirror()
        }
    }

    /** Ce que fait [block] vient de la salle : ne pas le lui redire. */
    internal fun quietly(block: () -> Unit) {
        quiet = true
        try { block() } finally { quiet = false }
    }

    private fun stepAside() {
        val room = _room.value ?: return
        playingAsked = false
        player.roomPace(null)
        _room.value = room.copy(phase = RoomPhase.Apart)
    }

    /** De nouveau avec les autres, là où ils en sont. */
    fun rejoin() {
        val room = _room.value ?: return
        if (room.phase != RoomPhase.Apart) return
        playingAsked = false
        triedTrack = ""
        lock.restart(clockNow(), 0)
        _room.value = room.copy(phase = RoomPhase.Live)
        refresh()
        mirrorQueue()
        mirror()
        tick()
    }

    // ---- Demander (appelé par le lecteur quand quelqu'un touche quelque chose ici)

    private fun ask(what: String, counted: Boolean = true, more: JSONObject.() -> Unit = {}) {
        if (counted) {
            order = maxOf(order + 1, worldMs())
            orderAt = clockNow()
        }
        send(JSONObject().put("k", "ordre").put("o", what).put("c", if (counted) order else 0L).apply(more))
    }

    /** Peut-on choisir la musique ici ? Sinon, le dit. */
    fun may(): Boolean {
        val room = _room.value ?: return true
        if (quiet || !guest || room.open) return true
        player.say(RoomNote.Closed, room.hostName)
        return false
    }

    /** Dit à celui qui mène ce qui vient d'être fait ici. Faux : ce n'est pas permis, ne pas le faire. */
    internal fun tell(what: String, more: JSONObject.() -> Unit = {}): Boolean {
        if (quiet || !guest) return true
        if (!may()) return false
        // (à part, puis on touche un bouton : on revient, et c'est pour tout le monde)
        if (_room.value?.phase == RoomPhase.Apart) back()
        ask(what, more = more)
        queueShown = ""
        if (what == "va") lock.restart(clockNow())
        if (what == "choisir") playingAsked = false // (chargé ici, il attend celui qui mène : tout le monde part ensemble)
        return true
    }

    private fun back() {
        _room.value = _room.value?.copy(phase = RoomPhase.Live)
        playingAsked = player.playRequested.value
    }

    internal fun tellSong(what: String, item: VideoItem): Boolean = tell(what) { put("q", RoomSongs.write(item)) }

    internal fun tellTrack(what: String, item: VideoItem?, at: VideoItem? = null): Boolean =
        tell(what) { put("v", item?.let(RoomSongs::idOf).orEmpty()); if (at != null) put("w", RoomSongs.idOf(at).orEmpty()) }

    /** Lecture / pause touché ici. Faux : c'est fait, rien de plus à faire. */
    internal fun toggled(): Boolean {
        val room = _room.value ?: return true
        if (quiet || !guest) return true
        val said = state ?: return true
        val playing = player.playRequested.value
        return when {
            room.phase == RoomPhase.Apart && said.playing -> { rejoin(); false }
            playing && !room.open -> { stepAside(); true } // (on peut toujours se taire soi-même)
            playing -> { ask("pause"); playingAsked = false; true }
            !may() -> false
            else -> { if (room.phase == RoomPhase.Apart) back(); ask("lire"); playingAsked = true; true }
        }
    }

    /** Un morceau lancé ici, avec sa file (déjà posée dans le lecteur) : tout le monde l'écoute. Faux : pas permis. */
    internal fun tellPlay(url: String, atMs: Long): Boolean {
        if (quiet || !guest) return true
        // Le morceau de la salle qui change d'appareil ou reprend : rien de neuf pour les autres
        if (atMs > 0 && sameTrack(url, state?.track?.url)) return true
        if (app.mikeneko.data.LocalMusic.isLocal(url) || videoIdOf(url) == null) {
            player.say(RoomNote.FileOnly)
            mirrorQueue()
            return false
        }
        if (!may()) {
            mirrorQueue()
            return false
        }
        if (_room.value?.phase == RoomPhase.Apart) back()
        playingAsked = false
        queueShown = ""
        lock.restart(clockNow(), 1_500)
        val songs = player.queue.value
        val index = songs.indexOfFirst { sameTrack(it.url, url) }
        val (items, place) = window(songs, index)
        val text = RoomSongs.writeQueue(items, player.plainOrder, place, JSONObject().put("x", player.autoMix.value).put("h", player.shuffle.value).put("p", atMs))
        order = maxOf(order + 1, worldMs())
        orderAt = clockNow()
        val mine = order
        scope.launch {
            val all = withContext(slow) { RoomParts.split(text) }
            all.forEachIndexed { i, part -> send(JSONObject().put("k", "ordre").put("o", "joue").put("c", mine).put("f", "$mine").put("t", all.size).put("i", i).put("d", part)) }
        }
        return true
    }

    /** Le lecteur fermé ici : la salle continue sans nous. */
    internal fun closed() { if (guest && !quiet) stepAside() }

    // ---- Mener

    private var sentQueue = ""
    private var said: Job? = null

    private class Listed(val of: List<VideoItem>, val plain: List<VideoItem>?, val items: List<VideoItem>, val version: String)
    private var listed: Listed? = null

    /** La file autour de [index], sans les fichiers du téléphone, et la place du morceau dedans. */
    private fun window(songs: List<VideoItem>, index: Int): Pair<List<VideoItem>, Int> {
        // (par tranches de 100 : elle ne change pas à chaque morceau)
        val first = if (songs.size <= RoomSongs.MAX) 0 else (index / 100 * 100 - 100).coerceIn(0, songs.size - RoomSongs.MAX)
        val items = songs.subList(first, minOf(songs.size, first + RoomSongs.MAX)).filter { !app.mikeneko.data.LocalMusic.isLocal(it.url) && RoomSongs.idOf(it) != null }
        return items to items.indexOfFirst { it.url == songs.getOrNull(index)?.url }.coerceAtLeast(0)
    }

    private fun listed(): Listed {
        val songs = player.queue.value
        val plain = player.plainOrder
        val index = player.queueIndex.value.coerceAtLeast(0)
        listed?.takeIf { it.of === songs && it.plain === plain && songs.size <= RoomSongs.MAX }?.let { return it }
        val (items, _) = window(songs, index)
        val version = "%08x%x".format(items.map { it.url }.hashCode() * 31 + plain?.map { it.url }.hashCode(), items.size)
        return Listed(songs, plain, items, version).also { listed = it }
    }

    private suspend fun broadcast() {
        combine(
            combine(player.nowPlaying, player.playRequested, player.loading, player.buffering) { now, playing, loading, buffering -> listOf(now?.url, playing, loading, buffering) },
            combine(player.queue, player.queueIndex) { queue, index -> queue to index },
            combine(player.shuffle, player.repeat, player.autoMix) { shuffle, repeat, mix -> Triple(shuffle, repeat, mix) },
            combine(player.audioPreset, player.keptPreset, player.speed) { effect, kept, speed -> Triple(effect, kept, speed) },
        ) { song, queue, modes, effects -> listOf(song, queue, modes, effects) }.distinctUntilChanged().collectLatest {
            delay(120) // (un changement de morceau passe par plusieurs états)
            if (_room.value?.leading == true) {
                sayState()
                sayQueue()
            }
            delay(900) // (sa place exacte n'est pas connue dans le premier instant)
            while (true) {
                if (_room.value?.leading == true && people.size > 1) sayState()
                delay(EVERY_MS)
            }
        }
    }

    /** Le morceau a changé d'endroit : dit sans attendre. */
    internal fun moved() {
        if (_room.value?.leading != true) return
        said?.cancel()
        said = scope.launch {
            delay(60)
            sayState()
        }
    }

    private fun sayState() {
        val room = _room.value?.takeIf { it.leading } ?: return
        val now = player.nowPlaying.value?.takeIf { it.audioOnly }
        val queued = player.queue.value.getOrNull(player.queueIndex.value)
        // Un morceau qui se charge est déjà celui qui joue : les autres le chargent en même temps
        val coming = queued?.takeIf { player.loading.value && !sameTrack(it.url, now?.url) }
        val item = coming ?: queued?.takeIf { sameTrack(it.url, now?.url) }
            ?: now?.let { VideoItem(it.url, it.title, it.channel, it.thumbnail, isLive = it.live, album = it.album, albumId = it.albumId, artistId = it.artistId) }
        val local = item != null && (app.mikeneko.data.LocalMusic.isLocal(item.url) || RoomSongs.idOf(item) == null)
        val (at, length) = if (coming == null) player.progress() else (0L to coming.durationSec.coerceAtLeast(0L) * 1000)
        send(
            RoomState(
                turn = turn,
                track = item?.takeIf { !local },
                fileOnly = local,
                durationMs = if (item?.isLive == true) 0L else length,
                positionMs = at,
                at = clockNow(),
                playing = player.playRequested.value || player.loading.value,
                loading = player.loading.value || (player.playRequested.value && !player.isPlaying.value),
                speed = player.speed.value * (if (item?.isLive == true) 1f else player.audioPreset.value.speed),
                effect = player.audioPreset.value.id,
                keptEffect = player.keptPreset.value.id,
                shuffle = player.shuffle.value,
                repeat = player.repeat.value.name,
                mix = player.autoMix.value,
                queue = listed().version,
                open = room.open,
                members = room.members,
                obeyed = people.mapValues { it.value.obeyed },
            ).write().put("k", "etat"),
        )
    }

    private suspend fun sayQueue(force: Boolean = false) {
        if (people.size < 2) return
        val list = listed()
        if (!force && list.version == sentQueue) return
        sentQueue = list.version
        // (le numéro d'envoi : la même file renvoyée à un nouveau venu ne se mélange pas avec la précédente)
        val name = list.version + "/" + worldMs() % 100_000
        val all = withContext(slow) { RoomParts.split(RoomSongs.writeQueue(list.items, list.plain, 0)) }
        all.forEachIndexed { i, part -> send(JSONObject().put("k", "file").put("f", name).put("c", all.size).put("i", i).put("d", part)) }
    }

    private fun obey(from: String, message: JSONObject) {
        val who = people[from] ?: return
        val what = message.optString("o")
        if (what == "file") {
            scope.launch { sayQueue(force = true) }
            return
        }
        if (_room.value?.open != true) return
        val count = message.optLong("c")
        // (deux relais peuvent livrer dans le désordre : une vieille demande n'annule pas la dernière)
        if (count < who.asked) return
        fun place(name: String) = message.optString(name).ifEmpty { null }?.let { id -> player.queue.value.indexOfFirst { videoIdOf(it.url) == id } } ?: -1
        fun item() = message.optJSONArray("q")?.let(RoomSongs::read)
        fun choose(at: Int) { player.launchPlayback { player.chooseInQueue(at, quick = true) } }
        when (what) {
            "pause" -> if (player.playRequested.value) player.togglePlay()
            "lire" -> if (!player.playRequested.value) player.togglePlay()
            "suivant" -> player.launchPlayback { player.next() }
            "va" -> player.seekTo(message.optLong("p").coerceAtLeast(0L))
            "choisir" -> place("v").takeIf { it >= 0 }?.let(::choose)
            "ensuite" -> item()?.let(player::playNext)
            "ajoute" -> item()?.let(player::addToQueue)
            "retire" -> place("v").takeIf { it >= 0 }?.let(player::removeFromQueue)
            "deplace" -> player.moveInQueue(place("v"), place("w"))
            "melange" -> if (player.shuffle.value != message.optBoolean("j")) player.setShuffle(message.optBoolean("j"))
            "repete" -> Repeat.entries.firstOrNull { it.name == message.optString("b") }?.let(player::setRepeat)
            "mix" -> if (player.autoMix.value != message.optBoolean("j")) player.setAutoMix(message.optBoolean("j"))
            "effet" -> AudioPreset.of(message.optString("v")).let { if (message.optBoolean("j")) player.keepAudioPreset(it) else player.setAudioPreset(it) }
            "joue" -> {
                val text = parts.take(from, message.optString("f"), message.optInt("t"), message.optInt("i", -1), message.optString("d")) ?: return
                val list = RoomSongs.readQueue(text)?.takeIf { it.items.isNotEmpty() } ?: return
                player.takeModes(list.more.optBoolean("h"), player.repeat.value)
                player.launchPlayback(onError = { player.say(RoomNote.Failed, it.message.orEmpty()) }) {
                    player.resumeQueue(list.items, list.index, list.more.optLong("p").coerceAtLeast(0L), list.more.optBoolean("x"), list.plain)
                }
            }
            else -> return
        }
        who.asked = count
        scope.launch {
            // Changer de morceau commence par un petit fondu : avant, notre état parlerait encore de l'ancien
            delay(if (what in CHANGES) 400 else 30)
            who.obeyed = maxOf(who.obeyed, count)
            sayState()
        }
    }

    // ---- Ce que le lecteur demande pour un invité, sans le faire ici (la réponse arrive avec l'état)

    /** Vrai : c'était à la salle de le faire (ou c'est refusé). */
    internal fun asked(what: String, more: JSONObject.() -> Unit): Boolean {
        if (quiet || !guest) return false
        tell(what, more)
        return true
    }

    private companion object {
        private const val EVERY_MS = 5_000L
        private const val HERE_MS = 12_000L
        private const val GONE_MS = 40_000L
        /** Celui qui mène ne dit plus rien depuis ce temps : le suivant de la liste prend la suite. */
        private const val LOST_MS = 20_000L
        private const val OBEY_MS = 4_000L
        private const val TICK_MS = 250L
        /** Un morceau qui ne se charge pas : 3 s, puis 6, 12, 24… entre deux essais, [TRIES] au plus. */
        private const val RETRY_MS = 3_000L
        private const val TRIES = 5
        private const val PROVEN_MS = 20_000L
        private const val OLD_MS = 10 * 60_000L
        /** Le temps qu'un saut met à s'entendre, à peu près ; le reste se rattrape en douceur. */
        private const val LANDING_MS = 100L
        /** Ces demandes commencent par un petit fondu. */
        val CHANGES = setOf("suivant", "choisir", "joue")
    }
}
