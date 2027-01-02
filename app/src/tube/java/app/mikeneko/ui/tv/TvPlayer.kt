package app.mikeneko.ui.tv

import app.mikeneko.ui.components.commentImageSize
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.core.text.HtmlCompat
import app.mikeneko.data.Comments
import app.mikeneko.data.Feedback
import app.mikeneko.data.Subscription
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.UpNext
import app.mikeneko.data.VideoLibrary
import app.mikeneko.data.channelIdFrom
import app.mikeneko.data.formatAgo
import app.mikeneko.data.formatCount
import app.mikeneko.data.formatViews
import app.mikeneko.data.sameTrack
import app.mikeneko.player.NowPlaying
import coil3.compose.AsyncImage
import java.time.Instant
import androidx.compose.foundation.layout.size
import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatClock
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.VideoSurface
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.data.Chapter
import app.mikeneko.data.at
import app.mikeneko.ui.components.cutAtChapters
import app.mikeneko.ui.screens.PlaybackProgress
import app.mikeneko.ui.screens.rememberPlaybackProgress
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Les panneaux qui s'ouvrent à droite du lecteur. */
private enum class Panel { Description, Chapters, Comments, Settings }

/**
 * Le lecteur de la TV, en plein écran. Commandes cachées : OK = lecture / pause, ← → = reculer /
 * avancer de 10 s, ↑ ↓ = afficher les commandes. Commandes affichées (4.2.0, refait) : le titre en haut à
 * gauche ; en bas le temps et la barre (↑ depuis la barre cache tout), puis la chaîne, la description et
 * l'abonnement à gauche, lecture / pause au centre, j'aime, je n'aime pas, commentaires, à regarder plus tard,
 * sous-titres et réglages à droite ; « À suivre » dépasse dessous et monte quand on y descend.
 * Retour : le panneau ouvert, puis les commandes, puis le lecteur.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TvPlayer(onExit: () -> Unit, onOpen: (VideoItem) -> Unit, onOpenChannel: (TvChannelRef) -> Unit, covered: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by PlayerHolder.nowPlaying.collectAsState()
    val wantsToPlay by PlayerHolder.playRequested.collectAsState()
    val loading by PlayerHolder.loading.collectAsState()
    val buffering by PlayerHolder.buffering.collectAsState()
    val playlist by PlayerHolder.videoPlaylist.collectAsState()
    val progress = rememberPlaybackProgress()
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    /** La barre seule, un instant, après ← → commandes cachées. */
    var peek by remember { mutableIntStateOf(0) }
    var poke by remember { mutableIntStateOf(0) } // chaque touche relance le minuteur qui cache les commandes
    val root = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    val pressed = remember { mutableSetOf<Key>() } // appuis vus ici et laissés aux boutons
    /** La vidéo est finie : la page de la suivante (4.6.0). */
    var ending by remember { mutableStateOf<TvNext?>(null) }

    // « À suivre » : la suite de la liste d'où vient la vidéo, puis des suggestions variées (UpNext)
    val current = now
    var extras by remember { mutableStateOf(UpNext.Extras()) }
    val moreRows by TvRows.shelves.collectAsState()
    /** On parcourt les lignes de vidéos, sous les commandes. */
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(current?.url) {
        if (current == null) return@LaunchedEffect
        delay(EXTRAS_MS) // la vidéo d'abord
        extras = UpNext.extras(context)
        TvRows.load(context)
    }
    val upNext = remember(current?.url, current?.related, playlist, extras) {
        if (current == null) return@remember emptyList()
        val index = playlist.indexOfFirst { sameTrack(it.url, current.url) }
        val rest = if (index >= 0) playlist.drop(index + 1) else emptyList()
        (rest + UpNext.mix(current.url, current.related, extras)).distinctBy { it.url }
    }
    val upNextTitle = stringResource(R.string.up_next)
    val forYouTitle = stringResource(R.string.cat_for_you)
    val rows = remember(upNext, extras, moreRows) {
        val shown = upNext.take(MAX_NEXT)
        val watching = listOfNotNull(current?.url?.let { VideoItem(it, "", "", null) })
        val varied = TvRows.without(moreRows, shown + watching)
        val forYou = TvShelf(forYouTitle, TvRows.pick(extras.forYou, extras.watched))
        varied.take(1) + TvRows.without(listOf(forYou), shown + watching + varied.flatMap { it.videos }) + varied.drop(1)
    }
    val endOf by rememberUpdatedState { auto: Boolean ->
        val next = upNext.firstOrNull()
        if (covered || next == null) false else {
            panel = null
            controls = false
            ending = TvNext(next, upNext.drop(1).take(MAX_NEXT), rows, auto)
            true
        }
    }
    DisposableEffect(Unit) {
        val page = { auto: Boolean -> endOf(auto) }
        PlayerHolder.endPage = page
        onDispose { if (PlayerHolder.endPage === page) PlayerHolder.endPage = null }
    }
    // Relancée (depuis un téléphone, la touche lecture…) ou une autre vidéo : la page de fin s'en va
    LaunchedEffect(wantsToPlay, current?.url) { if (wantsToPlay) ending = null }
    // La page partie, le focus qu'elle avait revient au lecteur (sinon la télécommande ne commanderait plus rien)
    var ended by remember { mutableStateOf(false) }
    LaunchedEffect(ending) {
        if (ending != null) {
            ended = true
        } else if (ended) {
            ended = false
            delay(32)
            if (!covered) runCatching { if (controls) playButton.requestFocus() else root.requestFocus() }
        }
    }

    // Les commandes se cachent seules pendant la lecture, après quelques secondes sans toucher à rien
    LaunchedEffect(controls, wantsToPlay, poke, panel, browsing) {
        if (controls && wantsToPlay && panel == null && !browsing) {
            delay(HIDE_AFTER_MS)
            controls = false
        }
    }
    // Une page par-dessus (la chaîne) : les commandes se cachent et le focus reste à la page ; en revenant, elles
    // réapparaissent
    LaunchedEffect(covered) {
        if (covered) {
            panel = null
            controls = false
        } else {
            controls = true
        }
    }
    LaunchedEffect(controls) {
        // Le focus suit : sur lecture / pause quand elles s'affichent, sur le lecteur sinon
        if (!controls) {
            panel = null
            browsing = false
        }
        if (covered || ending != null) return@LaunchedEffect
        delay(16)
        if (ending != null) return@LaunchedEffect
        runCatching { if (controls) playButton.requestFocus() else root.requestFocus() }
    }
    LaunchedEffect(panel) {
        if (panel == null) {
            delay(32)
            if (controls && !covered) runCatching { playButton.requestFocus() }
            return@LaunchedEffect
        }
        // Le panneau peut n'avoir encore rien à sélectionner (commentaires en chargement) : on réessaie
        repeat(60) {
            delay(50)
            if (runCatching { panelFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    var peeking by remember { mutableStateOf(false) }
    LaunchedEffect(peek) {
        if (peek == 0) return@LaunchedEffect
        peeking = true
        delay(PEEK_MS)
        peeking = false
    }

    BackHandler(enabled = !covered) {
        when {
            ending != null -> {
                ending = null
                controls = true
            }
            panel != null -> panel = null
            controls -> controls = false
            else -> onExit()
        }
    }

    fun switchVideo(load: suspend (Context) -> Unit) {
        scope.launch {
            runCatching { load(context) }
                .onFailure { Toast.makeText(context, context.getString(R.string.error_play_video, it.message.orEmpty()), Toast.LENGTH_SHORT).show() }
        }
    }

    /** Les touches de la télécommande, avant les boutons : média partout, flèches quand c'est caché. */
    fun handleKey(key: Key): Boolean {
        when (key) {
            Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                PlayerHolder.togglePlay()
                return true
            }
            Key.MediaFastForward -> {
                PlayerHolder.seekBy(SEEK_MS)
                peek++
                return true
            }
            Key.MediaRewind -> {
                PlayerHolder.seekBy(-SEEK_MS)
                peek++
                return true
            }
            Key.MediaNext -> {
                upNext.firstOrNull()?.let {
                    ending = null
                    onOpen(it)
                }
                return true
            }
            Key.MediaPrevious -> {
                switchVideo { PlayerHolder.previousVideo(it) }
                return true
            }
        }
        if (ending != null) return false // les flèches et OK choisissent dans la page
        if (controls) {
            poke++
            return false // les boutons s'en occupent
        }
        when (key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                PlayerHolder.togglePlay()
                controls = true
            }
            Key.DirectionLeft -> {
                PlayerHolder.seekBy(-SEEK_MS)
                peek++
            }
            Key.DirectionRight -> {
                PlayerHolder.seekBy(SEEK_MS)
                peek++
            }
            Key.DirectionUp, Key.DirectionDown -> controls = true
            else -> return false
        }
        return true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(root)
            // Les touches de la télécommande, avant les boutons : média partout, flèches quand c'est caché
            .onPreviewKeyEvent { event ->
                // Un relâchement dont l'appui n'est pas passé par ici (le OK qui a ouvert la vidéo,
                // ou un appui déjà traité ci-dessous) : ignoré, sinon le bouton qui vient de prendre
                // le focus croirait à un clic
                if (event.type == KeyEventType.KeyUp) return@onPreviewKeyEvent !pressed.remove(event.key)
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val handled = handleKey(event.key)
                if (!handled) pressed += event.key
                handled
            }
            .focusable(),
    ) {
        VideoSurface(Modifier.fillMaxSize(), ownSurface = true)
        if (loading || (buffering && wantsToPlay)) Loading(Modifier.align(Alignment.Center))

        // ← → commandes cachées : juste la barre et le temps, en bas
        AnimatedVisibility(peeking && !controls, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f)))
                    .padding(horizontal = SIDE, vertical = Tv.SAFE_V),
            ) {
                TimeLine(progress, current?.chapters.orEmpty())
                Spacer(Modifier.height(8.dp))
                ProgressTrack(progress, current?.chapters.orEmpty(), focused = false)
            }
        }

        AnimatedVisibility(controls, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                // Assombri en haut (le titre) et en bas (les commandes), la vidéo reste visible au milieu
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.7f),
                            0.32f to Color.Transparent,
                            0.5f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.88f),
                        ),
                    ),
                )
                // Dans les lignes de vidéos : l'image s'assombrit, et le titre leur laisse la place
                if (browsing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
                // Le titre en haut à gauche, la chaîne, les vues et la date dessous
                if (!browsing) Column(Modifier.align(Alignment.TopStart).fillMaxWidth(0.6f).padding(start = SIDE, top = Tv.SAFE_V + 14.dp)) {
                    Text(
                        current?.title.orEmpty(),
                        color = Pelage.Creme,
                        fontSize = 26.sp,
                        lineHeight = 31.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        current?.channel?.ifBlank { null },
                        current?.views?.takeIf { it > 0 }?.let(::formatViews),
                        current?.uploadedAt?.let { formatAgo(Instant.ofEpochMilli(it)) },
                    ).joinToString(" • ")
                    if (meta.isNotEmpty()) Text(meta, Modifier.padding(top = 8.dp), color = Pelage.Texte, fontSize = 15.sp, maxLines = 1)
                }

                // En bas : le temps, la barre, les boutons ; « À suivre » dépasse, et monte quand on y descend
                val shelves = remember(upNext, rows, upNextTitle) { listOf(TvShelf(upNextTitle, upNext.take(MAX_NEXT))).filter { it.videos.isNotEmpty() } + rows }
                val lift by animateDpAsState(if (browsing || shelves.isEmpty()) 0.dp else ROWS_HEIGHT - ROWS_PEEK, label = "suite")
                val list = rememberLazyListState()
                // Remonté aux commandes : la prochaine descente repart de la première ligne
                LaunchedEffect(browsing) { if (!browsing) list.scrollToItem(0) }
                // Un peu plus haut que l'écran quand les lignes sont montées : le haut dépasse, rien n'est écrasé
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true)
                        .offset { IntOffset(0, lift.roundToPx()) }.padding(bottom = if (shelves.isEmpty()) Tv.SAFE_V else 0.dp),
                ) {
                    Column(Modifier.padding(horizontal = SIDE)) {
                        TimeLine(progress, current?.chapters.orEmpty())
                        Spacer(Modifier.height(8.dp))
                        SeekBar(progress, current?.chapters.orEmpty(), onUp = { controls = false })
                        Spacer(Modifier.height(18.dp))
                        ControlsRow(
                            video = current,
                            playing = wantsToPlay,
                            playButton = playButton,
                            panel = panel,
                            onPanel = { panel = if (panel == it) null else it },
                            onOpenChannel = onOpenChannel,
                        )
                    }
                    // « À suivre », puis des lignes sur d'autres sujets : on descend de l'une à l'autre
                    if (shelves.isNotEmpty()) {
                        LazyColumn(
                            Modifier.fillMaxWidth().height(ROWS_HEIGHT).padding(top = 18.dp).onFocusChanged { browsing = it.hasFocus },
                            state = list,
                            contentPadding = PaddingValues(start = SIDE - 24.dp, end = SIDE - 24.dp, bottom = Tv.SAFE_V),
                        ) {
                            items(shelves, key = { it.title }) { shelf ->
                                TvVideoRow(shelf.title, shelf.videos, onFocus = {}, preview = false, onOpen = { video, _ ->
                                    controls = false
                                    onOpen(video)
                                })
                            }
                        }
                    }
                }
            }
        }

        ending?.let { next ->
            key(next) {
                TvNextPage(
                    next,
                    onOpen = {
                        ending = null
                        onOpen(it)
                    },
                )
            }
        }

        // Le panneau à droite (description, commentaires, réglages) ; le focus y reste tant qu'il est ouvert
        AnimatedVisibility(
            panel != null && controls,
            Modifier.align(Alignment.CenterEnd),
            enter = fadeIn() + slideInHorizontally { it / 3 },
            exit = fadeOut() + slideOutHorizontally { it / 3 },
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(440.dp)
                    .background(Pelage.Nuit.copy(alpha = 0.97f))
                    .focusRequester(panelFocus)
                    .focusProperties { exit = { FocusRequester.Cancel } }
                    .focusRestorer()
                    .focusGroup(),
            ) {
                val video = current
                when (panel) {
                    Panel.Description -> if (video != null) DescriptionPanel(video)
                    Panel.Chapters -> ChaptersPanel(video?.chapters.orEmpty()) { panel = null }
                    Panel.Comments -> if (video != null) CommentsPanel(video.url)
                    Panel.Settings -> SettingsPanel()
                    null -> Unit
                }
            }
        }
    }
}

