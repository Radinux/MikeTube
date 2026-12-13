package app.mikeneko.ui

import android.content.res.Configuration
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/**
 * Grand écran (tablette en paysage, ordinateur) : une barre latérale à gauche et une barre de lecture en bas, au
 * lieu du dock et de la pilule. Le paysage d'un téléphone (moins de 500 dp de haut) garde son dock en colonne.
 */
fun wideLayout(config: Configuration): Boolean = config.screenWidthDp >= 840 && config.screenHeightDp >= 500

/** Vrai dans la mise en page grand écran (donné par la racine de MikeTune ; MikeTube ne l'a pas). */
val LocalWideLayout = staticCompositionLocalOf { false }

/** Largeur de la barre latérale du grand écran. */
val SIDEBAR_WIDTH = 236.dp

/** Place laissée au contenu à gauche du grand écran : marge + barre latérale + écart. */
val SIDEBAR_SPACE = 12.dp + SIDEBAR_WIDTH + 8.dp

/** Hauteur de la barre de lecture du grand écran (sans sa marge). */
val PLAYER_BAR_HEIGHT = 80.dp
