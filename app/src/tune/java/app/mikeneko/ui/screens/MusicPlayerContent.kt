package app.mikeneko.ui.screens

import app.mikeneko.ui.components.rememberArtwork
import android.content.res.Configuration
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.media3.common.util.UnstableApi
import app.mikeneko.R
import app.mikeneko.data.ChannelItem
import app.mikeneko.data.Favorites
import app.mikeneko.data.LocalMusic
import app.mikeneko.data.Music
import app.mikeneko.data.YTMusic
import app.mikeneko.data.MusicCollection
import app.mikeneko.data.VideoItem
import app.mikeneko.data.channelIdFrom
import app.mikeneko.data.cleanArtist
import app.mikeneko.data.formatClock
import app.mikeneko.data.formatCount
import app.mikeneko.player.AudioSpectrum
import app.mikeneko.player.WaveHead
import androidx.lifecycle.repeatOnLifecycle
import app.mikeneko.player.NowPlaying
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.Repeat
import app.mikeneko.player.SettingsPage
import app.mikeneko.player.SleepTimer
import app.mikeneko.ui.components.ProgressWithSegments
import app.mikeneko.ui.components.Tag
import app.mikeneko.ui.components.rememberCoverColor
import app.mikeneko.ui.components.shareLink
import app.mikeneko.ui.glass.Backdrop
import app.mikeneko.ui.glass.liquidWaveSupported
import app.mikeneko.ui.glass.WAVE_POINTS
import app.mikeneko.ui.glass.LiquidWave
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.GlassTextShadow
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.Rounded
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// L'intérieur de la fenêtre musique ouverte : pochette, titre, progression, modes, actions, détails.

/**
 * La fenêtre ouverte : pochette, titre, progression et toutes les touches. Le fond est la pochette
 * floutée sur un voile sombre (pour lire le texte), et c'est elle que réfractent les boutons en verre.
 */
