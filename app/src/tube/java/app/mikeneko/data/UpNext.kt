package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * « À suivre » sur TV (4.6.0) : les suggestions de YouTube pour la vidéo en cours, mêlées au « Pour toi » et aux
 * nouveautés des abonnements, sans laisser une chaîne prendre toute la place.
 */
object UpNext {
    /** Ce qui s'ajoute aux suggestions de la vidéo : les mêmes d'une vidéo à l'autre. */
    class Extras(val forYou: List<VideoItem> = emptyList(), val subscriptions: List<VideoItem> = emptyList(), val watched: Set<String> = emptySet())

    private const val MAX = 40
    private const val PER_CHANNEL = 2

    /** Le dernier « Pour toi » calculé suffit (il change à chaque vidéo regardée) ; les abonnements, s'ils sont déjà chargés. */
    suspend fun extras(context: Context): Extras {
        val store = SubscriptionStore.get(context)
        val forYou = ForYou.last ?: try {
            ForYou.build(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        return withContext(Dispatchers.Default) {
            val feedback = Feedback.get(context)
            Extras(
                forYou.filter(feedback::allows),
                SubscriptionFeed.cached(store.items.value).orEmpty().map { it.video }.filter(feedback::allows),
                (store.watched.value + WatchHistory.get(context).entries.value.map { it.url }).mapTo(HashSet()) { videoIdOf(it) ?: it },
            )
        }
    }

    /** Deux suggestions de YouTube, une « Pour toi », une nouveauté, et ainsi de suite ; ni short, ni direct, ni déjà-vu. */
    fun mix(current: String, related: List<VideoItem>, extras: Extras): List<VideoItem> {
        fun id(url: String) = videoIdOf(url) ?: url
        fun pool(list: List<VideoItem>) = ArrayDeque(list.filter { !isShort(it) && !it.isLive && id(it.url) !in extras.watched })
        val suggested = pool(related)
        val order = listOf(suggested, suggested, pool(extras.forYou), pool(extras.subscriptions))
        val seen = hashSetOf(id(current))
        val channels = HashMap<String, Int>()
        val out = ArrayList<VideoItem>()
        val spare = ArrayList<VideoItem>() // les vidéos en trop d'une même chaîne : à la fin
        while (out.size < MAX && order.any { it.isNotEmpty() }) {
            for (pool in order) {
                while (true) {
                    val video = pool.removeFirstOrNull() ?: break
                    if (!seen.add(id(video.url))) continue
                    val channel = video.channelKey()
                    val count = channel?.let { channels[it] } ?: 0
                    if (count >= PER_CHANNEL) {
                        spare += video
                        continue
                    }
                    if (channel != null) channels[channel] = count + 1
                    out += video
                    break
                }
            }
        }
        // Tout a déjà été vu : les suggestions quand même, plutôt que rien
        return (out + spare).take(MAX).ifEmpty { related.filter { !isShort(it) && id(it.url) != id(current) }.distinctBy { it.url } }
    }

    /** Les shorts proposés avec une vidéo : ceux que YouTube suggère à côté d'elle, puis ceux du fil. */
    fun shorts(related: List<VideoItem>, feed: List<VideoItem>): List<VideoItem> =
        (related.filter(::isShort).map { it.copy(isShort = true) } + feed).distinctBy { videoIdOf(it.url) ?: it.url }.take(MAX)

    private fun isShort(video: VideoItem) = video.isShort || "/shorts/" in video.url
}
