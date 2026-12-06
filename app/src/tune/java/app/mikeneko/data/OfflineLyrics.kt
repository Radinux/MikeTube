package app.mikeneko.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.mikeneko.player.OfflineCache
import app.mikeneko.player.PlaylistDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Les paroles des morceaux téléchargés (playlists, albums), gardées avec eux pour être lues hors ligne
 * (4.1.0) : dès qu'un morceau est téléchargé, ses paroles sont cherchées comme dans le lecteur
 * ([LyricsRepository.find] : YouTube Music pour ce morceau précis, sinon LRCLIB) et rangées dans
 * [LyricsStore]. Aussi pour les morceaux téléchargés avant 4.1.0, une fois. Une à la fois, avec une
 * pause entre deux, seulement avec du réseau ; celles d'un morceau qui n'est plus téléchargé partent.
 */
object OfflineLyrics {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val PAUSE_MS = 1_500L

    fun watch(context: Context) {
        val app = context.applicationContext
        LyricsStore.init(app)
        scope.launch {
            delay(15_000) // pas pendant le lancement de l'appli
            PlaylistDownloads.music.saved.collectLatest { ids ->
                // Plus téléchargé : on oublie ses paroles
                if (ids.isNotEmpty()) (LyricsStore.ids() - ids).forEach { LyricsStore.forget(it) }
                for (id in ids) {
                    if (LyricsStore.known(id)) continue
                    if (!online(app)) return@collectLatest // on reprendra au prochain changement ou lancement
                    val entry = OfflineCache.entry(app, OfflineCache.Store.SavedMusic, id) ?: continue
                    val found = runCatching { LyricsRepository.find(guessSong(entry.title, entry.channel), -1, id) }.getOrNull()
                    // Pas trouvé faute de réseau : on ne le note pas comme « sans paroles »
                    if (found == null && !online(app)) return@collectLatest
                    LyricsStore.save(id, found)
                    delay(PAUSE_MS)
                }
            }
        }
    }

    private fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)
}