/**
 * La rangée de boutons : la chaîne (sa page), Description et l'abonnement à gauche ; lecture / pause au centre ;
 * j'aime, je n'aime pas, commentaires, à regarder plus tard, puis chapitres, sous-titres et réglages à droite.
 */
@Composable
private fun ControlsRow(
    video: NowPlaying?,
    playing: Boolean,
    playButton: FocusRequester,
    panel: Panel?,
    onPanel: (Panel) -> Unit,
    onOpenChannel: (TvChannelRef) -> Unit,
) {
    val context = LocalContext.current
    val library = remember { VideoLibrary.get(context) }
    val liked by library.liked.collectAsState()
    val later by library.later.collectAsState()
    val subscriptions = remember { SubscriptionStore.get(context) }
    val subs by subscriptions.items.collectAsState()
    val tracks by PlayerHolder.captionTracks.collectAsState()
    val caption by PlayerHolder.caption.collectAsState()
    val feedback = remember { Feedback.get(context) }
    val hidden by feedback.hidden.collectAsState()
    val channelId = video?.channelUrl?.let(::channelIdFrom)
    val asVideo = video?.let { VideoItem(it.url, it.title, it.channel, it.thumbnail, channelId = channelId) }
    val isLiked = video != null && liked.any { sameTrack(it.url, video.url) }
    val isLater = video != null && later.any { sameTrack(it.url, video.url) }
    val disliked = video != null && hidden.any { sameTrack(it.url, video.url) }
    val subscribed = channelId != null && subs.any { it.channelId == channelId }

    Box(Modifier.fillMaxWidth().height(64.dp).focusRestorer(playButton).focusGroup()) {
        Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // La chaîne : sa photo ; OK ouvre sa page
            ChannelButton(video?.channelAvatar, video?.channel.orEmpty()) {
                val url = video?.channelUrl ?: return@ChannelButton
                onOpenChannel(TvChannelRef(url, video.channel, video.channelAvatar, channelId))
            }
            TvPill(stringResource(R.string.tv_description), MkIcons.Info) { onPanel(Panel.Description) }
            // L'abonnement : la cloche, pleine quand on suit la chaîne
            TvRoundButton(
                if (subscribed) MkIcons.BellFilled else MkIcons.Bell,
                stringResource(if (subscribed) R.string.unsubscribe else R.string.subscribe),
                size = 46.dp,
                tint = if (subscribed) Pelage.Roux else null,
            ) {
                val id = channelId ?: return@TvRoundButton
                if (subscribed) {
                    subscriptions.remove(id)
                } else {
                    subscriptions.addAll(listOf(Subscription(video.channel, "https://www.youtube.com/channel/$id", id, video.channelAvatar)))
                }
                Toast.makeText(context, context.getString(if (subscribed) R.string.tv_unsubscribed else R.string.tv_subscribed, video.channel), Toast.LENGTH_SHORT).show()
            }
        }

        TvRoundButton(
            if (playing) MkIcons.Pause else MkIcons.Play,
            stringResource(if (playing) R.string.tv_pause else R.string.tv_play),
            size = 62.dp,
            modifier = Modifier.align(Alignment.Center).focusRequester(playButton),
        ) { PlayerHolder.togglePlay() }

        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ButtonGroup {
                GroupIcon(if (isLiked) MkIcons.ThumbUpFilled else MkIcons.ThumbUp, stringResource(R.string.like), active = isLiked) {
                    asVideo?.let { library.toggleLiked(it) }
                }
                // Je n'aime pas : on en propose moins (comme « Pas intéressé »)
                GroupIcon(MkIcons.ThumbUp, stringResource(R.string.dislike_ryd), active = disliked, flipped = true) {
                    val v = asVideo ?: return@GroupIcon
                    if (disliked) feedback.undoNotInterested(v.url) else {
                        feedback.notInterested(v)
                        Toast.makeText(context, R.string.not_interested_text, Toast.LENGTH_SHORT).show()
                    }
                }
                GroupIcon(MkIcons.Bubble, stringResource(R.string.comments), active = panel == Panel.Comments) { onPanel(Panel.Comments) }
                GroupIcon(if (isLater) MkIcons.BookmarkFilled else MkIcons.Bookmark, stringResource(R.string.library_later_short), active = isLater) {
                    val v = asVideo ?: return@GroupIcon
                    val added = library.toggleLater(v)
                    Toast.makeText(context, context.getString(if (added) R.string.library_later_added else R.string.library_later_removed), Toast.LENGTH_SHORT).show()
                }
            }
            ButtonGroup {
                if (video?.chapters?.isNotEmpty() == true) {
                    GroupIcon(MkIcons.Chapters, stringResource(R.string.chapters), active = panel == Panel.Chapters) { onPanel(Panel.Chapters) }
                }
                if (tracks.isNotEmpty()) {
                    GroupIcon(MkIcons.Captions, stringResource(if (caption != null) R.string.captions_hide else R.string.captions_show), active = caption != null) {
                        PlayerHolder.toggleCaptions()
                    }
                }
                GroupIcon(MkIcons.Settings, stringResource(R.string.settings), active = panel == Panel.Settings) { onPanel(Panel.Settings) }
            }
        }
    }
}

