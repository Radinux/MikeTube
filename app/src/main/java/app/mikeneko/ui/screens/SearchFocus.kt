package app.mikeneko.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Le clavier disparaît un instant quand on passe de l'un à l'autre : ce n'est pas fini d'écrire. */
private const val KEYBOARD_SWITCH_MS = 300L

/**
 * Où va le focus d'un champ de recherche quand on a fini d'écrire (4.17.0). Cacher le clavier ne suffit pas : le champ
 * reste sélectionné, et la goutte du curseur (une fenêtre à part) se dessine par-dessus tout, même le lecteur. Et le
 * focus ne peut pas juste être retiré : Compose le redonnerait au champ, et le clavier reviendrait. Il va donc ici,
 * sur un endroit invisible à côté du champ : quand on lance la recherche ([rest], voir [release]), et dès que le
 * clavier se ferme, quelle qu'en soit la raison (retour, liste qui défile).
 */
@Composable
fun SearchFocusRest(rest: FocusRequester) {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(rest, density) {
        var typing = false
        snapshotFlow { ime.getBottom(density) > 0 }.collectLatest { shown ->
            if (shown) typing = true
            else if (typing) {
                delay(KEYBOARD_SWITCH_MS)
                typing = false
                rest.release()
            }
        }
    }
    Box(Modifier.focusRequester(rest).focusTarget())
}

/** Le champ n'est plus sélectionné : plus de curseur, et le clavier se ferme. */
fun FocusRequester.release() {
    runCatching { requestFocus() }
}
