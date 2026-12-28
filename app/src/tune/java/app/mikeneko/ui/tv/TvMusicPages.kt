package app.mikeneko.ui.tv

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.ChannelItem
import app.mikeneko.data.Favorites
import app.mikeneko.data.Music
import app.mikeneko.data.MusicCollection
import app.mikeneko.data.MusicLibrary
import app.mikeneko.data.Playlists
import app.mikeneko.data.TrackDurations
import app.mikeneko.data.VideoItem
import app.mikeneko.data.cleanArtist
import app.mikeneko.data.sameTrack
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.coverModel
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.Cover
import app.mikeneko.ui.screens.MusicPage
import app.mikeneko.ui.screens.collectionSubtitle
import app.mikeneko.ui.screens.coverModel
import app.mikeneko.ui.screens.rememberAlbumTracks
import app.mikeneko.ui.screens.rememberArtistMusic
import app.mikeneko.ui.screens.rememberSortedTracks
import app.mikeneko.ui.screens.tracksSummary
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Une page ouverte par-dessus l'écran : album, playlist, favoris, mix ou artiste. */
@Composable
internal fun TvMusicPage(page: MusicPage, actions: TvActions) {
    val context = LocalContext.current
    when (page) {
        is MusicPage.Album -> {
            val tracks by rememberAlbumTracks(page.collection)
            val library = remember { MusicLibrary.get(context) }
            val albums by library.albums.collectAsState()
            TvTracksPage(page.collection.title, page.collection.artist, rememberArtwork(page.collection), tracks, actions, icon = MkIcons.Album) {
                SavePill(albums.any { it.url == page.collection.url }) { library.toggleAlbum(page.collection) }
            }
        }
        is MusicPage.Artist -> {
            val (name, avatar, songs, albums) = rememberArtistMusic(page.artist)
            val library = remember { MusicLibrary.get(context) }
            val artists by library.artists.collectAsState()
            val saved = remember(artists) { library.hasArtist(page.artist) }
            TvTracksPage(name, stringResource(R.string.music_artist), avatar, songs, actions, round = true, albums = albums.orEmpty()) {
                SavePill(saved) { library.toggleArtist(page.artist) }
            }
        }
        is MusicPage.Generated -> {
            val playlists by remember { Playlists.get(context) }.items.collectAsState()
            val kept = playlists.any { it.name.equals(page.mix.title, ignoreCase = true) }
            TvTracksPage(page.mix.title, page.mix.subtitle, page.mix.coverModel(), page.mix.tracks, actions) {
                TvPill(stringResource(if (kept) R.string.mix_kept_label else R.string.mix_keep), if (kept) MkIcons.Check else MkIcons.Plus) {
                    if (!kept) Playlists.get(context).merge(page.mix.title, page.mix.tracks)
                }
            }
        }
        is MusicPage.MyPlaylist -> {
            val playlists by remember { Playlists.get(context) }.items.collectAsState()
            val playlist = playlists.firstOrNull { it.id == page.id }
            if (playlist == null) {
                TvMessage(stringResource(R.string.music_nothing))
            } else {
                LaunchedEffect(playlist.items.size) { TrackDurations.fill(context, playlist.items) }
                TvTracksPage(playlist.name, "", playlist.coverModel(), rememberSortedTracks(playlist), actions, playlistId = playlist.id)
            }
        }
        MusicPage.Favorites -> {
            val all by remember { Favorites.get(context) }.items.collectAsState()
            val songs = remember(all) { all.filter { !it.isLive } }
            LaunchedEffect(songs.size) { TrackDurations.fill(context, songs) }
            TvTracksPage(stringResource(R.string.favorites_title), "", songs.firstOrNull()?.thumbnail, songs, actions, icon = MkIcons.HeartFilled)
        }
        // Des pages du téléphone (modifier, ajouter) : la TV ne les ouvre pas
        is MusicPage.AddSongs, is MusicPage.EditSongs, MusicPage.Library -> Unit
    }
}

