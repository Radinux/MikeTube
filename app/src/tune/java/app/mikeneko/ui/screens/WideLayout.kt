package app.mikeneko.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.basicMarquee
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.mikeneko.R
import app.mikeneko.data.ChannelItem
import app.mikeneko.data.Favorites
import app.mikeneko.data.LocalMusic
import app.mikeneko.data.MusicCollection
import app.mikeneko.data.NearbyPlay
import app.mikeneko.ui.components.CastPicker
import app.mikeneko.ui.components.NearbyTake
import app.mikeneko.ui.components.kindIcon
import app.mikeneko.ui.components.rememberNearbyFraction
import app.mikeneko.data.Playlists
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatClock
import app.mikeneko.data.pinnedFirst
import app.mikeneko.player.AppVolume
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.Repeat
import app.mikeneko.player.SettingsPage
import app.mikeneko.player.SleepTimer
import app.mikeneko.ui.PLAYER_BAR_HEIGHT
import app.mikeneko.ui.SIDEBAR_WIDTH
import app.mikeneko.ui.components.Capsule
import app.mikeneko.ui.components.DockTab
import app.mikeneko.ui.components.EmptyCat
import app.mikeneko.ui.components.LocalNeuAccent
import app.mikeneko.ui.components.LocalNeuBase
import app.mikeneko.ui.components.Mascot
import app.mikeneko.ui.components.NeuButton
import app.mikeneko.ui.components.ProgressWithSegments
import app.mikeneko.ui.components.Tag
import app.mikeneko.ui.components.coverModel
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.components.rememberCoverColor
import app.mikeneko.ui.components.rememberPlayerFraction
import app.mikeneko.ui.components.shareLink
import app.mikeneko.ui.components.tonal
import app.mikeneko.ui.components.vivid
import app.mikeneko.ui.glass.Backdrop
import app.mikeneko.ui.glass.LiquidGlass
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.GlassTextShadow
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.Rounded
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Le grand écran (tablette en paysage, ordinateur) : la barre latérale à gauche, la barre de lecture en bas, et le
// lecteur ouvert en plein écran (la pochette et les commandes à gauche, paroles / file / à propos à droite).
// Le téléphone (portrait et paysage) garde le dock, la pilule et sa fenêtre.

/** Ce que montre la partie droite du lecteur ouvert du grand écran. */
enum class WidePanel { Lyrics, Queue, About }

// ---- La barre latérale

/**
 * La barre latérale en verre : le nom de l'appli, les onglets du dock ([tabs], [selected] : l'onglet actif, -1 =
 * aucun), puis tes favoris et tes playlists ([page] : la page ouverte, allumée dans la liste).
 */
@Composable
fun WideSidebar(
    backdrop: Backdrop,
    tabs: List<DockTab>,
    selected: Int,
    page: MusicPage?,
    onSelect: (Int) -> Unit,
    onOpen: (MusicPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val favorites by remember { Favorites.get(context) }.items.collectAsState()
    val playlists by remember { Playlists.get(context) }.items.collectAsState()
    LiquidGlass(
        backdrop,
        modifier.width(SIDEBAR_WIDTH),
        cornerRadius = 30.dp,
        bezel = 18.dp,
        refraction = 14.dp,
        tint = Color(0x66100D0B),
        frost = 20.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 14.dp)) {
            Row(Modifier.padding(start = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Mascot(size = 34.dp)
                Text(stringResource(R.string.app_name), style = TextStyle(fontFamily = Rounded, color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold))
            }
            tabs.forEachIndexed { index, tab ->
                val on = index == selected
                SideItem(stringResource(tab.label), on, onClick = { onSelect(index) }) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        Icon(tab.icon, null, tint = if (on) Pelage.RouxClair else Pelage.Texte, modifier = Modifier.size(22.dp))
                    }
                }
            }
            Box(Modifier.padding(horizontal = 12.dp, vertical = 12.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.music_playlists),
                    Modifier.weight(1f),
                    style = TextStyle(fontFamily = Rounded, color = Pelage.Gris, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold),
                )
                Box(
                    Modifier.size(34.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.playlist_new)) {
                        MusicSheet.open.value = MusicSheet.NewPlaylist()
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MkIcons.Plus, stringResource(R.string.playlist_new), tint = Pelage.Texte, modifier = Modifier.size(20.dp))
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item(key = "favoris") {
                    SideItem(stringResource(R.string.favorites_title), page == MusicPage.Favorites, onClick = { onOpen(MusicPage.Favorites) }) {
                        Cover(favorites.firstOrNull { !it.isLive }?.thumbnail, 36.dp, 9.dp, icon = MkIcons.HeartFilled)
                    }
                }
                items(playlists.pinnedFirst(), key = { "pl:" + it.id }) { pl ->
                    SideItem(pl.name, page == MusicPage.MyPlaylist(pl.id), onClick = { onOpen(MusicPage.MyPlaylist(pl.id)) }) {
                        Cover(pl.coverModel(), 36.dp, 9.dp)
                    }
                }
            }
        }
    }
}

