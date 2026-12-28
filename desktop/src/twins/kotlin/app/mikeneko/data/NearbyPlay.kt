package app.mikeneko.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pas de compte YouTube dans cette version pour ordinateur : pas d'autres appareils (voir `linux/`). */
object NearbyPlay {
    class Device(
        val id: String, val name: String, val kind: String, val title: String, val artist: String,
        val image: String?, val track: String?, val playing: Boolean, val positionMs: Long,
        val durationMs: Long = 0L,
    ) {
        val hasSong: Boolean get() = title.isNotEmpty()
        fun positionNow(): Long = positionMs
    }

    val devices: StateFlow<List<Device>> = MutableStateFlow(emptyList())
    val passing = MutableStateFlow<String?>(null)
    val elsewhere: StateFlow<Device?> = MutableStateFlow(null)
    val arrived = MutableSharedFlow<Unit>()
    val given = MutableSharedFlow<Unit>()
    fun playOn(device: Device) = true
    fun playHere() = true
    fun ownName(context: android.content.Context) = "Linux"
    fun previous(device: Device) = Unit
    fun seek(device: Device, positionMs: Long) = Unit
    fun pause(device: Device) = Unit
    fun play(device: Device) = Unit
    fun next(device: Device) = Unit
    fun take(device: Device) = Unit
    fun give(device: Device) = Unit
}
