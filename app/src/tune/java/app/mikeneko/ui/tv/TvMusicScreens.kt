package app.mikeneko.ui.tv

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.Favorites
import app.mikeneko.data.Music
import app.mikeneko.data.MusicCollection
import app.mikeneko.data.MusicForYou
import app.mikeneko.data.MusicHistory
import app.mikeneko.data.MusicKind
import app.mikeneko.data.MusicLibrary
import app.mikeneko.data.Playlists
import app.mikeneko.data.SearchHistory
import app.mikeneko.data.pinnedFirst
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.coverModel
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.MusicPage
import app.mikeneko.ui.screens.MusicState
import app.mikeneko.ui.screens.collectionSubtitle
import app.mikeneko.ui.screens.coverModel
import app.mikeneko.ui.screens.greeting
import app.mikeneko.ui.screens.rememberPlayingFrom
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.launch

/**
 * L'accueil de MikeTune sur TV : en haut, huit raccourcis (favoris, playlists, mix, derniers morceaux) et celui qu'on a choisi en
 * grand ([hero], 4.13.0) ; dessous, les mêmes rangées que sur le téléphone, en grandes pochettes.
 */
@Composable
internal fun TvMusicHome(actions: TvActions, hero: TvHeroState) {
    val context = LocalContext.current
    val state = remember { MusicState(context) }
    val favorites by remember { Favorites.get(context) }.items.collectAsState()
    val playlists by remember { Playlists.get(context) }.items.collectAsState()
    val recent by remember { MusicHistory.get(context) }.items.collectAsState()
    val ambiance = Music.ambiance(state.ambiance)
    val lives by produceState(initialValue = Music.cachedLives(ambiance), ambiance) {
        value = Music.cachedLives(ambiance)
        if (value == null) value = runCatching { Music.lives(ambiance) }.getOrDefault(emptyList())
    }
    val ready = remember { MusicForYou.cached(context) }
    var forYou by remember { mutableStateOf(ready) }
    LaunchedEffect(recent.firstOrNull()?.url) {
        if (recent.isNotEmpty()) runCatching { MusicForYou.load(context) }.onSuccess { forYou = it }
        app.mikeneko.ui.BootScreen.ready() // les suggestions sont là : il ne manque que les pochettes
    }
    val playingFrom = rememberPlayingFrom()
    val playingList = remember(playingFrom, favorites, playlists, forYou) {
        playingFrom.pick(
            mapOf("favoris" to favorites.filter { !it.isLive }) +
                playlists.associate { "pl:" + it.id to it.items } +
                forYou?.mixes.orEmpty().associate { "mix:" + it.id to it.tracks },
        )
    }

    val favoritesTitle = stringResource(R.string.favorites_title)
    val resources = LocalResources.current
    val tiles = remember(favorites, playlists, forYou, recent, playingList, resources) {
        fun count(n: Int) = resources.getQuantityString(R.plurals.track_count, n, n)
        val songs = favorites.filter { !it.isLive }
        val lists = playlists.pinnedFirst().take(5).map { pl ->
            TvTile("pl:" + pl.id, pl.coverModel(), pl.name, count(pl.items.size), playing = playingList == "pl:" + pl.id) { actions.open(MusicPage.MyPlaylist(pl.id)) }
        }
        val mixes = forYou?.mixes.orEmpty().take(2).map { mix ->
            TvTile("mix:" + mix.id, mix.coverModel(), mix.title, count(mix.tracks.size), playing = playingList == "mix:" + mix.id) { actions.open(MusicPage.Generated(mix)) }
        }
        val tracks = recent.take(8).map { track ->
            TvTile("t:" + track.url, track.thumbnail, track.title, track.channel, onMenu = { actions.menu(TvTrackMenuOf(track)) }) {
                if (track.isLive) actions.play(listOf(track), 0) else actions.mix(track)
            }
        }
        (listOf(TvTile("favoris", songs.firstOrNull()?.thumbnail, favoritesTitle, count(songs.size), icon = MkIcons.HeartFilled, playing = playingList == "favoris") { actions.open(MusicPage.Favorites) }) +
            lists + mixes + tracks).take(8)
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // D'autres propositions (4.17.0) : le bouton au début de « Pour toi » ; le focus y reste
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val fresh = runCatching { MusicForYou.refresh(context) }.getOrNull()
            if (fresh != null) forYou = fresh else Toast.makeText(context, R.string.refresh_failed, Toast.LENGTH_SHORT).show()
            refreshing = false
        }
    }
    val firstTrack = remember { FocusRequester() }
    var firstTrackShown by remember { mutableStateOf(false) }
    // Le raccourci montré en haut, à jour (sa pochette a pu arriver depuis) ; au départ, le premier
    LaunchedEffect(tiles) { hero.tile = tiles.firstOrNull { it.key == hero.tile?.key } ?: tiles.firstOrNull() }
    LaunchedEffect(list) {
        hero.fade = { if (list.firstVisibleItemIndex > 0) 0f else 1f - (list.firstVisibleItemScrollOffset / 300f).coerceIn(0f, 1f) }
    }

    LazyColumn(
        Modifier.fillMaxSize().focusRestorer(),
        state = list,
        contentPadding = PaddingValues(bottom = Tv.SAFE_V),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "raccourcis") {
            Column {
                TvHeroTitle(hero, stringResource(greeting()))
                TvTiles(tiles) { tile ->
                    hero.tile = tile
                    // Remonté sur les raccourcis : le haut revient en entier avec eux
                    scope.launch { list.animateScrollToItem(0) }
                }
            }
        }
        forYou?.tracks?.takeIf { it.isNotEmpty() }?.let { tracks ->
            item(key = "pour_toi") {
                // En descendant sur la rangée, le focus va au premier morceau ; le bouton est à sa gauche
                TvShelf(stringResource(R.string.music_for_you), first = firstTrack.takeIf { firstTrackShown }) {
                    item(key = "actualiser") { TvRefreshButton(refreshing, ::refresh) }
                    itemsIndexed(tracks, key = { _, it -> it.url }) { index, track ->
                        app.mikeneko.ui.screens.SeenSuggestion(track.url)
                        if (index == 0) {
                            DisposableEffect(Unit) {
                                firstTrackShown = true
                                onDispose { firstTrackShown = false }
                            }
                        }
                        TvTrackCard(track, actions, if (index == 0) Modifier.focusRequester(firstTrack) else Modifier) { actions.play(tracks, index) }
                    }
                }
            }
        }
        forYou?.mixes?.takeIf { it.isNotEmpty() }?.let { mixes ->
            item(key = "tes_mix") {
                TvShelf(stringResource(R.string.music_your_mixes)) {
                    items(mixes, key = { it.id }) { mix ->
                        TvCoverCard(
                            mix.coverModel(), mix.title, pluralStringResource(R.plurals.track_count, mix.tracks.size, mix.tracks.size),
                            playing = playingList == "mix:" + mix.id,
                        ) { actions.open(MusicPage.Generated(mix)) }
                    }
                }
            }
        }
        item(key = "playlists") {
            TvShelf(stringResource(R.string.music_playlists)) {
                item(key = "favoris") {
                    val songs = favorites.count { !it.isLive }
                    TvCoverCard(
                        favorites.firstOrNull { !it.isLive }?.thumbnail, stringResource(R.string.favorites_title),
                        pluralStringResource(R.plurals.track_count, songs, songs), icon = MkIcons.HeartFilled, playing = playingList == "favoris",
                    ) { actions.open(MusicPage.Favorites) }
                }
                items(playlists.pinnedFirst(), key = { it.id }) { pl ->
                    TvCoverCard(
                        pl.coverModel(), pl.name, pluralStringResource(R.plurals.track_count, pl.items.size, pl.items.size),
                        playing = playingList == "pl:" + pl.id,
                    ) { actions.open(MusicPage.MyPlaylist(pl.id)) }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recents") {
                TvShelf(stringResource(R.string.music_recent)) {
                    items(recent, key = { it.url }) { track ->
                        TvTrackCard(track, actions) { if (track.isLive) actions.play(listOf(track), 0) else actions.mix(track) }
                    }
                }
            }
        }
        item(key = "ambiances") {
            TvShelf(stringResource(R.string.music_moods), gap = 10.dp) {
                items(Music.AMBIANCES, key = { it.id }) { a -> TvChip(stringResource(a.label), selected = a.id == ambiance.id) { state.chooseAmbiance(a.id) } }
            }
        }
        item(key = "direct") {
            val list = lives
            when {
                list == null -> Loading(Modifier.fillMaxWidth())
                list.isEmpty() -> TvMessage(stringResource(R.string.radio_none))
                else -> TvShelf(stringResource(R.string.radio_live_in, stringResource(ambiance.label))) {
                    itemsIndexed(list, key = { _, it -> it.url }) { index, station -> TvTrackCard(station, actions) { actions.play(list, index) } }
                }
            }
        }
    }
}

