package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import app.mikeneko.desktop.Desktop

/** Le geste retour d'Android : sur Linux, la touche Échap (ou le bouton « précédent » de la souris). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current = rememberUpdatedState(onBack)
    val handler = remember(enabled) { Desktop.BackEntry(enabled) { current.value() } }
    DisposableEffect(handler) {
        Desktop.backStack += handler
        onDispose { Desktop.backStack -= handler }
    }
}

@Composable
private fun <T> remember(key: Any?, calc: () -> T): T = androidx.compose.runtime.remember(key, calc)
