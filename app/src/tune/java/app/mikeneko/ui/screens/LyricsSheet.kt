package app.mikeneko.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.LocalMusic
import app.mikeneko.data.Lyrics
import app.mikeneko.data.LyricsOffsets
import app.mikeneko.data.LyricsRepository
import app.mikeneko.data.guessSong
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.Capsule
import app.mikeneko.ui.components.EmptyCat
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.components.readable
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.components.rememberCoverColor
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.GlassTextShadow
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/** Où en est la recherche des paroles du morceau en cours. */
private sealed interface LyricsState {
    data object Loading : LyricsState
    data object NotFound : LyricsState
    data class Found(val lyrics: Lyrics) : LyricsState
}

/**
 * Les paroles à la place de la pochette (4.11.0, à la demande ; avant, une fenêtre par-dessus le lecteur) : juste le
 * texte, centré, posé sur le fond du lecteur, qui s'efface en haut et en bas. Les commandes restent en dessous.
 */
@Composable
internal fun LyricsInPlace(modifier: Modifier) {
    // Au bout des paroles, le défilement s'arrête là : sans ça, tirer vers le bas rabattait tout le lecteur
    val stay = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
            override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
        }
    }
    ProvideTextStyle(LocalTextStyle.current.copy(textAlign = TextAlign.Center, shadow = GlassTextShadow)) {
        LyricsPanel(visible = true, bare = true) { content -> Column(modifier.nestedScroll(stay)) { content(Modifier) } }
    }
}

/** Le contenu s'efface en haut et en bas ; [clear] : la place laissée vide tout en bas (les réglages du calage). */
private fun Modifier.fadedEnds(clear: () -> Dp): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val end = 1f - (clear().toPx() / size.height).coerceIn(0f, 0.5f)
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.16f to Color.Black, end - 0.16f to Color.Black, end to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }

/**
 * Les paroles et leurs boutons, posés dans [frame] : à la place de la pochette ([LyricsInPlace]), ou le lecteur du grand écran.
 * [bare] : juste le texte centré, en fondu haut et bas ; les boutons sont de simples symboles dessous.
 */