@Composable
internal fun PlayerWindowContent(
    state: MusicPlayerState,
    /** La page derrière la fenêtre : c'est elle que réfracte la vague en verre (2.6.6). */
    page: Backdrop,
    /** Les bords à laisser libres : la fenêtre prend tout l'écran (4.17.0), et le dépasse un peu. */
    edges: PaddingValues,
    onDownload: (String) -> Unit,
    onOpenArtist: (ChannelItem) -> Unit,
    onOpenAlbum: (MusicCollection) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = musicNow()
    val playing = PlayerHolder.isPlaying.collectAsState().value && now != null
    val favorites = remember { Favorites.get(context) }
    val favoriteList by favorites.items.collectAsState()
    val liked = now?.url?.let { url -> favoriteList.any { it.url == url } } == true
    val canSkip = PlayerHolder.queue.collectAsState().value.size > 1 || PlayerHolder.autoMix.collectAsState().value
    val shuffle by PlayerHolder.shuffle.collectAsState()
    val repeat by PlayerHolder.repeat.collectAsState()
    val timer by PlayerHolder.sleepTimer.collectAsState()
    val local = LocalMusic.isLocal(now?.url)
    val live = now?.live == true

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun skip(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { toast(context.getString(R.string.radio_station_failed)) } }
    }
    /** Le morceau en cours, comme élément de liste (favoris, playlists). */
    fun current(): VideoItem? = now?.let { n ->
        PlayerHolder.queue.value.firstOrNull { it.url == n.url }
            ?: VideoItem(n.url, n.title, n.channel, n.thumbnail, isLive = n.live, album = n.album, artistId = n.artistId, albumId = n.albumId)
    }
    val glass = rememberBackdrop()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // 4.0.0 : plus de ralenti à 30 images par seconde quand le téléphone affiche quelque chose
    // par-dessus (volet, centre de contrôle, barre de volume, 3.11.5) : le halo et la vague restent à 60

    // La fenêtre se ferme en la tirant vers le bas, ou avec retour (et par l'action « réduire » de TalkBack)
    val minimize = stringResource(R.string.player_minimize)
    Box(Modifier.fillMaxSize().semantics { dismiss(minimize) { state.collapse(); true } }) {
        // Le fond, que réfractent les boutons : un dégradé de la couleur de la pochette vers la nuit (il
        // change avec le morceau). Plus d'image de la pochette dessous (2.11.5) : la couleur suffit, et
        // l'image agrandie se voyait en pixels
        // La pochette du morceau (4.0.0) : celle de son album, la même que dans les listes et la capsule
        val art = rememberArtwork(now)
        val coverColor by rememberCoverColor(art)
        Box(
            Modifier
                .fillMaxSize()
                .backdropSource(glass)
                // Plus transparent (2.4.0) : le voile laisse voir la page derrière la vitre, assez sombre
                // en bas pour lire les détails
                .background(
                    Brush.verticalGradient(
                        0f to coverColor.copy(alpha = 0.55f),
                        0.6f to lerp(coverColor, Pelage.Nuit, 0.6f).copy(alpha = 0.66f),
                        1f to Pelage.Nuit.copy(alpha = 0.8f),
                    ),
                ),
        )

        // Sous les commandes : l'artiste et l'album (on fait défiler la fenêtre)
        val scroll = rememberScrollState()
        LaunchedEffect(state.open) { if (!state.open) scroll.scrollTo(0) }
        LaunchedEffect(now?.url) { scroll.animateScrollTo(0) }
        // Le fond des boutons neumorphiques (3.9.0) : le milieu du dégradé de la fenêtre, opaque
        val neuBase = lerp(coverColor, Pelage.Nuit, 0.62f)
        androidx.compose.runtime.CompositionLocalProvider(app.mikeneko.ui.components.LocalNeuBase provides neuBase, app.mikeneko.ui.components.LocalNeuAccent provides app.mikeneko.ui.components.vivid(coverColor)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Les morceaux de la fenêtre, rangés en colonne (portrait) ou en deux parties (paysage)
            // 4.4.0 : plus de ligne du haut (réduire, « Musique ») : la pochette prend la place.
            val coverArt: @Composable () -> Unit = {
                // 4.11.0 : le bouton des paroles les fait apparaître à la place de la pochette, et la ramène
                val lyrics = state.lyricsOpen && now != null && !live
                androidx.activity.compose.BackHandler(enabled = lyrics) { state.lyricsOpen = false }
                val turned by animateFloatAsState(if (lyrics) 1f else 0f, tween(450), label = "paroles")
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(contentAlignment = Alignment.Center) {
                        // Derrière la pochette (3.9.0) : des lumières qui tapent avec la basse et les temps forts
                        // (sous les paroles, la lumière baisse : le texte reste lisible)
                        if (now != null && !live) CoverLights(coverColor, art, Modifier.matchParentSize().graphicsLayer {
                            alpha = 1f - 0.75f * turned
                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha // (sinon la lumière est coupée au carré de la pochette)
                        })
                        // 4.4.0 : plus grande (avant, 90 % de la largeur). 4.11.0 : un glissé change de morceau
                        Box(Modifier.fillMaxWidth().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
                            if (turned < 1f) {
                                SwipeCover(now, art, Modifier.fillMaxSize().graphicsLayer {
                                    alpha = (1f - turned * 1.6f).coerceIn(0f, 1f)
                                    scaleX = 1f - 0.08f * turned
                                    scaleY = scaleX
                                })
                            }
                        }
                    }
                    // 4.11.1 : toute la place, bord à bord (dans le carré de la pochette, une seule phrase tenait)
                    if (lyrics || turned > 0f) {
                        LyricsInPlace(Modifier.fillMaxSize().then(if (landscape) Modifier else Modifier.layout { measurable, constraints ->
                            // En hauteur aussi : par-dessus la marge de la pochette, jusqu'en haut
                            val more = COVER_TOP.roundToPx()
                            val placeable = measurable.measure(constraints.copy(minHeight = constraints.maxHeight + more, maxHeight = constraints.maxHeight + more))
                            layout(placeable.width, constraints.maxHeight) { placeable.place(0, -more) }
                        }).graphicsLayer {
                            alpha = (turned * 1.6f - 0.6f).coerceIn(0f, 1f)
                            scaleX = 0.92f + 0.08f * turned
                            scaleY = scaleX
                        })
                    }
                }
            }
            val titleRow: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // 4.4.2 : 14 dp d'écart avec la croix / le cœur (le titre qui défile venait les toucher)
                    Column(Modifier.weight(1f).padding(end = 14.dp)) {
                        // 4.4.1 : sur une seule ligne, qui défile quand le titre est trop long (la pochette garde la place)
                        Text(
                            now?.title ?: stringResource(R.string.radio_pick),
                            Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                            style = TextStyle(fontFamily = Rounded, color = Pelage.Texte, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
                            maxLines = 1,
                        )
                        Text(now?.channel.orEmpty(), style = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 14.sp, shadow = GlassTextShadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // 4.3.2 : « Pas pour moi » : plus proposé pendant un mois, et on passe au suivant. 4.4.0 : pas sur
                    // un morceau aimé (cœur plein) ; elle revient si on retire le cœur
                    if (!liked) {
                        ConnectedButton(MkIcons.Close, stringResource(R.string.not_for_me), first = true, last = false, Modifier.size(HEART_WIDTH, 46.dp), enabled = now != null && !live) {
                            current()?.let { item ->
                                app.mikeneko.data.NotForMe.hide(item.url)
                                toast(context.getString(R.string.not_for_me_done))
                                if (canSkip) skip { PlayerHolder.next(context) }
                            }
                        }
                        Spacer(Modifier.width(app.mikeneko.ui.components.CONNECTED_GAP))
                    }
                    ConnectedButton(
                        if (liked) MkIcons.HeartFilled else MkIcons.Heart,
                        stringResource(if (liked) R.string.favorite_remove else R.string.favorite_add),
                        first = liked,
                        last = true,
                        Modifier.size(HEART_WIDTH, 46.dp),
                        content = if (liked) Pelage.Rose else Color.White,
                        enabled = now != null,
                    ) {
                        current()?.let { item ->
                            val added = favorites.toggle(item)
                            toast(context.getString(if (added) R.string.favorite_added else R.string.favorite_removed))
                        }
                    }
                }
            }
            val away = app.mikeneko.ui.components.soundElsewhere()
            val awayName: @Composable () -> Unit = {
                if (away != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(app.mikeneko.ui.components.kindIcon(away), null, tint = Pelage.RouxClair, modifier = Modifier.size(16.dp))
                    Text(away.name, Modifier.padding(start = 6.dp), color = Pelage.RouxClair, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // Paysage sur un écran bas : des boutons un peu plus petits, pour que tout tienne sans défiler
            val compact = landscape && maxHeight - edges.calculateTopPadding() - edges.calculateBottomPadding() < 320.dp
            val controls: @Composable () -> Unit = {
                if (live) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Tag(stringResource(R.string.live_badge), background = Pelage.Roux)
                        Text(stringResource(R.string.radio_screen_off), style = TextStyle(fontFamily = Rounded, color = Color(0xFFEDE6DF), fontSize = 13.sp, shadow = GlassTextShadow))
                    }
                } else if (now != null) {
                    TrackProgress(now?.url, state.open)
                }
                // 4.17.0 : la rangée est serrée sous la barre de progression (les boutons ont beaucoup de vide autour du symbole)
                Row(Modifier.fillMaxWidth().height(if (compact) 52.dp else 60.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    ModeToggle(MkIcons.Shuffle, stringResource(if (shuffle) R.string.shuffle_off else R.string.shuffle_on), active = shuffle) {
                        PlayerHolder.setShuffle(!shuffle)
                    }
                    TransportButton(MkIcons.Previous, stringResource(R.string.radio_previous), enabled = canSkip || (now != null && !live), size = if (compact) 54.dp else 62.dp) { skip { PlayerHolder.previous(context) } }
                    PlayButton(playing, size = if (compact) 60.dp else 80.dp) { if (now != null) PlayerHolder.togglePlay() } // pas la vidéo qui joue peut-être en ce moment
                    TransportButton(MkIcons.Next, stringResource(R.string.radio_next), enabled = canSkip, size = if (compact) 54.dp else 62.dp) { skip { PlayerHolder.next(context) } }
                    ModeToggle(
                        if (repeat == Repeat.One) MkIcons.RepeatOne else MkIcons.Repeat,
                        stringResource(
                            when (repeat) {
                                Repeat.Off -> R.string.repeat_off
                                Repeat.All -> R.string.repeat_all
                                Repeat.One -> R.string.repeat_one
                            },
                        ),
                        active = repeat != Repeat.Off,
                    ) { PlayerHolder.cycleRepeat() }
                }
                // Sous les commandes : les appareils (cast, Bluetooth) et partager, juste les symboles ; entre les deux, le son
                // (codec, débit) et où il sort, ou l'appareil qui l'a (4.13.0). 4.17.0 : au-dessus de la pilule en paysage aussi (un peu plus petits sur un
                // écran bas, [compact]), et le minuteur est toujours dedans
                val side = if (compact) 40.dp else 48.dp
                val share: @Composable () -> Unit = {
                    if (local) Spacer(Modifier.size(side)) else ShareButton(enabled = now != null, size = side) { now?.let { shareLink(context, it.title, it.url) } }
                }
                Row(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    app.mikeneko.ui.components.DevicesButton(size = side)
                    Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        if (app.mikeneko.ui.components.togetherNow()) app.mikeneko.ui.components.TogetherLine()
                        else if (now != null && away != null) awayName()
                        else if (now != null) SoundInfo(now?.url)
                    }
                    share()
                }
                Spacer(Modifier.height(if (compact) 2.dp else 6.dp))
                // 3.9.0 : un plateau creusé dans la fenêtre ; 4.17.0 : une pilule coupée en segments (groupe connecté
                // Material 3), comme les filtres de la recherche
                Row(
                    Modifier.fillMaxWidth().height(if (compact) 48.dp else 54.dp).onGloballyPositioned { state.lyricsAnchor = it.boundsInWindow() },
                    horizontalArrangement = Arrangement.spacedBy(app.mikeneko.ui.components.CONNECTED_GAP),
                ) {
                    val slot = Modifier.weight(1f).fillMaxHeight()
                    ConnectedButton(MkIcons.Queue, stringResource(R.string.queue), first = true, last = false, slot) {
                        if (PlayerHolder.queue.value.isEmpty()) toast(context.getString(R.string.queue_empty)) else state.queueOpen = true
                    }
                    ConnectedButton(MkIcons.Lyrics, stringResource(if (state.lyricsOpen) R.string.lyrics_close else R.string.lyrics), first = false, last = false, slot, enabled = !live && now != null, active = state.lyricsOpen) { state.lyricsOpen = !state.lyricsOpen }
                    // Les effets audio (3.3.0)
                    ConnectedButton(MkIcons.Equalizer, stringResource(R.string.audio_effects), first = false, last = false, slot, enabled = !live && now != null) { state.effectsOpen = true }
                    ConnectedButton(MkIcons.PlaylistAdd, stringResource(R.string.playlist_add), first = false, last = false, slot, enabled = now != null) {
                        current()?.let { MusicSheet.open.value = MusicSheet.AddToPlaylist(it) }
                    }
                    if (!local) ConnectedButton(MkIcons.Download, stringResource(R.string.download), first = false, last = false, slot, enabled = now != null && !live) { now?.url?.let(onDownload) }
                    SleepSegment(timer != SleepTimer.Off, slot)
                }
            }
            // En fond de la fenêtre : le spectre en vague continue qui monte du bas, derrière les
            // boutons (2.6.2 ; avant, des barres au-dessus de la progression qui poussaient tout vers le bas)
            if (now != null && !live) {
                SpectrumWave(
                    state.open,
                    coverColor,
                    // 4.11.0 : la fenêtre est de nouveau en verre : la vague réfracte la page derrière elle, adoucie
                    // et assombrie (en 4.4.2, on en voyait des bouts nets autour du bouton Appareils)
                    page,
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(maxHeight * if (landscape) 0.46f else 0.28f),
                    throughWindow = true,
                )
            }
            val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
            val edgeTop = edges.calculateTopPadding()
            val edgeBottom = edges.calculateBottomPadding()
            val edgeStart = edges.calculateStartPadding(direction)
            val edgeEnd = edges.calculateEndPadding(direction)
            if (landscape) {
                // Paysage : la pochette à gauche, le reste à droite (qui défile : artiste, album).
                // 4.14.0 : la fenêtre a toute la hauteur, tous les boutons se voient
                val tall = maxHeight - LANDSCAPE_TOP - LANDSCAPE_BOTTOM - edgeTop - edgeBottom
                val side = minOf(tall, maxWidth * 0.42f)
                Row(Modifier.fillMaxSize().padding(start = 18.dp + edgeStart, end = 18.dp + edgeEnd, top = LANDSCAPE_TOP + edgeTop), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Box(Modifier.width(side).height(tall).zIndex(-1f)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { coverArt() }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().nestedScroll(state.scrollConnection).verticalScroll(scroll)) {
                        Column(Modifier.fillMaxWidth().heightIn(min = tall), verticalArrangement = Arrangement.SpaceBetween) {
                            titleRow()
                            Column { controls() }
                        }
                        Spacer(Modifier.height(LANDSCAPE_BOTTOM + edgeBottom))
                        MusicDetails(now, wanted = state.open, onOpenArtist, onOpenAlbum)
                    }
                }
            } else {
                // 4.4.2 : plus de bout de « Artiste » qui dépasse en bas : l'interface descend jusqu'en bas de la
                // fenêtre (les détails restent en faisant défiler)
                val page = maxHeight
                Column(Modifier.fillMaxSize().nestedScroll(state.scrollConnection).verticalScroll(scroll)) {
                    Column(
                        // 4.4.2 : 8 dp de marge en bas : le bas de la fenêtre rognait le plateau des actions
                        Modifier.fillMaxWidth().height(page).padding(start = 18.dp + edgeStart, end = 18.dp + edgeEnd, top = edgeTop, bottom = edgeBottom + 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // La pochette prend la place qui reste. Dessinée avant les autres (3.10.1) : son halo
                        // passait par-dessus les boutons du haut
                        Box(Modifier.weight(1f).fillMaxWidth().padding(top = COVER_TOP, bottom = 6.dp).zIndex(-1f), contentAlignment = Alignment.Center) { coverArt() }
                        titleRow()
                        controls()
                    }
                    Box(Modifier.padding(start = edgeStart, end = edgeEnd, bottom = edgeBottom)) { MusicDetails(now, wanted = state.open, onOpenArtist, onOpenAlbum) }
                }
            }
            // 4.18.0 : la longue flèche, juste un signe (ni fond, ni bouton) : on glisse vers le bas pour fermer. Elle laisse
            // passer le doigt, et s'efface quand on fait défiler vers les détails : là, glisser remonte d'abord la page
            Icon(
                MkIcons.ChevronWide,
                null,
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = edgeTop + if (landscape) 0.dp else 3.dp)
                    .size(width = if (landscape) 44.dp else 56.dp, height = if (landscape) 11.dp else 14.dp)
                    .graphicsLayer { alpha = (1f - scroll.value / 48.dp.toPx()).coerceIn(0f, 1f) },
            )
        }
        }
    }
}

