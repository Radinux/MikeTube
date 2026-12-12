package app.mikeneko.update

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Jumeau Linux : les APK ne s'installent pas sur un PC ; la mise à jour se fait par `installLinux`. */
object AppUpdates {
    internal class Channel(val repo: String, val tags: List<String>, val apks: List<String>)
    internal val TUNE = Channel(repo = "Radinux/MikeTune", tags = listOf("v"), apks = listOf("MikeTune"))
    internal val TUBE = Channel(repo = "Radinux/MikeTube", tags = listOf("v"), apks = listOf("MikeTube"))
    const val CHECK_EVERY_MS = 4 * 60 * 60_000L
    data class Release(val version: String, val notes: String, val page: String, val apkUrl: String)
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Ready(val release: Release, val file: File) : State
        data object Installing : State
        data class Failed(val message: String) : State
    }

    val state: StateFlow<State> = MutableStateFlow(State.Idle)
    fun installedVersion(context: Context): String = app.mikeneko.BuildConfig.VERSION_NAME
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
    fun checkIfDue(context: Context) = Unit
    fun check(context: Context) = Unit
    internal fun latest(): Release? = null
    fun canInstall(context: Context): Boolean = false
    fun installIfReady(context: Context, playing: Boolean) = Unit
    fun install(context: Context, file: File) = Unit
    internal fun failed(message: String) = Unit
}
