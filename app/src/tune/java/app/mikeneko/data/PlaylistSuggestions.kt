package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Les suggestions en bas d'une playlist perso (4.4.0) : [COUNT] morceaux qui pourraient y aller, tirés des
 * radios YouTube Music de quelques morceaux de la playlist et classés par [Recommender.rank] (proposé par
 * plusieurs radios, mieux ; tes artistes aimés un peu plus haut, les zappés plus bas ; 2 par artiste au plus).
 *
 * Les graines : les morceaux que tu viens d'ajouter depuis ces suggestions d'abord, avec beaucoup de poids
 * (le dernier ajouté le plus) : chaque ajout oriente les suivantes vers ce que tu as choisi. Puis les 2
 * derniers morceaux ajoutés à la playlist (en tête) et quelques autres au hasard (le même tirage tant que la page reste ouverte).
 */
object PlaylistSuggestions {
    const val COUNT = 6
    private const val MAX_PICKED = 3

    /** Les radios déjà demandées (morceau → sa radio), pour que chaque ajout ne redemande que la nouvelle. */
    private val radios = android.util.LruCache<String, List<VideoItem>>(40)

    private suspend fun radio(videoId: String): List<VideoItem> =
        radios.get(videoId) ?: runCatching { Music.mix(videoId).tracks }.getOrDefault(emptyList()).also {
            if (it.isNotEmpty()) radios.put(videoId, it)
        }

    /**
     * [items] : les morceaux de la playlist ; [picked] : ceux ajoutés depuis les suggestions, le dernier en
     * premier ; [random] : le tirage des graines au hasard.
     */
    suspend fun suggest(context: Context, items: List<VideoItem>, picked: List<String>, random: kotlin.random.Random): List<VideoItem> =
        withContext(Dispatchers.IO) {
            val ids = items.mapNotNull { videoIdOf(it.url) }
            if (ids.isEmpty()) return@withContext emptyList()
            val seeds = LinkedHashMap<String, Double>()
            picked.take(MAX_PICKED).forEachIndexed { i, vid -> seeds.putIfAbsent(vid, 3.0 - 0.7 * i) }
            ids.take(2).forEach { seeds.putIfAbsent(it, 1.2) } // les ajouts arrivent en tête de playlist
            ids.shuffled(random).take(4).forEach { if (seeds.size < MAX_PICKED + 4) seeds.putIfAbsent(it, 1.0) }
            val lists = coroutineScope { seeds.map { (vid, weight) -> async { weight to radio(vid) } }.awaitAll() }
            val now = System.currentTimeMillis()
            val entries = ListeningJournal.get(context).snapshot()
            val inPlaylists = Playlists.get(context).items.value.flatMap { it.items }.mapTo(HashSet()) { trackKey(it.url) }
            val scores = entries.associate { it.key to Recommender.score(it, now, it.key in inPlaylists) }
            val known = items.mapTo(HashSet()) { trackKey(it.url) }
            val ranked = Recommender.rank(lists, known, entries.associateBy { it.key }, Recommender.tastes(entries, scores), COUNT * 2)
            with(NotForMe) { ranked.withoutHidden { it.url } }.take(COUNT)
        }
}
