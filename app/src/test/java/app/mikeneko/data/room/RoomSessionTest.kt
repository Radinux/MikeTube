package app.mikeneko.data.room

import app.mikeneko.data.VideoItem
import app.mikeneko.data.sameTrack
import app.mikeneko.player.AudioPreset
import app.mikeneko.player.NowPlaying
import app.mikeneko.player.Repeat
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plusieurs téléphones dans une salle, avec de faux lecteurs et un faux relais, en temps accéléré. */
class RoomSessionTest {
    private val songs = (0 until 8).map { VideoItem("https://www.youtube.com/watch?v=" + "song%07d".format(it), "Morceau $it", "Artiste", null, durationSec = 60) }

    /** Le relais : tout le monde entend tout, avec le retard du réseau. */
    private inner class Air(val test: TestScope) {
        val random = java.util.Random(7)
        val ears = ArrayList<Phone>()
        fun line(phone: Phone, key: Schnorr.Key, onWord: (String, String) -> Unit): RoomLine {
            phone.hear = onWord
            ears += phone
            return object : RoomLine {
                override val connected = MutableStateFlow(1)
                override fun send(content: String) {
                    if (phone.offline) return
                    for (ear in ears) if (ear !== phone) test.backgroundScope.launch {
                        delay(40L + random.nextInt(140))
                        if (!ear.offline) ear.hear?.invoke(key.public, content)
                    }
                }
                override fun close() { ears -= phone }
            }
        }
    }

    private object FromRoomKey : CoroutineContext.Key<FromRoom>
    private class FromRoom : AbstractCoroutineContextElement(FromRoomKey)
    private suspend fun fromRoom() = currentCoroutineContext()[FromRoomKey] != null

