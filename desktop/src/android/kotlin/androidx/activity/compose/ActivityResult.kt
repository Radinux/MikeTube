package androidx.activity.compose

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.DesktopContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: DesktopContract<I, O>, onResult: (O) -> Unit): ActivityResultLauncher<I> {
    val callback = rememberUpdatedState(onResult)
    return remember(contract::class) {
        object : ActivityResultLauncher<I>() {
            override fun launch(input: I) {
                // Le sélecteur de fichiers bloque : hors du fil de Compose, le résultat revient dessus
                Thread {
                    val result = contract.run(input)
                    javax.swing.SwingUtilities.invokeLater { callback.value(result) }
                }.start()
            }
        }
    }
}
