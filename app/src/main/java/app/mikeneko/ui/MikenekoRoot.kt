package app.mikeneko.ui

import app.mikeneko.BuildConfig
import app.mikeneko.ui.screens.SettingsStart
import app.mikeneko.ui.screens.AccountContent
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.components.DockTab
import app.mikeneko.ui.components.GlassDock

import android.Manifest
import android.content.res.Configuration
import android.os.Build
import android.view.Surface
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.mikeneko.R
import app.mikeneko.data.ChannelItem
import app.mikeneko.data.Comments
import app.mikeneko.data.VideoItem
import app.mikeneko.player.PlayerHolder
import app.mikeneko.settings.AppSettings
import app.mikeneko.update.WhatsNewSheet
import app.mikeneko.ui.components.CommentsPanel
import app.mikeneko.ui.components.DOCK_RAIL_SPACE
import app.mikeneko.ui.components.FloatingDock
import app.mikeneko.ui.components.FloatingMiniPip
import app.mikeneko.ui.components.PlayerSettingsSheet
import app.mikeneko.ui.components.PlaylistDrawer
import app.mikeneko.ui.components.RotationMorph
import app.mikeneko.ui.components.UpdatePill
import app.mikeneko.ui.components.VideoMenu
import app.mikeneko.ui.components.VideoMenuSheet
import app.mikeneko.ui.components.VideoMorph
import app.mikeneko.ui.components.VideoMorphLayer
import app.mikeneko.ui.components.VideoSurface
import app.mikeneko.ui.components.rememberPipPlacement
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.screens.ChannelContent
import app.mikeneko.ui.screens.ChannelOverlay
import app.mikeneko.ui.screens.ChannelPlaylist
import app.mikeneko.ui.screens.ChannelSearch
import app.mikeneko.ui.screens.FullscreenPlayer
import app.mikeneko.ui.screens.HomeContent
import app.mikeneko.ui.screens.HomeOverlay
import app.mikeneko.ui.screens.HomeState
import app.mikeneko.ui.screens.LibraryContent
import app.mikeneko.ui.screens.LibraryOverlay
import app.mikeneko.ui.screens.LibraryPage
import app.mikeneko.ui.screens.LibraryState
import app.mikeneko.ui.screens.MusicContent
import app.mikeneko.ui.screens.MusicDockWindow
import app.mikeneko.ui.screens.MusicOverlay
import app.mikeneko.ui.screens.MusicPage
import app.mikeneko.ui.screens.MusicPlayerSheets
import app.mikeneko.ui.screens.MusicSheet
import app.mikeneko.ui.screens.MusicSheetHost
import app.mikeneko.ui.screens.MusicState
import app.mikeneko.ui.screens.PlayerContent
import app.mikeneko.ui.screens.SettingsContent
import app.mikeneko.ui.screens.Shorts
import app.mikeneko.ui.screens.ShortsPlayer
import app.mikeneko.ui.screens.ShortsTab
import app.mikeneko.ui.screens.SleepReminder
import app.mikeneko.ui.screens.SubscriptionsContent
import app.mikeneko.ui.screens.onUserScroll
import app.mikeneko.ui.screens.rememberMusicPlayerState
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.statusBarSpace
import app.mikeneko.update.AppUpdates
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Structure de chaque écran :
 *  1. le contenu qui défile, enregistré comme « backdrop » ;
 *  2. par-dessus, ce qui est en verre (header, dock, mini-lecteur), qui réfracte le contenu.
 */
