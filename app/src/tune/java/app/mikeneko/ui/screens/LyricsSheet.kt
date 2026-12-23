package app.mikeneko.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import app.mikeneko.ui.components.MorphSheet
import app.mikeneko.ui.glass.Backdrop
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/** Où en est la recherche des paroles du morceau en cours. */
private sealed interface LyricsState {
    data object Loading : LyricsState
    data object NotFound : LyricsState
    data class Found(val lyrics: Lyrics) : LyricsState
}

/**
 * Les paroles du morceau en cours, en verre. Synchronisées : la ligne chantée s'allume et reste au
 * milieu, un tap sur une ligne y saute. Sinon, le texte brut.
 *
 * 2.15.2 : le panneau sort de la barre de boutons du lecteur ([anchor], la capsule File · Paroles ·
 * Ajouter…) en s'étirant, et s'y referme sur lui-même. Avant, il glissait d'un bloc vers le bas.
 */
@Composable
fun LyricsSheet(backdrop: Backdrop, visible: Boolean, anchor: Rect?, onClose: () -> Unit) {
    BackHandler(enabled = visible, onBack = onClose)
    // Le panneau sort de la capsule des boutons et s'y referme ; on le tire vers le bas pour le fermer
    // (2.4.0, 2.15.2, 2.15.3 : tout ça vit maintenant dans MorphSheet, partagé avec la file et les menus)
    LyricsPanel(visible, onClose) { content ->
        MorphSheet(backdrop, visible, anchor, onClose, closeLabel = stringResource(R.string.lyrics_close), material = app.mikeneko.ui.components.musicSheetColor(), content = content)
    }
}

/**
 * Les paroles et leurs boutons, posés dans [frame] : le panneau du lecteur (téléphone), ou directement dans le
 * lecteur du grand écran ([onClose] null : ni titre ni croix, les onglets du lecteur les remplacent).
 */
@Composable
internal fun LyricsPanel(
    visible: Boolean,
    onClose: (() -> Unit)?,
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

    // Une requête seulement quand le panneau est ouvert (et une fois par morceau)
    var state by remember { mutableStateOf<LyricsState>(LyricsState.Loading) }
    // Le recalage de ce morceau (2.24.0) : mémorisé, et le mode « caler » le temps de le régler
    val context = LocalContext.current
    val trackKey = now?.url
    var offset by remember(trackKey) { mutableLongStateOf(trackKey?.let { LyricsOffsets.get(context, it) } ?: 0L) }
    var adjusting by remember(trackKey) { mutableStateOf(false) }
    if (!visible) adjusting = false
    fun shift(ms: Long) {
        offset = ms.coerceIn(-LyricsOffsets.LIMIT, LyricsOffsets.LIMIT)
        trackKey?.let { LyricsOffsets.set(context, it, offset) }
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

    frame { handle ->
                    if (onClose != null) Row(
                        Modifier.fillMaxWidth().then(handle).padding(start = 22.dp, end = 8.dp, top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.lyrics), Modifier.semantics { heading() }, color = Pelage.Texte, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                            Text(track?.title.orEmpty(), color = Pelage.Gris, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.Center) {
                            Icon(MkIcons.Close, stringResource(R.string.lyrics_close), tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (val s = state) {
                            LyricsState.Loading -> Loading(Modifier.align(Alignment.Center))
                            LyricsState.NotFound -> EmptyCat(
                                stringResource(R.string.lyrics_none),
                                stringResource(if (LocalMusic.isLocal(track?.url)) R.string.lyrics_none_local else R.string.lyrics_none_text),
                                Modifier.align(Alignment.Center),
                            )
                            is LyricsState.Found -> when {
                                s.lyrics.synced.isNotEmpty() -> SyncedLyrics(shown.lyrics ?: s.lyrics, shown.roman, shown.translated, offset, adjusting, ::shift)
                                !s.lyrics.plain.isNullOrBlank() -> Column(
                                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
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
                    AnimatedVisibility(synced && adjusting) {
                        SyncBar(offset, ::shift)
                    }
                    // Les boutons à droite, la source en dessous sur une ligne (4.0.0 : à côté de deux boutons,
                    // elle n'avait plus de largeur et s'écrivait une lettre par ligne, très haut, sur les paroles)
                    // (et passent à la ligne s'ils ne tiennent pas côte à côte, avec un grand texte)
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        androidx.compose.material3.FilledIconToggleButton(
                            checked = translateOn,
                            onCheckedChange = {
                                translateOn = it
                                prefs.edit().putBoolean("traduire", it).apply()
                            },
                        ) {
                            Icon(MkIcons.Translate, stringResource(R.string.lyrics_translate), modifier = Modifier.size(22.dp))
                        }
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
                    // La traduction vient (en partie) de Genius (4.2.3) : on le dit
                    val source = stringResource(R.string.lyrics_source) +
                        if (translated != null && translation?.genius == true) " · " + stringResource(R.string.lyrics_translation_genius) else ""
                    Text(
                        source,
                        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 8.dp),
                        color = Pelage.Gris.copy(alpha = 0.7f),
                        fontSize = 11.sp,
                        maxLines = 2, // la mention de Genius en plus
                        overflow = TextOverflow.Ellipsis,
                    )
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
 * saute plus : il dit « c'est elle qu'on entend », et le décalage se cale dessus.
 */
@Composable
private fun SyncedLyrics(lyrics: Lyrics, roman: List<String?>?, translated: List<String?>?, offset: Long, adjusting: Boolean, shift: (Long) -> Unit) {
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
            if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current, -middle)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 16.dp, bottom = maxHeight * 0.6f),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(lines) { index, line ->
                val active = index == current
                val color by animateColorAsState(
                    when {
                        active -> Pelage.RouxClair
                        index < current -> Pelage.Texte.copy(alpha = 0.45f)
                        else -> Pelage.Texte.copy(alpha = 0.8f)
                    },
                    tween(250),
                    label = "ligne",
                )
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
