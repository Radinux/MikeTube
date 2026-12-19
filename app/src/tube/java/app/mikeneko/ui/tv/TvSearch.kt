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

/**
 * La recherche à la télécommande : le champ (OK ouvre le clavier de la TV), le micro (la recherche
 * vocale de la télécommande), puis les suggestions ou l'historique, et les résultats en grille.
 */
@Composable
fun TvSearch(onOpen: (VideoItem, List<VideoItem>) -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val history = remember { SearchHistory.get(context) }
    val past by history.items.collectAsState()
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var submitted by rememberSaveable { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<VideoItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }

    fun submit(text: String) {
        val query = text.trim().ifEmpty { return }
        field = TextFieldValue(query, TextRange(query.length))
        keyboard?.hide()
        history.add(query)
        submitted = query
    }

    LaunchedEffect(submitted) {
        val query = submitted ?: return@LaunchedEffect
        results = YouTubeRepository.cachedSearch(query)
        failed = false
        if (results == null) {
            results = runCatching { YouTubeRepository.search(query) }.getOrNull()?.filterNot { it.isShort }
            failed = results == null
        }
    }
    // Les suggestions de YouTube pendant la frappe (un petit délai : pas une requête par lettre)
    LaunchedEffect(field.text) {
        val text = field.text.trim()
        if (text.isEmpty() || text == submitted) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        suggestions = runCatching { YouTubeRepository.suggestions(text) }.getOrDefault(emptyList()).take(8)
    }

    // La recherche vocale : la télécommande a un micro, Android TV fournit la reconnaissance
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

    Column(Modifier.fillMaxSize().padding(top = Tv.SAFE_V)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            var fieldFocused by remember { mutableStateOf(false) }
            val pill = RoundedCornerShape(28.dp)
            BasicTextField(
                value = field,
                onValueChange = { field = it },
                singleLine = true,
                textStyle = TextStyle(color = Pelage.Creme, fontSize = 18.sp),
                cursorBrush = SolidColor(Pelage.Roux),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(field.text) }),
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .onFocusChanged { fieldFocused = it.isFocused }
                    // Les flèches quittent le champ (sinon elles ne font que bouger le curseur) ; OK ouvre le clavier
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
                decorationBox = { inner ->
                    Row(
                        Modifier
                            .fillMaxSize()
                            .background(Pelage.Coussin, pill)
                            .border(if (fieldFocused) 3.dp else 1.dp, if (fieldFocused) Pelage.Creme else Pelage.Bord, pill)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(MkIcons.Search, null, tint = Pelage.Gris, modifier = Modifier.size(22.dp))
                        Box(Modifier.weight(1f).padding(start = 12.dp)) {
                            if (field.text.isEmpty()) Text(stringResource(R.string.search_hint), color = Pelage.Gris, fontSize = 18.sp)
                            inner()
                        }
                    }
                },
            )
            TvRoundButton(MkIcons.Listen, stringResource(R.string.tv_voice_search), onClick = ::listen)
        }

        // Ce qu'on peut chercher : les suggestions pendant la frappe, sinon les dernières recherches
        val chips = suggestions.ifEmpty { if (submitted == null) past.take(12) else emptyList() }
        if (chips.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 18.dp).focusRestorer(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(chips) { text -> TvChip(text) { submit(text) } }
            }
        }

        val shown = results
        when {
            submitted == null -> Unit
            shown == null && !failed -> Loading(Modifier.fillMaxWidth().padding(top = 40.dp))
            shown.isNullOrEmpty() -> TvMessage(stringResource(if (failed) R.string.tv_load_failed else R.string.tv_no_results))
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(200.dp),
                modifier = Modifier.fillMaxSize().padding(top = 12.dp).focusRestorer(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = Tv.SAFE_V),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                items(shown, key = { it.url }) { video ->
                    TvVideoCard(video, Modifier) { onOpen(video, shown) }
                }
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
