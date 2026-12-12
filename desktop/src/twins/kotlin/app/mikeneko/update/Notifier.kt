package app.mikeneko.update

import android.content.Context

/** Jumeau Linux : pas de notifications (ni nouvelles vidéos, ni mise à jour). */
object Notifier {
    const val EXTRA_UPDATE = "mikeneko.mise_a_jour"
    fun createChannels(context: Context) = Unit
    fun schedule(context: Context) = Unit
    fun allowed(context: Context): Boolean = false
    fun updateAvailable(context: Context, version: String) = Unit
    fun updateReady(context: Context, version: String) = Unit
    internal fun checkUpdate(context: Context) = Unit
    internal suspend fun checkNewVideos(context: Context) = Unit
}