/** Une ligne de la barre latérale : son image ([leading]) et son nom, allumée quand c'est l'endroit ouvert. */
@Composable
private fun SideItem(label: String, selected: Boolean, onClick: () -> Unit, leading: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Pelage.Roux.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading()
        Text(
            label,
            color = if (selected) Pelage.RouxClair else Pelage.Texte,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---- La barre de lecture

/**
 * La barre de lecture en verre, en bas de l'écran : le morceau (un clic ouvre le lecteur), les commandes et la
 * progression au milieu, puis paroles, file, volume et l'ouverture du lecteur à droite.
 */
@Composable
fun WidePlayerBar(state: MusicPlayerState, backdrop: Backdrop, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = musicNow()
    val playing = PlayerHolder.isPlaying.collectAsState().value && now != null
    val canSkip = PlayerHolder.queue.collectAsState().value.size > 1 || PlayerHolder.autoMix.collectAsState().value
    val shuffle by PlayerHolder.shuffle.collectAsState()
    val repeat by PlayerHolder.repeat.collectAsState()
    val live = now?.live == true
    // 4.12.1 : la musique joue sur un autre de tes appareils : la barre la montre, et ses commandes vont là-bas
    val elsewhere by NearbyPlay.elsewhere.collectAsState()
    val away = elsewhere
    var devicesOpen by remember { mutableStateOf(false) }
    val localArt = rememberArtwork(now)
    val art: Any? = if (away != null) away.image else localArt
    val shownPlaying = away?.playing ?: playing
    val coverColor by rememberCoverColor(art, fallback = Color(0xFF100D0B))

    fun skip(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { Toast.makeText(context, context.getString(R.string.radio_station_failed), Toast.LENGTH_SHORT).show() } }
    }

    fun open(panel: WidePanel?) {
        if (panel != null) state.widePanel = panel
        state.expand()
    }

    LiquidGlass(
        backdrop,
        modifier.fillMaxWidth().height(PLAYER_BAR_HEIGHT),
        cornerRadius = 28.dp,
        bezel = 20.dp,
        refraction = 18.dp,
        tint = coverColor.copy(alpha = 0.5f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // Le morceau : un clic ouvre le lecteur
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 8.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(enabled = now != null || away != null, role = Role.Button, onClickLabel = stringResource(if (away != null) R.string.devices else R.string.player_open)) { if (away != null) devicesOpen = true else open(null) }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(art, 52.dp, 12.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        away?.title ?: now?.title ?: stringResource(R.string.radio_pick),
                        style = TextStyle(fontFamily = Rounded, color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (away != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(kindIcon(away), null, tint = Pelage.RouxClair, modifier = Modifier.size(15.dp))
                        Text(
                            away.name,
                            Modifier.padding(start = 5.dp),
                            style = TextStyle(fontFamily = Rounded, color = Pelage.RouxClair, fontSize = 13.sp, fontWeight = FontWeight.Bold, shadow = GlassTextShadow),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else Text(
                        now?.channel.orEmpty(),
                        style = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 13.sp, shadow = GlassTextShadow),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Les commandes, et la progression dessous
            Column(Modifier.weight(1.25f).padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BarButton(MkIcons.Shuffle, stringResource(if (shuffle) R.string.shuffle_off else R.string.shuffle_on), active = shuffle && away == null, enabled = away == null) {
                        PlayerHolder.setShuffle(!shuffle)
                    }
                    BarButton(MkIcons.Previous, stringResource(R.string.radio_previous), size = 26.dp, enabled = away != null || canSkip || (now != null && !live)) { if (away != null) NearbyPlay.previous(away) else skip { PlayerHolder.previous(context) } }
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Pelage.Creme)
                            .clickable(role = Role.Button, onClickLabel = stringResource(if (shownPlaying) R.string.pause else R.string.play)) {
                                when {
                                    away?.playing == true -> NearbyPlay.pause(away)
                                    away != null -> NearbyPlay.play(away)
                                    now != null -> PlayerHolder.togglePlay()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (shownPlaying) MkIcons.Pause else MkIcons.Play, stringResource(if (shownPlaying) R.string.pause else R.string.play), tint = Pelage.Encre, modifier = Modifier.size(24.dp))
                    }
                    BarButton(MkIcons.Next, stringResource(R.string.radio_next), size = 26.dp, enabled = away != null || canSkip) { if (away != null) NearbyPlay.next(away) else skip { PlayerHolder.next(context) } }
                    BarButton(
                        if (repeat == Repeat.One) MkIcons.RepeatOne else MkIcons.Repeat,
                        stringResource(
                            when (repeat) {
                                Repeat.Off -> R.string.repeat_off
                                Repeat.All -> R.string.repeat_all
                                Repeat.One -> R.string.repeat_one
                            },
                        ),
                        active = repeat != Repeat.Off && away == null,
                        enabled = away == null,
                    ) { PlayerHolder.cycleRepeat() }
                }
                if (away != null) {
                    ElsewhereProgress(away)
                } else if (live) {
                    Tag(stringResource(R.string.live_badge), background = Pelage.Roux, modifier = Modifier.padding(top = 4.dp))
                } else {
                    BarProgress(now?.url, active = now != null && !state.open)
                }
            }
            // Paroles, file, volume, ouvrir
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (away != null) {
                    NearbyTake(away)
                    BarButton(MkIcons.Devices, stringResource(R.string.devices)) { devicesOpen = true }
                    return@Row
                }
                BarButton(MkIcons.Lyrics, stringResource(R.string.lyrics), enabled = now != null && !live) { open(WidePanel.Lyrics) }
                BarButton(MkIcons.Queue, stringResource(R.string.queue), enabled = now != null) { open(WidePanel.Queue) }
                VolumeControl(Modifier.padding(start = 4.dp))
                BarButton(MkIcons.Expand, stringResource(R.string.player_open), size = 20.dp, enabled = now != null) { open(null) }
            }
        }
    }
    if (devicesOpen) CastPicker(outputs = true) { devicesOpen = false }
}

/** La progression du morceau qui joue sur un autre appareil, en direct ; cliquer dessus l'avance là-bas. */
@Composable
private fun ElsewhereProgress(device: NearbyPlay.Device) {
    val fraction = rememberNearbyFraction(device)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val seconds by remember(device.id, device.durationMs) { derivedStateOf { ((scrub ?: fraction.floatValue) * device.durationMs / 1000).toLong() } }
    val clock = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 12.sp, fontWeight = FontWeight.Bold, shadow = GlassTextShadow)
    Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        if (device.durationMs <= 0) return@Row
        Text(formatClock(seconds * 1000), Modifier.width(48.dp), style = clock.copy(textAlign = TextAlign.End), maxLines = 1)
        ProgressWithSegments(
            progress = { fraction.floatValue },
            segments = emptyList(),
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            onSeek = { f -> NearbyPlay.seek(device, (f * device.durationMs).toLong()) },
            onScrub = { scrub = it },
        )
        Text(formatClock(device.durationMs), Modifier.width(48.dp), style = clock, maxLines = 1)
    }
}