    /** Un téléphone : les mêmes règles que PlayerHolder, sans le son. [ahead] : son horloge ; [load] : le temps que met un morceau ; [landing] : un saut. */
    private inner class Phone(val air: Air, val called: String, val ahead: Long, val load: Long, val landing: Long) : RoomPlayer {
        val scope: CoroutineScope = air.test.backgroundScope
        var offline = false
        var hear: ((String, String) -> Unit)? = null
        val notes = ArrayList<Pair<RoomNote, String>>()
        var seeks = 0
        fun now() = air.test.testScheduler.currentTime + ahead
        val session = RoomSession(this, scope, ::now, { 1_700_000_000_000 + air.test.testScheduler.currentTime }, EmptyCoroutineContext) { _, key, word -> air.line(this, key, word) }

        override val nowPlaying = MutableStateFlow<NowPlaying?>(null)
        override val isPlaying = MutableStateFlow(false)
        override val playRequested = MutableStateFlow(false)
        override val loading = MutableStateFlow(false)
        override val buffering = MutableStateFlow(false)
        override val queue = MutableStateFlow<List<VideoItem>>(emptyList())
        override val queueIndex = MutableStateFlow(-1)
        override val shuffle = MutableStateFlow(false)
        override val repeat = MutableStateFlow(Repeat.Off)
        override val autoMix = MutableStateFlow(false)
        override val audioPreset = MutableStateFlow(AudioPreset.Normal)
        override val keptPreset = MutableStateFlow(AudioPreset.Normal)
        override val speed = MutableStateFlow(1f)
        override val plainOrder: List<VideoItem>? = null
        override var following = false
        override var ready = true
        /** Les prochains chargements qui échouent. */
        var failures = 0
        override val playingHere get() = isPlaying.value
        override var ended = false
        override fun ownName() = called
        override fun say(note: RoomNote, about: String) { notes += note to about }

        // la place : où il était, et depuis quand il avance
        private var at = 0L
        private var since = 0L
        private var pace: Float? = null
        private var end: Job? = null
        private var ticket = 0
        private val length = 60_000L
        fun place(): Long = if (isPlaying.value) minOf(length, at + ((now() - since).coerceAtLeast(0) * rate()).toLong()) else at
        private fun rate() = (pace ?: speed.value) * audioPreset.value.speed
        override fun progress() = place() to length
        private fun hold() { at = place(); since = now() }
        private fun run(on: Boolean) {
            hold()
            isPlaying.value = on
            schedule()
        }
        private fun schedule() {
            end?.cancel()
            if (isPlaying.value) end = scope.launch {
                delay(((length - at) / rate()).toLong().coerceAtLeast(1))
                launch(FromRoom()) {
                    if (repeat.value == Repeat.One) return@launch put(queue.value[queueIndex.value])
                    if (queueIndex.value + 1 < queue.value.size) { queueIndex.value++; put(queue.value[queueIndex.value]) }
                    else { run(false); playRequested.value = false; ended = true }
                }
            }
        }
        /** Un saut : comme ExoPlayer, il ne joue plus le temps de charger. */
        private fun land(where: Long) {
            run(false)
            at = where
            ended = false
            val mine = ++ticket
            if (playRequested.value) scope.launch { delay(landing); if (mine == ticket && playRequested.value) run(true) }
        }
        private fun put(item: VideoItem, from: Long = 0, playing: Boolean = true) {
            ended = false
            isPlaying.value = false
            at = from
            nowPlaying.value = NowPlaying(item.url, item.url.takeLast(11), item.title, item.channel, null, true, false, -1, -1)
            playRequested.value = playing
            run(playing)
        }

        suspend fun play(url: String, startAt: Long = 0, autoPlay: Boolean = true) {
            if (session.guest && !fromRoom()) {
                if (!session.tellPlay(url, startAt)) return
                return withContext(FromRoom()) { play(url, startAt, autoPlay = startAt > 0) }
            }
            val mine = ++ticket
            loading.value = true
            delay(load)
            if (mine != ticket) return
            if (failures > 0) { failures--; loading.value = false; error("refusé") }
            ready = true
            put(queue.value.firstOrNull { sameTrack(it.url, url) } ?: VideoItem(url, "", "", null), startAt, autoPlay)
            loading.value = false
        }
        suspend fun start(list: List<VideoItem>, index: Int) { queue.value = list; queueIndex.value = index; play(list[index].url) }
        suspend fun playAt(position: Int) {
            val item = queue.value[position.mod(queue.value.size)]
            if (session.guest && !fromRoom()) {
                if (!session.tellTrack("choisir", item)) return
                return withContext(FromRoom()) { queueIndex.value = position; play(item.url, autoPlay = false) }
            }
            queueIndex.value = position.mod(queue.value.size)
            play(item.url)
        }
        override fun seekTo(positionMs: Long) {
            if (!session.tell("va") { put("p", positionMs) }) return
            session.moved()
            seeks++
            land(positionMs)
        }
        override fun togglePlay() {
            if (!session.toggled()) return
            playRequested.value = !playRequested.value
            run(playRequested.value)
        }
        /** La notification, un appel : le lecteur tout seul. */
        fun direct(on: Boolean) { playRequested.value = on; run(on) }
        override fun launchPlayback(onError: (Throwable) -> Unit, block: suspend () -> Unit): Job = scope.launch { block() }
        override suspend fun chooseInQueue(position: Int, quick: Boolean) { delay(100); playAt(position) }
        override suspend fun next() = playAt(queueIndex.value + 1)
        override suspend fun resumeQueue(items: List<VideoItem>, start: Int, atMs: Long, mix: Boolean, plain: List<VideoItem>?) {
            queue.value = items; queueIndex.value = start; autoMix.value = mix
            delay(100)
            play(items[start].url, atMs)
        }
        override fun playNext(item: VideoItem) { if (session.tellSong("ensuite", item)) queue.value = queue.value.toMutableList().apply { add(queueIndex.value + 1, item) } }
        override fun addToQueue(item: VideoItem) { if (session.tellSong("ajoute", item)) queue.value += item }
        override fun removeFromQueue(index: Int) { if (session.tellTrack("retire", queue.value[index])) { queue.value = queue.value.filterIndexed { i, _ -> i != index }; if (index < queueIndex.value) queueIndex.value-- } }
        override fun moveInQueue(from: Int, to: Int) { if (session.tellTrack("deplace", queue.value[from], queue.value[to])) queue.value = queue.value.toMutableList().apply { add(to, removeAt(from)) } }
        override fun setShuffle(on: Boolean) { if (!session.asked("melange") { put("j", on) }) shuffle.value = on }
        override fun setRepeat(mode: Repeat) { if (!session.asked("repete") { put("b", mode.name) }) repeat.value = mode }
        override fun setAutoMix(on: Boolean) { if (!session.asked("mix") { put("j", on) }) autoMix.value = on }
        override fun setAudioPreset(preset: AudioPreset) { if (!session.asked("effet") { put("v", preset.id).put("j", false) }) fx(preset) }
        override fun keepAudioPreset(preset: AudioPreset) { if (!session.asked("effet") { put("v", preset.id).put("j", true) }) { keptPreset.value = preset; fx(preset) } }
        private fun fx(preset: AudioPreset) { hold(); audioPreset.value = preset; schedule() }
        override fun takeModes(shuffled: Boolean, mode: Repeat) { shuffle.value = shuffled; repeat.value = mode }
        override fun launchForRoom(onError: (Throwable) -> Unit, block: suspend () -> Unit): Job = scope.launch(FromRoom()) { try { block() } catch (e: IllegalStateException) { onError(e) } }
        override suspend fun joinTrack(index: Int, atMs: Long, going: Boolean) { queueIndex.value = index; play(queue.value[index].url, atMs, going) }
        override fun pauseForRoom() = direct(false)
        /** Ce morceau est affiché ici (copié d'un autre appareil du compte), mais ce lecteur ne l'a pas. */
        fun shows(item: VideoItem, where: Long, copied: Boolean) {
            put(item, where, playing = copied)
            following = copied
            ready = copied
        }
        /** L'appareil copié n'est plus là. */
        fun alone() { direct(false); following = false; ready = false }
        override fun playForRoom(atMs: Long?) { if (!ready) return; if (atMs != null) { playRequested.value = true; land(atMs) } else direct(true) }
        override fun roomPace(pace: Float?) { if (this.pace != pace) { hold(); this.pace = pace; schedule() } }
        override fun mirrorQueue(items: List<VideoItem>, index: Int, plain: List<VideoItem>?) { queue.value = items; queueIndex.value = index }
        override fun mirrorModes(shuffled: Boolean, mode: Repeat, mix: Boolean) { shuffle.value = shuffled; repeat.value = mode; autoMix.value = mix }
        override fun takeEffects(preset: AudioPreset, kept: AudioPreset, url: String) { keptPreset.value = kept; if (preset != audioPreset.value) fx(preset) }
        override fun effectThere(preset: AudioPreset, keep: Boolean) = Unit

        val song get() = nowPlaying.value?.title
        val phase get() = session.room.value?.phase
    }

