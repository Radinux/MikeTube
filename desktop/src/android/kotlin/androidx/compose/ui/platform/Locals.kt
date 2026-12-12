package androidx.compose.ui.platform

import android.content.Context
import android.content.DesktopContext
import android.content.res.Configuration
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/** Le Context d'Android : sur Linux, toujours le même ([DesktopContext]). */
val LocalContext = staticCompositionLocalOf<Context> { DesktopContext }

/** La taille de la fenêtre, comme Android la donne (fournie par la racine desktop). */
val LocalConfiguration = compositionLocalOf { Configuration.current }

/** La vue d'Android : rien ne vibre sur un ordinateur. */
val LocalView = staticCompositionLocalOf { android.view.View }
