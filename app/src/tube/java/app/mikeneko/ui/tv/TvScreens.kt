package app.mikeneko.ui.tv

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.mikeneko.R
import app.mikeneko.settings.AppLocale
import app.mikeneko.settings.AppSettings
import app.mikeneko.data.ShortsFeed
import kotlinx.coroutines.CancellationException
import app.mikeneko.data.Feedback
import app.mikeneko.data.Playlists
import app.mikeneko.data.SubscriptionFeed
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.VideoItem
import app.mikeneko.data.VideoLibrary
import app.mikeneko.data.WatchHistory
import app.mikeneko.data.formatAgo
import app.mikeneko.data.thumbnailFor
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.screens.CATEGORIES
import app.mikeneko.ui.screens.cachedCategory
import app.mikeneko.ui.screens.loadCategory
import java.time.Instant

/** Une rangée d'un écran TV : son titre et ses vidéos. */
data class TvShelf(val title: String, val videos: List<VideoItem>, val shorts: Boolean = false)

/**
 * Un écran de rangées : la vidéo sous le focus en grand en haut, les rangées en dessous.
 * [loading] : rien encore à montrer, le chat qui saute ; [empty] : le message si tout est vide.
 */
@Composable
fun TvShelves(
    shelves: List<TvShelf>,
    loading: Boolean,
    empty: String,
    onOpen: (VideoItem, List<VideoItem>) -> Unit,
    heroHeight: androidx.compose.ui.unit.Dp = TV_HERO_HEIGHT,
) {
    var focused by remember { mutableStateOf<VideoItem?>(null) }
    Column(Modifier.fillMaxSize()) {
        TvHero(focused ?: shelves.firstOrNull()?.videos?.firstOrNull(), placeholder = "", height = heroHeight)
        when {
            shelves.isEmpty() && loading -> Loading(Modifier.fillMaxWidth())
            shelves.isEmpty() -> TvMessage(empty)
            else -> LazyColumn(
                Modifier.fillMaxSize().focusRestorer(),
                contentPadding = PaddingValues(bottom = Tv.SAFE_V),
            ) {
                items(shelves, key = { it.title }) { shelf ->
                    TvVideoRow(shelf.title, shelf.videos, onFocus = { focused = it }, onOpen = onOpen, shorts = shelf.shorts)
                }
            }
        }
    }
}

/** Ce que la TV ne montre pas dans ses rangées : les shorts (verticaux) et ce qu'on a écarté. */
private fun List<VideoItem>.forTv(feedback: Feedback): List<VideoItem> = filter { !it.isShort && feedback.allows(it) }

/** L'accueil : la recherche et le micro en haut à gauche, puis « Pour toi », les Shorts et des lignes variées (4.5.0 : les rubriques ont leur onglet). */
@Composable
fun TvHome(
    onOpen: (VideoItem, List<VideoItem>) -> Unit,
    onOpenShort: (VideoItem, List<VideoItem>) -> Unit,
    onSearch: (query: String?) -> Unit,
) {
    val context = LocalContext.current
    val feedback = remember { Feedback.get(context) }
    val hidden by feedback.hidden.collectAsState()
    val blocked by feedback.blocked.collectAsState()
    val hideShorts by AppSettings.hideShorts.collectAsState()
    val forYou = remember { CATEGORIES.first { it.id == FOR_YOU } }
    var videos by remember { mutableStateOf(cachedCategory(context, forYou)) }
    var shorts by remember { mutableStateOf(TvShorts.recent()) }
    var pending by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (videos == null) videos = runCatching { loadCategory(context, forYou) }.getOrNull()
        pending = false
    }
    LaunchedEffect(hideShorts) {
        if (!hideShorts && shorts == null) shorts = TvShorts.load(context)
    }
    // Après « Pour toi » : ses abonnements y sont alors déjà chargés
    val rows by TvRows.shelves.collectAsState()
    LaunchedEffect(pending) { if (!pending) TvRows.load(context) }
    val shortsTitle = stringResource(R.string.tab_shorts)
    val shelves = remember(videos, shorts, rows, hidden, blocked, hideShorts) {
        val forYouRow = videos.orEmpty().forTv(feedback).take(MAX_ROW)
        listOf(
            TvShelf(AppLocale.string(forYou.label), forYouRow),
            TvShelf(shortsTitle, if (hideShorts) emptyList() else shorts.orEmpty().filter(feedback::allows).take(MAX_ROW), shorts = true),
        ).plus(TvRows.without(rows.map { it.copy(videos = it.videos.filter(feedback::allows)) }, forYouRow)).filter { it.videos.isNotEmpty() }
    }
    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        TvSearchEntry(onSearch)
        // Moins haute sous la recherche : une rangée entière reste visible
        TvShelves(
            shelves, loading = pending, empty = stringResource(R.string.tv_load_failed),
            onOpen = { video, list -> if (video.isShort) onOpenShort(video, list) else onOpen(video, list) }, heroHeight = 130.dp,
        )
    }
}