@Composable
internal fun LyricsPanel(
    visible: Boolean,
    bare: Boolean = false,
    /** Garder l'écran allumé (sur TV : seulement pendant que ça joue). */
    keepScreenOn: Boolean = visible,
    frame: @Composable (content: @Composable ColumnScope.(handle: Modifier) -> Unit) -> Unit,
) {
    val now by PlayerHolder.nowPlaying.collectAsState()
    val queue by PlayerHolder.queue.collectAsState()
    val queueIndex by PlayerHolder.queueIndex.collectAsState()
    // Paroles ouvertes : l'écran reste allumé (on les lit sans toucher le téléphone)
    val view = LocalView.current
    DisposableEffect(keepScreenOn) {
        if (keepScreenOn) view.keepScreenOn = true
        onDispose { if (keepScreenOn) view.keepScreenOn = false }
    }

    // La ligne en cours prend la couleur de la pochette (4.16.0)
    val cover by rememberCoverColor(rememberArtwork(now))
    val lit = remember(cover) { readable(cover) }

    // Une requête seulement quand le panneau est ouvert (et une fois par morceau)
    var state by remember { mutableStateOf<LyricsState>(LyricsState.Loading) }
    // Le recalage de ce morceau (2.24.0) : mémorisé, et le mode « caler » le temps de le régler
    val context = LocalContext.current
    val trackKey = now?.url
    // Le son est sur un autre appareil : son recalage à lui, sinon les paroles ne seraient pas au même endroit (4.14.1)
    val away = app.mikeneko.data.NearbyPlay.elsewhere.collectAsState().value
    val changes by LyricsOffsets.changes.collectAsState()
    val offset = away?.lyricsOffset ?: remember(trackKey, changes) { trackKey?.let { LyricsOffsets.get(context, it) } ?: 0L }
    var adjusting by remember(trackKey) { mutableStateOf(false) }
    if (!visible) adjusting = false
    fun shift(ms: Long) {
        val to = ms.coerceIn(-LyricsOffsets.LIMIT, LyricsOffsets.LIMIT)
        trackKey?.let { LyricsOffsets.set(context, it, to) }
        if (app.mikeneko.data.NearbyPlay.following) app.mikeneko.data.NearbyPlay.shiftLyrics(to)
    }
    // Le bouton de traduction (4.0.0) : sous chaque ligne, sa traduction dans la langue de l'appli, et
    // d'abord sa version en alphabet latin quand elle est dans une autre écriture (japonais en romaji…).
    // Le réglage est gardé ; tout est calculé hors de l'écran (le dictionnaire japonais se charge la 1re fois)
    val prefs = remember { context.getSharedPreferences("paroles", android.content.Context.MODE_PRIVATE) }
    var translateOn by remember { mutableStateOf(prefs.getBoolean("traduire", false)) }
    val found = (state as? LyricsState.Found)?.lyrics
    val lyricLines = remember(found) {
        when {
            found == null -> emptyList()
            found.synced.isNotEmpty() -> found.synced.map { it.text }
            else -> found.plain.orEmpty().lines()
        }
    }
    val romanUseful = remember(lyricLines) { app.mikeneko.data.Romanizer.useful(lyricLines) }
    val target = remember { app.mikeneko.settings.AppLocale.language() }
    val translation by androidx.compose.runtime.produceState<app.mikeneko.data.LyricsTranslator.Translation?>(null, lyricLines, translateOn) {
        value = null
        if (translateOn && lyricLines.isNotEmpty()) {
            // L'artiste et le titre : pour retrouver la chanson sur Genius (paroles asiatiques, 4.2.3)
            val song = now?.let { n -> guessSong(n.title, n.channel, official = queue.any { it.url == n.url && it.musicType == app.mikeneko.data.YTMusic.ATV }) }
            value = app.mikeneko.data.LyricsTranslator.translate(lyricLines, target, song?.artist.orEmpty(), song?.track.orEmpty())
        }
    }
    // Déjà dans la langue de l'appli : ni traduction ni romanisation
    val sameLanguage = translation?.sameLanguage(target) == true
    val translated = translation?.lines?.takeUnless { sameLanguage }
    val roman by androidx.compose.runtime.produceState<List<String?>?>(null, lyricLines, translateOn && romanUseful && !sameLanguage) {
        value = null
        if (translateOn && romanUseful && !sameLanguage) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.mikeneko.data.Romanizer.romanize(lyricLines) }
        }
    }
    // Les lignes que Genius écrit en une seule (« くりかえす » seul quatre fois chez YouTube Music) : réunies en une
    // ligne, avec sa traduction, comme dans les paroles qui l'écrivent ainsi (4.4.6)
    val shown = remember(found, lyricLines, translated, roman) { app.mikeneko.data.LyricsJoin.join(found, lyricLines, translated, roman) }
    val track = now
    LaunchedEffect(track?.url, visible) {
        if (!visible || track == null) return@LaunchedEffect
        state = LyricsState.Loading
        // La durée sert à choisir la bonne version : celle de la file, sinon celle du lecteur
        val known = queue.getOrNull(queueIndex)?.durationSec?.takeIf { it > 0 }
        val duration = known ?: run {
            var d = PlayerHolder.progress().second
            var tries = 0
            while (d <= 0 && tries < 10) {
                delay(200)
                d = PlayerHolder.progress().second
                tries++
            }
            d / 1000
        }
        val guess = guessSong(track.title, track.channel, official = queue.any { it.url == track.url && it.musicType == app.mikeneko.data.YTMusic.ATV })
        val local = app.mikeneko.data.LocalMusic.isLocal(track.url)
        val videoId = if (local) null else app.mikeneko.data.videoIdOf(track.url)
        // Un fichier téléchargé (4.1.0) : les paroles écrites dedans d'abord, sans réseau
        val embedded = if (!local) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.mikeneko.data.LocalMusic.fileOf(track.url)?.let(app.mikeneko.data.EmbeddedLyrics::read)?.let { app.mikeneko.data.lyricsFromText(it) }
        }
        val found = embedded ?: runCatching { LyricsRepository.find(guess, duration, videoId) }.getOrNull()
        state = if (found == null || found.isEmpty) LyricsState.NotFound else LyricsState.Found(found)
    }

    val clear = animateDpAsState(if (adjusting) SYNC_ROW else 0.dp, tween(250), label = "calage")
    frame { handle ->
                    Box(Modifier.weight(1f).fillMaxWidth().then(if (bare && state is LyricsState.Found) Modifier.fadedEnds { clear.value } else Modifier)) {
                        when (val s = state) {
                            LyricsState.Loading -> Loading(Modifier.align(Alignment.Center))
                            LyricsState.NotFound -> EmptyCat(
                                stringResource(R.string.lyrics_none),
                                stringResource(if (LocalMusic.isLocal(track?.url)) R.string.lyrics_none_local else R.string.lyrics_none_text),
                                Modifier.align(Alignment.Center),
                            )
                            is LyricsState.Found -> when {
                                s.lyrics.synced.isNotEmpty() -> SyncedLyrics(shown.lyrics ?: s.lyrics, shown.roman, shown.translated, offset, adjusting, ::shift, lit, center = bare)
                                !s.lyrics.plain.isNullOrBlank() -> Column(
                                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (bare) 4.dp else 22.dp, vertical = if (bare) 70.dp else 16.dp),
                                    horizontalAlignment = if (bare) Alignment.CenterHorizontally else Alignment.Start,
                                ) {
                                    shown.lines.forEachIndexed { i, line ->
                                        Text(line, color = Pelage.Texte, fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                                        shown.roman?.getOrNull(i)?.let { Romanized(it, Pelage.Texte.copy(alpha = 0.6f), 13.sp) }
                                        shown.translated?.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { Translated(it, Pelage.RouxClair.copy(alpha = 0.75f), 13.sp) }
                                    }
                                }
                                else -> EmptyCat(stringResource(R.string.lyrics_instrumental), stringResource(R.string.lyrics_instrumental_text), Modifier.align(Alignment.Center))
                            }
                        }
                    }
                    val synced = (state as? LyricsState.Found)?.lyrics?.synced?.isNotEmpty() == true
                    AnimatedVisibility(synced && adjusting && !bare) {
                        SyncBar(offset, ::shift)
                    }
                    val translateButton: @Composable () -> Unit = {
                        androidx.compose.material3.FilledIconToggleButton(
                            checked = translateOn,
                            onCheckedChange = {
                                translateOn = it
                                prefs.edit().putBoolean("traduire", it).apply()
                            },
                        ) {
                            Icon(MkIcons.Translate, stringResource(R.string.lyrics_translate), modifier = Modifier.size(22.dp))
                        }
                    }
                    val syncButton: @Composable () -> Unit = {
                        if (synced) {
                            Capsule(
                                when {
                                    adjusting -> stringResource(R.string.lyrics_sync_done)
                                    offset != 0L -> stringResource(R.string.lyrics_sync_offset, seconds(offset))
                                    else -> stringResource(R.string.lyrics_sync)
                                },
                                selected = adjusting,
                                icon = if (adjusting) MkIcons.Check else MkIcons.Clock,
                            ) { adjusting = !adjusting }
                        }
                    }
                    if (bare) {
                        // Dans les coins du bas, là où le texte s'efface (4.11.1) : les paroles gardent toute la hauteur
                        Crossfade(
                            synced && adjusting,
                            Modifier.fillMaxWidth().layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                layout(placeable.width, 0) { placeable.place(0, -placeable.height) }
                            },
                            label = "calage",
                        ) { syncing ->
                            if (syncing) SyncRow(offset, ::shift) { adjusting = false }
                            else Row(verticalAlignment = Alignment.CenterVertically) {
                                BareButton(MkIcons.Translate, stringResource(R.string.lyrics_translate), translateOn) {
                                    translateOn = !translateOn
                                    prefs.edit().putBoolean("traduire", translateOn).apply()
                                }
                                Spacer(Modifier.weight(1f)) // (la source des paroles : dans Réglages › À propos)
                                if (synced) BareButton(MkIcons.Clock, stringResource(R.string.lyrics_sync), offset != 0L) { adjusting = true }
                            }
                        }
                    } else {
                        // (les boutons passent à la ligne s'ils ne tiennent pas côte à côte, avec un grand texte)
                        androidx.compose.foundation.layout.FlowRow(
                            Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            translateButton()
                            syncButton()
                        }
                    }
    }
}