/**
 * Une nouvelle image de la vague au plus toutes les 7 ms : à chaque image, 120 par seconde (4.1.0, avec
 * l'appli à 120 Hz ; 60 depuis 3.11.1, 30 depuis 2.10.4). Un peu moins que 8,3 ms, pour le léger
 * flottement du rythme des images.
 */
private const val WAVE_FRAME_NANOS = 7_000_000L

/** En paysage (4.14.0) : les marges du haut et du bas (celle-ci passe sous le trait des gestes). */
private val LANDSCAPE_TOP = 12.dp
private val LANDSCAPE_BOTTOM = 16.dp

/** L'air au-dessus de la pochette. */
private val COVER_TOP = 22.dp // 4.18.0 : 18 → 22, la longue flèche y tient

/** Ce qui dépasse sous les commandes : le titre de la première section, pour montrer qu'on peut faire défiler. */
private val DETAILS_PEEK = 36.dp // 4.4.2 : 44 → 36 dp, pour la pochette

private const val DETAILS_DELAY_MS = 500L

/** Sous le lecteur : l'artiste (vers sa page) et l'album du morceau (vers l'album). */
@Composable
internal fun MusicDetails(now: NowPlaying?, wanted: Boolean, onOpenArtist: (ChannelItem) -> Unit, onOpenAlbum: (MusicCollection) -> Unit) {
    if (now == null || LocalMusic.isLocal(now.url)) {
        Spacer(Modifier.height(DETAILS_PEEK))
        return
    }
    val artist = cleanArtist(now.channel)
    // Cherchés dès que le lecteur est ouvert (4.17.0 ; avant, seulement une fois qu'on faisait défiler : on voyait
    // l'image arriver), un instant après le début du morceau : passer vite des morceaux ne demande rien
    var asked by remember(now.url) { mutableStateOf(false) }
    LaunchedEffect(now.url, wanted) {
        if (!wanted || asked) return@LaunchedEffect
        delay(DETAILS_DELAY_MS)
        asked = true
    }
    val album by produceState<MusicCollection?>(null, now.url, asked) {
        value = null
        if (asked && !now.live) value = runCatching { Music.albumOf(artist, now.description, now.albumId) }.getOrNull()
    }
    // L'artiste de YouTube Music (4.0.0) : sa photo vient de sa chaîne à lui (pas de la chaîne qui a mis la vidéo en ligne).
    // remember(artistId) (4.2.0) : produceState garde sa valeur quand ses clés changent, et la carte gardait la page
    // de l'artiste du morceau d'avant
    val photo by key(now.artistId) {
        produceState(now.artistId?.let { YTMusic.cachedArtistPhoto(it) }, asked) {
            val id = now.artistId
            if (id != null && value == null && asked) value = YTMusic.artistPhoto(id)
        }
    }
    val avatar = photo ?: now.channelAvatar
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DetailsTitle(stringResource(R.string.music_about_artist))
        DetailsCard(avatar, round = true, title = artist, subtitle = formatCount(now.channelSubscribers).ifEmpty { null }?.let { stringResource(R.string.subscribers_count, it) }) {
            onOpenArtist(ChannelItem(now.channelUrl.orEmpty(), now.artistId?.let { YTMusic.cachedArtist(it)?.name } ?: artist, avatar, now.artistId ?: now.channelUrl?.let(::channelIdFrom), now.channelSubscribers))
        }
        album?.let { found ->
            DetailsTitle(stringResource(R.string.music_about_album), Modifier.padding(top = 8.dp))
            DetailsCard(rememberArtwork(found), round = false, title = found.title, subtitle = found.artist.ifEmpty { null }) { onOpenAlbum(found) }
        }
    }
}

