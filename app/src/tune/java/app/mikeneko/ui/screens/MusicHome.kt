package app.mikeneko.ui.screens

import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import app.mikeneko.ui.components.CatRefreshIndicator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import android.widget.Toast
import app.mikeneko.ui.components.rememberArtwork
import androidx.compose.ui.unit.Dp

import app.mikeneko.ui.components.CONNECTED_GAP

import app.mikeneko.ui.components.ConnectedChip

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import app.mikeneko.ui.components.SEARCH_CIRCLE
import app.mikeneko.ui.components.SEARCH_GAP
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.Favorites
import app.mikeneko.data.Music
import app.mikeneko.data.MusicForYou
import app.mikeneko.data.MusicHistory
import app.mikeneko.data.MusicLibrary
import app.mikeneko.data.Playlists
import app.mikeneko.data.pinnedFirst
import app.mikeneko.data.VideoItem
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.Tag
import app.mikeneko.ui.components.columnsFor
import app.mikeneko.ui.components.coverModel
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.jellyClickable
import app.mikeneko.ui.theme.statusBarSpace
import coil3.compose.AsyncImage
import java.time.LocalTime

// ---------------------------------------------------------------------------------------------
// Accueil de la Musique
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicHome(state: MusicState, onPlayStations: (List<VideoItem>, Int) -> Unit) {
    val context = LocalContext.current
    val favorites by remember { Favorites.get(context) }.items.collectAsState()
    val playlists by remember { Playlists.get(context) }.items.collectAsState()
    val recent by remember { MusicHistory.get(context) }.items.collectAsState()
    val library = remember { MusicLibrary.get(context) }
    val savedAlbums by library.albums.collectAsState()
    val savedArtists by library.artists.collectAsState()
    val ambiance = Music.ambiance(state.ambiance)
    val stations by produceState(initialValue = Music.cachedLives(ambiance), ambiance) {
        value = Music.cachedLives(ambiance) // autre ambiance : on ne garde pas la liste d'avant
        if (value == null) value = runCatching { Music.lives(ambiance) }.getOrDefault(emptyList())
    }
    // Les suggestions : d'abord ce qui est déjà prêt, puis (si besoin) 3 demandes à YouTube Music
    // 4.2.0 : à chaque nouveau morceau, le journal d'écoute est relu (hors du fil de l'écran) ; rien n'est redemandé
    // à YouTube tant que tes artistes préférés restent les mêmes (6 h au plus)
    val ready = remember { MusicForYou.cached(context) }
    var suggestions by remember { mutableStateOf(ready) }
    LaunchedEffect(recent.firstOrNull()?.url) {
        if (recent.isNotEmpty()) runCatching { MusicForYou.load(context) }.onSuccess { suggestions = it }
        // 4.11.0 : l'écran de démarrage attend les suggestions (avant, il partait tout de suite), puis les pochettes
        app.mikeneko.ui.BootScreen.ready()
    }
    // Tirer la page vers le bas (4.17.0) : d'autres propositions, et la rangée « Pour toi » repart du début
    val scope = rememberCoroutineScope()
    val forYouRow = rememberLazyListState()
    val pull = rememberPullToRefreshState()
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            val fresh = runCatching { MusicForYou.refresh(context) }.getOrNull()
            delay((600 - (System.currentTimeMillis() - started)).coerceAtLeast(0)) // que le chat ait le temps de tourner
            if (fresh != null) {
                suggestions = fresh
                forYouRow.scrollToItem(0)
            } else if (recent.isNotEmpty()) {
                Toast.makeText(context, R.string.refresh_failed, Toast.LENGTH_SHORT).show()
            }
            refreshing = false
        }
    }
    // La liste d'où vient la musique (4.2.7) : ses petites barres (favoris, tes playlists, tes mix)
    val playingFrom = rememberPlayingFrom()
    val playingList = remember(playingFrom, favorites, playlists, suggestions) {
        playingFrom.pick(
            mapOf("favoris" to favorites.filter { !it.isLive }) +
                playlists.associate { "pl:" + it.id to it.items } +
                suggestions?.mixes.orEmpty().associate { "mix:" + it.id to it.tracks },
        )
    }
    val top = WindowInsets.statusBarSpace.asPaddingValues().calculateTopPadding() + 30.dp
    val quickColumns = columnsFor(170.dp).coerceIn(2, 4)

    /** Un morceau récent : son mix (un direct, lui, se relance tel quel). */
    fun replay(item: VideoItem) = if (item.isLive) playTracks(context, listOf(item), 0) else playMix(context, item)

    // L'accès rapide : ta bibliothèque, tes playlists, puis tes derniers morceaux (6 tuiles au plus).
    // 3.8.0 : plus de « Téléchargés » : une musique téléchargée est un fichier du téléphone (Download/Mikeneko)
    val quick = buildList {
        add(QuickTile(context.getString(R.string.music_library), null, MkIcons.Library) { state.open(MusicPage.Library) })
        add(QuickTile(context.getString(R.string.favorites_title), favorites.firstOrNull { !it.isLive }?.thumbnail, MkIcons.HeartFilled, playingList == "favoris") { state.open(MusicPage.Favorites) })
        playlists.pinnedFirst().take(3).forEach { pl -> add(QuickTile(pl.name, pl.coverModel(), MkIcons.Music, playingList == "pl:" + pl.id) { state.open(MusicPage.MyPlaylist(pl.id)) }) }
        recent.take((6 - size).coerceAtLeast(0)).forEach { track -> add(QuickTile(track.title, app.mikeneko.data.AlbumArt.of(track), MkIcons.Music) { replay(track) }) }
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = ::refresh,
        state = pull,
        modifier = Modifier.fillMaxSize(),
        indicator = { CatRefreshIndicator(pull, refreshing, Modifier.align(Alignment.TopCenter), top = 84.dp) },
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = top, bottom = BOTTOM_SPACE),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "bonjour") {
                // À droite : le micro et la loupe en verre (barre à 16 dp du bord). Trop long, le texte rétrécit
                // plutôt que de passer dessous (3.1.1 : « Good afternoon » touchait le micro)
                BasicText(
                    stringResource(greeting()),
                    Modifier.padding(start = 20.dp, end = 16.dp + SEARCH_CIRCLE * 2 + SEARCH_GAP + 8.dp),
                    style = TextStyle(color = Pelage.Texte, fontWeight = FontWeight.ExtraBold),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 30.sp, stepSize = 1.sp),
                )
            }
            item(key = "rapide") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    quick.chunked(quickColumns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { tile -> QuickTileView(tile, Modifier.weight(1f)) }
                            repeat(quickColumns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            // Pour toi (2.6.0) : des morceaux à découvrir, et des mix thématiques d'après ton écoute
            val forYou = suggestions
            if (forYou != null && forYou.tracks.isNotEmpty()) {
                item(key = "pour_toi") {
                    Shelf(stringResource(R.string.music_for_you), row = forYouRow) {
                        itemsIndexed(forYou.tracks, key = { _, it -> "suggere:" + it.url }) { index, track ->
                            SeenSuggestion(track.url)
                            SquareCard(rememberArtwork(track), track.title, track.channel) { playTracks(context, forYou.tracks, index) }
                        }
                    }
                }
            }
            if (forYou != null && forYou.mixes.isNotEmpty()) {
                item(key = "tes_mix") {
                    Shelf(stringResource(R.string.music_your_mixes)) {
                        items(forYou.mixes, key = { "mix:" + it.id }) { mix ->
                            SquareCard(mix.coverModel(), mix.title, pluralStringResource(R.plurals.track_count, mix.tracks.size, mix.tracks.size), icon = MkIcons.Music, playing = playingList == "mix:" + mix.id) {
                                state.open(MusicPage.Generated(mix))
                            }
                        }
                    }
                }
            }
            if (recent.isNotEmpty()) {
                item(key = "recents") {
                    Shelf(stringResource(R.string.music_recent)) {
                        items(recent, key = { "recent:" + it.url }) { track ->
                            SquareCard(rememberArtwork(track), track.title, track.channel, live = track.isLive) { replay(track) }
                        }
                    }
                }
            }
            item(key = "playlists") {
                Shelf(stringResource(R.string.music_library), onMore = { state.open(MusicPage.Library) }) {
                    item(key = "nouvelle") {
                        SquareCard(null, stringResource(R.string.playlist_new), "", icon = MkIcons.Plus) { MusicSheet.open.value = MusicSheet.NewPlaylist() }
                    }
                    item(key = "favoris") {
                        val songs = favorites.count { !it.isLive } // (les directs ont leur rubrique, plus bas)
                        SquareCard(favorites.firstOrNull { !it.isLive }?.thumbnail, stringResource(R.string.favorites_title), pluralStringResource(R.plurals.track_count, songs, songs), icon = MkIcons.HeartFilled, playing = playingList == "favoris") {
                            state.open(MusicPage.Favorites)
                        }
                    }
                    items(playlists, key = { "pl:" + it.id }) { pl ->
                        SquareCard(pl.coverModel(), pl.name, pluralStringResource(R.plurals.track_count, pl.items.size, pl.items.size), playing = playingList == "pl:" + pl.id) {
                            state.open(MusicPage.MyPlaylist(pl.id))
                        }
                    }
                    items(savedAlbums, key = { "album:" + it.url }) { album ->
                        SquareCard(rememberArtwork(album), album.title, album.artist, icon = MkIcons.Album) { state.open(MusicPage.Album(album)) }
                    }
                    items(savedArtists, key = { "artiste:" + it.url + it.name }) { artist ->
                        SquareCard(artist.avatar, artist.name, stringResource(R.string.music_artist), round = true) { state.open(MusicPage.Artist(artist)) }
                    }
                }
            }
            if (favorites.isNotEmpty()) {
                item(key = "favoris") {
                    Shelf(stringResource(R.string.radio_favorites)) {
                        itemsIndexed(favorites, key = { _, it -> "fav:" + it.url }) { index, station ->
                            SquareCard(station.thumbnail, station.title, station.channel, live = station.isLive, favorite = true) { onPlayStations(favorites, index) }
                        }
                    }
                }
            }
            item(key = "ambiances") {
                // Un groupe connecté Material 3, comme les autres rangées de choix (2.11.11 ; avant, des cartes en dégradé)
                Shelf(stringResource(R.string.music_moods), gap = CONNECTED_GAP) {
                    itemsIndexed(Music.AMBIANCES, key = { _, it -> "ambiance:" + it.id }) { index, a ->
                        ConnectedChip(stringResource(a.label), selected = a.id == ambiance.id, first = index == 0, last = index == Music.AMBIANCES.lastIndex) {
                            state.chooseAmbiance(a.id)
                        }
                    }
                }
            }
            item(key = "direct") {
                Shelf(stringResource(R.string.radio_live_in, stringResource(ambiance.label))) {
                    val list = stations
                    when {
                        list == null -> item(key = "chargement") { Loading(Modifier.size(220.dp, 124.dp)) }
                        list.isEmpty() -> item(key = "vide") { Text(stringResource(R.string.radio_none), Modifier.padding(vertical = 30.dp), color = Pelage.Gris, fontSize = 14.sp) }
                        else -> itemsIndexed(list, key = { _, it -> "live:" + it.url }) { index, station ->
                            LiveCard(station, favorite = favorites.any { it.url == station.url }) { onPlayStations(list, index) }
                        }
                    }
                }
            }
        }
    }
}