/** Un symbole seul, sans fond ; allumé quand [on]. */
@Composable
private fun BareButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (on) Pelage.RouxClair else Color.White.copy(alpha = 0.7f), modifier = Modifier.size(21.dp))
    }
}

/** La ligne en alphabet latin, sous l'originale : plus petite et plus pâle. */
@Composable
private fun Romanized(text: String, color: Color, size: androidx.compose.ui.unit.TextUnit) {
    Text(text, Modifier.padding(top = 2.dp), color = color, fontSize = size, lineHeight = size * 1.3f, fontWeight = FontWeight.SemiBold)
}

/** La traduction de la ligne, sous l'originale (et sous sa version romanisée) : en italique. */
@Composable
private fun Translated(text: String, color: Color, size: androidx.compose.ui.unit.TextUnit) {
    Text(
        text, Modifier.padding(top = 2.dp), color = color, fontSize = size, lineHeight = size * 1.3f,
        fontWeight = FontWeight.Medium, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
    )
}

/** « +1.5 s », « −13.0 s » : le décalage des paroles (négatif : elles arrivent plus tôt). */
private fun seconds(ms: Long): String = (if (ms < 0) "\u2212" else "+") + "%.1f s".format(kotlin.math.abs(ms) / 1000f)

/** La hauteur de [SyncRow]. */
private val SYNC_ROW = 64.dp

/**
 * Caler les paroles posées à la place de la pochette (4.17.0) : tout sur une ligne, dans la bande du bas, à la place des
 * boutons des coins (avant, trois lignes par-dessus lesquelles ils se posaient). Remettre à zéro, − (plus tôt), le
 * décalage, + (plus tard), fini. Des signes et pas des mots : « Plus tard » ne tenait pas.
 */
