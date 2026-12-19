package app.mikeneko.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.ChannelPage
import app.mikeneko.data.Feedback
import app.mikeneko.data.SubscriptionFeed
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.data.formatCount
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage

/** Une chaîne à ouvrir (page créateur) : depuis un abonnement ou une vidéo. */
data class TvChannelRef(val url: String, val name: String, val avatar: String?, val channelId: String? = null)

/**
 * Les abonnements (4.2.0, refait) : les chaînes à gauche (« Toutes » d'abord, puis par vidéo la plus récente ; le
 * focus choisit), leurs vidéos à droite, et en haut le bouton qui ouvre la page de la chaîne.
 */
@Composable
fun TvSubscriptions(onOpen: (VideoItem, List<VideoItem>) -> Unit, onOpenChannel: (TvChannelRef) -> Unit) {
    val context = LocalContext.current
    val subs by remember { SubscriptionStore.get(context) }.items.collectAsState()
    val feedback = remember { Feedback.get(context) }
    val feed by produceState(SubscriptionFeed.cached(subs), subs) {
        value = SubscriptionFeed.cached(subs) ?: runCatching { SubscriptionFeed.latest(subs) }.getOrDefault(emptyList())
    }
    val videos = remember(feed) { feed.orEmpty().filter { !it.video.isShort && feedback.allows(it.video) }.sortedByDescending { it.published } }
    // Les chaînes qui ont publié dernièrement d'abord, les autres ensuite par nom
    val channels = remember(subs, videos) {
        val latest = videos.groupBy { it.channelId }.mapValues { (_, list) -> list.first().published }
        subs.sortedWith(compareByDescending<app.mikeneko.data.Subscription> { latest[it.channelId] }.thenBy { it.name.lowercase() })
    }
    /** La chaîne choisie (son id) ; null : toutes. */
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val channel = channels.firstOrNull { it.channelId == selected }

    if (subs.isEmpty()) {
        TvMessage(stringResource(R.string.tv_no_subscriptions), Modifier.fillMaxSize())
        return
    }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.width(250.dp).fillMaxHeight().focusRestorer(),
            contentPadding = PaddingValues(start = 12.dp, end = 8.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "toutes") {
                ChannelItem(stringResource(R.string.tv_all_channels), avatar = null, icon = MkIcons.Subscriptions, selected = selected == null) { selected = null }
            }
            items(channels, key = { it.channelId }) { sub ->
                ChannelItem(sub.name, sub.avatar, icon = null, selected = sub.channelId == selected) { selected = sub.channelId }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = Tv.SAFE_V)) {
            // En haut : la chaîne et le bouton vers sa page (ou le titre de « Toutes »)
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 12.dp, end = Tv.SAFE_H), verticalAlignment = Alignment.CenterVertically) {
                if (channel == null) {
                    Text(stringResource(R.string.tv_latest), color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                } else {
                    Avatar(channel.avatar, channel.name, 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(channel.name, Modifier.weight(1f, fill = false), color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(16.dp))
                    TvPill(stringResource(R.string.tv_open_channel), MkIcons.Person) { onOpenChannel(TvChannelRef(channel.url, channel.name, channel.avatar, channel.channelId)) }
                }
            }
            key(selected) {
                // Une chaîne : ses vidéos du flux, sinon (rien de récent dedans) son onglet Vidéos
                val list by produceState<List<VideoItem>?>(null, channel, videos) {
                    value = if (channel == null) videos.map { it.video } else {
                        videos.filter { it.channelId == channel.channelId }.map { it.video }.ifEmpty {
                            runCatching { YouTubeRepository.channelLatest(channel.channelId, channel.name) }.getOrDefault(emptyList()).filterNot { it.isShort }
                        }
                    }
                }
                VideoGrid(list, loading = list == null || feed == null, onOpen = onOpen)
            }
        }
    }
}

/**
 * La page d'une chaîne sur TV : sa bannière, son nom, ses abonnés, puis toutes ses vidéos (la suite se charge en
 * descendant). Retour la ferme (TvRoot).
 */