/** Bonjour, bon après-midi, bonsoir ou bonne nuit, selon l'heure. */
internal fun greeting(): Int = when (LocalTime.now().hour) {
    in 5..11 -> R.string.greeting_morning
    in 12..17 -> R.string.greeting_afternoon
    in 18..22 -> R.string.greeting_evening
    else -> R.string.greeting_night
}

/** Une tuile de l'accès rapide. */
private class QuickTile(val title: String, val cover: Any?, val icon: ImageVector, val playing: Boolean = false, val onClick: () -> Unit)

@Composable
private fun QuickTileView(tile: QuickTile, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Pelage.Coussin)
            .jellyClickable(role = Role.Button, strength = 0.3f, onClick = tile.onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(tile.cover, 56.dp, 0.dp, icon = tile.icon)
        // Le texte rétrécit pour tenir (un long mot comme « Téléchargés » ne se coupe pas en deux)
        BasicText(
            tile.title,
            Modifier.weight(1f).padding(horizontal = 10.dp),
            style = TextStyle(color = if (tile.playing) Pelage.RouxClair else Pelage.Texte, fontWeight = FontWeight.ExtraBold, lineHeight = 15.sp),
            // Un seul mot (« Téléchargés ») : une ligne, il rétrécit plutôt que d'être coupé en deux
            maxLines = if (tile.title.trim().contains(' ')) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
        )
        // La musique vient de là (4.2.7)
        if (tile.playing) PlayingBars(Modifier.padding(end = 10.dp))
    }
}