    private fun TestScope.wait(seconds: Double) { advanceTimeBy((seconds * 1000).toLong()); testScheduler.runCurrent() }

    private fun together(vararg phones: Phone, within: Long = 130) {
        val first = phones.first()
        for (one in phones) {
            assertEquals(one.called, first.song, one.song)
            assertEquals(one.called, first.isPlaying.value, one.isPlaying.value)
            assertEquals(one.called, first.queue.value.map { it.url }, one.queue.value.map { it.url })
            assertEquals(one.called, first.queueIndex.value, one.queueIndex.value)
            assertTrue("${one.called} : ${first.place()} / ${one.place()}", abs(first.place() - one.place()) <= within)
        }
    }

    /** Léa mène, Tom et Zoé entrent ; les horloges n'ont rien à voir. */
    private fun room(block: TestScope.(Phone, Phone, Phone) -> Unit) = runTest {
        val air = Air(this)
        val lea = Phone(air, "Léa", 5_000_000, 700, 90)
        val tom = Phone(air, "Tom", 90_000, 1_900, 160)
        val zoe = Phone(air, "Zoé", 777_000_000, 300, 60)
        lea.launchPlayback { lea.start(songs, 2) }
        wait(10.0)
        lea.session.create()
        wait(1.0)
        val code = lea.session.room.value!!.code
        tom.session.join(code)
        wait(0.5)
        zoe.session.join(code)
        wait(9.0)
        block(lea, tom, zoe)
    }

