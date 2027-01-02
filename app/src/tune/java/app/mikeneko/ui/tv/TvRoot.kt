package app.mikeneko.ui.tv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import app.mikeneko.data.NearbyPlay
import app.mikeneko.data.VideoItem
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.kindIcon
import app.mikeneko.ui.components.soundElsewhere
import app.mikeneko.ui.icons.MkIcons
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

/** Les rubriques de MikeTune sur TV. */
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
    /** Choisir l'appareil où joue la musique. */
    val devices: () -> Unit,
)

/** Le morceau dont le menu est ouvert ; [playlistId] : il est dans cette playlist (pour l'en retirer). */
internal data class TvTrackMenuOf(val track: VideoItem, val playlistId: String? = null)

private class OpenPage(val page: MusicPage, val id: Long)

/**
 * La racine de MikeTune sur TV (4.6.0) : la barre du haut ([TvTopBar], 4.13.0 ; avant, la barre latérale de MikeTube), l'écran
 * dessous, et le lecteur en plein écran par-dessus. Quitter le lecteur laisse la musique jouer : elle reste en haut à
 * gauche, OK dessus rouvre le lecteur. Les écrans restent en place sous le lecteur et sous les pages (album,
 * artiste, playlist) : en revenant, le focus retrouve ce qu'on avait choisi.
 */
@Composable
fun TvRoot(@Suppress("UNUSED_PARAMETER") inPip: Boolean, links: StateFlow<String?>, onLinkHandled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(TvTab.Home) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var barFocused by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<TvTrackMenuOf?>(null) }
    var devicesOpen by remember { mutableStateOf(false) }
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
            devices = { devicesOpen = true },
        )
    }

    // Le son arrive ici : le lecteur s'ouvre
    LaunchedEffect(Unit) {
        NearbyPlay.arrived.collect {
            devicesOpen = false
            playerOpen = true
        }
    }
    // Il est parti sur un autre : tout reste à l'écran (4.13.0), la capsule et le lecteur disent où il est
    LaunchedEffect(Unit) { NearbyPlay.given.collect { devicesOpen = false } }
    val hero = remember { TvHeroState() }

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
    var barWhenLeft by remember { mutableStateOf(false) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused) barWhenLeft = barFocused
        else if (started && !playerOpen && !barWhenLeft && menu == null && !devicesOpen) refocus(50)
    }

    // Retour : la page d'en dessous ; sans page, la barre latérale ; depuis la barre, l'accueil ; puis on quitte
    BackHandler(enabled = !playerOpen && pages.isNotEmpty() && !barFocused) {
        pages.removeAt(pages.lastIndex)
        refocus(16)
    }
    BackHandler(enabled = !playerOpen && (pages.isEmpty() || barFocused) && (!barFocused || tab != TvTab.Home)) {
        if (barFocused) tab = TvTab.Home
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
                    .focusProperties { onEnter = { if (playerOpen || menu != null || devicesOpen) cancelFocusChange() } }
                    .focusRestorer()
                    .focusGroup(),
            ) {
                // Le fond de l'accueil passe derrière la barre du haut
                if (tab == TvTab.Home) TvHeroImage(hero, Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = if (pages.isEmpty()) 1f else 0f })
                Column(Modifier.fillMaxSize()) {
                    TvTopBar(
                        current = tab,
                        focusFor = tabFocus,
                        onFocusInside = { barFocused = it },
                        onSelect = {
                            if (it != tab) pages.clear()
                            tab = it
                        },
                        onPlayer = { playerOpen = true },
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 24.dp)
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
                                    TvTab.Home -> TvMusicHome(actions, hero)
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

            if (playerOpen) TvMusicPlayer(player, actions, covered = menu != null || devicesOpen, onExit = { playerOpen = false })

            if (devicesOpen) TvDevices(onClose = {
                devicesOpen = false
                refocus()
            })
            menu?.let { of ->
                TvTrackMenu(of, actions, onClose = {
                    menu = null
                    refocus()
                })
            }
        }
    }
}

/** Les touches de lecture de la télécommande, partout dans l'appli ; le son ailleurs, elles commandent là-bas. */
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

