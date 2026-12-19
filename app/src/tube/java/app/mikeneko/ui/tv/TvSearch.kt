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
import androidx.compose.runtime.Stable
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
import app.mikeneko.R
import app.mikeneko.data.SearchHistory
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/** La recherche de l'accueil (4.2.0 : en haut à gauche, plus un onglet à part) : ce qu'on tape, ce qu'on a cherché, les résultats. */
@Stable
class TvSearchState internal constructor(private val history: SearchHistory) {
    var field by mutableStateOf(TextFieldValue(""))
    var submitted by mutableStateOf<String?>(null)
    var results by mutableStateOf<List<VideoItem>?>(null)
    var failed by mutableStateOf(false)
    var suggestions by mutableStateOf<List<String>>(emptyList())
    /** Le focus est dans le champ, le micro ou les propositions : on montre l'historique. */
    var active by mutableStateOf(false)

    fun submit(text: String) {
        val query = text.trim().ifEmpty { return }
        field = TextFieldValue(query, TextRange(query.length))
        history.add(query)
        submitted = query
    }

    /** Retour : les résultats fermés, l'accueil revient. */
    fun clear() {
        submitted = null
        results = null
        failed = false
        field = TextFieldValue("")
    }
}

@Composable
fun rememberTvSearch(): TvSearchState {
    val context = LocalContext.current
    val state = remember { TvSearchState(SearchHistory.get(context)) }
    LaunchedEffect(state.submitted) {
        val query = state.submitted ?: return@LaunchedEffect
        state.results = YouTubeRepository.cachedSearch(query)
        state.failed = false
        if (state.results == null) {
            state.results = runCatching { YouTubeRepository.search(query) }.getOrNull()?.filterNot { it.isShort }
            state.failed = state.results == null
        }
    }
    // Les suggestions de YouTube pendant la frappe (un petit délai : pas une requête par lettre)
    LaunchedEffect(state.field.text) {
        val text = state.field.text.trim()
        if (text.isEmpty() || text == state.submitted) {
            state.suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        state.suggestions = runCatching { YouTubeRepository.suggestions(text) }.getOrDefault(emptyList()).take(8)
    }
    return state
}

/**
 * Le champ (OK ouvre le clavier de la TV) et le micro (la recherche vocale de la télécommande), puis les
 * suggestions pendant la frappe ou les dernières recherches quand le focus y est.
 */
@Composable
fun TvSearchBar(state: TvSearchState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val past by remember { SearchHistory.get(context) }.items.collectAsState()
    fun submit(text: String) {
        keyboard?.hide()
        state.submit(text)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::submit)
        }
    }
    fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        try {
            voice.launch(intent)
        } catch (_: ActivityNotFoundException) {
            android.widget.Toast.makeText(context, R.string.tv_voice_missing, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    Column(modifier.onFocusChanged { state.active = it.hasFocus }.focusGroup()) {
        Row(
            Modifier.padding(start = 24.dp, end = Tv.SAFE_H),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Passer sur la barre ne fait que la sélectionner ; OK (un clic) la rend éditable et ouvre le clavier.
            // Le champ lui-même ne prend le focus qu'à ce moment-là (sinon le clavier sautait au moindre passage)
            var editing by remember { mutableStateOf(false) }
            var barFocused by remember { mutableStateOf(false) }
            var fieldFocused by remember { mutableStateOf(false) }
            val bar = remember { FocusRequester() }
            val input = remember { FocusRequester() }
            val lit = barFocused || fieldFocused
            val pill = RoundedCornerShape(24.dp)
            LaunchedEffect(editing) {
                if (!editing) return@LaunchedEffect
                runCatching { input.requestFocus() }
                keyboard?.show()
            }
            fun stopEditing() {
                keyboard?.hide()
                runCatching { bar.requestFocus() }
                editing = false
            }
            Row(
                Modifier
                    .width(380.dp)
                    .height(46.dp)
                    .focusRequester(bar)
                    .onFocusChanged { barFocused = it.isFocused }
                    .clickable(remember { MutableInteractionSource() }, indication = null) { editing = true }
                    .background(Pelage.Coussin, pill)
                    .border(if (lit) 3.dp else 1.dp, if (lit) Pelage.Creme else Pelage.Bord, pill)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MkIcons.Search, null, tint = Pelage.Gris, modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f).padding(start = 10.dp)) {
                    if (state.field.text.isEmpty()) Text(stringResource(R.string.search_hint), color = Pelage.Gris, fontSize = 16.sp)
                    BasicTextField(
                        value = state.field,
                        onValueChange = { state.field = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Pelage.Creme, fontSize = 16.sp),
                        cursorBrush = SolidColor(Pelage.Roux),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            stopEditing()
                            state.submit(state.field.text)
                        }),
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
                                val field = state.field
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
            TvRoundButton(MkIcons.Listen, stringResource(R.string.tv_voice_search), size = 46.dp, onClick = ::listen)
        }

        // Ce qu'on peut chercher : les suggestions pendant la frappe, sinon (le focus ici) les dernières recherches
        val chips = state.suggestions.ifEmpty { if (state.active && state.submitted == null) past.take(12) else emptyList() }
        if (chips.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 10.dp).focusRestorer(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(chips) { text -> TvChip(text) { submit(text) } }
            }
        }
    }
}

/** Les résultats d'une recherche, en grille (Retour les ferme : [TvSearchState.clear]). */
@Composable
fun TvSearchResults(state: TvSearchState, onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val shown = state.results
    when {
        shown == null && !state.failed -> Loading(Modifier.fillMaxWidth().padding(top = 40.dp))
        shown.isNullOrEmpty() -> TvMessage(stringResource(if (state.failed) R.string.tv_load_failed else R.string.tv_no_results))
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(200.dp),
            modifier = Modifier.fillMaxSize().padding(top = 8.dp).focusRestorer(),
            contentPadding = PaddingValues(start = 24.dp, end = Tv.SAFE_H, top = 12.dp, bottom = Tv.SAFE_V),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(shown, key = { it.url }) { video ->
                TvVideoCard(video, Modifier) { onOpen(video, shown) }
            }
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
        Icon(icon, label, tint = if (focused) Pelage.Encre else Pelage.Texte, modifier = Modifier.size(size * 0.46f))
    }
}