@Composable
fun MikenekoRoot(
    inPip: Boolean,
    links: StateFlow<String?>,
    onLinkHandled: () -> Unit,
    /** Renvoie vrai si l'écran va tourner pour ça (bouton plein écran). */
    onFullscreenChanged: (enabled: Boolean, fromRotation: Boolean) -> Boolean,
    /** Sur l'écran d'une vidéo : Android ne doit pas animer la rotation (c'est la vidéo seule qui tourne). */
    onVideoScreen: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var route by rememberSaveable { mutableStateOf(HOME) }
    var beforePlayer by rememberSaveable { mutableStateOf(HOME) }
    /** L'onglet d'où on est entré dans les Shorts : le bouton retour y ramène (2.21.0). */
    var beforeShorts by rememberSaveable { mutableStateOf(HOME) }
    var dockVisible by remember { mutableStateOf(true) }
    val keyboard = LocalSoftwareKeyboardController.current
    /** La chaîne ouverte depuis l'onglet Abonnements (null = la liste). */
    var subsChannel by remember { mutableStateOf<ChannelItem?>(null) }
    var subsReset by remember { mutableIntStateOf(0) }
    val library = remember { LibraryState() }
    var fullscreen by remember { mutableStateOf(false) }
    var downloadLink by remember { mutableStateOf("") }
    /** Le dock musique et sa fenêtre en verre (ouverte en tirant le dock vers le haut). */
    val music = rememberMusicPlayerState()
    val home = remember { HomeState() }
    val musicPages = remember { MusicState(context) }
    val pipPlacement = rememberPipPlacement() // le mini-lecteur garde sa place d'un écran à l'autre
    val backdrop = rememberBackdrop()
    val now by PlayerHolder.nowPlaying.collectAsState()
    val link by links.collectAsState()

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun go(target: Route) {
        route = target
        dockVisible = true
    }

    /**
     * Un onglet du dock touché : Accueil ramène au fil « Pour toi » (hors recherche, ou en haut s'il
     * y est déjà), Abonnements à la liste de toutes les chaînes, Musique et Bibliothèque à leur accueil.
     */
    fun selectTab(target: Route) {
        when (target) {
            Route.Accueil -> if (!home.showFeed() && route == Route.Accueil) home.scrollToTop++
            Route.Abonnements -> {
                subsChannel = null
                subsReset++
            }
            Route.Bibliotheque -> library.page = null
            Route.Shorts -> if (route != Route.Shorts && route != Route.Lecteur && route != Route.Reglages) beforeShorts = route
            // Musique : retour à son accueil (pages d'artiste / d'album / de playlist et recherche fermées)
            Route.Musique -> {
                musicPages.pages.clear()
                if (musicPages.searching) musicPages.closeSearch()
            }
            else -> Unit
        }
        go(target)
    }

    /**
     * MikeTune (4.0.0) : l'onglet du dock qui correspond à l'écran. Recherche et Bibliothèque sont des
     * états de la Musique (la recherche ouverte, la page Bibliothèque au fond de la pile).
     */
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

    fun openVideo(url: String, startAtMs: Long = 0L) {
        if (route != Route.Lecteur) beforePlayer = route
        route = Route.Lecteur
        // Un short s'ouvre dans le lecteur Shorts (plein écran, en boucle, glisser pour le suivant)
        val short = Shorts.start(url)
        scope.launch {
            runCatching { PlayerHolder.play(context, url, audioOnly = false, startAtMs = startAtMs, short = short) }
                .onFailure { toast(context.getString(R.string.error_play_video, it.message.orEmpty())) }
        }
    }

    // Une vidéo ouverte dans le lecteur s'avère être un short une fois chargée (sa liste ne le disait
    // pas : abonnements, « Pour toi »…) : on passe dans le lecteur Shorts
    LaunchedEffect(now?.url, now?.isShort) {
        val playing = now ?: return@LaunchedEffect
        if (route == Route.Lecteur && playing.isShort && !fullscreen) {
            Shorts.adopt(playing)
            PlayerHolder.becomeShort()
        }
    }

    /** Quitter les Shorts : la lecture s'arrête (pas de mini-lecteur pour un short) et on revient d'où on venait. */
    fun closeShorts() {
        Shorts.end()
        Comments.open.value = false
        PlayerHolder.stop()
        route = beforePlayer
    }

    // L'onglet Shorts (2.20.0) : en le quittant, la lecture s'arrête (pas de mini-lecteur pour un short).
    // Et si « Pas de shorts » est mis alors qu'on y était resté, retour à l'accueil.
    val hideShorts by AppSettings.hideShorts.collectAsState()
    LaunchedEffect(route, hideShorts) {
        if (route == Route.Shorts && hideShorts) route = Route.Accueil
        if (route != Route.Shorts && Shorts.session?.tab == true) {
            Shorts.end()
            Comments.open.value = false
            PlayerHolder.stop()
        }
    }

    /** Depuis un short : sa chaîne s'ouvre (là où on était : abonnements ou accueil). */
    fun openChannelFromShorts(channel: ChannelItem) {
        if (Shorts.session?.tab == true) {
            home.channel = channel
            route = Route.Accueil
            return
        }
        val back = beforePlayer
        closeShorts()
        if (back == Route.Abonnements) {
            subsChannel = channel
        } else {
            home.channel = channel
            route = Route.Accueil
        }
    }

    /** Retour à l'écran d'avant : la vidéo rétrécit jusqu'au mini-lecteur. */
    fun minimizePlayer() {
        // Après un glissé, la page est déjà visible sous le lecteur : pas de fondu (elle clignoterait)
        if (now?.audioOnly == false) VideoMorph.start(VideoMorph.playerBounds, toMini = true, fadePage = VideoMorph.pull == 0f)
        route = beforePlayer
    }

    /** Depuis le lecteur : la vidéo passe en mini-lecteur et la page de sa chaîne s'ouvre. */
    fun openChannelFromPlayer(channel: ChannelItem) {
        val back = beforePlayer
        minimizePlayer()
        if (back == Route.Abonnements) {
            subsChannel = channel
        } else {
            home.channel = channel
            route = Route.Accueil
        }
    }

    fun toggleFullscreen() {
        val target = !fullscreen
        val rotates = onFullscreenChanged(target, false)
        // L'écran va tourner (paysage forcé / portrait) : le plein écran s'affiche ou se retire avec
        // la rotation (voir plus bas), pour ne jamais montrer un écran dans le mauvais sens. Au cas
        // où l'écran ne tournerait pas, on bascule quand même au bout d'une seconde. Sinon (téléphone
        // tenu en paysage, 2.0.0) : tout de suite, et on reste en paysage (page lecteur en paysage).
        if (!rotates) {
            // Téléphone en paysage : pas de rotation, donc un zoom entre la page et le plein écran
            if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && route == Route.Lecteur) RotationMorph.startZoom(toFullscreen = target)
            fullscreen = target
            return
        }
        scope.launch {
            delay(1_000)
            if (fullscreen != target) fullscreen = target
        }
    }

    // Tourner le téléphone sur une vidéo = plein écran ; revenir en portrait = on en sort.
    // (Après le bouton, l'orientation est forcée : la config ne change qu'une fois le téléphone tourné.)
    val orientation = LocalConfiguration.current.orientation
    // Paysage : le dock devient une colonne à droite (3.2.1 ; avant, à gauche), le contenu s'arrête avant elle
    val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
    val railShown = landscape && route != Route.Lecteur && route != Route.Reglages && route != Route.Shorts
    val layoutDirection = LocalLayoutDirection.current
    val safeSides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val contentInset = if (railShown) {
        Modifier.padding(start = safeSides.calculateStartPadding(layoutDirection), end = safeSides.calculateEndPadding(layoutDirection) + DOCK_RAIL_SPACE)
    } else {
        Modifier
    }
    // Décidé pendant la composition, dans la même image que la rotation (avec la rotation non animée
    // d'Android sur le lecteur, une image du lecteur portrait étiré en paysage se verrait sinon).
    // Seulement quand l'orientation change : le bouton plein écran, lui, bascule avant la rotation.
    val videoScreen = route == Route.Lecteur && now?.audioOnly == false && Shorts.session == null // pas de plein écran pour un short
    val rotationNow = LocalView.current.display?.rotation ?: Surface.ROTATION_0
    val turn = remember { intArrayOf(orientation, rotationNow) }
    var announce by remember { mutableStateOf<Boolean?>(null) }
    if (turn[0] != orientation) {
        val landscapeNow = orientation == Configuration.ORIENTATION_LANDSCAPE
        val wasFullscreen = fullscreen
        if (landscapeNow && !fullscreen && videoScreen) {
            fullscreen = true
            announce = true
        } else if (!landscapeNow && fullscreen) {
            fullscreen = false
            announce = false
        }
        // Seule la vidéo tourne (voir RotationMorph), quand on entre ou sort du plein écran ; entre les
        // pages portrait et paysage du lecteur, c'est la rotation habituelle d'Android
        if (wasFullscreen != fullscreen) RotationMorph.start(turn[1] * 90, rotationNow * 90, toFullscreen = fullscreen)
        turn[0] = orientation
    }
    turn[1] = rotationNow
    SideEffect {
        announce?.let {
            announce = null
            onFullscreenChanged(it, true)
        }
    }
    LaunchedEffect(RotationMorph.token) { RotationMorph.animate() }
    // Pas d'animation d'Android quand la rotation fait entrer ou sortir du plein écran (portrait ↔ plein
    // écran) ; la page lecteur en paysage, elle, tourne normalement vers le portrait
    val videoRotation = fullscreen || (videoScreen && orientation != Configuration.ORIENTATION_LANDSCAPE)
    LaunchedEffect(videoRotation) { onVideoScreen(videoRotation) }

    LaunchedEffect(link) {
        link?.let {
            if (BuildConfig.MUSIC) {
                // MikeTune (4.0.0) : un lien se joue en morceau, la fenêtre de la musique s'ouvre
                route = Route.Musique
                PlayerHolder.launchPlayback(onError = { e -> toast(context.getString(R.string.error_play_video, e.message.orEmpty())) }) {
                    PlayerHolder.play(context, it, audioOnly = true)
                }
                music.expand()
            } else {
                openVideo(it)
            }
            onLinkHandled()
        }
    }

    // Le menu de réglages appartient à l'écran du lecteur : on le ferme en changeant d'écran
    LaunchedEffect(route) {
        PlayerHolder.settingsPage.value = null
        Comments.open.value = false
        MusicSheet.open.value = null
        VideoMenu.target.value = null
        music.collapse() // changer d'onglet referme la fenêtre de la musique
    }

    LaunchedEffect(Unit) {
        // Le passage sauté dit ce qu'il était (3.2.0 : avant, toujours « Sponsor », même pour une intro)
        PlayerHolder.skipped.collect { category ->
            toast(
                context.getString(
                    when (category) {
                        "selfpromo" -> R.string.sponsor_skipped_selfpromo
                        "interaction" -> R.string.sponsor_skipped_interaction
                        "intro" -> R.string.sponsor_skipped_intro
                        "outro" -> R.string.sponsor_skipped_outro
                        "preview" -> R.string.sponsor_skipped_preview
                        "music_offtopic" -> R.string.sponsor_skipped_music_offtopic
                        "filler" -> R.string.sponsor_skipped_filler
                        else -> R.string.sponsor_skipped
                    },
                ),
            )
        }
    }

    // Mises à jour depuis GitHub : vérifiées par MainActivity.onStart (toutes les 4 h au plus) ; une
    // nouvelle version se télécharge en fond et s'installe toute seule quand on quitte l'appli (voir
    // AppUpdates). Quand elle est téléchargée, une pilule « Mettre à jour » apparaît en haut : UpdatePill, plus bas

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < 33) return@LaunchedEffect
        // Pas par-dessus le tuto (2.26.0) : on attend qu'il soit fermé
        app.mikeneko.update.Tutorial.check(context)
        app.mikeneko.update.Tutorial.open.first { !it }
        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Avant les « return » ci-dessous : le minuteur survit au plein écran et au PiP
    val sleepReminder by AppSettings.sleepReminder.collectAsState()
    val sleepMinutes by AppSettings.sleepMinutes.collectAsState()
    if (sleepReminder) SleepReminder(suppressed = inPip, firstAfterMinutes = sleepMinutes)

    // Vrai PiP système (on a quitté l'app pendant une vidéo) : juste la vidéo
    if (inPip) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { VideoSurface(Modifier.fillMaxSize()) }
        return
    }

    // Plein écran : la vidéo et ses commandes classiques
    if (fullscreen) {
        BackHandler { toggleFullscreen() }
        FullscreenPlayer(onExit = ::toggleFullscreen)
        return
    }

    BackHandler(enabled = route != HOME) {
        if (route == Route.Lecteur) {
            if (Shorts.session != null) closeShorts() else minimizePlayer()
        } else if (route == Route.Shorts) {
            go(beforeShorts)
        } else if (route == Route.Reglages && BuildConfig.MUSIC) {
            go(Route.Compte) // MikeTune : les réglages s'ouvrent depuis le Compte
        } else {
            route = HOME
        }
    }
    // Sur l'accueil : d'abord fermer la recherche / revenir à « Pour toi » / remonter, puis quitter
    BackHandler(enabled = route == Route.Accueil && home.canGoBack) { home.goBack() }
    // Sur la Musique : d'abord fermer la page ouverte (album, playlist…) ou la recherche
    BackHandler(enabled = route == Route.Musique && musicPages.canGoBack) { musicPages.goBack() }
    // Sur les abonnements : d'abord refermer la page de chaîne ouverte
    BackHandler(enabled = route == Route.Abonnements && subsChannel != null) { subsChannel = null }
    // Dans la Bibliothèque : d'abord revenir à son accueil
    BackHandler(enabled = BuildConfig.VIDEO && route == Route.Bibliotheque && library.page != null) { library.page = null } // MikeTune : des téléchargements, retour direct à la musique
    // Une playlist ouverte dans une page de chaîne : le retour la referme d'abord
    val channelPlaylist by ChannelPlaylist.open.collectAsState()
    BackHandler(enabled = channelPlaylist != null && route != Route.Lecteur) { ChannelPlaylist.open.value = null }
    // La recherche dans une chaîne se ferme avant la chaîne (une playlist ouverte, elle, passe avant)
    val channelSearch by ChannelSearch.query.collectAsState()
    BackHandler(enabled = channelSearch != null && channelPlaylist == null && route != Route.Lecteur) { ChannelSearch.close() }

    // Une vidéo avait mis la musique de côté : au retour dans Musique, elle revient en pause là où
    // elle en était, seulement s'il n'y a plus de vidéo dans le lecteur (sinon la pilule montre le
    // morceau, et ▶ ou la fenêtre le remettent : pas de rechargement à chaque changement d'onglet)
    val parkedMusic by PlayerHolder.parkedMusic.collectAsState()
    val anyPlaying by PlayerHolder.isPlaying.collectAsState()
    val videoLoaded = now?.audioOnly == false
    LaunchedEffect(route, parkedMusic, videoLoaded) {
        if (route == Route.Musique && parkedMusic != null && !videoLoaded) {
            PlayerHolder.launchPlayback { PlayerHolder.restoreParkedMusic(context) }
        }
    }

    // Le mini-lecteur vidéo n'est pas dans Musique (1.19.6) : en y entrant, la vidéo se met en pause
    // et se cache ; en ressortant, elle revient en pause là où elle en était (rechargée seulement si
    // un morceau l'a remplacée, et pas tant qu'une musique joue : on ne la coupe pas)
    val parkedVideo by PlayerHolder.parkedVideo.collectAsState()
    LaunchedEffect(route) {
        if (route == Route.Musique) PlayerHolder.parkVideo()
    }
    LaunchedEffect(route, parkedVideo, anyPlaying) {
        if (route != Route.Musique && route != Route.Lecteur && route != Route.Shorts && parkedVideo != null && !(anyPlaying && now?.audioOnly == true)) {
            PlayerHolder.launchPlayback { PlayerHolder.restoreParkedVideo(context) }
        }
    }

    // Changement d'onglet : le nouvel écran arrive en glissant un peu dans le sens du dock, avec un
    // petit rebond, et apparaît en fondu (l'ancien disparaît tout de suite : un seul écran à la fois,
    // ça reste fluide). Pas vers / depuis le lecteur : là, c'est la vidéo qui vole (VideoMorph).
    val lastRoute = remember { arrayOf(route) }
    val fromRoute = lastRoute[0]
    val animateEnter = fromRoute != route && fromRoute != Route.Lecteur && route != Route.Lecteur
    val enter = remember(route) { Animatable(if (animateEnter) 0f else 1f) }
    val enterDirection = remember(route) { if (route.ordinal >= fromRoute.ordinal) 1f else -1f }
    SideEffect { lastRoute[0] = route }
    LaunchedEffect(enter) { enter.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 340f)) }
    val enterLayer = Modifier.graphicsLayer {
        val p = enter.value
        translationX = (1f - p) * enterDirection * 56.dp.toPx()
        val grow = 0.965f + 0.035f * p
        scaleX = grow
        scaleY = grow
        alpha = (p * 1.7f).coerceIn(0f, 1f)
    }

    Box(Modifier.fillMaxSize().background(Pelage.Nuit)) {
        // Le fond est DANS la source : le verre recouvre alors vraiment ce qui est derrière
        // (sinon le contenu net transparaît sous le verre, en double ou à travers le flou)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = VideoMorph.pageAlpha() } // fondu pendant le morph de la vidéo
                .backdropSource(backdrop)
                .background(Pelage.Nuit),
        ) {
            // Glisser la vidéo vers le mini-lecteur (3.7.0) : l'écran d'avant est déjà là, sous le lecteur, et
            // c'est le même emplacement qu'après la réduction (il n'est pas refait au lâcher). Pas les Shorts
            // (leur écran lance une lecture).
            // (seulement « tiré ou pas » : la racine ne se recompose pas à chaque image du glissé)
            val pulled by remember { androidx.compose.runtime.derivedStateOf { VideoMorph.pull != 0f } } // != 0 : aussi pendant le rebond du retour
            val peek = route == Route.Lecteur && Shorts.session == null && pulled && beforePlayer != Route.Shorts
            val base = if (route != Route.Lecteur) route else if (peek) beforePlayer else null
            val screen: @Composable (Route) -> Unit = { shown ->
                when (shown) {
                    // Faire défiler la page range les suggestions de recherche et le clavier
                    Route.Accueil -> Box(Modifier.fillMaxSize().onUserScroll({ home.suggesting }) { home.dismissSuggestions(); keyboard?.hide() }) {
                        HomeContent(home, onOpen = { openVideo(it.url) })
                    }
                    // Une chaîne ouverte depuis les abonnements (par-dessus la liste)
                    Route.Abonnements -> subsChannel?.let { ChannelContent(it, onOpen = { video -> openVideo(video.url) }) }
                        ?: SubscriptionsContent(onOpen = { openVideo(it.url) }, onOpenChannel = { subsChannel = it }, onOpenSettings = { go(Route.Reglages) }, reset = subsReset)
                    Route.Musique -> Box(Modifier.fillMaxSize().onUserScroll({ musicPages.suggesting }) { musicPages.dismissSuggestions(); keyboard?.hide() }) { MusicContent(musicPages, onPlayStations = { list, index ->
                        PlayerHolder.launchPlayback(onError = { toast(context.getString(R.string.error_play_radio, it.message.orEmpty())) }) {
                            PlayerHolder.playQueue(context, list, index)
                        }
                        music.expand() // une station touchée : la fenêtre s'ouvre
                    }) }
                    Route.Bibliotheque -> LibraryContent(library, downloadLink, onOpen = { openVideo(it.url) })
                    Route.Shorts -> ShortsTab(onClose = { go(beforeShorts) }, onOpenChannel = ::openChannelFromShorts)
                    Route.Reglages -> SettingsContent(onBack = { go(if (BuildConfig.MUSIC) Route.Compte else HOME) })
                    Route.Compte -> AccountContent(onOpenSettings = {
                        SettingsStart.tab.value = it
                        go(Route.Reglages)
                    })
                    Route.Lecteur -> if (Shorts.session != null) {
                        ShortsPlayer(onClose = ::closeShorts, onOpenChannel = ::openChannelFromShorts)
                    } else PlayerContent(
                        onOpenChannel = ::openChannelFromPlayer,
                        onMinimize = ::minimizePlayer,
                        onDownload = { downloadLink = it; library.page = LibraryPage.Downloads; go(Route.Bibliotheque) },
                        // MikeTube (4.0.0) : pas de radio, c'est MikeTune qui fait la musique
                        onRadio = if (BuildConfig.MUSIC) fun() {
                            // La radio de cette vidéo seule : pas de « suivant » vers d'anciennes stations
                            // (un morceau, pas un direct : son mix enchaîne ensuite)
                            now?.let {
                                val item = VideoItem(it.url, it.title, it.channel, it.thumbnail, isLive = it.live)
                                PlayerHolder.launchPlayback(onError = { e -> toast(context.getString(R.string.error_play_radio, e.message.orEmpty())) }) {
                                    PlayerHolder.playQueue(context, listOf(item), 0, mix = !item.isLive)
                                }
                            }
                            go(Route.Musique)
                        } else null,
                        onFullscreen = ::toggleFullscreen,
                        onOpen = { openVideo(it.url) },
                    )
                }
            }
            Box(Modifier.fillMaxSize().then(contentInset).then(enterLayer)) {
                if (base != null) androidx.compose.runtime.key(base) { screen(base) }
                if (route == Route.Lecteur) screen(Route.Lecteur)
            }
        }

        // Le header en verre arrive avec son écran
        Box(Modifier.fillMaxSize().then(contentInset).then(enterLayer)) {
            when (route) {
                Route.Accueil -> HomeOverlay(home, backdrop, onSettings = { go(Route.Reglages) })
                Route.Musique -> MusicOverlay(state = musicPages, backdrop = backdrop)
                Route.Abonnements -> subsChannel?.let { ChannelOverlay(it, backdrop, onBack = { subsChannel = null }) }
                Route.Bibliotheque -> LibraryOverlay(library, backdrop)
                Route.Shorts -> CommentsPanel(backdrop)
                Route.Lecteur -> if (Shorts.session != null) {
                    CommentsPanel(backdrop)
                } else {
                    // (les commentaires sont dans la page du lecteur : CommentsCard)
                    PlaylistDrawer(backdrop, onOpen = { openVideo(it.url) }) // playlist et suggestions
                    PlayerSettingsSheet(backdrop)
                }
                else -> Unit
            }
        }

        // Le dock musique ne vit que dans l'onglet Musique (la musique continue ailleurs, sans lui).
        // On le tire vers le haut (ou on le touche) : il s'étire en fenêtre, sans changer d'onglet
        // (MikeTune, 4.0.0 : aussi sur le Compte, la pilule au-dessus du dock comme sur la musique)
        val showMusic = route == Route.Musique || (BuildConfig.MUSIC && route == Route.Compte)
        // Le dock principal : partout sauf sur le lecteur et les réglages
        // (ni dans les Shorts, 2.21.0 : plein écran, avec un bouton retour en haut à gauche)
        // (MikeTune, 4.0.0 : son propre dock, Accueil / Recherche / Bibliothèque / Compte, voir TuneTab)
        val showDock = route != Route.Lecteur && route != Route.Reglages && route != Route.Shorts
        LaunchedEffect(showMusic) { if (!showMusic) music.collapse() }
        if (showMusic) {
            MusicDockWindow(
                music,
                backdrop,
                onDownload = { downloadLink = it; library.page = LibraryPage.Downloads; go(Route.Bibliotheque) },
                // Depuis le lecteur : la page de l'artiste / de l'album s'ouvre dans Musique, la fenêtre se rabat
                onOpenArtist = { musicPages.pages.add(MusicPage.Artist(it)); music.collapse() },
                onOpenAlbum = { musicPages.pages.add(MusicPage.Album(it)); music.collapse() },
            )
        }

        if (showDock) {
            if (landscape) {
                // Centré sur l'écran ; barre d'état affichée : centré entre elle et le bas de l'écran
                // (il était rogné par sa bande noire, 2.6.2 ; trop haut sans elle, 2.6.5)
                val statusShown = !AppSettings.hideStatusBar.collectAsState().value && Shorts.session == null
                val statusTop = with(LocalDensity.current) { WindowInsets.statusBarSpace.getTop(this).toDp() }
                val railTop by animateDpAsState(if (statusShown) statusTop else 0.dp, label = "rail")
                if (BuildConfig.MUSIC) GlassDock(
                    backdrop, TUNE_TABS, tuneTab(), dockVisible,
                    Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Bottom))
                        .padding(end = 12.dp, top = railTop + 12.dp, bottom = 12.dp),
                    vertical = true,
                    onSelect = ::selectTuneTab,
                ) else FloatingDock(
                    backdrop = backdrop,
                    current = route,
                    visible = dockVisible,
                    // 3.7.0 : une marge en haut et en bas (et la barre de navigation) : avec l'onglet Shorts (5 onglets),
                    // la colonne était plus haute que l'écran et touchait ses bords ; ses onglets se resserrent
                    modifier = Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Bottom))
                        .padding(end = 12.dp, top = railTop + 12.dp, bottom = 12.dp),
                    vertical = true,
                    onSelect = ::selectTab,
                )
            } else {
                if (BuildConfig.MUSIC) GlassDock(
                    backdrop, TUNE_TABS, tuneTab(), dockVisible,
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                    onSelect = ::selectTuneTab,
                ) else FloatingDock(
                    backdrop = backdrop,
                    current = route,
                    visible = dockVisible,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                    onSelect = ::selectTab,
                )
            }
        }

        val pipBottom by animateDpAsState(if (dockVisible && !landscape) 106.dp else 28.dp, label = "pip") // au-dessus du dock
        if (now?.audioOnly == false && route != Route.Lecteur && route != Route.Musique && route != Route.Shorts) { // pas dans Musique ni Shorts
            FloatingMiniPip(
                placement = pipPlacement,
                bottomMargin = pipBottom,
                onExpand = {
                    VideoMorph.start(VideoMorph.miniBounds, toMini = false) // le mini-lecteur grandit
                    beforePlayer = route
                    route = Route.Lecteur
                },
                onClose = { PlayerHolder.stop() },
            )
        }

        // Barre d'état affichée (réglage « masquée » coupé) : une bande noire derrière elle, exprès,
        // pour que l'heure et les icônes se lisent et que rien ne défile dessous (coins arrondis inversés)
        val hideStatusBar by AppSettings.hideStatusBar.collectAsState()
        if (!hideStatusBar && Shorts.session == null) StatusBarBand(Modifier.align(Alignment.TopCenter))

        // Le morph mini-lecteur ↔ grand lecteur, au-dessus de tout
        VideoMorphLayer()

        // Une mise à jour téléchargée : « Mettre à jour » tout de suite (pas sur l'écran du lecteur)
        if (route != Route.Lecteur) {
            UpdatePill(
                backdrop,
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp),
            )
        }

        // Les panneaux de la musique (file, paroles, minuteur) et le menu ⋮ des morceaux :
        // après le dock, pour passer au-dessus
        if (showMusic) MusicPlayerSheets(music, backdrop)
        if (route == Route.Musique || music.open) {
            MusicSheetHost(backdrop, anchor = music.lyricsAnchor.takeIf { music.open }, onPlaylistDeleted = { id -> musicPages.pages.removeAll { it == MusicPage.MyPlaylist(id) } })
        }

        // Menu ⋮ des vidéos (accueil, chaînes, Bibliothèque, lecteur) et sa barre « Annuler » : après le
        // mini-lecteur, pour passer au-dessus (sinon il peut cacher le bouton « Annuler »)
        if (route != Route.Musique && route != Route.Reglages) {
            VideoMenuSheet(
                backdrop,
                onDownload = { downloadLink = it; library.page = LibraryPage.Downloads; go(Route.Bibliotheque) },
                bottomSpace = if (dockVisible) 100.dp else 20.dp,
            )
        }

        // « Quoi de neuf » après une mise à jour (2.7.0), au-dessus de tout, une fois par version
        WhatsNewSheet(backdrop)
        // Le tuto (2.26.0) : premier lancement ou données effacées, au-dessus de tout
        app.mikeneko.update.TutorialSheet(onImport = {
            app.mikeneko.ui.screens.SettingsStart.tab.value = app.mikeneko.ui.screens.SettingsTab.Sync
            go(Route.Reglages)
        })
    }
}

