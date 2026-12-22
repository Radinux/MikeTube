package app.mikeneko.cast

import android.content.Context
import app.mikeneko.player.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class CastDevice(val id: String, val name: String, val model: String, val host: String, val port: Int, val audioOnly: Boolean, val mikeTube: Boolean = false, val linked: Boolean = true)

/** Jumeau Linux : pas de cast depuis l'ordinateur (aucun appareil trouvé). */
object Cast {
    enum class Phase { Connecting, Connected }
    data class Session(val device: CastDevice, val phase: Phase, val error: Boolean = false)
    val devices: StateFlow<List<CastDevice>> = MutableStateFlow(emptyList())
    val tvs: StateFlow<List<CastDevice>> = MutableStateFlow(emptyList())
    val volumeFixed: StateFlow<Boolean> = MutableStateFlow(false)
    val onTv: Boolean get() = false
    val loadedUrl: String? = null
    fun watchTvs(context: Context, on: Boolean) = Unit
    enum class Pairing { Ok, WrongCode, Unreachable }
    suspend fun askCode(context: Context, device: CastDevice): Boolean = false
    suspend fun pair(context: Context, device: CastDevice, code: String): Pairing = Pairing.Unreachable
    fun setSpeed(speed: Float) = Unit
    val session: StateFlow<Session?> = MutableStateFlow(null)
    val volume = MutableStateFlow(1f)
    val active: Boolean get() = false
    fun startDiscovery(context: Context) = Unit
    fun stopDiscovery(context: Context) = Unit
    fun connect(context: Context, device: CastDevice) = Unit
    fun disconnect(resumeLocally: Boolean = true) = Unit
    fun load(context: Context, now: NowPlaying, startMs: Long = 0L) = Unit
    fun play() = Unit
    fun pause() = Unit
    fun togglePlay() = Unit
    fun seek(positionMs: Long) = Unit
    fun adjustVolume(delta: Float) = Unit
    fun setVolume(level: Float) = Unit
    fun progress(): Pair<Long, Long> = 0L to 0L
}
