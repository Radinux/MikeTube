package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Jumeau Linux : la synchro entre appareils du même réseau (découverte, code PIN) n'est pas encore là. */
object LocalSync {
    data class Peer(val id: String, val name: String, val host: String, val port: Int, val waitingPin: Boolean)
    data class Link(val id: String, val name: String, val secret: String, val lastSync: Long, val host: String? = null, val port: Int = 0)
    sealed interface State {
        data object Idle : State
        data class Waiting(val pin: String, val name: String, val address: String?) : State
        data object Syncing : State
        data class Done(val added: MikenekoBackup.Added, val peer: String) : State
        data class Failed(val reason: Reason) : State
    }
    enum class Reason { WrongPin, Network }

    val state: StateFlow<State> = MutableStateFlow(State.Idle)
    val links: StateFlow<List<Link>> = MutableStateFlow(emptyList())
    val peers: StateFlow<List<Peer>> = MutableStateFlow(emptyList())

    fun deviceId(context: Context): String = "linux"
    fun deviceName(): String = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("Linux")
    fun unlink(context: Context, id: String) = Unit
    fun start(context: Context) = Unit
    fun screenOpened(context: Context) = Unit
    fun screenClosed(context: Context) = Unit
    fun showPin(context: Context) = Unit
    fun joinWithPin(context: Context, host: String, port: Int, code: String) = Unit
    fun syncNow(context: Context, id: String): Boolean = false
    fun syncPresent(context: Context) = Unit
}