/** Des boutons-icônes réunis dans une même pilule. */
@Composable
private fun ButtonGroup(content: @Composable () -> Unit) {
    Row(
        Modifier.background(Pelage.Coussin.copy(alpha = 0.85f), CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** Un bouton d'un groupe : transparent, crème avec le focus ; [active] (aimé, enregistré…) en roux. */
@Composable
private fun GroupIcon(icon: ImageVector, label: String, active: Boolean, flipped: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(44.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, CircleShape, scale = 1.1f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            tint = when {
                focused -> Pelage.Encre
                active -> Pelage.Roux
                else -> Pelage.Texte
            },
            modifier = Modifier.size(22.dp).then(if (flipped) Modifier.rotate(180f) else Modifier),
        )
    }
}

/** La photo de la chaîne, ronde ; OK ouvre sa page. */
@Composable
internal fun ChannelButton(avatar: String?, name: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(50.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, CircleShape, scale = 1.1f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .border(if (focused) 3.dp else 0.dp, Pelage.Creme, CircleShape)
            .clip(CircleShape)
            .background(Pelage.Coussin),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.take(1).uppercase(), color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (avatar != null) AsyncImage(avatar, name, Modifier.fillMaxSize().padding(if (focused) 3.dp else 0.dp).clip(CircleShape), contentScale = ContentScale.Crop)
    }
}

/** Un panneau : son titre, puis une liste qu'on parcourt à la télécommande (chaque ligne prend le focus). */
@Composable
private fun PanelList(title: String, list: LazyListState = rememberLazyListState(), content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Pelage.Creme, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        LazyColumn(
            Modifier.fillMaxSize().focusRestorer(),
            state = list,
            contentPadding = PaddingValues(start = 14.dp, end = 24.dp, top = 6.dp, bottom = Tv.SAFE_V),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

/** Un bloc de texte qu'on peut sélectionner (pour faire défiler), légèrement éclairé avec le focus. */
@Composable
private fun FocusText(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .background(if (focused) Pelage.Coussin else Color.Transparent, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) { content() }
}

private fun plain(text: String, html: Boolean): String =
    if (html) HtmlCompat.fromHtml(text, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim() else text.trim()

@Composable
private fun DescriptionPanel(video: NowPlaying) {
    val paragraphs = remember(video.url) {
        plain(video.description, video.descriptionHtml).split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
    }
    PanelList(stringResource(R.string.tv_description)) {
        item(key = "titre") {
            FocusText {
                Column {
                    Text(video.title, color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    val meta = listOfNotNull(
                        video.views.takeIf { it > 0 }?.let(::formatViews),
                        video.likes.takeIf { it > 0 }?.let { "👍 " + formatCount(it) },
                        video.uploadedAt?.let { formatAgo(Instant.ofEpochMilli(it)) },
                    ).joinToString(" • ")
                    if (meta.isNotEmpty()) Text(meta, Modifier.padding(top = 4.dp), color = Pelage.Gris, fontSize = 13.sp)
                }
            }
        }
        items(paragraphs.size) { i ->
            FocusText { Text(paragraphs[i], color = Pelage.Texte, fontSize = 14.sp, lineHeight = 20.sp) }
        }
    }
}

@Composable
internal fun CommentsPanel(url: String) {
    LaunchedEffect(url) { Comments.load(url) }
    val state by Comments.state.collectAsState()
    // Le HTML des commentaires se lit hors de l'affichage, et la liste n'arrive qu'une fois le panneau en place (4.3.1) :
    // les deux ensemble figeaient la TV à l'ouverture
    val texts = remember(url) { mutableStateMapOf<String, String>() }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(PANEL_SETTLE_MS)
        settled = true
    }
    LaunchedEffect(state.items) {
        val missing = state.items.filter { it.id !in texts }
        texts.putAll(withContext(Dispatchers.Default) { missing.associate { it.id to plain(it.text, it.html) } })
    }
    val shown = if (settled) state.items.filter { it.id in texts } else emptyList()
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 4 } }
    LaunchedEffect(nearEnd, state.items.size) { if (nearEnd && state.next != null && !state.loadingMore) Comments.loadMore() }
    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        val count = state.count.takeIf { it >= 0 }?.let { " · " + formatCount(it.toLong()) }.orEmpty()
        Text(stringResource(R.string.comments) + count, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Pelage.Creme, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        when {
            state.disabled -> FocusText(Modifier.padding(horizontal = 14.dp)) { Text(stringResource(R.string.comments_disabled_video), color = Pelage.Gris, fontSize = 14.sp) }
            shown.isEmpty() && (state.loading || state.url != url || state.items.isNotEmpty()) -> Loading(Modifier.fillMaxWidth().padding(top = 30.dp))
            state.items.isEmpty() -> FocusText(Modifier.padding(horizontal = 14.dp)) {
                Text(stringResource(if (state.error != null) R.string.comments_error else R.string.comments_empty), color = Pelage.Gris, fontSize = 14.sp)
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().focusRestorer(),
                state = list,
                contentPadding = PaddingValues(start = 14.dp, end = 24.dp, top = 6.dp, bottom = Tv.SAFE_V),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(shown, key = { it.id }, contentType = { 0 }) { comment ->
                    FocusText {
                        Row {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(Pelage.Bord), contentAlignment = Alignment.Center) {
                                Text(comment.author.removePrefix("@").take(1).uppercase(), color = Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                comment.avatar?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            }
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(
                                    listOfNotNull(comment.author, comment.ago).joinToString(" · "),
                                    color = if (comment.byCreator) Pelage.RouxClair else Pelage.Gris,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                                val said = texts[comment.id].orEmpty()
                                if (said.isNotBlank() || comment.image == null) Text(said, color = Pelage.Texte, fontSize = 14.sp, lineHeight = 19.sp)
                                // L'image ou le GIF joint (4.10.0)
                                comment.image?.let {
                                    AsyncImage(
                                        it.url, stringResource(R.string.comment_image),
                                        Modifier.padding(vertical = 4.dp).commentImageSize(it, 170.dp).clip(RoundedCornerShape(12.dp)).background(Pelage.Bord),
                                        contentScale = ContentScale.Crop,
                                    )
                                }
                                if (comment.likes > 0) Text("👍 " + formatCount(comment.likes.toLong()), Modifier.padding(top = 2.dp), color = Pelage.Gris, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (state.loadingMore) item(key = "suite") { Loading(Modifier.fillMaxWidth().padding(8.dp)) }
            }
        }
    }
}

private enum class QuickPage { Menu, Quality, Audio, Captions, Speed }

/**
 * Les réglages rapides (4.3.1, refaits) : une ligne par réglage avec sa valeur, chacune ouvre sa liste. Retour ramène au
 * menu, sur la ligne d'où l'on vient.
 */
@Composable
private fun SettingsPanel() {
    var page by remember { mutableStateOf(QuickPage.Menu) }
    var from by remember { mutableStateOf(QuickPage.Quality) }
    val target = remember { FocusRequester() }
    BackHandler(enabled = page != QuickPage.Menu) { page = QuickPage.Menu }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(page) {
        if (first) { // à l'ouverture, le panneau s'en occupe
            first = false
            return@LaunchedEffect
        }
        // La ligne à sélectionner n'existe qu'une fois la nouvelle liste affichée
        repeat(20) {
            if (runCatching { target.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            delay(16)
        }
    }
    key(page) {
        when (page) {
            QuickPage.Menu -> QuickMenu(from, target) {
                from = it
                page = it
            }
            QuickPage.Quality -> {
                val qualities by PlayerHolder.qualities.collectAsState()
                val quality by PlayerHolder.quality.collectAsState()
                val playing by PlayerHolder.playingQuality.collectAsState()
                val choices = listOf<Int?>(null) + qualities.sortedDescending()
                ChoiceList(stringResource(R.string.quality), choices, { it == quality || (it != null && quality !in choices && it == playing) }, target, { qualityText(it, playing) }) { PlayerHolder.setQuality(it) }
            }
            QuickPage.Audio -> {
                val languages by PlayerHolder.audioLanguages.collectAsState()
                val language by PlayerHolder.audioLanguage.collectAsState()
                ChoiceList(stringResource(R.string.audio_language), languages, { if (language == null) it.original else it == language }, target, { it.label }) { PlayerHolder.setAudioLanguage(it) }
            }
            QuickPage.Captions -> {
                val tracks by PlayerHolder.captionTracks.collectAsState()
                val caption by PlayerHolder.caption.collectAsState()
                ChoiceList(stringResource(R.string.subtitles), listOf(null) + tracks, { it?.id == caption?.id }, target, { it?.label ?: stringResource(R.string.off_plural) }) { PlayerHolder.setCaption(it) }
            }
            QuickPage.Speed -> {
                val speed by PlayerHolder.speed.collectAsState()
                ChoiceList(stringResource(R.string.playback_speed), SPEEDS, { it == speed }, target, { speedText(it) }) { PlayerHolder.setSpeed(it) }
            }
        }
    }
}

@Composable
private fun QuickMenu(from: QuickPage, target: FocusRequester, onPage: (QuickPage) -> Unit) {
    val qualities by PlayerHolder.qualities.collectAsState()
    val quality by PlayerHolder.quality.collectAsState()
    val playing by PlayerHolder.playingQuality.collectAsState()
    val languages by PlayerHolder.audioLanguages.collectAsState()
    val language by PlayerHolder.audioLanguage.collectAsState()
    val tracks by PlayerHolder.captionTracks.collectAsState()
    val caption by PlayerHolder.caption.collectAsState()
    val speed by PlayerHolder.speed.collectAsState()
    val autoplay by PlayerHolder.autoplay.collectAsState()
    val loop by PlayerHolder.loop.collectAsState()
    val on = stringResource(R.string.tv_on)
    val off = stringResource(R.string.tv_off)
    fun Modifier.target(page: QuickPage) = if (page == from) focusRequester(target) else this

    PanelList(stringResource(R.string.settings)) {
        if (qualities.isNotEmpty()) item(key = "qualite") {
            QuickLine(MkIcons.Quality, stringResource(R.string.quality), qualityText(quality?.takeIf { it in qualities || playing <= 0 } ?: playing.takeIf { quality != null }, playing), Modifier.target(QuickPage.Quality)) { onPage(QuickPage.Quality) }
        }
        if (languages.isNotEmpty()) item(key = "langue") {
            QuickLine(MkIcons.Globe, stringResource(R.string.audio_language), (language ?: languages.first()).label, Modifier.target(QuickPage.Audio)) { onPage(QuickPage.Audio) }
        }
        if (tracks.isNotEmpty()) item(key = "sous-titres") {
            QuickLine(MkIcons.Captions, stringResource(R.string.subtitles), caption?.label ?: stringResource(R.string.off_plural), Modifier.target(QuickPage.Captions)) { onPage(QuickPage.Captions) }
        }
        item(key = "vitesse") {
            QuickLine(MkIcons.Speed, stringResource(R.string.playback_speed), speedText(speed), Modifier.target(QuickPage.Speed)) { onPage(QuickPage.Speed) }
        }
        item(key = "suite") {
            QuickLine(MkIcons.Next, stringResource(R.string.autoplay), if (autoplay) on else off, opens = false) { PlayerHolder.setAutoplay(!autoplay) }
        }
        item(key = "boucle") {
            QuickLine(MkIcons.Loop, stringResource(R.string.loop), if (loop) on else off, opens = false) { PlayerHolder.setLoop(!loop) }
        }
    }
}

/** La liste d'un réglage, ouverte sur le choix en cours. */
@Composable
private fun <T> ChoiceList(
    title: String,
    choices: List<T>,
    selected: (T) -> Boolean,
    target: FocusRequester,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
) {
    val start = remember { choices.indexOfFirst(selected).coerceAtLeast(0) }
    PanelList(title, rememberLazyListState((start - 2).coerceAtLeast(0))) {
        items(choices.size) { i ->
            ChoiceLine(label(choices[i]), selected(choices[i]), if (i == start) Modifier.focusRequester(target) else Modifier) { onPick(choices[i]) }
        }
    }
}

/** Les chapitres (4.10.0), ouverts sur celui où l'on est ; OK y va et ferme le panneau. */
@Composable
private fun ChaptersPanel(chapters: List<Chapter>, onClose: () -> Unit) {
    val target = remember { FocusRequester() }
    val here = remember { chapters.at(PlayerHolder.progress().first) }
    LaunchedEffect(Unit) {
        delay(PANEL_SETTLE_MS) // le panneau a pris le focus : on le met sur le chapitre en cours
        runCatching { target.requestFocus() }
    }
    ChoiceList(stringResource(R.string.chapters), chapters, { it == here }, target, { "${formatClock(it.startMs)}   ${it.title}" }) {
        PlayerHolder.seekTo(it.startMs)
        onClose()
    }
}

@Composable
private fun qualityText(quality: Int?, playing: Int): String = when {
    quality != null -> "${quality}p"
    playing > 0 -> stringResource(R.string.quality_auto_with, playing)
    else -> stringResource(R.string.quality_auto)
}

@Composable
private fun speedText(speed: Float): String = if (speed == 1f) stringResource(R.string.tv_speed_normal) else "${speed}×".replace(".0×", "×")

/** Une ligne des réglages rapides : son icône, son nom, sa valeur dessous ; une flèche si elle ouvre une liste. */
@Composable
private fun QuickLine(icon: ImageVector, title: String, value: String, modifier: Modifier = Modifier, opens: Boolean = true, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .height(60.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Color.Transparent, RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Pelage.Encre else Pelage.Texte, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(value, color = if (focused) Pelage.Encre.copy(alpha = 0.7f) else Pelage.Gris, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (opens) Icon(MkIcons.ChevronRight, null, tint = if (focused) Pelage.Encre else Pelage.Gris, modifier = Modifier.size(18.dp))
    }
}

/** Un choix d'une liste : coché quand c'est lui. */
@Composable
private fun ChoiceLine(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(46.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Color.Transparent, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), color = if (focused) Pelage.Encre else if (selected) Pelage.RouxClair else Pelage.Texte, fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected) Icon(MkIcons.Check, null, tint = if (focused) Pelage.Encre else Pelage.Roux, modifier = Modifier.size(20.dp))
    }
}

/** Le temps écoulé, le chapitre en cours et la durée, au-dessus de la barre. */
@Composable
private fun TimeLine(progress: PlaybackProgress, chapters: List<Chapter>) {
    val position = progress.position
    val duration = progress.duration
    Row(Modifier.fillMaxWidth()) {
        Text(formatClock(position), color = Pelage.Creme, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(
            chapters.at(position)?.title.orEmpty(),
            Modifier.weight(1f).padding(horizontal = 14.dp),
            color = Pelage.Texte,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (duration > 0) Text(formatClock(duration), color = Pelage.Texte, fontSize = 14.sp)
    }
}

/**
 * La barre de progression ; avec le focus, ← → avancent ou reculent de 10 s (maintenir = défiler) et ↑ cache
 * les commandes (rien au-dessus d'elle à part la vidéo).
 */
@Composable
private fun SeekBar(progress: PlaybackProgress, chapters: List<Chapter>, onUp: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(20.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> PlayerHolder.seekBy(-SEEK_MS)
                    Key.DirectionRight -> PlayerHolder.seekBy(SEEK_MS)
                    Key.DirectionUp -> onUp()
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> PlayerHolder.togglePlay()
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        ProgressTrack(progress, chapters, focused)
    }
}

/** Lue au moment de dessiner : la barre avance sans recomposer quoi que ce soit (4.3.1). */
@Composable
private fun ProgressTrack(progress: PlaybackProgress, chapters: List<Chapter>, focused: Boolean) {
    val accent = Pelage.Roux
    Canvas(Modifier.fillMaxWidth().height(if (focused) 8.dp else 4.dp)) {
        val duration = progress.duration
        val round = CornerRadius(3.dp.toPx())
        fun bar(value: Long, color: Color) {
            val fraction = if (duration > 0) (value.toFloat() / duration).coerceIn(0f, 1f) else 0f
            drawRoundRect(color, size = Size(size.width * fraction, size.height), cornerRadius = round)
        }
        cutAtChapters(if (duration > 0) chapters.map { it.startMs.toFloat() / duration } else emptyList()) {
            drawRoundRect(Color.White.copy(alpha = 0.25f), cornerRadius = round)
            bar(progress.buffered, Color.White.copy(alpha = 0.35f))
            bar(progress.position, accent)
        }
    }
}

/** Les marges du lecteur sur les côtés (un peu plus que la zone sûre). */
private val SIDE = Tv.SAFE_H + 12.dp
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
private const val MAX_NEXT = 20
/** Les lignes de vidéos sous les commandes, et ce qui en dépasse tant qu'on n'y est pas descendu. */
private val ROWS_HEIGHT = 400.dp
private val ROWS_PEEK = 100.dp
/** Le temps de lancer la vidéo avant de chercher de quoi varier « À suivre ». */
private const val EXTRAS_MS = 2_500L
private const val SEEK_MS = 10_000L
private const val HIDE_AFTER_MS = 5_000L
private const val PEEK_MS = 1_800L
/** Le temps que le panneau finisse de glisser. */
private const val PANEL_SETTLE_MS = 260L
