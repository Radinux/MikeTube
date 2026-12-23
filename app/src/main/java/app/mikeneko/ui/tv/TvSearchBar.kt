package app.mikeneko.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.SearchHistory
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/** Où en est la recherche d'une page de la TV : le texte tapé, et la recherche lancée ([query], null = aucune). */
class TvSearchState(query: MutableState<String?>, edit: Boolean) {
    var query by query
    var field by mutableStateOf(TextFieldValue(query.value.orEmpty(), TextRange(query.value.orEmpty().length)))

    /** Le champ ne prend le focus qu'en l'éditant (OK) : passer dessus n'ouvre pas le clavier. */
    var editing by mutableStateOf(edit)
    val bar = FocusRequester()
}

/** Lancer une recherche (clavier, voix, suggestion, ancienne recherche) : gardée dans [history]. */
@Composable
fun rememberTvSearchSubmit(state: TvSearchState, history: SearchHistory): (String) -> Unit {
    val keyboard = LocalSoftwareKeyboardController.current
    return remember(state, history, keyboard) {
        { text ->
            val q = text.trim()
            if (q.isNotEmpty()) {
                keyboard?.hide()
                runCatching { state.bar.requestFocus() }
                state.editing = false
                state.field = TextFieldValue(q, TextRange(q.length))
                history.add(q)
                state.query = q
            }
        }
    }
}

/** Le champ de recherche (OK ouvre le clavier), le micro, et les suggestions de YouTube pendant la frappe. */
@Composable
fun TvSearchBar(state: TvSearchState, hint: String, onSubmit: (String) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var barFocused by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val input = remember { FocusRequester() }
    val field = state.field

    LaunchedEffect(state.editing) {
        if (!state.editing) return@LaunchedEffect
        delay(16)
        runCatching { input.requestFocus() }
        keyboard?.show()
    }
    // Un petit délai : pas une requête par lettre
    LaunchedEffect(field.text, state.query) {
        val text = field.text.trim()
        if (text.isEmpty() || text == state.query) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        suggestions = runCatching { YouTubeRepository.suggestions(text) }.getOrDefault(emptyList()).take(8)
    }
    val listen = rememberVoiceSearch(onSubmit)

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
                .focusRequester(state.bar)
                .onFocusChanged { barFocused = it.isFocused }
                .clickable(remember { MutableInteractionSource() }, indication = null) { state.editing = true }
                .background(Pelage.Coussin, pill)
                .border(if (lit) 3.dp else 1.dp, if (lit) Pelage.Creme else Pelage.Bord, pill)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MkIcons.Search, null, tint = Pelage.Gris, modifier = Modifier.size(22.dp))
            Box(Modifier.weight(1f).padding(start = 12.dp)) {
                if (field.text.isEmpty()) Text(hint, color = Pelage.Gris, fontSize = 18.sp, maxLines = 1)
                BasicTextField(
                    value = field,
                    onValueChange = { state.field = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Pelage.Creme, fontSize = 18.sp),
                    cursorBrush = SolidColor(Pelage.Roux),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit(state.field.text) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(input)
                        .focusProperties { canFocus = state.editing }
                        .onFocusChanged {
                            if (fieldFocused && !it.isFocused) state.editing = false
                            fieldFocused = it.isFocused
                        }
                        // Les flèches quittent le champ (sinon elles ne font que bouger le curseur)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                                Key.DirectionUp -> true
                                Key.DirectionLeft -> state.field.selection.start == 0 && focusManager.moveFocus(FocusDirection.Left)
                                Key.DirectionRight -> state.field.selection.end == state.field.text.length && focusManager.moveFocus(FocusDirection.Right)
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

    if (suggestions.isNotEmpty()) {
        LazyRow(
            Modifier.fillMaxWidth().padding(top = 14.dp).focusRestorer(),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(suggestions) { text -> TvChip(text) { onSubmit(text) } }
        }
    }
}