/** Les onglets du dock de MikeTune (4.0.0), dans l'ordre. */
private enum class TuneTab { Home, Search, Library, Account }

private val TUNE_TABS = listOf(
    DockTab(R.string.tab_home, MkIcons.Home),
    DockTab(R.string.tab_search, MkIcons.Search),
    DockTab(R.string.tab_library, MkIcons.Library),
    DockTab(R.string.tab_account, MkIcons.Person),
)

/** L'écran d'accueil : la musique dans MikeTune, l'accueil des vidéos dans MikeTube (4.0.0). */
private val HOME = if (BuildConfig.MUSIC) Route.Musique else Route.Accueil

/** Rayon des coins arrondis inversés sous la bande noire de la barre d'état. */
private val STATUS_BAND_CORNER = 34.dp

/**
 * La bande noire derrière la barre d'état, avec des coins arrondis inversés : le noir descend en
 * quart de cercle sur les deux bords, comme si l'écran de l'appli avait des coins arrondis en haut.
 */
@Composable
private fun StatusBarBand(modifier: Modifier) {
    val density = LocalDensity.current
    val bar = WindowInsets.statusBarSpace.getTop(density).toFloat()
    val corner = with(density) { STATUS_BAND_CORNER.toPx() }
    Canvas(modifier.fillMaxWidth().height(with(density) { (bar + corner).toDp() })) {
        val band = Path().apply { addRect(Rect(0f, 0f, size.width, bar + corner)) }
        val content = Path().apply {
            addRoundRect(RoundRect(Rect(0f, bar, size.width, bar + 2 * corner), topLeft = CornerRadius(corner), topRight = CornerRadius(corner)))
        }
        drawPath(Path.combine(PathOperation.Difference, band, content), Color.Black)
    }
}