@Composable
fun TvChannel(ref: TvChannelRef, onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val context = LocalContext.current
    val store = remember { SubscriptionStore.get(context) }
    val subs by store.items.collectAsState()
    var page by remember(ref.url) { mutableStateOf<ChannelPage?>(null) }
    var failed by remember(ref.url) { mutableStateOf(false) }
    val videos = remember(ref.url) { mutableStateListOf<VideoItem>() }
    var next by remember(ref.url) { mutableStateOf<org.schabi.newpipe.extractor.Page?>(null) }
    LaunchedEffect(ref.url) {
        val loaded = runCatching { YouTubeRepository.channel(ref.url) }.getOrNull()
        if (loaded == null) failed = true else {
            page = loaded
            // Une chaîne suivie sans image (importée) : elle reçoit celle-ci au passage
            store.setAvatar(loaded.id, loaded.avatar)
            videos.addAll(loaded.videos.filterNot { it.isShort })
            next = loaded.next
        }
    }
    val grid = rememberLazyGridState()
    val nearEnd by remember { derivedStateOf { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= videos.size - 6 } == true } }
    LaunchedEffect(nearEnd, next) {
        val loaded = page ?: return@LaunchedEffect
        val more = next ?: return@LaunchedEffect
        val tab = loaded.tab ?: return@LaunchedEffect
        if (!nearEnd) return@LaunchedEffect
        val result = runCatching { YouTubeRepository.channelMore(tab, loaded.name, more) }.getOrNull() ?: return@LaunchedEffect
        videos.addAll(result.first.filterNot { it.isShort || alreadyIn(videos, it) })
        next = result.second
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(150.dp)) {
            page?.banner?.let {
                AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Pelage.Nuit.copy(alpha = 0.2f), 1f to Pelage.Nuit)))
            }
            Row(Modifier.align(Alignment.BottomStart).padding(start = 24.dp, end = Tv.SAFE_H, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(page?.avatar ?: ref.avatar, ref.name, 72.dp)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(page?.name ?: ref.name, color = Pelage.Creme, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    page?.subscribers?.let { formatCount(it) }?.ifEmpty { null }?.let {
                        Text(stringResource(R.string.subscribers_count, it), color = Pelage.Gris, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.width(20.dp))
                // S'abonner / se désabonner : là dès l'ouverture (c'est aussi là que le focus arrive pendant le chargement)
                val id = page?.id ?: ref.channelId ?: ref.url.substringAfter("/channel/", "").substringBefore('/').substringBefore('?').ifEmpty { null }
                val subscribed = id != null && subs.any { it.channelId == id }
                TvPill(
                    stringResource(if (subscribed) R.string.unsubscribe else R.string.subscribe),
                    if (subscribed) MkIcons.Close else MkIcons.Plus,
                ) {
                    if (id == null) return@TvPill
                    if (subscribed) {
                        store.remove(id)
                    } else {
                        store.addAll(listOf(app.mikeneko.data.Subscription(page?.name ?: ref.name, "https://www.youtube.com/channel/$id", id, page?.avatar ?: ref.avatar)))
                    }
                }
            }
        }
        when {
            failed -> TvMessage(stringResource(R.string.tv_load_failed), Modifier.fillMaxSize())
            page == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading() }
            else -> VideoGrid(videos, loading = false, onOpen = onOpen, state = grid)
        }
    }
}

private fun alreadyIn(list: List<VideoItem>, item: VideoItem) = list.any { it.url == item.url }

@Composable
private fun VideoGrid(
    videos: List<VideoItem>?,
    loading: Boolean,
    onOpen: (VideoItem, List<VideoItem>) -> Unit,
    state: androidx.compose.foundation.lazy.grid.LazyGridState = rememberLazyGridState(),
) {
    when {
        videos.isNullOrEmpty() && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading() }
        videos.isNullOrEmpty() -> TvMessage(stringResource(R.string.tv_no_results), Modifier.fillMaxSize())
        else -> LazyVerticalGrid(
            GridCells.Adaptive(200.dp),
            Modifier.fillMaxSize().focusRestorer(),
            state = state,
            contentPadding = PaddingValues(start = 24.dp, end = Tv.SAFE_H, top = 12.dp, bottom = Tv.SAFE_V),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(videos, key = { it.url }) { video ->
                TvVideoCard(video, Modifier) { onOpen(video, videos) }
            }
        }
    }
}

/** Une ligne de la liste des chaînes : le focus la choisit (comme la barre latérale). */
@Composable
private fun ChannelItem(name: String, avatar: String?, icon: ImageVector?, selected: Boolean, onSelect: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused && !selected) onSelect()
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onSelect)
            .background(if (focused) Pelage.Creme else if (selected) Pelage.Coussin else Pelage.Nuit, shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (focused) Pelage.Encre else Pelage.Roux, modifier = Modifier.size(22.dp))
            }
        } else {
            Avatar(avatar, name, 32.dp)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            name,
            color = if (focused) Pelage.Encre else if (selected) Pelage.RouxClair else Pelage.Texte,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** La photo d'une chaîne, ou son initiale. */
@Composable
private fun Avatar(url: String?, name: String, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Pelage.Bord), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Pelage.Texte, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold)
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Un bouton-pilule (icône + texte), crème avec le focus. */
@Composable
internal fun TvPill(text: String, icon: ImageVector, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .height(42.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape, scale = 1.06f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin, shape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Pelage.Encre else Pelage.RouxClair, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