@Composable
private fun DetailsTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.height(DETAILS_PEEK - 10.dp).wrapContentHeight(Alignment.CenterVertically),
        style = TextStyle(fontFamily = Rounded, color = Pelage.Texte, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
    )
}

@Composable
private fun DetailsCard(image: Any?, round: Boolean, title: String, subtitle: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(if (round) CircleShape else RoundedCornerShape(12.dp)).background(Pelage.RouxNuit),
        )
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Color(0xFFE3DAD2), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(MkIcons.ChevronRight, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
    }
}

/**
 * Sous la barre (3.2.0) : la qualité du son qui joue (« Opus · 160 kb/s · 48 kHz ») et où il part
 * (le nom du casque Bluetooth, casque filaire, haut-parleur).
 */
@Composable
internal fun SoundInfo(key: String?) {
    val details by PlayerHolder.audioDetails.collectAsState()
    val castSession by app.mikeneko.cast.Cast.session.collectAsState()
    val local = app.mikeneko.ui.components.rememberAudioOutput(key)
    // Pendant le cast (3.4.0) : le son part sur l'appareil
    val output = castSession?.takeIf { it.phase == app.mikeneko.cast.Cast.Phase.Connected }
        ?.let { app.mikeneko.ui.components.AudioOutput(it.device.name, MkIcons.Cast) } ?: local
    val style = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 12.sp, fontWeight = FontWeight.Bold, shadow = GlassTextShadow)
    // 4.4.1 : entre le bouton Appareils et la lune, sur deux lignes centrées : le son, puis où il sort (pendant
    // le cast, l'appareil : la capsule « Lecture sur … » d'avant n'est plus là, le bouton Appareils est roux)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        details?.let { d ->
            val khz = d.sampleRate.takeIf { it > 0 }?.let { rate ->
                val k = rate / 1000.0
                if (k % 1.0 == 0.0) "${k.toInt()} kHz" else String.format(java.util.Locale.getDefault(), "%.1f kHz", k)
            }
            Text(listOfNotNull(d.codec, d.kbps?.let { "$it kb/s" }, khz).joinToString(" · "), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        output?.let { o ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(o.icon, null, tint = Color(0xFFE3DAD2), modifier = Modifier.size(14.dp))
                Text(o.label, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

/** La barre de progression du morceau, qu'on peut faire glisser, avec le temps écoulé et la durée. */
@Composable
internal fun TrackProgress(key: String?, active: Boolean) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(key, active) {
        do { // caché : une seule lecture, pas de mise à jour continue
            val (p, d) = PlayerHolder.progress()
            position = p
            duration = d
            buffered = PlayerHolder.bufferedPosition()
            delay(250)
        } while (active)
    }
    val shown = scrub?.let { (it * duration).toLong() } ?: position
    // La barre avance à chaque image (4.1.0), les temps affichés restent à la seconde
    val fraction = app.mikeneko.ui.components.rememberPlayerFraction(key, active)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        ProgressWithSegments(
            progress = { fraction.floatValue },
            segments = emptyList(),
            buffered = if (duration > 0) buffered.toFloat() / duration else 0f,
            onSeek = { f -> if (duration > 0) PlayerHolder.seekTo((f * duration).toLong()) },
            onScrub = { scrub = it },
        )
        val preset by PlayerHolder.audioPreset.collectAsState()
        val clock = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 12.sp, fontWeight = FontWeight.Bold, shadow = GlassTextShadow)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatClock(shown), style = clock)
            // L'effet audio en cours (3.3.0), au milieu de la ligne des temps, de la couleur du thème.
            // 3.7.0 : ici plutôt que sur une ligne à lui, qui poussait les boutons hors de la fenêtre
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                if (preset != app.mikeneko.player.AudioPreset.Normal) {
                    Text(
                        app.mikeneko.ui.components.presetName(preset),
                        style = clock.copy(color = Pelage.RouxClair, textAlign = TextAlign.Center),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(if (duration > 0) formatClock(duration) else "", style = clock)
        }
    }
}