@Composable
private fun SavePill(saved: Boolean, onClick: () -> Unit) =
    TvPill(stringResource(if (saved) R.string.music_saved else R.string.music_save), if (saved) MkIcons.Check else MkIcons.Plus, onClick)

/**
 * Une liste de morceaux : à gauche la pochette, le nom et les boutons, toujours là ; à droite les morceaux
 * ([tracks] null : en route), puis les [albums] d'un artiste.
 */
@Composable
private fun TvTracksPage(
    title: String,
    subtitle: String,
    cover: Any?,
    tracks: List<VideoItem>?,
    actions: TvActions,
    icon: ImageVector = MkIcons.Music,
    round: Boolean = false,
    playlistId: String? = null,
    albums: List<MusicCollection> = emptyList(),
    buttons: @Composable () -> Unit = {},
) {
    val now by PlayerHolder.nowPlaying.collectAsState()
    val list = tracks.orEmpty()
    val rows = remember { FocusRequester() }
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier
                // → mène toujours aux morceaux (un bouton plus large, dessous, passait pour « à droite »)
                .onPreviewKeyEvent { event ->
                    event.key == Key.DirectionRight && event.type == KeyEventType.KeyDown && runCatching { rows.requestFocus() }.getOrDefault(false)
                }
                .width(272.dp).fillMaxHeight().padding(start = 24.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V).focusRestorer().focusGroup(),
            verticalArrangement = Arrangement.Center,
        ) {
            Cover(cover, 200.dp, if (round) 100.dp else 22.dp, icon = icon)
            Text(
                title, Modifier.padding(top = 14.dp), color = Pelage.Creme, fontSize = 24.sp, lineHeight = 28.sp,
                fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            val summary = if (list.isEmpty()) "" else tracksSummary(list)
            Text(
                listOf(subtitle, summary).filter { it.isNotBlank() }.joinToString(" · "),
                Modifier.padding(top = 4.dp, bottom = 14.dp), color = Pelage.Gris, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TvPill(stringResource(R.string.play_all), MkIcons.Play) { if (list.isNotEmpty()) actions.play(list, 0) }
                TvPill(stringResource(R.string.tv_shuffle), MkIcons.Shuffle) { actions.shuffle(list) }
                buttons()
            }
        }
        when {
            tracks == null -> Loading(Modifier.weight(1f).padding(top = 120.dp))
            list.isEmpty() && albums.isEmpty() -> TvMessage(stringResource(R.string.music_nothing), Modifier.weight(1f).padding(top = 120.dp))
            else -> LazyColumn(
                Modifier.weight(1f).fillMaxHeight().focusRequester(rows).focusRestorer(),
                contentPadding = PaddingValues(start = 28.dp, end = Tv.SAFE_H, top = Tv.SAFE_V, bottom = Tv.SAFE_V),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(list, key = { i, it -> "$i:" + it.url }) { index, track ->
                    TvTrackRow(track, playing = sameTrack(now?.url, track.url), onMenu = { actions.menu(TvTrackMenuOf(track, playlistId)) }) { actions.play(list, index) }
                }
                if (albums.isNotEmpty()) {
                    item(key = "albums") {
                        TvSectionTitle(stringResource(R.string.music_albums), Modifier.padding(top = 16.dp))
                        androidx.compose.foundation.lazy.LazyRow(
                            Modifier.fillMaxWidth().focusRestorer(),
                            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                        ) { items(albums, key = { it.url }) { AlbumCard(it, actions) } }
                    }
                }
            }
        }
    }
}