/** Les rubriques (en direct, jeux vidéo, sport…), une rangée chacune : l'onglet Catégories (4.5.0). */
@Composable
fun TvCategories(onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val context = LocalContext.current
    val feedback = remember { Feedback.get(context) }
    val hidden by feedback.hidden.collectAsState()
    val blocked by feedback.blocked.collectAsState()
    val categories = remember { CATEGORIES.filter { it.id != FOR_YOU } }
    val loaded = remember { mutableStateMapOf<String, List<VideoItem>>() }
    var pending by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        // Le cache d'abord (tout de suite à l'écran), puis les rubriques une par une, dans l'ordre
        for (category in categories) cachedCategory(context, category)?.let { loaded[category.id] = it }
        for (category in categories) {
            if (category.id in loaded) continue
            runCatching { loadCategory(context, category) }.getOrNull()?.let { loaded[category.id] = it }
        }
        pending = false
    }
    val shelves = remember(loaded.toMap(), hidden, blocked) {
        categories.mapNotNull { category ->
            val videos = loaded[category.id]?.forTv(feedback)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            TvShelf(AppLocale.string(category.label), videos.take(MAX_ROW))
        }
    }
    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        TvShelves(shelves, loading = pending, empty = stringResource(R.string.tv_load_failed), onOpen = onOpen)
    }
}

/** Les shorts de l'accueil, gardés un moment : revenir sur l'accueil ne les mélange pas et ne redemande rien. */
private object TvShorts {
    private const val KEEP_MS = 30 * 60_000L
    private var list: List<VideoItem>? = null
    private var at = 0L

    fun recent(): List<VideoItem>? = list?.takeIf { SystemClock.elapsedRealtime() - at < KEEP_MS }

    suspend fun load(context: Context): List<VideoItem>? = try {
        ShortsFeed.load(context).ifEmpty { null }?.also {
            list = it
            at = SystemClock.elapsedRealtime()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // la rangée manque, le reste de l'accueil est là
    }
}

private const val FOR_YOU = "for_you"

/** La bibliothèque : l'historique, « À regarder plus tard », les vidéos aimées, puis les playlists. */
@Composable
fun TvLibrary(onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val context = LocalContext.current
    val library = remember { VideoLibrary.get(context) }
    val later by library.later.collectAsState()
    val liked by library.liked.collectAsState()
    val playlists by remember { Playlists.videos(context) }.items.collectAsState()
    val entries by remember { WatchHistory.get(context) }.entries.collectAsState()
    val historyTitle = stringResource(R.string.library_history)
    val laterTitle = stringResource(R.string.library_later)
    val likedTitle = stringResource(R.string.library_liked)
    val shelves = remember(entries, later, liked, playlists) {
        val history = entries.take(MAX_ROW).map {
            VideoItem(it.url, it.title, it.channel, thumbnailFor(it.url), channelId = it.channelId, uploaded = formatAgo(Instant.ofEpochMilli(it.at)))
        }
        listOf(
            TvShelf(historyTitle, history),
            TvShelf(laterTitle, later.filterNot { it.isShort }),
            TvShelf(likedTitle, liked.filterNot { it.isShort }),
        ).plus(playlists.map { TvShelf(it.name, it.items.filterNot { v -> v.isShort }) })
            .filter { it.videos.isNotEmpty() }
            // Deux playlists du même nom : la seconde aurait la même clé de rangée
            .distinctBy { it.title }
    }
    TvShelves(shelves, loading = false, empty = stringResource(R.string.tv_library_empty), onOpen = onOpen)
}

/** Une rangée ne montre que ses premières vidéos (on défile vite à la télécommande, pas sans fin). */
private const val MAX_ROW = 30

/** Le nombre de chaînes qui ont leur propre rangée dans les abonnements. */
private const val MAX_CHANNELS = 20