// ---- Les boutons du lecteur musique : Material 3 (3.8.0), neumorphiques (3.9.0), en gelée (4.3.2, voir
// NeuButton)

/** Un bouton rond en relief ; [container] : une autre couleur que le fond (le minuteur en marche). */
@Composable
internal fun TonalButton(
    icon: ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    container: Color? = null,
    content: Color = Color.White,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = app.mikeneko.ui.components.NeuButton(icon, label, size = size, fill = container, content = content, enabled = enabled, onClick = onClick)

/**
 * Les 5 boutons de lecture (4.3.2, à la demande) : juste le symbole, en grand, sans fond ; l'appui garde son
 * enfoncement, son rebond et sa micro-vibration.
 */
@Composable
internal fun TransportButton(icon: ImageVector, label: String, enabled: Boolean = true, size: androidx.compose.ui.unit.Dp = 62.dp, onClick: () -> Unit) =
    app.mikeneko.ui.components.NeuButton(icon, label, size = size, iconSize = size * 0.68f, enabled = enabled, bare = true, onClick = onClick)

/** Lecture / pause : le plus grand des symboles. */
@Composable
internal fun PlayButton(playing: Boolean, size: androidx.compose.ui.unit.Dp = 80.dp, onClick: () -> Unit) {
    app.mikeneko.ui.components.NeuButton(
        if (playing) MkIcons.Pause else MkIcons.Play,
        stringResource(if (playing) R.string.pause else R.string.play),
        size = size,
        iconSize = size * 0.78f,
        bare = true,
        onClick = onClick,
    )
}

/** Aléatoire / répéter : juste le symbole (4.3.2) ; actif, de la couleur du thème avec un point dessous. */
@Composable
internal fun ModeToggle(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Box(Modifier.semantics { stateDescription = if (active) "✓" else "" }, contentAlignment = Alignment.Center) {
        app.mikeneko.ui.components.NeuButton(
            icon,
            label,
            size = 52.dp,
            content = if (active) Pelage.RouxClair else Color.White.copy(alpha = 0.85f),
            iconSize = 30.dp,
            checked = active,
            bare = true,
            onClick = onClick,
        )
        if (active) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp).size(4.dp).clip(CircleShape).background(Pelage.RouxClair))
    }
}