@Composable
internal fun SyncRow(offset: Long, shift: (Long) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().height(SYNC_ROW), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        Text(
            stringResource(R.string.lyrics_sync_tap), color = Pelage.Texte.copy(alpha = 0.75f), fontSize = 12.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (offset != 0L) BareButton(MkIcons.Refresh, stringResource(R.string.lyrics_sync_reset), false) { shift(0L) }
            else Spacer(Modifier.size(44.dp))
            Spacer(Modifier.weight(1f))
            BareButton(MkIcons.Minus, stringResource(R.string.lyrics_sync_earlier), false) { shift(offset - 500) }
            Text(
                seconds(offset), Modifier.widthIn(min = 76.dp).padding(horizontal = 4.dp), color = Pelage.RouxClair,
                fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, maxLines = 1,
            )
            BareButton(MkIcons.Plus, stringResource(R.string.lyrics_sync_later), false) { shift(offset + 500) }
            Spacer(Modifier.weight(1f))
            BareButton(MkIcons.Check, stringResource(R.string.lyrics_sync_done), true, onDone)
        }
    }
}

/** En mode « caler » : l'aide, puis plus tôt / le décalage / plus tard (et remettre à zéro). */
@Composable
private fun SyncBar(offset: Long, shift: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.lyrics_sync_hint), color = Pelage.Texte, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Capsule(stringResource(R.string.lyrics_sync_earlier)) { shift(offset - 500) }
            Text(seconds(offset), Modifier.padding(horizontal = 4.dp), color = Pelage.RouxClair, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            Capsule(stringResource(R.string.lyrics_sync_later)) { shift(offset + 500) }
        }
        AnimatedVisibility(offset != 0L) {
            Capsule(stringResource(R.string.lyrics_sync_reset), Modifier.padding(top = 4.dp)) { shift(0L) }
        }
    }
}

/** Le temps de réaction d'un tap « c'est cette ligne » : la ligne avait commencé un peu avant. */
private const val REACTION_MS = 300L

/**
 * [offset] s'ajoute au temps de chaque ligne (2.24.0). En mode [adjusting], un tap sur une ligne ne
 * saute plus : il dit « c'est elle qu'on entend », et le décalage se cale dessus. [lit] : la couleur de la ligne en cours.
 */
@Composable
private fun SyncedLyrics(lyrics: Lyrics, roman: List<String?>?, translated: List<String?>?, offset: Long, adjusting: Boolean, shift: (Long) -> Unit, lit: Color, center: Boolean = false) {
    val lines = lyrics.synced
    val list = rememberLazyListState()
    var position by remember { mutableLongStateOf(PlayerHolder.progress().first) }
    LaunchedEffect(lines) {
        while (true) {
            position = PlayerHolder.progress().first
            delay(200)
        }
    }
    // Un léger temps d'avance : la ligne s'allume au moment où elle est chantée, pas après
    val current = lines.indexOfLast { it.timeMs + offset <= position + 250 }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val middle = with(LocalDensity.current) { (maxHeight * 0.38f).roundToPx() }
        LaunchedEffect(current) {
            if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current, if (center) 0 else -middle) // (centré : la marge du haut place déjà la ligne)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = if (center) 4.dp else 22.dp, end = if (center) 4.dp else 22.dp, top = if (center) maxHeight * 0.26f else 16.dp, bottom = maxHeight * 0.6f),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(lines) { index, line ->
                val active = index == current
                val rest by animateColorAsState(Pelage.Texte.copy(alpha = if (index < current) 0.45f else 0.8f), tween(250), label = "ligne")
                // (à part : [lit] glisse déjà d'une pochette à l'autre)
                val glow by animateFloatAsState(if (active) 1f else 0f, tween(250), label = "ligne en cours")
                val color = lerp(rest, lit, glow)
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClickLabel = stringResource(if (adjusting) R.string.lyrics_sync_line else R.string.lyrics_seek)) {
                            if (adjusting) {
                                val heard = PlayerHolder.progress().first
                                position = heard
                                shift(heard - REACTION_MS - line.timeMs)
                            } else {
                                PlayerHolder.seekTo((line.timeMs + offset).coerceAtLeast(0L))
                            }
                        },
                    horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start,
                ) {
                    Text(
                        line.text.ifBlank { "♪" },
                        color = color,
                        fontSize = if (active) 22.sp else 19.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    roman?.getOrNull(index)?.let { Romanized(it, color.copy(alpha = color.alpha * 0.75f), if (active) 15.sp else 14.sp) }
                    translated?.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { Translated(it, color.copy(alpha = color.alpha * 0.6f), if (active) 15.sp else 14.sp) }
                }
            }
        }
    }
}