/** Le menu d'un morceau, sur la droite de l'écran ; « Ajouter à une playlist » y montre les playlists. */
@Composable
internal fun TvTrackMenu(of: TvTrackMenuOf, actions: TvActions, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val track = of.track
    val favorites by remember { Favorites.get(context) }.items.collectAsState()
    val liked = favorites.any { it.url == track.url }
    val playlists by remember { Playlists.get(context) }.items.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    BackHandler { if (picking) picking = false else onClose() }
    LaunchedEffect(picking) {
        repeat(20) {
            delay(16)
            if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    fun done(text: Int) {
        toast(context, context.getString(text))
        onClose()
    }
    // Ouvert par un OK maintenu : la touche encore tenue ne doit pas choisir la première ligne
    var armed by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).onPreviewKeyEvent { event ->
            if (event.key.isOk && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) armed = true
            event.key.isOk && !armed
        },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            Modifier
                .width(430.dp)
                .fillMaxHeight()
                .background(Pelage.Coussin, RoundedCornerShape(topStart = 30.dp, bottomStart = 30.dp))
                .padding(start = 20.dp, end = Tv.SAFE_H - 12.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V),
        ) {
            Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(rememberArtwork(track), 60.dp, 12.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(track.title, color = Pelage.Creme, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.channel, color = Pelage.Gris, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // Le focus ne sort pas du menu avec les flèches : Retour le ferme
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .focusRequester(first)
                    .focusProperties { onExit = { if (requestedFocusDirection in ARROWS) cancelFocusChange() } }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (picking) {
                    items(playlists, key = { it.id }) { pl ->
                        TvMenuLine(MkIcons.Music, pl.name) {
                            Playlists.get(context).add(pl.id, track)
                            toast(context, context.getString(R.string.playlist_added_to, pl.name))
                            onClose()
                        }
                    }
                    return@LazyColumn
                }
                item {
                    TvMenuLine(if (liked) MkIcons.HeartFilled else MkIcons.Heart, stringResource(if (liked) R.string.favorite_remove else R.string.favorite_add)) {
                        done(if (Favorites.get(context).toggle(track)) R.string.favorite_added else R.string.favorite_removed)
                    }
                }
                if (!track.isLive) {
                    item {
                        TvMenuLine(MkIcons.Next, stringResource(R.string.play_next)) {
                            PlayerHolder.playNext(track)
                            done(R.string.play_next_done)
                        }
                    }
                    item {
                        TvMenuLine(MkIcons.Queue, stringResource(R.string.queue_add)) {
                            PlayerHolder.addToQueue(track)
                            done(R.string.queue_added)
                        }
                    }
                    if (playlists.isNotEmpty()) item { TvMenuLine(MkIcons.PlaylistAdd, stringResource(R.string.playlist_add)) { picking = true } }
                    item {
                        TvMenuLine(MkIcons.Mix, stringResource(R.string.mix_start)) {
                            onClose()
                            actions.mix(track)
                        }
                    }
                    item {
                        TvMenuLine(MkIcons.Person, stringResource(R.string.tv_go_artist)) {
                            onClose()
                            actions.open(MusicPage.Artist(ChannelItem("", cleanArtist(track.channel), null, track.artistId)))
                        }
                    }
                    if (track.albumId != null) item {
                        TvMenuLine(MkIcons.Album, stringResource(R.string.tv_go_album)) {
                            scope.launch {
                                val album = runCatching { Music.albumOf(cleanArtist(track.channel), "", track.albumId) }.getOrNull()
                                if (album == null) {
                                    done(R.string.music_nothing)
                                } else {
                                    onClose()
                                    actions.open(MusicPage.Album(album))
                                }
                            }
                        }
                    }
                }
                of.playlistId?.let { id ->
                    item {
                        TvMenuLine(MkIcons.Trash, stringResource(R.string.playlist_remove_track)) {
                            Playlists.get(context).removeTrack(id, track.url)
                            onClose()
                        }
                    }
                }
            }
        }
    }
}

internal val ARROWS = setOf(
    androidx.compose.ui.focus.FocusDirection.Up, androidx.compose.ui.focus.FocusDirection.Down,
    androidx.compose.ui.focus.FocusDirection.Left, androidx.compose.ui.focus.FocusDirection.Right,
)

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

/** Une ligne de menu (icône, texte) ; [selected] : le choix en cours, avec sa coche. */
@Composable
internal fun TvMenuLine(icon: ImageVector?, text: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val tint = if (focused) Pelage.Encre else if (selected) Pelage.RouxClair else Pelage.Texte
    Row(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Color.Transparent, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
        }
        Text(text, Modifier.weight(1f), color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected) Icon(MkIcons.Check, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}