/** La largeur de ✕ et du cœur, les deux moitiés de leur pilule. */
internal val HEART_WIDTH = 50.dp
private val SEGMENT_INNER = 7.dp

/**
 * Un segment d'une pilule coupée (4.17.0, groupe connecté Material 3) : rond aux bouts ([first], [last]), petits coins
 * entre les segments. [active] : il devient une pilule entière de la couleur du thème. Appuyé, ses coins s'arrondissent.
 * La couleur vient de la pochette, comme la fenêtre.
 */
@Composable
private fun ConnectedSegment(first: Boolean, last: Boolean, modifier: Modifier = Modifier, active: Boolean = false, pressed: Boolean = false, content: @Composable () -> Unit) {
    val coin = androidx.compose.animation.core.spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.6f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
    val inner = if (pressed) 16.dp else SEGMENT_INNER
    val start by androidx.compose.animation.core.animateDpAsState(if (first || active) 27.dp else inner, coin, label = "coin début")
    val end by androidx.compose.animation.core.animateDpAsState(if (last || active) 27.dp else inner, coin, label = "coin fin")
    val tone = lerp(app.mikeneko.ui.components.LocalNeuBase.current, Color.White, if (pressed) 0.24f else 0.14f)
    val color by animateColorAsState(if (active) Pelage.RouxClair else tone, label = "segment")
    // (le ressort passe un peu sous zéro : un coin négatif ferait planter la forme)
    val shape = RoundedCornerShape(topStart = start.coerceAtLeast(0.dp), bottomStart = start.coerceAtLeast(0.dp), topEnd = end.coerceAtLeast(0.dp), bottomEnd = end.coerceAtLeast(0.dp))
    Box(modifier.clip(shape).background(color), contentAlignment = Alignment.Center) { content() }
}

