package app.mikeneko.ui

import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mikeneko.R
import app.mikeneko.player.PlayerHolder
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.components.DOCK_RAIL_SPACE
import app.mikeneko.ui.components.DockTab
import app.mikeneko.ui.components.GlassCircleButton
import app.mikeneko.ui.components.GlassDock
import app.mikeneko.ui.components.UpdatePill
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.AccountContent
import app.mikeneko.ui.screens.DownloadsContent
import app.mikeneko.ui.screens.MusicContent
import app.mikeneko.ui.screens.MusicDockWindow
import app.mikeneko.ui.screens.WidePlayer
import app.mikeneko.ui.screens.WidePlayerBar
import app.mikeneko.ui.screens.WideSidebar
import app.mikeneko.ui.screens.MusicOverlay
import app.mikeneko.ui.screens.MusicPage
import app.mikeneko.ui.screens.MusicPlayerSheets
import app.mikeneko.ui.screens.MusicSheet
import app.mikeneko.ui.screens.MusicSheetHost
import app.mikeneko.ui.screens.MusicState
import app.mikeneko.ui.screens.SettingsContent
import app.mikeneko.ui.screens.SettingsStart
import app.mikeneko.ui.screens.SettingsTab
import app.mikeneko.ui.screens.SleepReminder
import app.mikeneko.ui.screens.onUserScroll
import app.mikeneko.ui.screens.rememberMusicPlayerState
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.statusBarSpace
import app.mikeneko.update.TutorialSheet
import app.mikeneko.update.WhatsNewSheet
import kotlinx.coroutines.flow.StateFlow

/**
 * La racine de MikeTune (4.0.0) : la musique, le Compte (profil et réglages) et les téléchargements.
 * Structure de chaque écran :
 *  1. le contenu qui défile, enregistré comme « backdrop » ;
 *  2. par-dessus, ce qui est en verre (header, dock, fenêtre de la musique), qui réfracte le contenu.
 */