/** Une rangée : son titre, puis des cartes qui défilent de côté. */
@Composable
private fun Shelf(title: String, onMore: (() -> Unit)? = null, gap: Dp = 14.dp, row: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onMore == null) {
            Text(title, Modifier.padding(horizontal = 20.dp), color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        } else {
            // Le titre ouvre la page entière (« › » à côté)
            Row(
                Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onMore).padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Icon(MkIcons.ChevronRight, null, tint = Pelage.Gris, modifier = Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
        LazyRow(state = row, contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(gap), content = content)
    }
}

/** Une carte carrée : pochette, titre, sous-titre (morceau, playlist, favori). */
@Composable
private fun SquareCard(
    cover: Any?,
    title: String,
    subtitle: String,
    icon: ImageVector = MkIcons.Music,
    live: Boolean = false,
    favorite: Boolean = false,
    /** Rond : un artiste. */
    round: Boolean = false,
    /** La musique vient de là (4.2.7) : les petites barres qui dansent sur la pochette, le titre en roux. */
    playing: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier.width(140.dp).jellyClickable(role = Role.Button, strength = 0.35f, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box {
            Cover(cover, 140.dp, if (round) 70.dp else 12.dp, icon = icon)
            if (live) Tag(stringResource(R.string.live_badge), Modifier.padding(8.dp), background = Pelage.Roux)
            if (favorite) FavoriteBadge(Modifier.align(Alignment.TopEnd).padding(8.dp))
            if (playing) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(8.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) { PlayingBars() }
            }
        }
        Text(
            title,
            Modifier.padding(top = 4.dp),
            color = if (playing) Pelage.RouxClair else Pelage.Texte,
            fontSize = 14.sp,
            fontWeight = if (playing) FontWeight.ExtraBold else FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) Text(subtitle, color = Pelage.Gris, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Un direct : image en 16:9, titre, chaîne. */
@Composable
private fun LiveCard(station: VideoItem, favorite: Boolean, onClick: () -> Unit) {
    Column(Modifier.width(220.dp).jellyClickable(role = Role.Button, strength = 0.35f, onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Pelage.RouxNuit)) {
            AsyncImage(station.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (station.isLive) Tag(stringResource(R.string.live_badge), Modifier.padding(8.dp), background = Pelage.Roux)
            if (favorite) FavoriteBadge(Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        Text(station.title, Modifier.padding(top = 4.dp), color = Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
        Text(station.channel, color = Pelage.Gris, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FavoriteBadge(modifier: Modifier) {
    Box(modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        Icon(MkIcons.HeartFilled, stringResource(R.string.radio_favorite_badge), tint = Pelage.Rose, modifier = Modifier.size(16.dp))
    }
}

/** Un morceau de « Pour toi » resté une seconde à l'écran a été vu : laissé plusieurs fois, il cède sa place (4.16.0). */
@Composable
internal fun SeenSuggestion(url: String) {
    LaunchedEffect(url) {
        kotlinx.coroutines.delay(1_000)
        app.mikeneko.data.TasteMemory.seen(url)
    }
}
