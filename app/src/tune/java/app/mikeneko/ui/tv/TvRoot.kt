package app.mikeneko.ui.tv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.Cover
import app.mikeneko.ui.screens.LocalTv
import app.mikeneko.ui.screens.MusicPage
import app.mikeneko.ui.screens.SettingsContent
import app.mikeneko.ui.screens.musicNow
import app.mikeneko.ui.screens.playMix
import app.mikeneko.ui.screens.playTracks
import app.mikeneko.ui.screens.shuffleTracks
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Les rubriques de la barre latérale de MikeTune sur TV. */
enum class TvTab(val icon: ImageVector, @StringRes val label: Int) {
    Search(MkIcons.Search, R.string.tab_search),
    Home(MkIcons.Home, R.string.tab_home),
    Library(MkIcons.Library, R.string.tab_library),
    Account(MkIcons.Person, R.string.tab_account),
    Settings(MkIcons.Settings, R.string.settings),
}

/** Ce que les écrans de la TV demandent à [TvRoot] : ouvrir une page, lancer la musique, le menu d'un morceau. */
internal class TvActions(
    val open: (MusicPage) -> Unit,
    /** Joue [list] à partir de [index], et ouvre le lecteur. */
    val play: (list: List<VideoItem>, index: Int) -> Unit,
    /** Joue un morceau, puis son mix. */
    val mix: (VideoItem) -> Unit,
    val shuffle: (List<VideoItem>) -> Unit,
    val menu: (TvTrackMenuOf) -> Unit,
)

/** Le morceau dont le menu est ouvert ; [playlistId] : il est dans cette playlist (pour l'en retirer). */
internal data class TvTrackMenuOf(val track: VideoItem, val playlistId: String? = null)

private class OpenPage(val page: MusicPage, val id: Long)

/**
 * La racine de MikeTune sur TV (4.6.0) : la barre latérale à gauche (la même que MikeTube), l'écran à droite, et le
 * lecteur en plein écran par-dessus. Quitter le lecteur laisse la musique jouer : elle reste en haut de la barre
 * latérale, OK dessus rouvre le lecteur. Les écrans restent en place sous le lecteur et sous les pages (album,
 * artiste, playlist) : en revenant, le focus retrouve ce qu'on avait choisi.
 */