/** Un symbole de la barre de lecture ; [active] : allumé, de la couleur du thème (aléatoire, répéter). */
@Composable
private fun BarButton(icon: ImageVector, label: String, size: androidx.compose.ui.unit.Dp = 22.dp, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val tint = when {
            !enabled -> Color.White.copy(alpha = 0.35f)
            active -> Pelage.RouxClair
            else -> Color.White.copy(alpha = 0.9f)
        }
        Icon(icon, label, tint = tint, modifier = Modifier.size(size))
        if (active) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp).clip(CircleShape).background(Pelage.RouxClair))
    }
}

/** La progression de la barre : le temps écoulé, la barre (on peut cliquer ou glisser dessus), la durée. */
@Composable
private fun BarProgress(key: String?, active: Boolean) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(key, active) {
        do {
            val (p, d) = PlayerHolder.progress()
            position = p
            duration = d
            delay(500)
        } while (active)
    }
    val fraction = rememberPlayerFraction(key, active)
    val shown = scrub?.let { (it * duration).toLong() } ?: position
    val clock = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 12.sp, fontWeight = FontWeight.Bold, shadow = GlassTextShadow)
    Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (key != null) formatClock(shown) else "", Modifier.width(48.dp), style = clock.copy(textAlign = TextAlign.End), maxLines = 1)
        ProgressWithSegments(
            progress = { fraction.floatValue },
            segments = emptyList(),
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            onSeek = { f -> if (duration > 0) PlayerHolder.seekTo((f * duration).toLong()) },
            onScrub = { scrub = it },
        )
        Text(if (duration > 0) formatClock(duration) else "", Modifier.width(48.dp), style = clock, maxLines = 1)
    }
}

