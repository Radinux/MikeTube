package app.mikeneko.ui.tv

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import app.mikeneko.data.ChannelItem
import app.mikeneko.data.formatCount
import coil3.compose.AsyncImage
import org.schabi.newpipe.extractor.Page
import app.mikeneko.R
import app.mikeneko.data.SearchHistory
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/** La recherche vocale de la télécommande (Android TV fournit la reconnaissance) : [onResult] reçoit le texte. */
@Composable
fun rememberVoiceSearch(onResult: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.ifEmpty { null }?.let(onResult)
        }
    }
    return {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        try {
            voice.launch(intent)
        } catch (_: ActivityNotFoundException) {
            android.widget.Toast.makeText(context, R.string.tv_voice_missing, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * L'entrée de la recherche, en haut à gauche de l'accueil : la barre (OK ouvre la page de recherche, clavier
 * prêt) et le micro (la page s'ouvre sur ce qui a été dit). Rien ne s'y tape directement.
 */
@Composable
fun TvSearchEntry(onSearch: (query: String?) -> Unit, modifier: Modifier = Modifier) {
    val listen = rememberVoiceSearch { onSearch(it) }
    var focused by remember { mutableStateOf(false) }
    val pill = RoundedCornerShape(24.dp)
    Row(
        modifier.padding(start = 24.dp, end = Tv.SAFE_H),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier
                .width(380.dp)
                .height(46.dp)
                .onFocusChanged { focused = it.isFocused }
                .clickable(remember { MutableInteractionSource() }, indication = null) { onSearch(null) }
                .background(Pelage.Coussin, pill)
                .border(if (focused) 3.dp else 1.dp, if (focused) Pelage.Creme else Pelage.Bord, pill)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MkIcons.Search, null, tint = Pelage.Gris, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.search_hint), Modifier.padding(start = 10.dp), color = Pelage.Gris, fontSize = 16.sp, maxLines = 1)
        }
        TvRoundButton(MkIcons.Listen, stringResource(R.string.tv_voice_search), size = 46.dp, onClick = listen)
    }
}

/**
 * L'onglet Recherche (aussi ouvert par la barre et le micro de l'accueil) : le champ et le micro ; sans recherche, les
 * anciennes recherches (et les suggestions pendant la frappe) ; une recherche lancée, les créateurs puis les
 * vidéos, la suite se chargeant en descendant. [edit] : le clavier s'ouvre tout de suite.
 */
@Composable
fun TvSearchPage(initial: String?, edit: Boolean, onOpen: (VideoItem, List<VideoItem>) -> Unit, onOpenChannel: (TvChannelRef) -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val history = remember { SearchHistory.get(context) }
    val past by history.items.collectAsState()
    var field by remember { mutableStateOf(TextFieldValue(initial.orEmpty(), TextRange(initial.orEmpty().length))) }
    var query by rememberSaveable { mutableStateOf(initial) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var videos by remember { mutableStateOf<List<VideoItem>?>(null) }
    var channels by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var next by remember { mutableStateOf<Page?>(null) }
    var failed by remember { mutableStateOf(false) }

    // Le champ ne prend le focus qu'en l'éditant (OK) : passer dessus n'ouvre pas le clavier
    var editing by remember { mutableStateOf(edit) }
    var barFocused by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val bar = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }

    fun submit(text: String) {
        val q = text.trim().ifEmpty { return }
        keyboard?.hide()
        runCatching { bar.requestFocus() }
        editing = false
        field = TextFieldValue(q, TextRange(q.length))
        history.add(q)
        query = q
    }

    LaunchedEffect(Unit) { if (initial != null) history.add(initial) }
    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        delay(16)
        runCatching { input.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(query) {
        val q = query ?: return@LaunchedEffect
        videos = YouTubeRepository.cachedSearchPage(q)?.videos?.filterNot { it.isShort }
        channels = emptyList()
        failed = false
        next = null
        val page = runCatching { YouTubeRepository.searchFirst(q) }.getOrNull()
        if (page == null) {
            failed = videos == null
        } else {
            videos = page.videos.filterNot { it.isShort }
            channels = page.channels
            next = page.next
        }
        // La recherche normale renvoie peu de chaînes : complétée par une recherche de chaînes
        val more = runCatching { YouTubeRepository.searchChannels(q) }.getOrDefault(emptyList())
        channels = (channels + more).distinctBy { it.url }.take(20)
    }
    // Les suggestions de YouTube pendant la frappe (un petit délai : pas une requête par lettre)
    LaunchedEffect(field.text) {
        val text = field.text.trim()
        if (text.isEmpty() || text == query) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        suggestions = runCatching { YouTubeRepository.suggestions(text) }.getOrDefault(emptyList()).take(8)
    }
    val listen = rememberVoiceSearch(::submit)

    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        Row(
            Modifier.padding(start = 24.dp, end = Tv.SAFE_H),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val lit = barFocused || fieldFocused
            val pill = RoundedCornerShape(26.dp)
            Row(
                Modifier
                    .widthIn(max = 560.dp)
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .height(52.dp)
                    .focusRequester(bar)
                    .onFocusChanged { barFocused = it.isFocused }
                    .clickable(remember { MutableInteractionSource() }, indication = null) { editing = true }
                    .background(Pelage.Coussin, pill)
                    .border(if (lit) 3.dp else 1.dp, if (lit) Pelage.Creme else Pelage.Bord, pill)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MkIcons.Search, null, tint = Pelage.Gris, modifier = Modifier.size(22.dp))
                Box(Modifier.weight(1f).padding(start = 12.dp)) {
                    if (field.text.isEmpty()) Text(stringResource(R.string.search_hint), color = Pelage.Gris, fontSize = 18.sp)
                    BasicTextField(
                        value = field,
                        onValueChange = { field = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Pelage.Creme, fontSize = 18.sp),
                        cursorBrush = SolidColor(Pelage.Roux),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit(field.text) }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(input)
                            .focusProperties { canFocus = editing }
                            .onFocusChanged {
                                if (fieldFocused && !it.isFocused) editing = false
                                fieldFocused = it.isFocused
                            }
                            // Les flèches quittent le champ (sinon elles ne font que bouger le curseur)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                                    Key.DirectionUp -> true
                                    Key.DirectionLeft -> field.selection.start == 0 && focusManager.moveFocus(FocusDirection.Left)
                                    Key.DirectionRight -> field.selection.end == field.text.length && focusManager.moveFocus(FocusDirection.Right)
                                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                        keyboard?.show()
                                        true
                                    }
                                    else -> false
                                }
                            },
                    )
                }
            }
            TvRoundButton(MkIcons.Listen, stringResource(R.string.tv_voice_search), onClick = listen)
        }

        // Pendant la frappe : les suggestions
        if (suggestions.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 14.dp).focusRestorer(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(suggestions) { text -> TvChip(text) { submit(text) } }
            }
        }

        val found = videos
        when {
            // Pas encore de recherche : les anciennes
            query == null -> if (past.isNotEmpty()) {
                Text(stringResource(R.string.tv_recent_searches), Modifier.padding(start = 28.dp, top = 22.dp, bottom = 6.dp), color = Pelage.Texte, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                LazyColumn(
                    Modifier.fillMaxWidth().focusRestorer(),
                    contentPadding = PaddingValues(start = 20.dp, end = Tv.SAFE_H, bottom = Tv.SAFE_V),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(past.take(30), key = { it }) { text -> PastSearch(text) { submit(text) } }
                }
            }
            found == null && !failed -> Loading(Modifier.fillMaxWidth().padding(top = 40.dp))
            found.isNullOrEmpty() && channels.isEmpty() -> TvMessage(stringResource(if (failed) R.string.tv_load_failed else R.string.tv_no_results))
            else -> {
                val list = found.orEmpty()
                val grid = rememberLazyGridState()
                // Presque en bas : la page suivante
                val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 8 } }
                val current = query
                LaunchedEffect(current) {
                    val q = current ?: return@LaunchedEffect
                    snapshotFlow { nearEnd to next }.collect { (near, page) ->
                        if (!near || page == null) return@collect
                        val more = runCatching { YouTubeRepository.searchMore(q, page) }.getOrNull()
                        if (more == null) {
                            next = null
                        } else {
                            val known = videos.orEmpty().map { it.url }.toSet()
                            videos = videos.orEmpty() + more.videos.filter { it.url !in known && !it.isShort }
                            next = more.next
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(200.dp),
                    modifier = Modifier.fillMaxSize().padding(top = 8.dp).focusRestorer(firstResult),
                    state = grid,
                    contentPadding = PaddingValues(start = 24.dp, end = Tv.SAFE_H, top = 12.dp, bottom = Tv.SAFE_V),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    if (channels.isNotEmpty()) {
                        item(key = "chaines", span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                SectionTitle(stringResource(R.string.tv_creators))
                                LazyRow(
                                    Modifier.fillMaxWidth().focusRestorer(),
                                    contentPadding = PaddingValues(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(channels, key = { it.url }) { channel ->
                                        Creator(channel) { onOpenChannel(TvChannelRef(channel.url, channel.name, channel.avatar, channel.channelId)) }
                                    }
                                }
                            }
                        }
                    }
                    if (list.isNotEmpty()) {
                        item(key = "titre-videos", span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.tv_videos)) }
                    }
                    items(list, key = { it.url }) { video ->
                        TvVideoCard(video, if (video === list.first()) Modifier.focusRequester(firstResult) else Modifier) { onOpen(video, list) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = 4.dp, bottom = 4.dp), color = Pelage.Texte, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
}

/** Une ancienne recherche : OK la relance. */
@Composable
private fun PastSearch(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .height(44.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Nuit, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MkIcons.Clock, null, tint = if (focused) Pelage.Encre else Pelage.Gris, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Un créateur trouvé : sa photo ronde, son nom et ses abonnés ; OK ouvre sa page. */
@Composable
private fun Creator(channel: ChannelItem, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .width(120.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(84.dp)
                .tvFocus(focused, CircleShape, scale = 1.08f)
                .clip(CircleShape)
                .background(Pelage.Bord),
            contentAlignment = Alignment.Center,
        ) {
            Text(channel.name.take(1).uppercase(), color = Pelage.Texte, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            channel.avatar?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Text(
            channel.name,
            Modifier.padding(top = 8.dp),
            color = if (focused) Pelage.Creme else Pelage.Texte,
            fontSize = 13.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        formatCount(channel.subscribers).ifEmpty { null }?.let {
            Text(stringResource(R.string.subscribers_count, it), color = Pelage.Gris, fontSize = 11.sp, maxLines = 1)
        }
    }
}

/** Une recherche proposée (suggestion ou historique) : une pilule, OK la lance. */
@Composable
private fun TvChip(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin, shape)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Un bouton rond à icône (micro, commandes du lecteur) : clair quand il a le focus. */
@Composable
fun TvRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp = 52.dp,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, RoundedCornerShape(size / 2), scale = 1.12f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (focused) Pelage.Encre else tint ?: Pelage.Texte, modifier = Modifier.size(size * 0.46f))
    }
}