    @Test fun everyoneHearsTheSameThing() = room { lea, tom, zoe ->
        together(lea, tom, zoe)
        assertEquals(listOf("Léa", "Tom", "Zoé"), zoe.session.room.value!!.members.map { it.name })
        assertEquals(listOf("Tom", "Zoé"), lea.notes.filter { it.first == RoomNote.Joined }.map { it.second })
        assertTrue(tom.session.guest && !lea.session.guest)
        val before = tom.seeks
        wait(12.0)
        together(lea, tom, zoe, within = 75) // ce qui restait s'est refermé en douceur
        wait(13.0)
        together(lea, tom, zoe, within = 75)
        assertEquals("le son ne saute pas", before, tom.seeks)
        wait(35.0) // le morceau suivant s'enchaîne partout
        assertEquals("Morceau 3", lea.song)
        together(lea, tom, zoe, within = 75)
    }

    @Test fun anyoneCommands() = room { lea, tom, zoe ->
        tom.togglePlay()
        assertFalse(tom.isPlaying.value) // tout de suite chez soi
        wait(1.0)
        assertFalse(lea.isPlaying.value || zoe.isPlaying.value)
        wait(3.0)
        zoe.togglePlay()
        wait(4.0)
        assertTrue(lea.isPlaying.value)
        together(lea, tom, zoe)
        tom.seekTo(40_000)
        wait(2.5)
        assertTrue(lea.place() > 40_000)
        together(lea, tom, zoe)
        tom.launchPlayback { tom.playAt(6) }
        wait(6.0)
        assertEquals("Morceau 6", lea.song)
        together(lea, tom, zoe)
        lea.launchPlayback { lea.playAt(0) }
        wait(6.0)
        assertEquals("Morceau 0", zoe.song)
        together(lea, tom, zoe)
    }

    @Test fun aNewQueueFromAGuest() = room { lea, tom, zoe ->
        val other = (20 until 30).map { songs[0].copy(url = "https://www.youtube.com/watch?v=" + "song%07d".format(it), title = "Autre $it") }
        tom.launchPlayback { tom.start(other, 4) }
        wait(7.0)
        assertEquals("Autre 24", lea.song)
        together(lea, tom, zoe)
        zoe.addToQueue(songs[7])
        zoe.playNext(songs[6])
        tom.removeFromQueue(0)
        wait(3.0)
        assertEquals(11, lea.queue.value.size)
        assertEquals("Morceau 6", lea.queue.value[lea.queueIndex.value + 1].title)
        together(lea, tom, zoe)
    }

    @Test fun effectsAreShared() = room { lea, tom, zoe ->
        zoe.keepAudioPreset(AudioPreset.Slowed)
        wait(12.0)
        assertEquals(AudioPreset.Slowed, lea.audioPreset.value)
        assertEquals(AudioPreset.Slowed, tom.audioPreset.value)
        together(lea, tom, zoe)
    }

    @Test fun onlyTheLeaderPicks() = room { lea, tom, zoe ->
        lea.session.setOpen(false)
        wait(1.0)
        tom.launchPlayback { tom.playAt(6) }
        wait(3.0)
        assertEquals("Morceau 2", lea.song)
        together(lea, tom, zoe)
        assertTrue(RoomNote.Closed to "Léa" in tom.notes)
        tom.togglePlay() // se taire soi-même reste possible
        wait(3.0)
        assertFalse(tom.isPlaying.value)
        assertTrue(lea.isPlaying.value && zoe.isPlaying.value)
        assertEquals(RoomPhase.Apart, tom.phase)
        tom.togglePlay()
        wait(4.0)
        together(lea, tom, zoe)
    }