/** Le minuteur, au bout de la pilule ; en marche, son segment est plein. */
@Composable
internal fun SleepSegment(running: Boolean, modifier: Modifier) =
    ConnectedButton(MkIcons.Moon, stringResource(if (running) R.string.sleep_timer_active else R.string.sleep_timer), first = false, last = true, modifier, active = running) {
        PlayerHolder.settingsPage.value = SettingsPage.Minuteur
    }

/** Partager, en face du bouton des appareils. */
@Composable
internal fun ShareButton(enabled: Boolean, size: androidx.compose.ui.unit.Dp = 48.dp, onClick: () -> Unit) =
    app.mikeneko.ui.components.NeuButton(MkIcons.ShareNodes, stringResource(R.string.share), size = size, iconSize = size * 0.52f, content = Color.White.copy(alpha = 0.85f), enabled = enabled, bare = true, onClick = onClick)

/** Un segment qui est un bouton : juste son symbole. */
@Composable
internal fun ConnectedButton(
    icon: ImageVector,
    label: String,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    content: Color = Color.White,
    onClick: () -> Unit,
) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val view = androidx.compose.ui.platform.LocalView.current
    ConnectedSegment(first, last, modifier, active, pressed) {
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            },
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (active) Pelage.Encre else content
            Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = 0.35f), modifier = Modifier.size(23.dp))
        }
    }
}

/**
 * Le spectre en fréquence de ce qui joue ([AudioSpectrum]), en vague continue qui monte du bas de la
 * fenêtre (graves à gauche, aigus à droite), de la couleur de la pochette (comme la fenêtre, en plus
 * vif, 2.6.4) et qui s'efface vers le bas. Android 13+ : en liquid glass ([LiquidWave]) ; avant, dessinée. Elle retombe en un
 * filet en pause. Elle ne montre pas la progression : c'est le rôle de la barre (2.6.3).
 */
