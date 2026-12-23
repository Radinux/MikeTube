package app.mikeneko.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import app.mikeneko.data.ChannelItem
import app.mikeneko.data.formatCount
import coil3.compose.AsyncImage
import org.schabi.newpipe.extractor.Page
import app.mikeneko.R
import app.mikeneko.data.SearchHistory
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage

/**
 * L'entrée de la recherche, en haut à gauche de l'accueil : la barre (OK ouvre la page de recherche, clavier
 * prêt) et le micro (la page s'ouvre sur ce qui a été dit). Rien ne s'y tape directement.
 */
@Composable
fun TvSearchEntry(onSearch: (query: String?) -> Unit, modifier: Modifier = Modifier) {
    val listen = rememberVoiceSearch { onSearch(it) }
    var focused by remember { mutableStateOf(false) }
    val pill = RoundedCornerShape(24.dp)
    Row(
        modifier.padding(start = 24.dp, end = Tv.SAFE_H),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier
                .width(380.dp)
                .height(46.dp)
                .onFocusChanged { focused = it.isFocused }
                .clickable(remember { MutableInteractionSource() }, indication = null) { onSearch(null) }
                .background(Pelage.Coussin, pill)
                .border(if (focused) 3.dp else 1.dp, if (focused) Pelage.Creme else Pelage.Bord, pill)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MkIcons.Search, null, tint = Pelage.Gris, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.search_hint), Modifier.padding(start = 10.dp), color = Pelage.Gris, fontSize = 16.sp, maxLines = 1)
        }
        TvRoundButton(MkIcons.Listen, stringResource(R.string.tv_voice_search), size = 46.dp, onClick = listen)
    }
}

/**
 * L'onglet Recherche (aussi ouvert par la barre et le micro de l'accueil) : le champ et le micro ; sans recherche, les
 * anciennes recherches (et les suggestions pendant la frappe) ; une recherche lancée, les créateurs puis les
 * vidéos, la suite se chargeant en descendant. [edit] : le clavier s'ouvre tout de suite.
 */
@Composable
fun TvSearchPage(initial: String?, edit: Boolean, onOpen: (VideoItem, List<VideoItem>) -> Unit, onOpenChannel: (TvChannelRef) -> Unit) {
    val context = LocalContext.current
    val history = remember { SearchHistory.get(context) }
    val past by history.items.collectAsState()
    val asked = rememberSaveable { mutableStateOf(initial) }
    val query by asked
    val search = remember { TvSearchState(asked, edit) }
    val submit = rememberTvSearchSubmit(search, history)
    var videos by remember { mutableStateOf<List<VideoItem>?>(null) }
    var channels by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var next by remember { mutableStateOf<Page?>(null) }
    var failed by remember { mutableStateOf(false) }
    val firstResult = remember { FocusRequester() }

    LaunchedEffect(Unit) { if (initial != null) history.add(initial) }
    LaunchedEffect(query) {
        val q = query ?: return@LaunchedEffect
        videos = YouTubeRepository.cachedSearchPage(q)?.videos?.filterNot { it.isShort }
        channels = emptyList()
        failed = false
        next = null
        val page = runCatching { YouTubeRepository.searchFirst(q) }.getOrNull()
        if (page == null) {
            failed = videos == null
        } else {
            videos = page.videos.filterNot { it.isShort }
            channels = page.channels
            next = page.next
        }
        // La recherche normale renvoie peu de chaînes : complétée par une recherche de chaînes
        val more = runCatching { YouTubeRepository.searchChannels(q) }.getOrDefault(emptyList())
        channels = (channels + more).distinctBy { it.url }.take(20)
    }
    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        TvSearchBar(search, stringResource(R.string.search_hint), submit)

        val found = videos
        when {
            // Pas encore de recherche : les anciennes
            query == null -> if (past.isNotEmpty()) {
                Text(stringResource(R.string.tv_recent_searches), Modifier.padding(start = 28.dp, top = 22.dp, bottom = 6.dp), color = Pelage.Texte, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                LazyColumn(
                    Modifier.fillMaxWidth().focusRestorer(),
                    contentPadding = PaddingValues(start = 20.dp, end = Tv.SAFE_H, bottom = Tv.SAFE_V),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(past.take(30), key = { it }) { text -> TvPastSearch(text) { submit(text) } }
                }
            }
            found == null && !failed -> Loading(Modifier.fillMaxWidth().padding(top = 40.dp))
            found.isNullOrEmpty() && channels.isEmpty() -> TvMessage(stringResource(if (failed) R.string.tv_load_failed else R.string.tv_no_results))
            else -> {
                val list = found.orEmpty()
                val grid = rememberLazyGridState()
                // Presque en bas : la page suivante
                val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 8 } }
                val current = query
                LaunchedEffect(current) {
                    val q = current ?: return@LaunchedEffect
                    snapshotFlow { nearEnd to next }.collect { (near, page) ->
                        if (!near || page == null) return@collect
                        val more = runCatching { YouTubeRepository.searchMore(q, page) }.getOrNull()
                        if (more == null) {
                            next = null
                        } else {
                            val known = videos.orEmpty().map { it.url }.toSet()
                            videos = videos.orEmpty() + more.videos.filter { it.url !in known && !it.isShort }
                            next = more.next
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(200.dp),
                    modifier = Modifier.fillMaxSize().padding(top = 8.dp).focusRestorer(firstResult),
                    state = grid,
                    contentPadding = PaddingValues(start = 24.dp, end = Tv.SAFE_H, top = 12.dp, bottom = Tv.SAFE_V),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    if (channels.isNotEmpty()) {
                        item(key = "chaines", span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                TvSectionTitle(stringResource(R.string.tv_creators))
                                LazyRow(
                                    Modifier.fillMaxWidth().focusRestorer(),
                                    contentPadding = PaddingValues(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(channels, key = { it.url }) { channel ->
                                        Creator(channel) { onOpenChannel(TvChannelRef(channel.url, channel.name, channel.avatar, channel.channelId)) }
                                    }
                                }
                            }
                        }
                    }
                    if (list.isNotEmpty()) {
                        item(key = "titre-videos", span = { GridItemSpan(maxLineSpan) }) { TvSectionTitle(stringResource(R.string.tv_videos)) }
                    }
                    items(list, key = { it.url }) { video ->
                        TvVideoCard(video, if (video === list.first()) Modifier.focusRequester(firstResult) else Modifier) { onOpen(video, list) }
                    }
                }
            }
        }
    }
}

/** Un créateur trouvé : sa photo ronde, son nom et ses abonnés ; OK ouvre sa page. */
@Composable
private fun Creator(channel: ChannelItem, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .width(120.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(84.dp)
                .tvFocus(focused, CircleShape, scale = 1.08f)
                .clip(CircleShape)
                .background(Pelage.Bord),
            contentAlignment = Alignment.Center,
        ) {
            Text(channel.name.take(1).uppercase(), color = Pelage.Texte, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            channel.avatar?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Text(
            channel.name,
            Modifier.padding(top = 8.dp),
            color = if (focused) Pelage.Creme else Pelage.Texte,
            fontSize = 13.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        formatCount(channel.subscribers).ifEmpty { null }?.let {
            Text(stringResource(R.string.subscribers_count, it), color = Pelage.Gris, fontSize = 11.sp, maxLines = 1)
        }
    }
}