@Composable
fun MikenekoRoot(
    @Suppress("UNUSED_PARAMETER") inPip: Boolean,
    links: StateFlow<String?>,
    onLinkHandled: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onFullscreenChanged: (enabled: Boolean, fromRotation: Boolean) -> Boolean,
    @Suppress("UNUSED_PARAMETER") onVideoScreen: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var route by rememberSaveable { mutableStateOf(Route.Musique) }
    var dockVisible by remember { mutableStateOf(true) }
    val keyboard = LocalSoftwareKeyboardController.current
    var downloadLink by remember { mutableStateOf("") }
    /** Le dock musique et sa fenêtre en verre (ouverte en tirant le dock vers le haut). */
    val music = rememberMusicPlayerState()
    val musicPages = remember { MusicState(context) }
    val backdrop = rememberBackdrop()
    val link by links.collectAsState()

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun go(target: Route) {
        // 4.2.0 : quitter la Musique (Compte, réglages, téléchargements) referme la recherche : avant, elle
        // restait ouverte avec son texte et ses résultats, et l'onglet Recherche la retrouvait telle quelle
        if (target != Route.Musique && musicPages.searching) musicPages.closeSearch()
        route = target
        dockVisible = true
    }

    /** L'onglet du dock qui correspond à l'écran. Recherche et Bibliothèque sont des états de la Musique. */
    fun tuneTab(): Int = when {
        route == Route.Compte -> TuneTab.Account.ordinal
        route != Route.Musique -> -1
        musicPages.searching && musicPages.pages.isEmpty() -> TuneTab.Search.ordinal
        musicPages.pages.firstOrNull() == MusicPage.Library -> TuneTab.Library.ordinal
        else -> TuneTab.Home.ordinal
    }

    fun selectTuneTab(index: Int) {
        val tab = TuneTab.entries[index]
        if (tab == TuneTab.Account) {
            go(Route.Compte)
            return
        }
        musicPages.pages.clear()
        when (tab) {
            TuneTab.Search -> if (!musicPages.searching) musicPages.openSearch()
            TuneTab.Library -> {
                if (musicPages.searching) musicPages.closeSearch()
                musicPages.open(MusicPage.Library)
            }
            else -> if (musicPages.searching) musicPages.closeSearch()
        }
        go(Route.Musique)
    }

    fun openDownloads(url: String) {
        downloadLink = url
        go(Route.Bibliotheque)
    }

    // Un lien partagé se joue en morceau, la fenêtre de la musique s'ouvre
    LaunchedEffect(link) {
        link?.let {
            route = Route.Musique
            PlayerHolder.launchPlayback(onError = { e -> toast(context.getString(R.string.error_play_video, e.message.orEmpty())) }) {
                PlayerHolder.play(context, it, audioOnly = true)
            }
            music.expand()
            onLinkHandled()
        }
    }

    // Changer d'écran referme les panneaux de la musique et sa fenêtre ; pas à l'ouverture de l'appli (4.16.0) : la
    // fenêtre laissée ouverte, ou ouverte par un lien partagé, y reste
    var shownRoute by remember { mutableStateOf(route) }
    LaunchedEffect(route) {
        MusicSheet.open.value = null
        if (shownRoute != route) music.collapse()
        shownRoute = route
    }

    SkippedToasts()
    AskNotifications()
    app.mikeneko.ui.components.TogetherWindow()

    val sleepReminder by AppSettings.sleepReminder.collectAsState()
    val sleepMinutes by AppSettings.sleepMinutes.collectAsState()
    if (sleepReminder) SleepReminder(firstAfterMinutes = sleepMinutes)

    BackHandler(enabled = route != Route.Musique) {
        route = if (route == Route.Reglages) Route.Compte else Route.Musique // les réglages s'ouvrent depuis le Compte
    }
    // Sur la Musique : d'abord fermer la page ouverte (album, playlist…) ou la recherche
    BackHandler(enabled = route == Route.Musique && musicPages.canGoBack) { musicPages.goBack() }

    // Paysage : le dock devient une colonne à droite, le contenu s'arrête avant elle
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Grand écran (tablette en paysage, ordinateur) : la barre latérale à gauche, toujours là, et la barre de lecture
    val wide = wideLayout(LocalConfiguration.current)
    val showDock = route != Route.Reglages
    val layoutDirection = LocalLayoutDirection.current
    val safeSides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val contentInset = when {
        wide -> Modifier.padding(start = safeSides.calculateStartPadding(layoutDirection) + SIDEBAR_SPACE, end = safeSides.calculateEndPadding(layoutDirection))
        landscape && showDock -> Modifier.padding(start = safeSides.calculateStartPadding(layoutDirection), end = safeSides.calculateEndPadding(layoutDirection) + DOCK_RAIL_SPACE)
        else -> Modifier
    }
    val enterLayer = rememberEnterLayer(route)

    /** Grand écran : une playlist (ou les favoris) touchée dans la barre latérale s'ouvre seule dans la Musique. */
    fun openFromSidebar(page: MusicPage) {
        if (musicPages.searching) musicPages.closeSearch()
        musicPages.pages.clear()
        musicPages.open(page)
        go(Route.Musique)
    }

    CompositionLocalProvider(LocalWideLayout provides wide) {
    Box(Modifier.fillMaxSize().background(Pelage.Nuit)) {
        // Le fond est DANS la source : le verre recouvre alors vraiment ce qui est derrière
        Box(Modifier.fillMaxSize().backdropSource(backdrop).background(Pelage.Nuit)) {
            // Paysage (4.14.0) : le bord de la page se fond dans la nuit, au lieu de s'arrêter net à côté du dock
            val fade = if (landscape && showDock && !wide) Modifier.drawWithContent {
                drawContent()
                val width = 22.dp.toPx()
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Pelage.Nuit), startX = size.width - width, endX = size.width))
            } else Modifier
            Box(Modifier.fillMaxSize().then(contentInset).then(fade).then(enterLayer)) {
                androidx.compose.runtime.key(route) {
                    when (route) {
                        Route.Bibliotheque -> DownloadsContent(downloadLink, top = 72.dp)
                        Route.Reglages -> SettingsContent(onBack = { go(Route.Compte) })
                        Route.Compte -> AccountContent(onOpenSettings = {
                            SettingsStart.tab.value = it
                            go(Route.Reglages)
                        })
                        // Faire défiler la page range les suggestions de recherche et le clavier
                        else -> Box(Modifier.fillMaxSize().onUserScroll({ musicPages.suggesting }) { musicPages.dismissSuggestions(); keyboard?.hide() }) {
                            MusicContent(musicPages, onPlayStations = { list, index ->
                                PlayerHolder.launchPlayback(onError = { toast(context.getString(R.string.error_play_radio, it.message.orEmpty())) }) {
                                    PlayerHolder.playQueue(context, list, index)
                                }
                                music.expand() // une station touchée : la fenêtre s'ouvre
                            })
                        }
                    }
                }
            }
        }

        // Le header en verre arrive avec son écran
        Box(Modifier.fillMaxSize().then(contentInset).then(enterLayer)) {
            when (route) {
                Route.Musique -> MusicOverlay(state = musicPages, backdrop = backdrop)
                Route.Bibliotheque -> Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBarSpace).padding(start = 16.dp, top = 10.dp)) {
                    GlassCircleButton(backdrop, MkIcons.ChevronLeft, stringResource(R.string.back)) { go(Route.Musique) }
                }
                else -> Unit
            }
        }

        // Le dock musique et sa fenêtre : sur la Musique et le Compte (la pilule au-dessus du dock)
        // Grand écran : la barre de lecture partout, et le lecteur ouvert en plein écran (plus bas)
        val showMusic = wide || route == Route.Musique || route == Route.Compte
        val onOpenArtist: (app.mikeneko.data.ChannelItem) -> Unit = { musicPages.pages.add(MusicPage.Artist(it)); music.collapse(); go(Route.Musique) }
        val onOpenAlbum: (app.mikeneko.data.MusicCollection) -> Unit = { musicPages.pages.add(MusicPage.Album(it)); music.collapse(); go(Route.Musique) }
        if (showMusic && !wide) {
            MusicDockWindow(
                music,
                backdrop,
                onDownload = ::openDownloads,
                // Depuis le lecteur : la page de l'artiste / de l'album s'ouvre dans Musique, la fenêtre se rabat
                onOpenArtist = onOpenArtist,
                onOpenAlbum = onOpenAlbum,
            )
        }

        if (wide) {
            val statusTop = with(LocalDensity.current) { WindowInsets.statusBarSpace.getTop(this).toDp() }
            WideSidebar(
                backdrop, TUNE_TABS, tuneTab(),
                page = if (route == Route.Musique && !musicPages.searching) musicPages.pages.singleOrNull() else null,
                onSelect = ::selectTuneTab,
                onOpen = ::openFromSidebar,
                modifier = Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                    .padding(start = 12.dp, top = statusTop + 12.dp, bottom = PLAYER_BAR_HEIGHT + 24.dp),
            )
            WidePlayerBar(
                music, backdrop,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
            WidePlayer(music, onDownload = ::openDownloads, onOpenArtist = onOpenArtist, onOpenAlbum = onOpenAlbum)
        } else if (showDock) {
            // 4.17.0 : le lecteur ouvert prend tout l'écran ; le dock sort par son bord, au rythme de la fenêtre
            val away = Modifier.graphicsLayer {
                val gone = (music.expand.value * 1.5f).coerceIn(0f, 1f) * DOCK_AWAY.toPx()
                if (landscape) translationX = gone else translationY = gone
            }
            if (landscape) {
                // Centré sur l'écran ; barre d'état affichée : centré entre elle et le bas de l'écran
                val statusShown = !AppSettings.hideStatusBar.collectAsState().value
                val statusTop = with(LocalDensity.current) { WindowInsets.statusBarSpace.getTop(this).toDp() }
                val railTop by animateDpAsState(if (statusShown) statusTop else 0.dp, label = "rail")
                GlassDock(
                    backdrop, TUNE_TABS, tuneTab(), dockVisible,
                    Modifier.align(Alignment.CenterEnd).then(away).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Bottom))
                        .padding(end = 12.dp, top = railTop + 12.dp, bottom = 12.dp),
                    vertical = true,
                    onSelect = ::selectTuneTab,
                )
            } else {
                // 4.4.2 : le dock reste là quand le lecteur est ouvert, et il est posé plus bas (marge 20 → 6 dp)
                GlassDock(
                    backdrop, TUNE_TABS, tuneTab(), dockVisible,
                    Modifier.align(Alignment.BottomCenter).then(away).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = app.mikeneko.ui.screens.TAB_DOCK_BOTTOM),
                    onSelect = ::selectTuneTab,
                )
            }
        }

        // Barre d'état affichée (réglage « masquée » coupé) : une bande noire derrière elle (pas sur le lecteur ouvert :
        // il va jusqu'en haut, 4.17.0)
        val hideStatusBar by AppSettings.hideStatusBar.collectAsState()
        if (!hideStatusBar) StatusBarBand(Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = if (wide) 1f else (1f - music.expand.value).coerceIn(0f, 1f) })

        app.mikeneko.ui.components.NearbyVolumePill(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 10.dp))

        // Une mise à jour téléchargée : « Mettre à jour » tout de suite
        UpdatePill(backdrop, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp))

        // Les panneaux de la musique (file, paroles, minuteur) et le menu ⋮ des morceaux : après le dock
        if (showMusic) MusicPlayerSheets(music, backdrop)
        if (route == Route.Musique || music.open) {
            MusicSheetHost(backdrop, anchor = music.lyricsAnchor.takeIf { music.open }, onPlaylistDeleted = { id -> musicPages.pages.removeAll { it == MusicPage.MyPlaylist(id) } })
        }

        // « Quoi de neuf » après une mise à jour, puis le tuto (premier lancement) : au-dessus de tout
        WhatsNewSheet(backdrop)
        TutorialSheet(onImport = {
            SettingsStart.tab.value = SettingsTab.Sync
            go(Route.Reglages)
        })
    }
    }
}

/** De combien le dock s'écarte pour être hors de l'écran, marges comprises. */
private val DOCK_AWAY = 150.dp

/** Les onglets du dock de MikeTune, dans l'ordre. */
private enum class TuneTab { Home, Search, Library, Account }

private val TUNE_TABS = listOf(
    DockTab(R.string.tab_home, MkIcons.Home),
    DockTab(R.string.tab_search, MkIcons.Search),
    DockTab(R.string.tab_library, MkIcons.Library),
    DockTab(R.string.tab_account, MkIcons.Person),
)
