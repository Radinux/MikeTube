package app.mikeneko.ui.tv

import android.content.Context
import android.os.SystemClock
import app.mikeneko.R
import app.mikeneko.data.Feedback
import app.mikeneko.data.Interests
import app.mikeneko.data.SubscriptionFeed
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.Tastes
import app.mikeneko.data.VideoItem
import app.mikeneko.data.WatchHistory
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.data.channelKey
import app.mikeneko.data.looksShort
import app.mikeneko.data.videoIdOf
import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Des lignes de vidéos sur des sujets différents, les unes sous les autres (4.6.1) : à cause d'une vidéo regardée (ses
 * suggestions, déjà gardées), les abonnements, puis au plus 4 recherches (sujets, goûts, surprise). Les mêmes sur l'accueil et sous
 * le lecteur, refaites toutes les 30 min ; une vidéo n'est que dans une ligne.
 */
internal object TvRows {
    private const val KEEP_MS = 30 * 60_000L
    private const val MIN = 4
    private const val MAX = 20
    private const val PER_CHANNEL = 3
    private const val WATCHED_ROWS = 3
    private const val SEARCH_MS = 8_000L

    private val _shelves = MutableStateFlow<List<TvShelf>>(emptyList())
    val shelves: StateFlow<List<TvShelf>> = _shelves
    private val lock = Mutex()
    private var at = 0L

    suspend fun load(context: Context) = lock.withLock {
        if (_shelves.value.isNotEmpty() && SystemClock.elapsedRealtime() - at < KEEP_MS) return@withLock
        withContext(Dispatchers.Default) { build(context.applicationContext) }
        at = SystemClock.elapsedRealtime()
    }

    private suspend fun build(context: Context) {
        val store = SubscriptionStore.get(context)
        val feedback = Feedback.get(context)
        val history = WatchHistory.get(context).entries.value
        val used = (store.watched.value + history.map { it.url }).mapTo(HashSet()) { videoIdOf(it) ?: it }
        val rows = ArrayList<TvShelf>()
        val first = _shelves.value.isEmpty() // ensuite, tout est remplacé d'un coup : rien ne disparaît sous le focus
        fun add(title: String, videos: List<VideoItem>) {
            val row = pick(videos.filter(feedback::allows), used)
            if (row.size < MIN || rows.any { it.title == title }) return
            row.mapTo(used) { videoIdOf(it.url) ?: it.url }
            rows += TvShelf(title, row)
            if (first) _shelves.value = rows.toList()
        }
        suspend fun search(query: String) = attempt { withTimeoutOrNull(SEARCH_MS) { YouTubeRepository.search(query) } }.orEmpty()

        // Les vidéos les mieux regardées ces temps-ci, chacune d'une chaîne différente
        val now = System.currentTimeMillis()
        val watched = history.filter { it.related.isNotEmpty() }
            .sortedByDescending { Interests.watchWeight(it, now) }
            .distinctBy { it.channelId ?: it.channel }
            .take(WATCHED_ROWS)
        fun because(index: Int) = watched.getOrNull(index)?.let { add(AppLocale.string(R.string.reason_watched, it.title), it.related) }
        because(0)
        val subs = store.items.value
        if (subs.isNotEmpty()) {
            val feed = SubscriptionFeed.cached(subs) ?: attempt { withTimeoutOrNull(SEARCH_MS) { SubscriptionFeed.latest(subs) } }.orEmpty()
            add(AppLocale.string(R.string.reason_subscription), feed.sortedByDescending { it.published }.map { it.video })
        }
        because(1)
        val profile = Interests.build(context)
        val topics = profile.topTopics(2)
        topics.getOrNull(0)?.let { add(AppLocale.string(R.string.reason_topic, it), search(it)) }
        Tastes.ALL.filter { it.id in profile.tastes }.randomOrNull()?.let { taste ->
            AppLocale.stringArray(taste.queries).randomOrNull()?.let { add(AppLocale.string(R.string.reason_taste, AppLocale.string(taste.label)), search(it)) }
        }
        because(2)
        topics.getOrNull(1)?.let { add(AppLocale.string(R.string.reason_topic, it), search(it)) }
        AppLocale.stringArray(R.array.surprise_topics).randomOrNull()?.let { add(AppLocale.string(R.string.reason_surprise), search(it)) }
        if (rows.isNotEmpty()) _shelves.value = rows.toList()
    }

    /** Les vidéos d'une ligne : ni short, ni direct, ni déjà prise ([used]), et pas plus de 3 d'une même chaîne. */
    fun pick(videos: List<VideoItem>, used: Set<String>): List<VideoItem> {
        val channels = HashMap<String, Int>()
        return videos.asSequence()
            .filter { !it.looksShort && !it.isLive && (videoIdOf(it.url) ?: it.url) !in used }
            .distinctBy { videoIdOf(it.url) ?: it.url }
            .filter { video -> video.channelKey()?.let { channels.merge(it, 1, Int::plus)!! <= PER_CHANNEL } ?: true }
            .take(MAX)
            .toList()
    }

    /** Ces lignes sans les vidéos de [shown] (déjà au-dessus) ; une ligne presque vide s'en va. */
    fun without(rows: List<TvShelf>, shown: List<VideoItem>): List<TvShelf> {
        val ids = shown.mapTo(HashSet()) { videoIdOf(it.url) ?: it.url }
        return rows.map { row -> row.copy(videos = row.videos.filter { (videoIdOf(it.url) ?: it.url) !in ids }) }.filter { it.videos.size >= MIN }
    }

    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // cette ligne manque, les autres sont là
    }
}
