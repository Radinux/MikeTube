package app.mikeneko.player

import android.content.Context
import android.os.SystemClock
import app.mikeneko.R
import app.mikeneko.data.QueueSource
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YTMusic
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.data.videoIdOf
import app.mikeneko.desktop.AudioEngine
import app.mikeneko.desktop.Streams
import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Jumeau Linux de PlayerHolder : la même API que l'interface utilise, sur GStreamer ([AudioEngine]) au lieu de
 * Media3. La file, le mix (radio YouTube Music rallongée au bout), l'aléatoire, la répétition et le minuteur suivent
 * l'appli ; vidéo, sous-titres, qualité, cast et effets n'existent pas encore sur Linux (états gardés, sans effet).
 */
object PlayerHolder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settingsPage = MutableStateFlow<SettingsPage?>(null)
    val queue = MutableStateFlow<List<VideoItem>>(emptyList())
    val queueIndex = MutableStateFlow(-1)
    val repeat = MutableStateFlow(Repeat.Off)
    val shuffle = MutableStateFlow(false)
    val autoMix = MutableStateFlow(true)
    val autoMixOffered = MutableStateFlow(true)
    val qualities = MutableStateFlow<List<Int>>(emptyList())
    val quality = MutableStateFlow<Int?>(null)
    val playingQuality = MutableStateFlow(0)
    val videoFps = MutableStateFlow(0)
    data class AudioDetails(val codec: String, val kbps: Int?, val sampleRate: Int)
    val audioDetails = MutableStateFlow<AudioDetails?>(null)
    val videoAspect = MutableStateFlow(0f)
    val captionTracks = MutableStateFlow<List<CaptionTrack>>(emptyList())
    val audioLanguages = MutableStateFlow<List<AudioLanguage>>(emptyList())
    val audioLanguage = MutableStateFlow<AudioLanguage?>(null)
    val caption = MutableStateFlow<CaptionTrack?>(null)
    val speed = MutableStateFlow(1f)
    val loop = MutableStateFlow(false)
    val ambient = MutableStateFlow(true)
    val stableVolume = MutableStateFlow(false)
    val sleepTimer = MutableStateFlow<SleepTimer>(SleepTimer.Off)
    val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val isPlaying = MutableStateFlow(false)
    val loading = MutableStateFlow(false)
    val skipped = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val autoplay = MutableStateFlow(true)
    val boosted = MutableStateFlow(false)
    val audioPreset = MutableStateFlow(AudioPreset.Normal)
    val keptPreset = MutableStateFlow(AudioPreset.Normal)

    private var loadJob: Job? = null
    private var mixJob: Job? = null
    private var sleepJob: Job? = null
    private var mixContinuation: String? = null
    private var unshuffled: List<VideoItem>? = null
    private var queueSource: Set<String> = emptySet()
    private var failures = 0
    private var sleepAtEnd = false
    @Volatile private var started = false

    /** Branche GStreamer (fin de morceau, erreurs) et suit la position ; appelé une fois au démarrage. */
    fun start() {
        if (started) return
        started = true
        AudioEngine.onEnd = { scope.launch { ended() } }
        AudioEngine.onError = { error -> scope.launch { failed(error) } }
        scope.launch {
            while (true) {
                delay(300)
                val playing = AudioEngine.playing
                if (!loading.value && isPlaying.value != playing) isPlaying.value = playing
            }
        }
    }

    fun readSettings(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    fun launchPlayback(onError: (Throwable) -> Unit = {}, block: suspend () -> Unit): Job = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onError(e)
        }
    }

    // ---- lancer

    suspend fun playQueue(context: Context, items: List<VideoItem>, start: Int, mix: Boolean = false) {
        if (items.isEmpty()) return
        setQueue(items, start.coerceIn(items.indices), mix)
        load(queueIndex.value)
    }

    suspend fun startMix(context: Context, item: VideoItem) {
        setQueue(listOf(item), 0, mix = true)
        load(0)
    }

    /** Une adresse seule (lien partagé…) : le morceau est cherché, puis joué avec son mix. */
    suspend fun play(
        context: Context,
        url: String,
        audioOnly: Boolean,
        rememberPrevious: Boolean = true,
        startAtMs: Long = 0L,
        autoPlay: Boolean = true,
        short: Boolean = false,
    ) {
        val i = queue.value.indexOfFirst { it.url == url }
        if (i >= 0) return load(i, startAtMs)
        val info = YouTubeRepository.stream(url)
        val item = VideoItem(url = url, title = info.name, channel = info.uploaderName.orEmpty(), thumbnail = info.thumbnails.maxByOrNull { it.height }?.url, durationSec = info.duration)
        setQueue(listOf(item), 0, mix = true)
        load(0, startAtMs)
    }

    private fun setQueue(items: List<VideoItem>, index: Int, mix: Boolean) {
        mixJob?.cancel()
        mixContinuation = null
        autoMixOn = mix || autoMix.value
        autoMixOffered.value = mix || items.size <= 1
        unshuffled = null
        queueSource = items.mapTo(HashSet()) { QueueSource.keyOf(it.url) }
        if (shuffle.value && items.size > 1) {
            unshuffled = items
            val current = items[index]
            queue.value = listOf(current) + items.filterIndexed { i, _ -> i != index }.shuffled()
            queueIndex.value = 0
        } else {
            queue.value = items
            queueIndex.value = index
        }
    }

    /** Le mix est actif pour cette file (un morceau lancé seul, ou « mix auto » en fin de liste). */
    private var autoMixOn = true

    // ---- commandes

    suspend fun next(context: Context) {
        val i = queueIndex.value + 1
        if (i in queue.value.indices) load(i) else if (repeat.value == Repeat.All && queue.value.isNotEmpty()) load(0)
    }

    suspend fun previous(context: Context, restartFirst: Boolean = true) {
        if ((restartFirst && progress().first > 3_000) || queueIndex.value <= 0) seekTo(0) else load(queueIndex.value - 1)
    }

    suspend fun chooseInQueue(context: Context, position: Int) {
        if (position in queue.value.indices) load(position)
    }

    fun togglePlay() {
        if (nowPlaying.value == null) return
        if (AudioEngine.playing) AudioEngine.pause() else AudioEngine.resume()
        isPlaying.value = !isPlaying.value
    }

    fun pause() {
        AudioEngine.pause()
        isPlaying.value = false
    }

    fun resume() {
        if (nowPlaying.value == null) return
        AudioEngine.resume()
        isPlaying.value = true
    }

    fun seekTo(positionMs: Long) = AudioEngine.seek(positionMs)

    fun seekBy(deltaMs: Long) {
        val (pos, dur) = progress()
        seekTo((pos + deltaMs).coerceIn(0, if (dur > 0) dur else Long.MAX_VALUE))
    }

    /** (position, durée) en ms. */
    fun progress(): Pair<Long, Long> {
        val pos = AudioEngine.positionMs.coerceAtLeast(0)
        val dur = AudioEngine.durationMs.takeIf { it > 0 } ?: queue.value.getOrNull(queueIndex.value)?.durationSec?.takeIf { it > 0 }?.times(1000) ?: 0L
        return pos to dur
    }

    fun bufferedPosition(): Long = progress().first

    // ---- la file

    fun setShuffle(on: Boolean) {
        shuffle.value = on
        val items = queue.value
        val index = queueIndex.value
        if (on) {
            if (items.size < 2) return
            unshuffled = items
            val current = items.getOrNull(index)
            queue.value = listOfNotNull(current) + items.filterIndexed { i, _ -> i != index }.shuffled()
            queueIndex.value = if (current != null) 0 else -1
        } else {
            val original = unshuffled ?: return
            unshuffled = null
            val added = items.filter { item -> original.none { it.url == item.url } }
            val restored = original.filter { item -> items.any { it.url == item.url } } + added
            val current = items.getOrNull(index)
            queue.value = restored
            queueIndex.value = restored.indexOfFirst { it.url == current?.url }
        }
    }

    fun setRepeat(mode: Repeat) { repeat.value = mode }
    fun cycleRepeat() = setRepeat(Repeat.entries[(repeat.value.ordinal + 1) % Repeat.entries.size])

    fun setAutoMix(on: Boolean) {
        autoMix.value = on
        autoMixOn = on
        if (on) extendMix() else mixJob?.cancel()
    }

    fun moveInQueue(from: Int, to: Int) {
        val items = queue.value.toMutableList()
        if (from !in items.indices || to !in items.indices) return
        val current = items.getOrNull(queueIndex.value)
        items.add(to, items.removeAt(from))
        queue.value = items
        queueIndex.value = items.indexOf(current)
    }

    fun removeFromQueue(index: Int) {
        val items = queue.value
        if (index !in items.indices || index == queueIndex.value) return
        queue.value = items.toMutableList().apply { removeAt(index) }
        if (index < queueIndex.value) queueIndex.value -= 1
    }

    fun playNext(item: VideoItem) {
        if (queue.value.isEmpty()) return launchPlayback { startMix(android.content.DesktopContext, item) }.let { }
        queue.value = queue.value.toMutableList().apply { add(queueIndex.value + 1, item) }
    }

    fun addToQueue(item: VideoItem) {
        if (queue.value.isEmpty()) return launchPlayback { startMix(android.content.DesktopContext, item) }.let { }
        queue.value = queue.value + item
    }

    /** Des morceaux retirés de la liste qui a lancé la file : ils en partent aussi (4.6.1, comme sur Android). */
    fun removedFromList(before: List<VideoItem>, after: List<VideoItem>) {
        val gone = QueueSource.gone(queueSource, before.map { it.url }, after.map { it.url })
        if (gone.isEmpty()) return
        queueSource = queueSource - gone
        val current = queue.value.getOrNull(queueIndex.value)?.url
        unshuffled = unshuffled?.filter { it.url == current || QueueSource.keyOf(it.url) !in gone }
        queue.value.filter { it.url != current && QueueSource.keyOf(it.url) in gone }.forEach { item -> removeFromQueue(queue.value.indexOfFirst { it.url == item.url }) }
    }

    fun playlistDeleted(@Suppress("UNUSED_PARAMETER") items: List<VideoItem>) = Unit
    fun videoPlaylistDeleted(@Suppress("UNUSED_PARAMETER") items: List<VideoItem>) = Unit

    // ---- réglages du lecteur (gardés ; sans effet sur Linux pour l'instant)

    fun setQuality(height: Int?) { quality.value = height }
    fun setCaption(track: CaptionTrack?) { caption.value = track }
    fun setAudioLanguage(language: AudioLanguage) { audioLanguage.value = language.takeIf { !it.original } }
    fun setAudioPreset(preset: AudioPreset) { audioPreset.value = preset; AudioEffects.preset = preset }
    fun keepAudioPreset(preset: AudioPreset) { keptPreset.value = preset }
    fun waveSpeed(): Float = speed.value
    suspend fun hearCast() = Unit
    fun setSpeed(value: Float) { speed.value = value }
    fun holdSpeed(on: Boolean) { boosted.value = on }
    fun setLoop(on: Boolean) { loop.value = on }
    fun setAmbient(on: Boolean) { ambient.value = on }
    fun setAutoplay(on: Boolean) { autoplay.value = on }
    fun setStableVolume(on: Boolean): Boolean { stableVolume.value = false; return false }

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        sleepAtEnd = false
        if (minutes == null) {
            sleepTimer.value = SleepTimer.Off
            return
        }
        sleepTimer.value = SleepTimer.At(SystemClock.elapsedRealtime() + minutes * 60_000L, minutes)
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            pause()
            sleepTimer.value = SleepTimer.Off
        }
    }

    fun setSleepAtEndOfVideo() {
        sleepJob?.cancel()
        sleepAtEnd = true
        sleepTimer.value = SleepTimer.EndOfVideo
    }

    // ---- en interne

    private fun load(i: Int, startAtMs: Long = 0L) {
        val item = queue.value.getOrNull(i) ?: return
        loadJob?.cancel()
        queueIndex.value = i
        nowPlaying.value = item.toNowPlaying()
        loading.value = true
        isPlaying.value = true
        loadJob = scope.launch {
            try {
                val stream = Streams.audio(item)
                AudioEngine.play(stream.url)
                if (startAtMs > 0) { delay(400); AudioEngine.seek(startAtMs) }
                audioDetails.value = AudioDetails(stream.codec, stream.kbps, 48_000)
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed(e.message)
            } finally {
                loading.value = false
            }
        }
        if (autoMixOn && queue.value.size - i <= 3) extendMix()
    }

    private suspend fun ended() {
        if (sleepAtEnd) {
            sleepAtEnd = false
            sleepTimer.value = SleepTimer.Off
            isPlaying.value = false
            return
        }
        when {
            repeat.value == Repeat.One -> load(queueIndex.value)
            queueIndex.value + 1 in queue.value.indices -> load(queueIndex.value + 1)
            repeat.value == Repeat.All && queue.value.isNotEmpty() -> load(0)
            else -> { isPlaying.value = false; AudioEngine.stop() }
        }
    }

    private fun failed(error: String?) {
        System.err.println("MikeTune : lecture impossible : $error")
        nowPlaying.value?.let { skipped.tryEmit(it.title) }
        app.mikeneko.desktop.Desktop.toast(AppLocale.string(R.string.music_play_failed))
        if (++failures < 3 && queueIndex.value + 1 in queue.value.indices) load(queueIndex.value + 1)
        else { isPlaying.value = false; failures = 0 }
    }

    /** La radio YouTube Music du dernier morceau, ajoutée au bout (sans doublons). */
    private fun extendMix() {
        if (mixJob?.isActive == true) return
        val seed = queue.value.lastOrNull() ?: return
        val id = videoIdOf(seed.url) ?: return
        mixJob = scope.launch {
            val (tracks, next) = runCatching { YTMusic.radio(id, mixContinuation) }.getOrNull() ?: return@launch
            mixContinuation = next
            val known = queue.value.mapNotNullTo(HashSet()) { videoIdOf(it.url) }
            val fresh = tracks.filter { videoIdOf(it.url)?.let(known::add) == true }
            if (autoMixOn && fresh.isNotEmpty()) queue.value = queue.value + fresh
        }
    }

    private fun VideoItem.toNowPlaying() = NowPlaying(
        url = url,
        videoId = videoIdOf(url) ?: url,
        title = title,
        channel = channel,
        thumbnail = thumbnail,
        audioOnly = true,
        live = isLive,
        views = views,
        likes = -1,
        album = album,
        albumId = albumId,
        artistId = artistId,
    )
}