    @Test fun aCallDoesNotStopTheOthers() = room { lea, tom, zoe ->
        tom.direct(false)
        wait(12.0)
        assertTrue(lea.isPlaying.value && zoe.isPlaying.value)
        assertEquals(RoomPhase.Apart, tom.phase)
        assertFalse(tom.isPlaying.value)
        tom.direct(true)
        wait(3.0)
        together(lea, tom, zoe)
    }

    @Test fun theNextOneLeadsWhenTheLeaderLeaves() = room { lea, tom, zoe ->
        lea.session.leave()
        wait(8.0)
        assertTrue(tom.session.room.value!!.leading)
        assertEquals("Tom", zoe.session.room.value!!.hostName)
        together(tom, zoe)
        zoe.seekTo(5_000)
        wait(2.5)
        assertTrue(tom.place() in 6_500..8_500)
        together(tom, zoe)
        assertTrue(lea.isPlaying.value) // elle continue pour elle
    }

    @Test fun theLeaderVanishesThenComesBack() = room { lea, tom, zoe ->
        lea.offline = true
        wait(33.0)
        assertTrue(tom.session.room.value!!.leading)
        assertEquals("Tom", zoe.session.room.value!!.hostName)
        together(tom, zoe)
        lea.offline = false
        wait(16.0)
        assertEquals("Tom", lea.session.room.value!!.hostName)
        assertEquals(1, listOf(lea, tom, zoe).count { it.session.room.value!!.leading })
        together(tom, lea, zoe)
    }

    /** Tom entre pendant que Léa joue « Morceau 2 » ; [before] : ce que montrait son téléphone. */
    private fun entering(before: Phone.() -> Unit, block: TestScope.(Phone, Phone) -> Unit) = runTest {
        val air = Air(this)
        val lea = Phone(air, "Léa", 5_000_000, 700, 90)
        val tom = Phone(air, "Tom", 90_000, 1_900, 160)
        lea.launchPlayback { lea.start(songs, 2) }
        wait(10.0)
        lea.session.create()
        tom.before()
        wait(1.0)
        tom.session.join(lea.session.room.value!!.code)
        block(lea, tom)
    }

    @Test fun theSameSongWasShownButNotLoaded() = entering({ shows(songs[2], 4_000, copied = false) }) { lea, tom ->
        wait(9.0)
        assertEquals(RoomPhase.Live, tom.phase)
        together(lea, tom)
    }

    @Test fun theSongWasCopiedFromADeviceThatGoesAway() = entering({ shows(songs[2], 10_000, copied = true) }) { lea, tom ->
        wait(5.0)
        tom.alone()
        wait(9.0)
        assertEquals(RoomPhase.Live, tom.phase)
        together(lea, tom)
    }

    @Test fun theSameSongHadEnded() = entering({ shows(songs[2], 60_000, copied = false); ready = true; ended = true }) { lea, tom ->
        wait(9.0)
        together(lea, tom)
    }

    @Test fun aRefusedStreamIsNotAPause() = entering({}) { lea, tom ->
        wait(3.0)
        assertTrue(tom.isPlaying.value)
        tom.alone() // (le lecteur en erreur : plus rien de demandé, et « lecture » n'y fait rien)
        wait(12.0)
        assertEquals(RoomPhase.Live, tom.phase)
        together(lea, tom)
    }

    @Test fun aSongThatFailsIsTriedAgain() = entering({ failures = 2 }) { lea, tom ->
        wait(30.0)
        assertEquals("dit une seule fois", 1, tom.notes.count { it.first == RoomNote.Failed })
        together(lea, tom)
    }

    @Test fun nobodyThere() = runTest {
        val phone = Phone(Air(this), "Tom", 0, 100, 90)
        phone.launchPlayback { phone.start(songs, 1) }
        phone.session.join("K7QXM2PA9DTE")
        wait(30.0)
        assertEquals(RoomPhase.Empty, phone.phase)
        assertTrue(phone.isPlaying.value) // sa musique à lui ne s'arrête pas
        phone.session.leave()
        assertEquals(null, phone.session.room.value)
    }
}
