package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Les durées qui manquent aux morceaux des playlists et des favoris (4.4.0) : certains arrivent sans durée
 * (import, synchro, anciennes versions), et le temps total des playlists était faux. On les retrouve :
 * - dans le journal d'écoute (la durée notée quand le morceau a été joué), sans réseau ;
 * - sinon auprès de YouTube Music ([YTMusic.duration], une petite requête par morceau, 4 à la fois) ;
 * - et quand un morceau sans durée est joué, le lecteur la donne ([learned]).
 * Elles sont enregistrées dans les morceaux eux-mêmes, par paquets (le total se met à jour au fur et à mesure).
 */
object TrackDurations {
    private const val PARALLEL = 4
    private const val BATCH = 16

    /** Ce qu'on a déjà demandé (trouvé, ou pas : pas de nouvelle demande pendant que l'appli tourne). */
    private val asked = ConcurrentHashMap<String, Long>()

    suspend fun fill(context: Context, items: List<VideoItem>) = withContext(Dispatchers.IO) {
        val missing = items.filter { it.durationSec <= 0 && !it.isLive }.map { trackKey(it.url) }.distinct().filter { !asked.containsKey(it) }
        if (missing.isEmpty()) return@withContext
        // D'abord le journal d'écoute
        val journal = ListeningJournal.get(context).snapshot().associateBy { it.key }
        val local = missing.mapNotNull { key -> journal[key]?.durationSec?.takeIf { it > 0 }?.let { key to it } }.toMap()
        local.forEach { (key, sec) -> asked[key] = sec }
        if (local.isNotEmpty()) apply(context, local)
        // Puis YouTube Music, pour les morceaux YouTube
        missing.filter { it !in local && videoIdOf(it) == it }.chunked(BATCH).forEach { batch ->
            val found = batch.chunked(PARALLEL).flatMap { group ->
                coroutineScope {
                    group.map { id -> async { id to (runCatching { YTMusic.duration(id) }.getOrNull() ?: -1L) } }.awaitAll()
                }
            }
            found.forEach { (id, sec) -> asked[id] = sec }
            found.filter { it.second > 0 }.toMap().takeIf { it.isNotEmpty() }?.let { apply(context, it) }
        }
    }

    /** Le lecteur connaît la durée d'un morceau qui n'en avait pas. */
    fun learned(context: Context, url: String, seconds: Long) {
        if (seconds <= 0) return
        val key = trackKey(url)
        asked[key] = seconds
        apply(context, mapOf(key to seconds))
    }

    private fun apply(context: Context, durations: Map<String, Long>) {
        Playlists.get(context).fillDurations(durations)
        Favorites.get(context).fillDurations(durations)
    }
}