@OptIn(UnstableApi::class)
@Composable
internal fun SpectrumWave(
    active: Boolean,
    cover: Color,
    backdrop: Backdrop,
    modifier: Modifier,
    /** [backdrop] est la page derrière la fenêtre en verre : adoucie et assombrie comme par la fenêtre. */
    throughWindow: Boolean = false,
) {
    val me = remember { Any() }
    DisposableEffect(active) {
        fun watch(on: Boolean) {
            AudioSpectrum.watch(me, on)
            app.mikeneko.data.NearbyPlay.showWave(AudioSpectrum.listening) // (le son est ailleurs : sa vague arrive par le réseau, 4.14.0)
        }
        watch(active)
        onDispose {
            watch(false)
            if (!AudioSpectrum.listening) BeatLights.calm() // (la pochette ne reste pas gonflée)
        }
    }
    // En cast, le son est sur l'appareil : le morceau est relu ici, muet, tant que le lecteur est à l'écran (4.18.0)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, lifecycle) {
        if (active) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { PlayerHolder.hearCast() }
    }
    val playing by PlayerHolder.isPlaying.collectAsState()
    val level by animateFloatAsState(if (playing) 1f else 0f, tween(500), label = "spectre")
    // La couleur de la fenêtre est la pochette assombrie : on la ravive pour la vague
    val bright = remember(cover) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(cover.toArgb(), hsv)
        hsv[1] = (hsv[1] * 0.9f).coerceAtMost(0.75f)
        hsv[2] = 0.95f
        Color(android.graphics.Color.HSVToColor(hsv))
    }
    val color by animateColorAsState(bright, tween(600), label = "vague")
    // Le son arrive par gros paquets (~4 par seconde) : on le garde, et à chaque image de l'écran on
    // analyse l'endroit où en est une tête de lecture qui avance en temps réel, une demi-seconde
    // derrière le dernier son reçu (il est encore dans le tampon du haut-parleur). Fluide (2.5.2).
    val bands = remember { FloatArray(AudioSpectrum.BANDS) }
    val smooth = remember { FloatArray(AudioSpectrum.BANDS) }
    val levels = remember { FloatArray(WAVE_POINTS) }
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        if (!active) {
            BeatLights.calm()
            return@LaunchedEffect
        }
        val head = WaveHead()
        var last = 0L
        var drawn = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.0 else (now - last) / 1e9
                last = now
                val playhead = head.move(dt, PlayerHolder.isPlaying.value, PlayerHolder.waveSpeed(), AudioSpectrum.written, AudioSpectrum.sampleRate, AudioSpectrum.epoch)
                // Pas à chaque image d'écran (2.10.4 : elle occupait la puce graphique en continu, les
                // animations du système ramaient) : 30 par seconde, puis 60 depuis 3.11.1, toujours 60 depuis 4.0.0
                if (now - drawn < WAVE_FRAME_NANOS) return@withFrameNanos
                val steps = if (drawn == 0L) 1f else ((now - drawn) / 1e9f * 30f).coerceIn(0.1f, 3f)
                drawn = now
                val beat = if (app.mikeneko.data.NearbyPlay.following) {
                    val at = PlayerHolder.progress().first
                    app.mikeneko.data.NearbyWave.bandsAt(at, bands, steps)
                    if (PlayerHolder.isPlaying.value) app.mikeneko.data.NearbyWave.beat(at) else 0f
                } else {
                    AudioSpectrum.bandsAt(playhead, bands, steps, head.dry)
                    if (PlayerHolder.isPlaying.value) app.mikeneko.player.BeatDetector.take(playhead) else 0f
                }
                BeatLights.feed(bands, PlayerHolder.isPlaying.value, now, beat) // les lumières de la pochette (3.9.0)
                // Lissée avec ses voisines : une vague, pas des pics isolés
                for (i in bands.indices) {
                    val l = bands[(i - 1).coerceAtLeast(0)]
                    val r = bands[(i + 1).coerceAtMost(bands.size - 1)]
                    smooth[i] = l * 0.25f + bands[i] * 0.5f + r * 0.25f
                    levels[i] = smooth[i] * level
                }
                frame++
            }
        }
    }
    // Sur une TV (4.6.0), la vague dessinée en courbes : le shader du verre liquide tenait 18 images/s sur leur puce
    if (liquidWaveSupported && !LocalTv.current) {
        LiquidWave(backdrop, levels, frame = { frame }, color = { color }, modifier = modifier, soften = if (throughWindow) 26.dp else 0.dp, veil = if (throughWindow) lerp(cover, Pelage.Nuit, 0.6f).copy(alpha = 0.72f) else Color.Transparent)
        return
    }
    val line = remember { Path() }
    val wave = remember { Path() }
    Canvas(modifier) {
        frame // relu ici : seulement un nouveau dessin à chaque image, pas une recomposition
        val count = smooth.size
        val min = 3.dp.toPx()
        val w = size.width
        val h = size.height
        fun x(i: Int) = i * w / (count - 1)
        fun y(i: Int) = h - (min + levels[i] * (h - min)).coerceAtMost(h)
        // La crête (seule à avoir un trait), puis la vague pleine fermée par le bas de la fenêtre
        line.reset()
        line.moveTo(x(0), y(0))
        line.lineTo((x(0) + x(1)) / 2, (y(0) + y(1)) / 2)
        for (i in 1 until count - 1) {
            line.quadraticTo(x(i), y(i), (x(i) + x(i + 1)) / 2, (y(i) + y(i + 1)) / 2)
        }
        line.lineTo(x(count - 1), y(count - 1))
        wave.reset()
        wave.addPath(line)
        wave.lineTo(w, h)
        wave.lineTo(0f, h)
        wave.close()
        // Le dégradé part de la crête la plus haute : la vague reste colorée même quand elle est basse,
        // et s'efface vers le bas de la fenêtre (2.6.3)
        var crest = h
        for (i in 0 until count) crest = minOf(crest, y(i))
        drawPath(wave, Brush.verticalGradient(
            0f to color.copy(alpha = 0.8f),
            0.4f to color.copy(alpha = 0.4f),
            1f to color.copy(alpha = 0f),
            startY = crest,
            endY = crest + (h - crest) * 0.9f + 1f,
        ))
        drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
