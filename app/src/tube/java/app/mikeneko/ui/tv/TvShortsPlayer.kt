package app.mikeneko.ui.tv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.Feedback
import app.mikeneko.data.Subscription
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.VideoItem
import app.mikeneko.data.VideoLibrary
import app.mikeneko.data.channelIdFrom
import app.mikeneko.data.formatCount
import app.mikeneko.data.sameTrack
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.VideoSurface
import app.mikeneko.ui.components.rememberPlayerFraction
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * Le lecteur des Shorts sur TV (4.5.0). La vidéo, en hauteur, est au milieu dans un cadre arrondi, sur sa propre image
 * floue ; le titre et la chaîne à gauche, les boutons à droite. ↑ ↓ : le short d'avant / d'après ([onStep] : -1 / +1),
 * OK : pause, → : les boutons (← ou Retour en reviennent). Les commentaires s'ouvrent à côté de la vidéo, qui se pousse.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TvShortsPlayer(
    items: List<VideoItem>,
    short: VideoItem,
    onStep: (Int) -> Unit,
    onExit: () -> Unit,
    onOpenChannel: (TvChannelRef) -> Unit,
    covered: Boolean,
) {
    val now by PlayerHolder.nowPlaying.collectAsState()
    val loading by PlayerHolder.loading.collectAsState()
    val buffering by PlayerHolder.buffering.collectAsState()
    val wantsToPlay by PlayerHolder.playRequested.collectAsState()
    val info = now?.takeIf { sameTrack(it.url, short.url) }
    val video = remember { FocusRequester() }
    val buttons = remember { FocusRequester() }
    val panel = remember { FocusRequester() }
    var onButtons by remember { mutableStateOf(false) }
    var comments by remember { mutableStateOf(false) }
    val pressed = remember { mutableSetOf<Key>() } // appuis vus ici et laissés aux boutons

    // Le focus : la vidéo à l'ouverture et en revenant de la page de la chaîne ; les commentaires, puis leur bouton
    LaunchedEffect(covered, comments) {
        if (covered) return@LaunchedEffect
        repeat(60) {
            delay(32)
            val target = if (comments) panel else if (onButtons) buttons else video
            if (runCatching { target.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    BackHandler(enabled = !covered) {
        when {
            comments -> comments = false
            onButtons -> video.requestFocus()
            else -> onExit()
        }
    }

    fun handleKey(key: Key): Boolean {
        when (key) {
            Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> PlayerHolder.togglePlay()
            Key.MediaNext -> onStep(1)
            Key.MediaPrevious -> onStep(-1)
            else -> {
                if (comments) return false
                if (onButtons) {
                    if (key == Key.DirectionLeft) video.requestFocus()
                    return key == Key.DirectionLeft || key == Key.DirectionRight
                }
                when (key) {
                    Key.DirectionUp -> onStep(-1)
                    Key.DirectionDown -> onStep(1)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> PlayerHolder.togglePlay()
                    Key.DirectionRight -> buttons.requestFocus()
                    Key.DirectionLeft -> Unit
                    else -> return false
                }
            }
        }
        return true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (covered) return@onPreviewKeyEvent false
                // Le relâchement du OK qui a ouvert le short : ignoré (voir TvPlayer)
                if (event.type == KeyEventType.KeyUp) return@onPreviewKeyEvent !pressed.remove(event.key)
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val handled = handleKey(event.key)
                if (!handled) pressed += event.key
                handled
            },
    ) {
        // Le fond : l'image du short, floue et assombrie, au lieu du noir. Immobile : le flou n'est calculé qu'une fois
        AnimatedContent(short.thumbnail, transitionSpec = { fadeIn(tween(500)) togetherWith fadeOut(tween(500)) }, label = "fond") { image ->
            AsyncImage(
                image, null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    if (android.os.Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(60.dp.toPx(), 60.dp.toPx(), TileMode.Clamp)
                    alpha = if (android.os.Build.VERSION.SDK_INT >= 31) 0.55f else 0.2f
                },
            )
        }

        // Le titre et la chaîne, à gauche (cachés quand les commentaires prennent la place)
        AnimatedVisibility(!comments, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.width(TEXT_WIDTH).padding(start = Tv.SAFE_H, bottom = Tv.SAFE_V + 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val channel = short.channel.ifEmpty { info?.channel.orEmpty() }
                if (channel.isNotEmpty()) Text(channel, color = Pelage.RouxClair, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(short.title, color = Pelage.Creme, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
        }

        val shift by animateDpAsState(if (comments) -PANEL_SHIFT else 0.dp, tween(260), label = "place")
        Box(Modifier.fillMaxSize().offset { androidx.compose.ui.unit.IntOffset(shift.roundToPx(), 0) }) {
            val shape = RoundedCornerShape(22.dp)
            Box(
                Modifier
                    .align(Alignment.Center)
                    .padding(vertical = 20.dp)
                    .fillMaxHeight()
                    .aspectRatio(9f / 16f, matchHeightConstraintsFirst = true)
                    .focusRequester(video)
                    .focusable()
                    .border(2.dp, Pelage.Creme.copy(alpha = if (onButtons || comments) 0.35f else 0.9f), shape)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Pelage.Nuit),
            ) {
                // D'un short à l'autre, ils glissent comme des pages, dans le sens de la flèche
                AnimatedContent(
                    short,
                    transitionSpec = {
                        val down = items.indexOfFirst { it.url == targetState.url } >= items.indexOfFirst { it.url == initialState.url }
                        slideInVertically(tween(280)) { if (down) it else -it } togetherWith slideOutVertically(tween(280)) { if (down) -it else it }
                    },
                    contentKey = { it.url },
                    label = "short",
                ) { page ->
                    Box(Modifier.fillMaxSize()) {
                        AsyncImage(page.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        if (page.url == short.url && info != null) VideoSurface(Modifier.fillMaxSize(), lastFrame = false)
                    }
                }
                if (loading || (info != null && buffering && wantsToPlay)) Loading(Modifier.align(Alignment.Center))
                else if (info != null && !wantsToPlay) {
                    Icon(MkIcons.Play, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.align(Alignment.Center).size(72.dp))
                }
                val fraction = rememberPlayerFraction(short.url, active = info != null)
                val accent = Pelage.Roux
                Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)) {
                    drawRect(Color.White.copy(alpha = 0.25f))
                    if (info != null) drawRect(accent, size = Size(size.width * fraction.floatValue, size.height))
                }
            }

            ShortButtons(
                short, info,
                Modifier
                    .align(Alignment.Center)
                    .offset(x = BUTTONS_X)
                    .focusRequester(buttons)
                    .onFocusChanged { if (it.hasFocus || !comments) onButtons = it.hasFocus }
                    .focusRestorer()
                    .focusGroup(),
                commentsOpen = comments,
                onComments = { comments = !comments },
                onOpenChannel = onOpenChannel,
            )
        }

        AnimatedVisibility(
            comments,
            Modifier.align(Alignment.CenterEnd),
            enter = fadeIn() + slideInHorizontally { it / 3 },
            exit = fadeOut() + slideOutHorizontally { it / 3 },
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(PANEL_WIDTH)
                    .background(Pelage.Nuit.copy(alpha = 0.94f))
                    .focusRequester(panel)
                    .focusProperties { exit = { if (comments) FocusRequester.Cancel else FocusRequester.Default } }
                    .focusRestorer()
                    .focusGroup(),
            ) { CommentsPanel(short.url) }
        }
    }
}

/** La colonne à droite de la vidéo : la chaîne, l'abonnement, j'aime, je n'aime pas, commentaires, garder. */
@Composable
private fun ShortButtons(
    short: VideoItem,
    info: app.mikeneko.player.NowPlaying?,
    modifier: Modifier,
    commentsOpen: Boolean,
    onComments: () -> Unit,
    onOpenChannel: (TvChannelRef) -> Unit,
) {
    val context = LocalContext.current
    val library = remember { VideoLibrary.get(context) }
    val liked by library.liked.collectAsState()
    val kept by library.shorts.collectAsState()
    val feedback = remember { Feedback.get(context) }
    val hidden by feedback.hidden.collectAsState()
    val subscriptions = remember { SubscriptionStore.get(context) }
    val subs by subscriptions.items.collectAsState()
    val channelId = info?.channelUrl?.let(::channelIdFrom)
    val subscribed = channelId != null && subs.any { it.channelId == channelId }
    val isLiked = liked.any { sameTrack(it.url, short.url) }
    val disliked = hidden.any { sameTrack(it.url, short.url) }
    val isKept = kept.any { sameTrack(it.url, short.url) }
    val asVideo = short.copy(channel = short.channel.ifEmpty { info?.channel.orEmpty() }, channelId = short.channelId ?: channelId)
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ChannelButton(info?.channelAvatar, asVideo.channel) {
            val url = info?.channelUrl ?: return@ChannelButton
            onOpenChannel(TvChannelRef(url, info.channel, info.channelAvatar, channelId))
        }
        TvRoundButton(
            if (subscribed) MkIcons.BellFilled else MkIcons.Bell, stringResource(if (subscribed) R.string.unsubscribe else R.string.subscribe),
            size = BUTTON, tint = if (subscribed) Pelage.Roux else null,
        ) {
            if (channelId == null) return@TvRoundButton
            if (subscribed) subscriptions.remove(channelId)
            else subscriptions.addAll(listOf(Subscription(info.channel, "https://www.youtube.com/channel/$channelId", channelId, info.channelAvatar)))
            toast(context.getString(if (subscribed) R.string.tv_unsubscribed else R.string.tv_subscribed, info.channel))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TvRoundButton(
                if (isLiked) MkIcons.ThumbUpFilled else MkIcons.ThumbUp, stringResource(R.string.like), size = BUTTON, tint = if (isLiked) Pelage.Roux else null,
            ) { library.toggleLiked(asVideo) }
            val likes = info?.likes ?: 0L
            Text(if (likes > 0) formatCount(likes) else " ", Modifier.padding(top = 3.dp), color = Pelage.Texte, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        TvRoundButton(
            MkIcons.ThumbUp, stringResource(R.string.dislike_ryd), size = BUTTON, tint = if (disliked) Pelage.Roux else null,
            modifier = Modifier.graphicsLayer { rotationZ = 180f },
        ) {
            if (disliked) feedback.undoNotInterested(short.url) else {
                feedback.notInterested(asVideo)
                toast(context.getString(R.string.not_interested_text))
            }
        }
        TvRoundButton(MkIcons.Bubble, stringResource(R.string.comments), size = BUTTON, tint = if (commentsOpen) Pelage.Roux else null, onClick = onComments)
        TvRoundButton(
            if (isKept) MkIcons.BookmarkFilled else MkIcons.Bookmark, stringResource(if (isKept) R.string.short_unsave else R.string.short_save),
            size = BUTTON, tint = if (isKept) Pelage.Roux else null,
        ) { toast(context.getString(if (library.toggleShort(asVideo)) R.string.short_saved else R.string.short_removed)) }
    }
}

private val BUTTON = 48.dp

/** Le milieu de la colonne de boutons, depuis le milieu de la vidéo (large d'environ 280 dp). */
private val BUTTONS_X = 188.dp
private val TEXT_WIDTH = 320.dp
private val PANEL_WIDTH = 400.dp
private val PANEL_SHIFT = 190.dp