/** Où joue la musique (4.12.2) : cette TV ou un autre appareil du compte. OK sur l'un d'eux : elle y joue. */
@Composable
private fun TvDevices(onClose: () -> Unit) {
    val context = LocalContext.current
    val devices by NearbyPlay.devices.collectAsState()
    val current = soundElsewhere()
    val passing by NearbyPlay.passing.collectAsState()
    val first = remember { FocusRequester() }
    BackHandler { onClose() }
    LaunchedEffect(Unit) {
        repeat(20) {
            delay(16)
            if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier
                .width(430.dp)
                .fillMaxHeight()
                .background(Pelage.Coussin, RoundedCornerShape(topStart = 30.dp, bottomStart = 30.dp))
                .padding(start = 20.dp, end = Tv.SAFE_H - 12.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V)
                // Le focus ne sort pas de la liste avec les flèches : Retour la ferme
                .focusProperties { onExit = { if (requestedFocusDirection in ARROWS) cancelFocusChange() } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(stringResource(R.string.devices_title), Modifier.padding(start = 14.dp, bottom = 14.dp), color = Pelage.Creme, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            TvMenuLine(MkIcons.Cast, remember { NearbyPlay.ownName(context) }, Modifier.focusRequester(first), selected = current == null) {
                if (passing == null && NearbyPlay.playHere()) onClose()
            }
            // Le volume de la musique ici, que les autres appareils peuvent baisser (4.14.0)
            val gain by PlayerHolder.gain.collectAsState()
            if (current == null) TvVolumeLine(gain) { NearbyPlay.adjustOwn(it) }
            devices.forEach { device ->
                key(device.id) {
                    TvMenuLine(kindIcon(device), device.name, selected = current?.id == device.id) {
                        if (passing == null && NearbyPlay.playOn(device)) onClose()
                    }
                    if (current?.id == device.id && current.volume >= 0f) TvVolumeLine(current.volume) { NearbyPlay.adjustVolume(it) }
                }
            }
            TvTogether()
            if (passing != null) androidx.compose.material3.CircularProgressIndicator(
                Modifier.padding(start = 14.dp, top = 14.dp).size(24.dp), strokeWidth = 3.dp, color = Pelage.RouxClair,
            )
        }
    }
}

/** « Écouter ensemble » (4.18.0) : la TV affiche le QR code de sa salle, les téléphones le scannent pour entrer. */
@Composable
private fun TvTogether() {
    val context = LocalContext.current
    val room by app.mikeneko.data.Together.room.collectAsState()
    val now = room
    TvMenuLine(MkIcons.People, stringResource(if (now == null) R.string.together_title else R.string.together_leave), selected = false) {
        if (now == null) app.mikeneko.data.Together.create(context) else app.mikeneko.data.Together.leave()
    }
    if (now == null) return
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        app.mikeneko.ui.tv.QrCode(app.mikeneko.data.room.RoomCode.link(now.code), Modifier.size(150.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(app.mikeneko.data.room.RoomCode.shown(now.code), color = Pelage.Creme, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            Text(app.mikeneko.ui.components.togetherText(now), color = Pelage.RouxClair, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.together_show), color = Pelage.Gris, fontSize = 12.sp)
        }
    }
}

/** Le volume de l'appareil qui joue : ← et → le règlent. */
@Composable
private fun TvVolumeLine(level: Float, onAdjust: (Float) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                val by = when (event.key) {
                    Key.DirectionLeft -> -0.05f
                    Key.DirectionRight -> 0.05f
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) onAdjust(by)
                true
            }
            .focusable()
            .background(if (focused) Pelage.Creme else Color.Transparent, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(MkIcons.Speaker, stringResource(R.string.cast_volume), tint = if (focused) Pelage.Encre else Pelage.Texte, modifier = Modifier.size(20.dp))
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(5.dp)) {
            val round = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            drawRoundRect(if (focused) Pelage.Encre.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.18f), cornerRadius = round)
            drawRoundRect(Pelage.Roux, size = size.copy(width = size.width * level.coerceIn(0f, 1f)), cornerRadius = round)
        }
    }
}

internal const val TV_SEEK_MS = 10_000L
