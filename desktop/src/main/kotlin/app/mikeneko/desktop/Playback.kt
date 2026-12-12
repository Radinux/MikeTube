package app.mikeneko.desktop

import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YTMusic
import app.mikeneko.data.videoIdOf
import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * La file d'attente et la lecture : une liste de morceaux, celui en cours, et le mix (un morceau lancé seul est suivi
 * de sa radio YouTube Music, rallongée quand la file arrive au bout), comme dans l'appli Android.
 */
object Playback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _queue = MutableStateFlow<List<VideoItem>>(emptyList())
    val queue: StateFlow<List<VideoItem>> = _queue.asStateFlow()
    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index.asStateFlow()
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _position = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _position.asStateFlow()
    private val _duration = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _duration.asStateFlow()
    private val _volume = MutableStateFlow(1f)
    val volume: StateFlow<Float> = _volume.asStateFlow()
    /** Un message à montrer (lecture impossible…), vidé une fois montré. */
    val message = MutableStateFlow<String?>(null)

    val current: VideoItem? get() = _queue.value.getOrNull(_index.value)

    private var loadJob: Job? = null
    private var mixJob: Job? = null
    private var mix = false
    private var mixContinuation: String? = null
    /** Plusieurs échecs de suite : on arrête de sauter au suivant. */
    private var failures = 0

    fun start() {
        AudioEngine.onEnd = { scope.launch { next(auto = true) } }
        AudioEngine.onError = { error -> scope.launch { failed(error) } }
        scope.launch {
            while (true) {
                delay(250)
                val playing = AudioEngine.playing
                if (_playing.value != playing && !_loading.value) _playing.value = playing
                AudioEngine.positionMs.takeIf { it >= 0 }?.let { _position.value = it }
                AudioEngine.durationMs.takeIf { it > 0 }?.let { _duration.value = it }
            }
        }
    }

    /** Lance [items] à partir de [start]. */
    fun playQueue(items: List<VideoItem>, start: Int = 0, shuffle: Boolean = false) {
        if (items.isEmpty()) return
        val list = if (shuffle) items.shuffled() else items
        mix = false
        mixJob?.cancel()
        _queue.value = list
        load(if (shuffle) 0 else start.coerceIn(list.indices))
    }

    /** Un morceau, puis son mix : une file sans fin de titres proches. */
    fun playMix(item: VideoItem) {
        _queue.value = listOf(item)
        mix = true
        mixContinuation = null
        load(0)
        extendMix(seed = item)
    }

    fun playNext(item: VideoItem) {
        val q = _queue.value
        if (q.isEmpty()) return playMix(item)
        _queue.value = q.toMutableList().apply { add(_index.value + 1, item) }
    }

    fun addToQueue(item: VideoItem) {
        if (_queue.value.isEmpty()) return playMix(item)
        _queue.value = _queue.value + item
    }

    fun jump(i: Int) {
        if (i in _queue.value.indices) load(i)
    }

    fun removeAt(i: Int) {
        val q = _queue.value
        if (i !in q.indices || i == _index.value) return
        _queue.value = q.toMutableList().apply { removeAt(i) }
        if (i < _index.value) _index.value -= 1
    }

    fun toggle() {
        if (current == null) return
        if (AudioEngine.playing) AudioEngine.pause() else AudioEngine.resume()
        _playing.value = !_playing.value
    }

    fun play() { if (current != null && !AudioEngine.playing) toggle() }
    fun pause() { if (AudioEngine.playing) toggle() }

    fun next(auto: Boolean = false) {
        val i = _index.value + 1
        if (i in _queue.value.indices) load(i)
        else if (auto) { _playing.value = false; AudioEngine.stop() }
    }

    fun previous() {
        if (_position.value > 3_000 || _index.value <= 0) seek(0) else load(_index.value - 1)
    }

    fun seek(ms: Long) {
        AudioEngine.seek(ms)
        _position.value = ms
    }

    fun setVolume(v: Float) {
        _volume.value = v.coerceIn(0f, 1f)
        // Une courbe : le curseur au milieu sonne à moitié moins fort, pas presque aussi fort
        AudioEngine.volume = (_volume.value * _volume.value).toDouble()
    }

    private fun load(i: Int) {
        val item = _queue.value.getOrNull(i) ?: return
        loadJob?.cancel()
        _index.value = i
        _position.value = 0
        _duration.value = item.durationSec.coerceAtLeast(0) * 1000
        _loading.value = true
        _playing.value = true
        loadJob = scope.launch {
            try {
                val url = Streams.audioUrl(item)
                AudioEngine.play(url)
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed(e.message)
            } finally {
                _loading.value = false
            }
        }
        if (mix && _queue.value.size - i <= 3) extendMix(seed = _queue.value.last())
    }

    private fun failed(error: String?) {
        System.err.println("MikeTune : lecture impossible : $error")
        message.value = AppLocale.string(R.string.music_play_failed)
        if (++failures < 3 && _index.value + 1 in _queue.value.indices) load(_index.value + 1)
        else { _playing.value = false; failures = 0 }
    }

    /** La radio YouTube Music du morceau [seed], ajoutée au bout de la file (sans doublons). */
    private fun extendMix(seed: VideoItem) {
        if (mixJob?.isActive == true) return
        val id = videoIdOf(seed.url) ?: return
        mixJob = scope.launch {
            val (tracks, next) = runCatching { YTMusic.radio(id, mixContinuation) }.getOrNull() ?: return@launch
            mixContinuation = next
            val known = _queue.value.mapNotNullTo(HashSet()) { videoIdOf(it.url) }
            val fresh = tracks.filter { videoIdOf(it.url)?.let(known::add) == true }
            if (mix && fresh.isNotEmpty()) _queue.value = _queue.value + fresh
        }
    }
}
