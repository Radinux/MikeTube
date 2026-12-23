package app.mikeneko.ui.tv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.mikeneko.R
import app.mikeneko.data.Favorites
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatClock
import app.mikeneko.player.AudioPreset
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.Repeat
import app.mikeneko.player.SleepTimer
import app.mikeneko.ui.components.EmptyCat
import app.mikeneko.ui.components.Tag
import app.mikeneko.ui.components.presetName
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.components.rememberCoverColor
import app.mikeneko.ui.components.rememberPlayerFraction
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.CoverLights
import app.mikeneko.ui.screens.LyricsPanel
import app.mikeneko.ui.screens.QueuePanel
import app.mikeneko.ui.screens.SpectrumWave
import app.mikeneko.ui.screens.beatScale
import app.mikeneko.ui.screens.musicNow
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Ce que montre la partie droite du lecteur. */
private enum class TvPanel { Lyrics, Queue, Effects, Timer }

/**
 * Le lecteur de MikeTune sur TV : la pochette (ses lumières, le battement) et les commandes à gauche, les paroles, la
 * file, les effets ou le minuteur à droite. Retour ferme d'abord les effets et le minuteur, puis le lecteur ; la
 * musique continue. [covered] : le menu d'un morceau est ouvert par-dessus.
 */
@Composable
internal fun TvMusicPlayer(focus: FocusRequester, actions: TvActions, covered: Boolean, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = musicNow()
    val playing = PlayerHolder.isPlaying.collectAsState().value && now != null
    val queue by PlayerHolder.queue.collectAsState()
    val shuffle by PlayerHolder.shuffle.collectAsState()
    val repeat by PlayerHolder.repeat.collectAsState()
    val timer by PlayerHolder.sleepTimer.collectAsState()
    val preset by PlayerHolder.audioPreset.collectAsState()
    val favorites = remember { Favorites.get(context) }
    val favoriteList by favorites.items.collectAsState()
    val liked = now != null && favoriteList.any { it.url == now.url }
    val live = now?.live == true
    var panel by rememberSaveable { mutableStateOf(TvPanel.Lyrics) }
    val playButton = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }

    fun current(): VideoItem? = now?.let { n ->
        queue.firstOrNull { it.url == n.url }
            ?: VideoItem(n.url, n.title, n.channel, n.thumbnail, isLive = n.live, album = n.album, artistId = n.artistId, albumId = n.albumId)
    }

    fun skip(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { Toast.makeText(context, R.string.radio_station_failed, Toast.LENGTH_SHORT).show() } }
    }

    /** Un bouton de panneau : l'ouvre et y mène ; le même bouton une 2e fois revient aux paroles. */
    fun show(target: TvPanel) {
        if (panel == target && target != TvPanel.Lyrics) {
            panel = TvPanel.Lyrics
            return
        }
        panel = target
        if (target != TvPanel.Lyrics) scope.launch {
            repeat(20) {
                delay(16)
                if (runCatching { panelFocus.requestFocus() }.getOrDefault(false)) return@launch
            }
        }
    }

    BackHandler(enabled = !covered) {
        if (panel == TvPanel.Effects || panel == TvPanel.Timer) {
            panel = TvPanel.Lyrics
            runCatching { playButton.requestFocus() }
        } else {
            onExit()
        }
    }
    LaunchedEffect(Unit) {
        repeat(30) {
            delay(16)
            if (runCatching { playButton.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }

    val art = rememberArtwork(now)
    val coverColor by rememberCoverColor(art)
    val glass = rememberBackdrop()
    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusProperties { onEnter = { if (covered) cancelFocusChange() } }
            .focusRestorer(playButton)
            .focusGroup(),
    ) {
        Box(
            Modifier.fillMaxSize().backdropSource(glass).background(Pelage.Nuit).background(
                Brush.verticalGradient(
                    0f to coverColor.copy(alpha = 0.75f),
                    0.6f to lerp(coverColor, Pelage.Nuit, 0.6f).copy(alpha = 0.8f),
                    1f to Pelage.Nuit,
                ),
            ),
        )
        if (now != null && !live) SpectrumWave(true, coverColor, glass, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(170.dp))
        Row(
            Modifier.fillMaxSize().padding(horizontal = Tv.SAFE_H, vertical = Tv.SAFE_V),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            Column(Modifier.weight(0.46f).fillMaxHeight().focusRestorer(playButton).focusGroup(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 16.dp, top = 6.dp).zIndex(-1f), contentAlignment = Alignment.Center) {
                    if (now != null && !live) CoverLights(coverColor, art, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
                    val shape = RoundedCornerShape(26.dp)
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f, matchHeightConstraintsFirst = true)
                            .graphicsLayer {
                                val beat = beatScale()
                                scaleX = beat
                                scaleY = beat
                            }
                            .shadow(22.dp, shape)
                            .border(3.dp, Pelage.Creme, shape)
                            .clip(shape)
                            .background(Pelage.RouxNuit),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (art == null) Icon(MkIcons.Music, null, tint = Pelage.Texte.copy(alpha = 0.6f), modifier = Modifier.size(72.dp))
                        AsyncImage(art, stringResource(R.string.artwork), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Text(
                    now?.title ?: stringResource(R.string.radio_pick),
                    Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    color = Pelage.Creme, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                )
                Text(now?.channel.orEmpty(), color = Pelage.Texte.copy(alpha = 0.8f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (live) Tag(stringResource(R.string.live_badge), Modifier.padding(vertical = 12.dp), background = Pelage.Roux) else TvSeekBar(now?.url)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvRoundButton(MkIcons.Shuffle, stringResource(if (shuffle) R.string.shuffle_off else R.string.shuffle_on), size = 46.dp, tint = lit(shuffle)) { PlayerHolder.setShuffle(!shuffle) }
                    TvRoundButton(MkIcons.Previous, stringResource(R.string.radio_previous)) { skip { PlayerHolder.previous(context) } }
                    TvRoundButton(
                        if (playing) MkIcons.Pause else MkIcons.Play, stringResource(if (playing) R.string.pause else R.string.play),
                        size = 64.dp, modifier = Modifier.focusRequester(playButton),
                    ) { PlayerHolder.togglePlay() }
                    TvRoundButton(MkIcons.Next, stringResource(R.string.radio_next)) { skip { PlayerHolder.next(context) } }
                    TvRoundButton(
                        if (repeat == Repeat.One) MkIcons.RepeatOne else MkIcons.Repeat,
                        stringResource(when (repeat) { Repeat.Off -> R.string.repeat_off; Repeat.All -> R.string.repeat_all; Repeat.One -> R.string.repeat_one }),
                        size = 46.dp, tint = lit(repeat != Repeat.Off),
                    ) { PlayerHolder.cycleRepeat() }
                }
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvRoundButton(
                        if (liked) MkIcons.HeartFilled else MkIcons.Heart, stringResource(if (liked) R.string.favorite_remove else R.string.favorite_add),
                        size = 42.dp, tint = if (liked) Pelage.Rose else null,
                    ) { current()?.let { favorites.toggle(it) } }
                    TvRoundButton(MkIcons.Lyrics, stringResource(R.string.lyrics), size = 42.dp, tint = lit(panel == TvPanel.Lyrics)) { show(TvPanel.Lyrics) }
                    TvRoundButton(MkIcons.Queue, stringResource(R.string.queue), size = 42.dp, tint = lit(panel == TvPanel.Queue)) { show(TvPanel.Queue) }
                    if (!live) TvRoundButton(MkIcons.Equalizer, stringResource(R.string.audio_effects), size = 42.dp, tint = lit(preset != AudioPreset.Normal)) { show(TvPanel.Effects) }
                    TvRoundButton(MkIcons.Moon, stringResource(R.string.sleep_timer), size = 42.dp, tint = lit(timer != SleepTimer.Off)) { show(TvPanel.Timer) }
                    TvRoundButton(MkIcons.More, stringResource(R.string.more_options), size = 42.dp) { current()?.let { actions.menu(TvTrackMenuOf(it)) } }
                }
            }
            val shape = RoundedCornerShape(28.dp)
            Box(
                Modifier
                    .weight(0.54f)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(Color.Black.copy(alpha = 0.24f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
                    .focusRequester(panelFocus)
                    .focusGroup(),
            ) {
                when {
                    panel == TvPanel.Effects -> Choices(stringResource(R.string.audio_effects), AudioPreset.entries, preset, { presetName(it) }) { PlayerHolder.setAudioPreset(it) }
                    panel == TvPanel.Timer -> Choices(
                        stringResource(R.string.sleep_timer), TIMES, (timer as? SleepTimer.At)?.minutes,
                        { if (it == null) stringResource(R.string.off) else stringResource(R.string.minutes_n, it) },
                    ) { PlayerHolder.setSleepTimer(it) }
                    now == null -> EmptyCat(stringResource(R.string.radio_pick), stringResource(R.string.queue_empty), Modifier.align(Alignment.Center))
                    panel == TvPanel.Queue -> QueuePanel(visible = true, onClose = null) { _, content ->
                        Column(Modifier.fillMaxSize().padding(top = 8.dp)) { content(Modifier) }
                    }
                    live -> EmptyCat(stringResource(R.string.lyrics_none), stringResource(R.string.lyrics_none_text), Modifier.align(Alignment.Center))
                    // L'écran reste allumé pour lire les paroles, seulement pendant que ça joue
                    else -> LyricsPanel(visible = true, onClose = null, keepScreenOn = playing) { content ->
                        Column(Modifier.fillMaxSize().padding(top = 6.dp)) { content(Modifier) }
                    }
                }
            }
        }
    }
}

@Composable
private fun lit(on: Boolean): Color? = if (on) Pelage.RouxClair else null

private val TIMES = listOf(null, 5, 10, 15, 30, 45, 60)

/** Une liste de choix dans le panneau de droite (effets, minuteur). */
@Composable
private fun <T> Choices(title: String, options: List<T>, selected: T, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { TvSectionTitle(title, Modifier.padding(start = 10.dp, bottom = 8.dp)) }
        items(options) { option -> TvMenuLine(null, label(option), selected = option == selected) { onPick(option) } }
    }
}

/** La progression : avec le focus, ← → avancent ou reculent de 10 s (maintenir = défiler). */
@Composable
private fun TvSeekBar(key: String?) {
    var focused by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    fun read() = PlayerHolder.progress().let { (p, d) ->
        position = p
        duration = d
    }
    LaunchedEffect(key) {
        while (true) {
            read()
            delay(500)
        }
    }
    val fraction = rememberPlayerFraction(key, active = true)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(formatClock(position), color = Pelage.Texte.copy(alpha = 0.8f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Box(
            Modifier
                .weight(1f)
                .height(20.dp)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> PlayerHolder.seekBy(-TV_SEEK_MS)
                        Key.DirectionRight -> PlayerHolder.seekBy(TV_SEEK_MS)
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> PlayerHolder.togglePlay()
                        else -> return@onKeyEvent false
                    }
                    read()
                    true
                }
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            val accent = Pelage.Roux
            Canvas(Modifier.fillMaxWidth().height(if (focused) 9.dp else 5.dp)) {
                val round = CornerRadius(size.height / 2)
                drawRoundRect(Color.White.copy(alpha = if (focused) 0.45f else 0.25f), cornerRadius = round)
                drawRoundRect(if (focused) Pelage.Creme else accent, size = Size(size.width * fraction.floatValue, size.height), cornerRadius = round)
            }
        }
        Text(if (duration > 0) formatClock(duration) else "", color = Pelage.Texte.copy(alpha = 0.8f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}
