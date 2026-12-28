package app.mikeneko.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pas de compte YouTube dans cette version pour ordinateur : pas d'autres appareils (voir `linux/`). */
object NearbyPlay {
    class Device(val id: String, val name: String, val kind: String, val cold: Boolean = false, val volume: Float = -1f, val lyricsOffset: Long? = null, val notches: Boolean = false)

    val devices: StateFlow<List<Device>> = MutableStateFlow(emptyList())
    val passing = MutableStateFlow<String?>(null)
    val elsewhere: StateFlow<Device?> = MutableStateFlow(null)
    val following: Boolean get() = false
    val arrived = MutableSharedFlow<Unit>()
    val given = MutableSharedFlow<Unit>()
    fun playOn(device: Device) = true
    fun playHere() = true
    fun ownName(context: android.content.Context) = "Linux"
    fun setVolume(level: Float) = Unit
    fun adjustVolume(by: Float) = false
    fun leave() = Unit
    val ready: Boolean get() = false
    fun Device.isAt(host: String, name: String) = false
    fun shiftLyrics(ms: Long) = Unit
    val volumeTouched = MutableSharedFlow<Unit>()
    fun slide(item: VideoItem) = Unit
    fun showWave(on: Boolean) = Unit
}