@Composable
fun TvRoot(@Suppress("UNUSED_PARAMETER") inPip: Boolean, links: StateFlow<String?>, onLinkHandled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(TvTab.Home) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var railFocused by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<TvTrackMenuOf?>(null) }
    val browse = remember { FocusRequester() }
    val content = remember { FocusRequester() }
    val player = remember { FocusRequester() }
    val tabFocus = remember { TvTab.entries.associateWith { FocusRequester() } }
    val pages = remember { mutableStateListOf<OpenPage>() }
    var pageCount by remember { mutableLongStateOf(0L) }
    val link by links.collectAsState()
    val now = musicNow()

    LaunchedEffect(Unit) { if (tab != TvTab.Home) app.mikeneko.ui.BootScreen.ready() } // (l'accueil prévient lui-même, 4.11.0)

    val actions = remember {
        TvActions(
            open = { page ->
                pages.add(OpenPage(page, pageCount++))
                playerOpen = false
            },
            play = { list, index ->
                playTracks(context, list, index)
                playerOpen = true
            },
            mix = { track ->
                playMix(context, track)
                playerOpen = true
            },
            shuffle = { list ->
                if (list.isNotEmpty()) {
                    shuffleTracks(context, list)
                    playerOpen = true
                }
            },
            menu = { menu = it },
        )
    }

    // La musique d'un autre appareil arrive (4.12.0) : son lecteur s'ouvre
    LaunchedEffect(Unit) { app.mikeneko.data.NearbyPlay.arrived.collect { playerOpen = true } }

    LaunchedEffect(link) {
        link?.let {
            PlayerHolder.launchPlayback(onError = { e ->
                Toast.makeText(context, context.getString(R.string.error_play_video, e.message.orEmpty()), Toast.LENGTH_SHORT).show()
            }) { PlayerHolder.play(context, it, audioOnly = true) }
            playerOpen = true
            onLinkHandled()
        }
    }

    // Au démarrage, le focus sur la rubrique affichée ; le lecteur fermé, sur ce d'où on venait (focusRestorer)
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(playerOpen) {
        if (playerOpen) return@LaunchedEffect
        runCatching { if (started) browse.requestFocus() else tabFocus.getValue(tab).requestFocus() }
        started = true
    }

    /** Le focus revient sous ce qui vient de se fermer (menu, page, recherche vocale). */
    fun refocus(after: Long = 32) {
        scope.launch {
            delay(after)
            runCatching { if (playerOpen) player.requestFocus() else content.requestFocus() }
        }
    }

    // Retour d'une autre fenêtre (recherche vocale, clavier…) : le focus revient dans l'écran s'il y était
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var railWhenLeft by remember { mutableStateOf(false) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused) railWhenLeft = railFocused
        else if (started && !playerOpen && !railWhenLeft && menu == null) refocus(50)
    }

    // Retour : la page d'en dessous ; sans page, la barre latérale ; depuis la barre, l'accueil ; puis on quitte
    BackHandler(enabled = !playerOpen && pages.isNotEmpty() && !railFocused) {
        pages.removeAt(pages.lastIndex)
        refocus(16)
    }
    BackHandler(enabled = !playerOpen && (pages.isEmpty() || railFocused) && (!railFocused || tab != TvTab.Home)) {
        if (railFocused) tab = TvTab.Home
        runCatching { tabFocus.getValue(tab).requestFocus() }
    }

    // Un bouton qui disparaît sous le focus : le focus, perdu, revient dans l'écran et pas sur la barre latérale
    var hadFocus by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalIndication provides TvIndication, LocalTv provides true) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Pelage.Nuit)
                .onPreviewKeyEvent { event -> event.type == KeyEventType.KeyDown && mediaKey(event.key) }
                .onFocusChanged {
                    if (it.hasFocus) {
                        hadFocus = true
                    } else if (hadFocus && started) {
                        hadFocus = false
                        scope.launch {
                            delay(48)
                            if (!hadFocus) runCatching { if (playerOpen) player.requestFocus() else content.requestFocus() }
                        }
                    }
                }
                .focusGroup(),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (playerOpen) 0f else 1f }
                    .focusRequester(browse)
                    .focusProperties { onEnter = { if (playerOpen || menu != null) cancelFocusChange() } }
                    .focusRestorer()
                    .focusGroup(),
            ) {
                Row(Modifier.fillMaxSize()) {
                    TvRail(
                        TvTab.entries,
                        current = tab,
                        icon = { it.icon },
                        label = { it.label },
                        focusFor = tabFocus,
                        onFocusInside = { railFocused = it },
                        onSelect = {
                            if (it != tab) pages.clear()
                            tab = it
                        },
                        top = { open -> if (now != null) RailNowPlaying(open) { playerOpen = true } },
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .focusRequester(content)
                            .focusRestorer()
                            .focusGroup(),
                    ) {
                        // L'écran reste en place sous les pages (invisible, sans focus)
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = if (pages.isNotEmpty()) 0f else 1f }
                                .focusProperties { onEnter = { if (pages.isNotEmpty()) cancelFocusChange() } }
                                .focusRestorer()
                                .focusGroup(),
                        ) {
                            key(tab) {
                                when (tab) {
                                    TvTab.Search -> TvMusicSearch(actions)
                                    TvTab.Home -> TvMusicHome(actions)
                                    TvTab.Library -> TvMusicLibrary(actions)
                                    TvTab.Account -> TvAccount()
                                    TvTab.Settings -> SettingsContent(onBack = { tab = TvTab.Home })
                                }
                            }
                        }
                        pages.forEachIndexed { index, open ->
                            key(open.id) {
                                val top = index == pages.lastIndex
                                val first = remember { FocusRequester() }
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { alpha = if (top) 1f else 0f }
                                        .background(Pelage.Nuit)
                                        .focusRequester(first)
                                        .focusProperties { onEnter = { if (!top) cancelFocusChange() } }
                                        .focusRestorer()
                                        .focusGroup(),
                                ) { TvMusicPage(open.page, actions) }
                                // On réessaie tant que la page n'a rien de prêt à prendre le focus
                                LaunchedEffect(Unit) {
                                    repeat(30) {
                                        delay(16)
                                        if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (playerOpen) TvMusicPlayer(player, actions, covered = menu != null, onExit = { playerOpen = false })

            menu?.let { of ->
                TvTrackMenu(of, actions, onClose = {
                    menu = null
                    refocus()
                })
            }
        }
    }
}

/** Les touches de lecture de la télécommande, partout dans l'appli. */
private fun mediaKey(key: Key): Boolean {
    if (PlayerHolder.nowPlaying.value == null) return false
    when (key) {
        Key.MediaPlayPause -> PlayerHolder.togglePlay()
        Key.MediaPlay -> if (!PlayerHolder.isPlaying.value) PlayerHolder.togglePlay()
        Key.MediaPause -> PlayerHolder.pause()
        Key.MediaNext -> PlayerHolder.skipFromSystem(forward = true)
        Key.MediaPrevious -> PlayerHolder.skipFromSystem(forward = false)
        Key.MediaFastForward -> PlayerHolder.seekBy(TV_SEEK_MS)
        Key.MediaRewind -> PlayerHolder.seekBy(-TV_SEEK_MS)
        else -> return false
    }
    return true
}

/** Ce qui joue, en haut de la barre latérale : la pochette (et le titre, barre ouverte) ; OK ouvre le lecteur. */
@Composable
private fun RailNowPlaying(open: Boolean, onClick: () -> Unit) {
    val now = musicNow() ?: return
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .padding(bottom = 10.dp)
            .height(56.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Color.Transparent, shape)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Cover(rememberArtwork(now), 44.dp, 12.dp, Modifier.border(2.dp, Pelage.Roux, RoundedCornerShape(12.dp)))
        if (open) {
            Column(Modifier.weight(1f)) {
                Text(
                    now.title,
                    color = if (focused) Pelage.Encre else Pelage.Texte,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.now_playing),
                    color = if (focused) Pelage.Encre.copy(alpha = 0.7f) else Pelage.RouxClair,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

internal const val TV_SEEK_MS = 10_000L
