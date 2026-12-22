package app.mikeneko.ui.tv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.LocalSync
import app.mikeneko.data.VideoItem
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.VideoSurface
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.SettingsContent
import app.mikeneko.ui.screens.LocalTv
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Les rubriques de la barre latérale de la TV. */
enum class TvTab(val icon: ImageVector, @StringRes val label: Int) {
    Search(MkIcons.Search, R.string.tab_search),
    Home(MkIcons.Home, R.string.tab_home),
    Subscriptions(MkIcons.Subscriptions, R.string.tv_subscriptions),
    Library(MkIcons.Library, R.string.library_title),
    Account(MkIcons.Person, R.string.tab_account),
    Settings(MkIcons.Settings, R.string.settings),
}

/**
 * La racine de MikeTube sur TV : la barre latérale à gauche (elle s'ouvre quand elle a le focus, la
 * rubrique sous le focus s'affiche), l'écran à droite, et le lecteur en plein écran par-dessus.
 * Les écrans restent en place sous le lecteur : en le quittant, le focus retrouve la vidéo d'où on
 * venait.
 */
@Composable
fun TvRoot(inPip: Boolean, links: StateFlow<String?>, onLinkHandled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(TvTab.Home) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var railFocused by remember { mutableStateOf(false) }
    val browse = remember { FocusRequester() }
    val tabFocus = remember { TvTab.entries.associateWith { FocusRequester() } }
    val content = remember { FocusRequester() }
    /** Les pages ouvertes par-dessus l'écran (recherche, chaîne…), la dernière devant ; Retour la ferme. */
    val pages = remember { mutableStateListOf<TvPage>() }
    var pageCount by remember { mutableStateOf(0L) }
    fun push(page: (Long) -> TvPage) = pages.add(page(pageCount++))
    /** La chaîne ouverte depuis le lecteur : affichée par-dessus la vidéo, qui continue. */
    var channelOverPlayer by remember { mutableStateOf<TvChannelRef?>(null) }
    /** L'onglet Recherche, tel que l'accueil l'ouvre (sa barre : le clavier ; son micro : ce qui a été dit). */
    var searchStart by remember { mutableStateOf(TvSearchStart(null, edit = false, id = 0)) }
    val link by links.collectAsState()

    // Pas d'accueil à attendre ici : le logo de démarrage s'efface tout de suite
    LaunchedEffect(Unit) { app.mikeneko.ui.BootScreen.ready() }

    fun play(url: String, startAtMs: Long = 0L) {
        playerOpen = true
        app.mikeneko.cast.TvReceiver.opening(url) // les téléphones qui commandent la TV suivent
        scope.launch {
            runCatching { PlayerHolder.play(context, url, audioOnly = false, startAtMs = startAtMs) }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    app.mikeneko.cast.TvReceiver.failed()
                    Toast.makeText(context, context.getString(R.string.error_play_video, it.message.orEmpty()), Toast.LENGTH_SHORT).show()
                }
        }
    }

    /** Une vidéo choisie : celles de la bibliothèque s'enchaînent dans leur liste, les autres sur les suggestions. */
    fun open(video: VideoItem, list: List<VideoItem>) {
        PlayerHolder.videoPlaylist.value = if (tab == TvTab.Library) list else emptyList()
        PlayerHolder.videoPlaylistTitle.value = null
        play(video.url)
    }

    fun closePlayer() {
        PlayerHolder.stop()
        channelOverPlayer = null
        playerOpen = false
    }

    // MikeTube à l'écran : les téléphones du réseau voient cette TV ; derrière une autre appli, plus (4.3.1)
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
        LocalSync.showTv(context, true)
        onStopOrDispose { LocalSync.showTv(context, false) }
    }
    // Les téléphones liés voient cette TV, lui envoient des vidéos et la commandent (TvReceiver)
    LaunchedEffect(Unit) {
        app.mikeneko.cast.TvReceiver.stops.collect { if (playerOpen) closePlayer() }
    }
    LaunchedEffect(Unit) {
        LocalSync.castRequests.collect { request ->
            channelOverPlayer = null
            PlayerHolder.videoPlaylist.value = request.list
            PlayerHolder.videoPlaylistTitle.value = request.listTitle
            play(request.url, request.positionMs)
        }
    }

    LaunchedEffect(link) {
        link?.let {
            PlayerHolder.videoPlaylist.value = emptyList()
            play(it)
            onLinkHandled()
        }
    }

    // Au démarrage, le focus sur la rubrique affichée dans la barre (sinon il irait à la première
    // de la barre) ; le lecteur fermé, il retourne à la vidéo d'où on venait (focusRestorer)
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(playerOpen) {
        if (playerOpen) return@LaunchedEffect
        runCatching { if (started) browse.requestFocus() else tabFocus.getValue(tab).requestFocus() }
        started = true
    }

    // Retour d'une autre fenêtre (la recherche vocale, le clavier…) : le focus revient dans l'écran s'il y était,
    // au lieu de tomber sur la barre latérale
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    var railWhenLeft by remember { mutableStateOf(false) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            railWhenLeft = railFocused
        } else if (started && !playerOpen && !railWhenLeft) {
            kotlinx.coroutines.delay(50)
            runCatching { content.requestFocus() }
        }
    }

    // L'appli quittée pendant une vidéo (image dans l'image) : juste la vidéo
    if (inPip) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { VideoSurface(Modifier.fillMaxSize()) }
        return
    }

    // Retour depuis une page : celle d'en dessous (ou l'écran), sur ce qu'on y avait choisi
    BackHandler(enabled = !playerOpen && pages.isNotEmpty() && !railFocused) {
        pages.removeAt(pages.lastIndex)
        scope.launch {
            kotlinx.coroutines.delay(16)
            runCatching { content.requestFocus() }
        }
    }

    // Retour : depuis un écran, d'abord la barre latérale ; depuis la barre, l'accueil ; puis on quitte
    BackHandler(enabled = !playerOpen && (pages.isEmpty() || railFocused) && (!railFocused || tab != TvTab.Home)) {
        if (!railFocused) {
            runCatching { tabFocus.getValue(tab).requestFocus() }
        } else {
            tab = TvTab.Home
            runCatching { tabFocus.getValue(TvTab.Home).requestFocus() }
        }
    }

    // Le focus bien visible sur tous les boutons ordinaires (Compte, Réglages…)
    // Un bouton qui disparaît sous le focus (se déconnecter, une ligne qui change…) : le focus, perdu, revient dans
    // l'écran, au lieu d'atterrir sur la barre latérale (qui changerait de rubrique)
    var hadFocus by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalIndication provides TvIndication, LocalTv provides true) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Pelage.Nuit)
            .onFocusChanged {
                if (it.hasFocus) {
                    hadFocus = true
                } else if (hadFocus && started) {
                    hadFocus = false
                    scope.launch {
                        kotlinx.coroutines.delay(32)
                        // Toujours perdu (personne d'autre ne l'a repris entre-temps, comme le champ de recherche)
                        if (!playerOpen && !hadFocus) runCatching { content.requestFocus() }
                    }
                }
            }
            .focusGroup(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // Sous le lecteur : invisible, et le focus n'y entre pas
                .graphicsLayer { alpha = if (playerOpen) 0f else 1f }
                .focusRequester(browse)
                .focusProperties { onEnter = { if (playerOpen) cancelFocusChange() } }
                .focusRestorer()
                .focusGroup(),
        ) {
            // La barre à gauche, l'écran à droite : quand elle s'ouvre, l'écran se resserre (il ne passe plus dessous)
            Row(Modifier.fillMaxSize()) {
                Rail(
                    current = tab,
                    focusFor = tabFocus,
                    onFocusInside = { railFocused = it },
                    onSelect = {
                        if (it != tab) pages.clear()
                        tab = it
                    },
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .focusRequester(content)
                        .focusRestorer()
                        .focusGroup(),
                ) {
                    // L'écran reste en place sous la page d'une chaîne (invisible, sans focus) : en revenant, le
                    // focus retrouve la chaîne d'où on venait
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
                                TvTab.Search -> key(searchStart.id) {
                                    TvSearchPage(searchStart.query, searchStart.edit, ::open, onOpenChannel = { ref -> push { TvPage.Channel(ref, it) } })
                                }
                                TvTab.Home -> TvHome(::open, onSearch = { query ->
                                    searchStart = TvSearchStart(query, edit = query == null, id = searchStart.id + 1)
                                    tab = TvTab.Search
                                })
                                TvTab.Subscriptions -> TvSubscriptions(::open, onOpenChannel = { ref -> push { TvPage.Channel(ref, it) } })
                                TvTab.Library -> TvLibrary(::open)
                                TvTab.Account -> TvAccount()
                                TvTab.Settings -> SettingsContent(onBack = { tab = TvTab.Home })
                            }
                        }
                    }
                    // Les pages restent en place sous celle de devant (invisibles, sans focus) : en revenant, le
                    // focus retrouve ce qu'on y avait choisi
                    pages.forEachIndexed { index, page ->
                        key(page.id) {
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
                            ) {
                                when (page) {
                                    is TvPage.Channel -> TvChannel(page.ref, ::open)
                                }
                            }
                            // La page de recherche sans texte met elle-même le focus dans son champ (clavier ouvert)
                            // Le focus doit quitter l'écran d'en dessous (sinon les flèches y bougeraient, invisibles, et la
                            // page semblerait figée) : on réessaie tant que la page n'a rien d'encore prêt à le prendre
                            LaunchedEffect(Unit) {
                                repeat(30) {
                                    kotlinx.coroutines.delay(16)
                                    if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                                }
                            }
                        }
                    }
                }
            }
        }

        if (playerOpen) {
            TvPlayer(
                onExit = ::closePlayer,
                onOpen = { play(it.url) },
                onOpenChannel = { channelOverPlayer = it },
                covered = channelOverPlayer != null,
            )
            // La page de la chaîne par-dessus la vidéo, qui continue derrière ; Retour revient à la vidéo
            channelOverPlayer?.let { ref ->
                key(ref.url) {
                    val first = remember { FocusRequester() }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Pelage.Nuit.copy(alpha = 0.86f))
                            .focusRequester(first)
                            .focusRestorer()
                            .focusGroup(),
                    ) {
                        TvChannel(ref) { video, _ ->
                            channelOverPlayer = null
                            PlayerHolder.videoPlaylist.value = emptyList()
                            play(video.url)
                        }
                    }
                    BackHandler { channelOverPlayer = null }
                    LaunchedEffect(Unit) {
                        repeat(30) {
                            kotlinx.coroutines.delay(16)
                            if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                        }
                    }
                }
            }
        }

        // Un téléphone veut caster pour la première fois : son code, par-dessus tout (la vidéo continue)
        val castPin by LocalSync.castPin.collectAsState()
        castPin?.let { asked ->
            BackHandler { LocalSync.hideCastPin() }
            Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(horizontal = Tv.SAFE_H, vertical = Tv.SAFE_V)
                    .background(Pelage.Coussin, RoundedCornerShape(28.dp))
                    .padding(horizontal = 28.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.tv_cast_code, asked.from), color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(asked.code.chunked(3).joinToString(" "), color = Pelage.RouxClair, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
    }
}