/** « D'autres propositions » : il tourne pendant le chargement. À la hauteur des pochettes de la rangée. */
@Composable
private fun TvRefreshButton(refreshing: Boolean, onClick: () -> Unit) {
    val turn = remember { Animatable(0f) }
    LaunchedEffect(refreshing) {
        if (!refreshing) return@LaunchedEffect turn.snapTo(0f)
        while (true) {
            turn.animateTo(360f, tween(900, easing = LinearEasing))
            turn.snapTo(0f)
        }
    }
    Box(Modifier.height(TV_COVER), contentAlignment = Alignment.Center) {
        TvRoundButton(MkIcons.Refresh, stringResource(R.string.music_refresh), modifier = Modifier.graphicsLayer { rotationZ = turn.value }, onClick = onClick)
    }
}

/** La bibliothèque : favoris et playlists, albums, artistes, en grille. */
@Composable
internal fun TvMusicLibrary(actions: TvActions) {
    val context = LocalContext.current
    val favorites by remember { Favorites.get(context) }.items.collectAsState()
    val playlists by remember { Playlists.get(context) }.items.collectAsState()
    val library = remember { MusicLibrary.get(context) }
    val albums by library.albums.collectAsState()
    val artists by library.artists.collectAsState()
    val playingFrom = rememberPlayingFrom()
    val songs = remember(favorites) { favorites.filter { !it.isLive } }
    val playingList = remember(playingFrom, songs, playlists) {
        playingFrom.pick(mapOf("favoris" to songs) + playlists.associate { "pl:" + it.id to it.items })
    }
    LazyVerticalGrid(
        GridCells.Adaptive(TV_COVER),
        Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(start = 24.dp, end = Tv.SAFE_H, top = 10.dp, bottom = Tv.SAFE_V),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        title("t:playlists", R.string.music_playlists)
        item(key = "favoris") {
            TvCoverCard(
                songs.firstOrNull()?.thumbnail, stringResource(R.string.favorites_title), pluralStringResource(R.plurals.track_count, songs.size, songs.size),
                icon = MkIcons.HeartFilled, playing = playingList == "favoris",
            ) { actions.open(MusicPage.Favorites) }
        }
        items(playlists.pinnedFirst(), key = { "pl:" + it.id }) { pl ->
            TvCoverCard(
                pl.coverModel(), pl.name, pluralStringResource(R.plurals.track_count, pl.items.size, pl.items.size), playing = playingList == "pl:" + pl.id,
            ) { actions.open(MusicPage.MyPlaylist(pl.id)) }
        }
        if (albums.isNotEmpty()) {
            title("t:albums", R.string.music_albums)
            items(albums, key = { "al:" + it.url }) { AlbumCard(it, actions) }
        }
        if (artists.isNotEmpty()) {
            title("t:artistes", R.string.music_artists)
            items(artists, key = { "ar:" + it.url + it.name }) { artist ->
                TvCoverCard(artist.avatar, artist.name, "", round = true) { actions.open(MusicPage.Artist(artist)) }
            }
        }
    }
}

