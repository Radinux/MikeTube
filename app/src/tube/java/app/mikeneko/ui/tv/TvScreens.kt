package app.mikeneko.ui.tv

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
data class TvShelf(val title: String, val videos: List<VideoItem>)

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
) {
    var focused by remember { mutableStateOf<VideoItem?>(null) }
    Column(Modifier.fillMaxSize()) {
        TvHero(focused ?: shelves.firstOrNull()?.videos?.firstOrNull(), placeholder = "")
        when {
            shelves.isEmpty() && loading -> Loading(Modifier.fillMaxWidth())
            shelves.isEmpty() -> TvMessage(empty)
            else -> LazyColumn(
                Modifier.fillMaxSize().focusRestorer(),
                contentPadding = PaddingValues(bottom = Tv.SAFE_V),
            ) {
                items(shelves, key = { it.title }) { shelf ->
                    TvVideoRow(shelf.title, shelf.videos, onFocus = { focused = it }, onOpen = onOpen)
                }
            }
        }
    }
}

/** Ce que la TV ne montre pas dans ses rangées : les shorts (verticaux) et ce qu'on a écarté. */
private fun List<VideoItem>.forTv(feedback: Feedback): List<VideoItem> = filter { !it.isShort && feedback.allows(it) }

/** L'accueil : « Pour toi », puis les rubriques de l'accueil du téléphone, une rangée chacune. */
@Composable
fun TvHome(onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val context = LocalContext.current
    val feedback = remember { Feedback.get(context) }
    val hidden by feedback.hidden.collectAsState()
    val blocked by feedback.blocked.collectAsState()
    val loaded = remember { mutableStateMapOf<String, List<VideoItem>>() }
    var pending by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        // Le cache d'abord (tout de suite à l'écran), puis les rubriques une par une, dans l'ordre
        for (category in CATEGORIES) cachedCategory(context, category)?.let { loaded[category.id] = it }
        for (category in CATEGORIES) {
            if (category.id in loaded) continue
            runCatching { loadCategory(context, category) }.getOrNull()?.let { loaded[category.id] = it }
        }
        pending = false
    }
    val shelves = remember(loaded.toMap(), hidden, blocked) {
        CATEGORIES.mapNotNull { category ->
            val videos = loaded[category.id]?.forTv(feedback)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            TvShelf(AppLocale.string(category.label), videos.take(MAX_ROW))
        }
    }
    TvShelves(shelves, loading = pending, empty = stringResource(R.string.tv_load_failed), onOpen = onOpen)
}

/**
 * Les abonnements : les dernières vidéos de toutes les chaînes, puis une rangée par chaîne (celles
 * qui ont publié le plus récemment d'abord).
 */
@Composable
fun TvSubscriptions(onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val context = LocalContext.current
    val store = remember { SubscriptionStore.get(context) }
    val subs by store.items.collectAsState()
    val feedback = remember { Feedback.get(context) }
    val feed by produceState(SubscriptionFeed.cached(subs), subs) {
        value = SubscriptionFeed.cached(subs) ?: runCatching { SubscriptionFeed.latest(subs) }.getOrDefault(emptyList())
    }
    val latest = stringResource(R.string.tv_latest)
    val shelves = remember(feed, subs) {
        val videos = feed.orEmpty().filter { !it.video.isShort && feedback.allows(it.video) }.sortedByDescending { it.published }
        val names = subs.associate { it.channelId to it.name }
        val perChannel = videos.groupBy { it.channelId }.entries
            .sortedByDescending { (_, list) -> list.first().published }
            .take(MAX_CHANNELS)
            .map { (id, list) -> TvShelf(names[id] ?: list.first().video.channel, list.map { it.video }.take(MAX_ROW)) }
        listOfNotNull(videos.takeIf { it.isNotEmpty() }?.let { TvShelf(latest, it.take(MAX_ROW).map { f -> f.video }) }) + perChannel
    }
    TvShelves(
        shelves,
        loading = subs.isNotEmpty() && feed == null,
        empty = stringResource(R.string.tv_no_subscriptions),
        onOpen = onOpen,
    )
}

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