/** Le volume : le haut-parleur coupe et remet le son, la réglette le règle. Relu chaque seconde (touches de volume). */
@Composable
private fun VolumeControl(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var level by remember { mutableFloatStateOf(AppVolume.get(context)) }
    var before by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            if (!dragging) level = AppVolume.get(context)
        }
    }
    fun set(value: Float) {
        level = value
        AppVolume.set(context, value)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        BarButton(MkIcons.Speaker, stringResource(R.string.volume), size = 20.dp, active = false) {
            if (level > 0f) {
                before = level
                set(0f)
            } else {
                set(before.takeIf { it > 0f } ?: 0.5f)
            }
        }
        // La même réglette que la progression (sa pilule en verre), le son suit pendant le glissé
        ProgressWithSegments(
            progress = { level },
            segments = emptyList(),
            modifier = Modifier.width(104.dp).padding(start = 2.dp, end = 6.dp),
            color = Pelage.RouxClair,
            onSeek = ::set,
            onScrub = { f ->
                dragging = f != null
                if (f != null) set(f)
            },
        )
    }
}

// ---- Le lecteur ouvert

/**
 * Le lecteur ouvert du grand écran, par-dessus tout (barre latérale et barre de lecture comprises) : il monte du
 * bas en apparaissant ([MusicPlayerState.expand]), et redescend avec la flèche, Échap ou le retour.
 */
@Composable
fun WidePlayer(
    state: MusicPlayerState,
    onDownload: (String) -> Unit,
    onOpenArtist: (ChannelItem) -> Unit,
    onOpenAlbum: (MusicCollection) -> Unit,
) {
    BackHandler(enabled = state.open) { state.collapse() }
    val shown by remember(state) { derivedStateOf { state.open || state.expand.value > 0.001f } }
    if (!shown) return
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val e = state.expand.value.coerceIn(0f, 1f)
                translationY = (1f - e) * size.height * 0.4f
                alpha = (e * 1.6f).coerceIn(0f, 1f)
            }
            // Rien ne passe à la page derrière
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        WidePlayerContent(state, onDownload, onOpenArtist, onOpenAlbum)
    }
}

