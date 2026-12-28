package app.mikeneko.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pas de compte YouTube dans cette version pour ordinateur : pas d'autres appareils (voir `linux/`). */
object NearbyPlay {
    class Device(
        val id: String, val name: String, val kind: String, val title: String, val artist: String,
        val image: String?, val track: String?, val playing: Boolean, val positionMs: Long,
    ) { val hasSong: Boolean get() = title.isNotEmpty() }

    val devices: StateFlow<List<Device>> = MutableStateFlow(emptyList())
    val passing = MutableStateFlow<String?>(null)
    fun pause(device: Device) = Unit
    fun play(device: Device) = Unit
    fun next(device: Device) = Unit
    fun take(device: Device) = Unit
    fun give(device: Device) = Unit
}