private fun LazyGridScope.title(key: String, text: Int) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { TvSectionTitle(stringResource(text)) }

@Composable
internal fun AlbumCard(album: MusicCollection, actions: TvActions) =
    TvCoverCard(rememberArtwork(album), album.title, collectionSubtitle(album), icon = MkIcons.Album) { actions.open(MusicPage.Album(album)) }

/** La recherche : morceaux, artistes, albums et playlists d'un coup, chacun dans sa rangée. */
@Composable
internal fun TvMusicSearch(actions: TvActions) {
    val context = LocalContext.current
    val history = remember { SearchHistory.music(context) }
    val past by history.items.collectAsState()
    val asked = rememberSaveable { mutableStateOf<String?>(null) }
    val query by asked
    val search = remember { TvSearchState(asked, edit = false) }
    val submit = rememberTvSearchSubmit(search, history)

    // Les quatre recherches partent ensemble ; chaque rangée s'affiche dès qu'elle est prête (null = en route)
    val songs by produceState(query?.let(Music::cachedSearch), query) {
        value = query?.let(Music::cachedSearch)
        val q = query
        if (q != null && value == null) value = runCatching { Music.search(q) }.getOrDefault(emptyList())
    }
    val artists by produceState(query?.let(Music::cachedArtists), query) {
        value = query?.let(Music::cachedArtists)
        val q = query
        if (q != null && value == null) value = runCatching { Music.artists(q) }.getOrDefault(emptyList())
    }
    val albums = rememberCollections(query, MusicKind.Albums)
    val playlists = rememberCollections(query, MusicKind.Playlists)

    Column(Modifier.fillMaxSize().padding(top = 6.dp)) {
        TvSearchBar(search, stringResource(R.string.music_search_hint), submit)
        val all = listOf(songs, artists, albums, playlists)
        when {
            query == null -> if (past.isNotEmpty()) {
                TvSectionTitle(stringResource(R.string.tv_recent_searches), Modifier.padding(start = 24.dp, top = 20.dp))
                LazyColumn(
                    Modifier.fillMaxWidth().focusRestorer(),
                    contentPadding = PaddingValues(start = 20.dp, end = Tv.SAFE_H, bottom = Tv.SAFE_V),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(past.take(30), key = { it }) { text -> TvPastSearch(text) { submit(text) } }
                }
            }
            // Les morceaux d'abord : une rangée arrivée après les autres se glisserait au-dessus, hors de l'écran
            songs == null || (all.all { it.isNullOrEmpty() } && all.any { it == null }) -> Loading(Modifier.fillMaxWidth().padding(top = 40.dp))
            all.all { it.isNullOrEmpty() } -> TvMessage(stringResource(R.string.tv_no_results))
            else -> LazyColumn(Modifier.fillMaxSize().padding(top = 10.dp).focusRestorer(), contentPadding = PaddingValues(top = 8.dp, bottom = Tv.SAFE_V)) {
                item(key = "morceaux") {
                    Found(R.string.music_songs, songs) { track -> TvTrackCard(track, actions) { actions.mix(track) } }
                }
                item(key = "artistes") {
                    Found(R.string.music_artists, artists) { artist ->
                        TvCoverCard(artist.avatar, artist.name, "", round = true) { actions.open(MusicPage.Artist(artist)) }
                    }
                }
                item(key = "albums") { Found(R.string.music_albums, albums) { AlbumCard(it, actions) } }
                item(key = "playlists") { Found(R.string.music_playlists, playlists) { AlbumCard(it, actions) } }
            }
        }
    }
}

/** Une rangée de résultats, à sa place dès le début (vide tant que rien n'est arrivé : 1 dp, pour rester visible à la liste). */
@Composable
private fun <T> Found(title: Int, list: List<T>?, card: @Composable (T) -> Unit) {
    if (list.isNullOrEmpty()) {
        Spacer(Modifier.height(1.dp))
        return
    }
    Column(Modifier.padding(bottom = 18.dp)) { TvShelf(stringResource(title)) { items(list) { card(it) } } }
}

@Composable
private fun rememberCollections(query: String?, kind: MusicKind): List<MusicCollection>? {
    val found by produceState(query?.let { Music.cachedCollections(it, kind) }, query) {
        value = query?.let { Music.cachedCollections(it, kind) }
        if (query != null && value == null) value = runCatching { Music.collections(query, kind) }.getOrDefault(emptyList())
    }
    return found
}
