package app.mikeneko.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Jumeau Linux : la fréquence d'affichage est celle de l'écran (Compose suit le moniteur). */
object DisplayRate {
    const val APP_HZ = 120f
    var rate by androidx.compose.runtime.mutableFloatStateOf(APP_HZ)
}