/** Comment s'ouvre l'onglet Recherche : une recherche déjà dite, ou le clavier tout de suite ([edit]). */
data class TvSearchStart(val query: String?, val edit: Boolean, val id: Int)

/** Une page ouverte par-dessus l'écran ([id] : unique, pour garder chacune à sa place). */
sealed interface TvPage {
    val id: Long
    data class Channel(val ref: TvChannelRef, override val id: Long) : TvPage
}

/**
 * La barre latérale : des icônes, qui s'ouvrent sur leurs noms quand le focus y est. Passer sur une
 * rubrique l'affiche ; y revenir depuis l'écran ramène sur la rubrique affichée.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Rail(
    current: TvTab,
    focusFor: Map<TvTab, FocusRequester>,
    onFocusInside: (Boolean) -> Unit,
    onSelect: (TvTab) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (open) RAIL_OPEN else RAIL_COLLAPSED, label = "rail")
    Column(
        Modifier
            .fillMaxHeight()
            .width(width)
            .background(Pelage.Nuit) // opaque ; l'écran à droite se resserre quand elle s'ouvre
            .padding(start = 14.dp, end = 10.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V)
            .onFocusChanged {
                open = it.hasFocus
                onFocusInside(it.hasFocus)
            }
            // Y entrer mène toujours sur la rubrique affichée (un focusRestorer ramenait la dernière rubrique
            // touchée, l'accueil après une recherche lancée depuis lui : la barre y repassait en revenant
            // de la recherche vocale)
            .focusProperties { enter = { focusFor.getValue(current) } }
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        for (tab in TvTab.entries) {
            RailItem(tab, selected = tab == current, open = open, focus = focusFor.getValue(tab), onFocused = { onSelect(tab) })
        }
    }
}

@Composable
private fun RailItem(tab: TvTab, selected: Boolean, open: Boolean, focus: FocusRequester, onFocused: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .height(48.dp)
            .focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onFocused)
            .background(if (focused) Pelage.Creme else Color.Transparent, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = when {
            focused -> Pelage.Encre
            selected -> Pelage.Roux
            else -> Pelage.Gris
        }
        Icon(tab.icon, null, tint = tint, modifier = Modifier.size(24.dp))
        AnimatedVisibility(open, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Row {
                Spacer(Modifier.width(14.dp))
                Text(
                    stringResource(tab.label),
                    color = if (focused) Pelage.Encre else Pelage.Texte,
                    fontSize = 16.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
                Spacer(Modifier.width(10.dp))
            }
        }
    }
}

private val RAIL_COLLAPSED = 76.dp
private val RAIL_OPEN = 240.dp