@Composable
private fun WidePlayerContent(
    state: MusicPlayerState,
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

    val art = rememberArtwork(now)
    val coverColor by rememberCoverColor(art)
    val glass = rememberBackdrop()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Le fond : la couleur de la pochette qui descend vers la nuit (opaque : le lecteur prend tout l'écran)
        Box(
            Modifier
                .fillMaxSize()
                .backdropSource(glass)
                .background(Pelage.Nuit)
                .background(
                    Brush.verticalGradient(
                        0f to coverColor.copy(alpha = 0.75f),
                        0.6f to lerp(coverColor, Pelage.Nuit, 0.6f).copy(alpha = 0.8f),
                        1f to Pelage.Nuit,
                    ),
                ),
        )
        // Le spectre en vague, qui monte du bas derrière tout
        if (now != null && !live) {
            SpectrumWave(state.open, coverColor, glass, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(maxHeight * 0.34f))
        }
        CompositionLocalProvider(LocalNeuBase provides lerp(coverColor, Pelage.Nuit, 0.62f), LocalNeuAccent provides vivid(coverColor)) {
            Row(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                // À gauche : la pochette et les commandes
                Column(Modifier.weight(0.46f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth()) {
                        TonalButton(MkIcons.ChevronDown, stringResource(R.string.player_minimize), size = 44.dp) { state.collapse() }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp).zIndex(-1f), contentAlignment = Alignment.Center) {
                        Box(contentAlignment = Alignment.Center) {
                            if (now != null && !live) CoverLights(coverColor, art, Modifier.matchParentSize())
                            SwipeCover(now, art, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
                        }
                    }
                    // Le titre, « pas pour moi » et le cœur
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 14.dp)) {
                            Text(
                                now?.title ?: stringResource(R.string.radio_pick),
                                Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                                style = TextStyle(fontFamily = Rounded, color = Pelage.Texte, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
                                maxLines = 1,
                            )
                            Text(now?.channel.orEmpty(), style = TextStyle(fontFamily = Rounded, color = Color(0xFFE3DAD2), fontSize = 15.sp, shadow = GlassTextShadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!liked) {
                            TonalButton(MkIcons.Close, stringResource(R.string.not_for_me), size = 44.dp, enabled = now != null && !live) {
                                current()?.let { item ->
                                    app.mikeneko.data.NotForMe.hide(item.url)
                                    toast(context.getString(R.string.not_for_me_done))
                                    if (canSkip) skip { PlayerHolder.next(context) }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                        }
                        TonalButton(
                            if (liked) MkIcons.HeartFilled else MkIcons.Heart,
                            stringResource(if (liked) R.string.favorite_remove else R.string.favorite_add),
                            size = 44.dp,
                            content = if (liked) Pelage.Rose else Color.White,
                            enabled = now != null,
                        ) {
                            current()?.let { item ->
                                val added = favorites.toggle(item)
                                toast(context.getString(if (added) R.string.favorite_added else R.string.favorite_removed))
                            }
                        }
                    }
                    if (live) {
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Tag(stringResource(R.string.live_badge), background = Pelage.Roux)
                        }
                    } else if (now != null) {
                        TrackProgress(now.url, state.open)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        ModeToggle(MkIcons.Shuffle, stringResource(if (shuffle) R.string.shuffle_off else R.string.shuffle_on), active = shuffle) {
                            PlayerHolder.setShuffle(!shuffle)
                        }
                        TransportButton(MkIcons.Previous, stringResource(R.string.radio_previous), enabled = canSkip || (now != null && !live)) { skip { PlayerHolder.previous(context) } }
                        PlayButton(playing) { if (now != null) PlayerHolder.togglePlay() }
                        TransportButton(MkIcons.Next, stringResource(R.string.radio_next), enabled = canSkip) { skip { PlayerHolder.next(context) } }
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
                    // Les appareils, le son qui joue, le minuteur
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        app.mikeneko.ui.components.DevicesButton()
                        Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                            if (now != null) SoundInfo(now.url)
                        }
                        NeuButton(
                            MkIcons.Moon,
                            stringResource(if (timer == SleepTimer.Off) R.string.sleep_timer else R.string.sleep_timer_active),
                            size = 48.dp,
                            iconSize = 27.dp,
                            content = if (timer == SleepTimer.Off) Color.White.copy(alpha = 0.85f) else Pelage.RouxClair,
                            bare = true,
                        ) { PlayerHolder.settingsPage.value = SettingsPage.Minuteur }
                    }
                    // Le plateau des actions (les effets en sortent, comme sur le téléphone)
                    Box(
                        Modifier
                            .padding(top = 6.dp)
                            .fillMaxWidth()
                            .height(54.dp)
                            .onGloballyPositioned { state.lyricsAnchor = it.boundsInWindow() }
                            .tonal(RoundedCornerShape(27.dp), lerp(LocalNeuBase.current, Color.White, 0.08f), LocalNeuAccent.current, light = 0.55f),
                    ) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
                            ActionSlot(MkIcons.Equalizer, stringResource(R.string.audio_effects), enabled = !live && now != null) { state.effectsOpen = true }
                            ActionSlot(MkIcons.PlaylistAdd, stringResource(R.string.playlist_add), enabled = now != null) {
                                current()?.let { MusicSheet.open.value = MusicSheet.AddToPlaylist(it) }
                            }
                            if (!local) {
                                ActionSlot(MkIcons.Share, stringResource(R.string.share), enabled = now != null) { now?.let { shareLink(context, it.title, it.url) } }
                                ActionSlot(MkIcons.Download, stringResource(R.string.download), enabled = now != null && !live) { now?.url?.let(onDownload) }
                            }
                        }
                    }
                }
                // À droite : paroles, file d'attente ou à propos, toujours visibles
                Column(Modifier.weight(0.54f).fillMaxHeight()) {
                    Row(Modifier.padding(top = 2.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PanelTab(WidePanel.Lyrics, state, R.string.lyrics, MkIcons.Lyrics)
                        PanelTab(WidePanel.Queue, state, R.string.queue, MkIcons.Queue)
                        PanelTab(WidePanel.About, state, R.string.music_about, MkIcons.Info)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(28.dp))
                            .background(Color.Black.copy(alpha = 0.24f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp)),
                    ) {
                        when {
                            // Rien qui joue (ou un direct, pour les paroles) : le chat, pas un chargement sans fin
                            now == null -> EmptyCat(stringResource(R.string.radio_pick), stringResource(R.string.queue_empty), Modifier.align(Alignment.Center))
                            live && state.widePanel == WidePanel.Lyrics ->
                                EmptyCat(stringResource(R.string.lyrics_none), stringResource(R.string.lyrics_none_text), Modifier.align(Alignment.Center))
                            state.widePanel == WidePanel.Lyrics -> LyricsPanel(visible = state.open) { content ->
                                Column(Modifier.fillMaxSize().padding(top = 6.dp)) { content(Modifier) }
                            }
                            state.widePanel == WidePanel.Queue -> QueuePanel(visible = state.open, onClose = null) { _, content ->
                                Column(Modifier.fillMaxSize().padding(top = 8.dp)) { content(Modifier) }
                            }
                            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                                MusicDetails(now, wanted = state.open, onOpenArtist, onOpenAlbum)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Un onglet de la partie droite du lecteur ouvert. */
@Composable
private fun PanelTab(panel: WidePanel, state: MusicPlayerState, label: Int, icon: ImageVector) {
    Capsule(stringResource(label), selected = state.widePanel == panel, icon = icon) { state.widePanel = panel }
}
