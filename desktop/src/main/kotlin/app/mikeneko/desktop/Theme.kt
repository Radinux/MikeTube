package app.mikeneko.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/** Les couleurs de l'appli Android (Pelage, accent calico). */
object Pelage {
    val Nuit = Color(0xFF141210)
    val Coussin = Color(0xFF1F1B18)
    val Bord = Color(0xFF2A2420)
    val Roux = Color(0xFFE07A2E)
    val RouxClair = Color(0xFFF5A564)
    val RouxNuit = Color(0xFF3A2418)
    val Texte = Color(0xFFF5F0EB)
    val Gris = Color(0xFFB5ABA2)
    val Rose = Color(0xFFFF8080)
}

private fun font(name: String, weight: FontWeight) =
    Font("mplus-$name", Pelage::class.java.getResourceAsStream("/fonts/mplus_rounded_$name.ttf")!!.use { it.readBytes() }, weight)

/** M+ Rounded, la police de l'appli. */
val Rounded: FontFamily by lazy {
    FontFamily(
        font("regular", FontWeight.Normal),
        font("medium", FontWeight.Medium),
        font("bold", FontWeight.Bold),
        font("extrabold", FontWeight.ExtraBold),
    )
}

@Composable
fun MikeTuneTheme(content: @Composable () -> Unit) {
    val base = Typography()
    fun TextStyle.rounded() = copy(fontFamily = Rounded)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pelage.Roux,
            onPrimary = Color.White,
            secondary = Pelage.RouxClair,
            secondaryContainer = Pelage.RouxNuit,
            onSecondaryContainer = Pelage.RouxClair,
            primaryContainer = Pelage.RouxNuit,
            onPrimaryContainer = Pelage.RouxClair,
            background = Pelage.Nuit,
            surface = Pelage.Coussin,
            surfaceVariant = Pelage.Bord,
            surfaceContainer = Pelage.Coussin,
            surfaceContainerHigh = Pelage.Bord,
            onBackground = Pelage.Texte,
            onSurface = Pelage.Texte,
            onSurfaceVariant = Pelage.Gris,
            outline = Pelage.Bord,
        ),
        typography = Typography(
            displayLarge = base.displayLarge.rounded(), displayMedium = base.displayMedium.rounded(), displaySmall = base.displaySmall.rounded(),
            headlineLarge = base.headlineLarge.rounded(), headlineMedium = base.headlineMedium.rounded(), headlineSmall = base.headlineSmall.rounded(),
            titleLarge = base.titleLarge.rounded(), titleMedium = base.titleMedium.rounded(), titleSmall = base.titleSmall.rounded(),
            bodyLarge = base.bodyLarge.rounded(), bodyMedium = base.bodyMedium.rounded(), bodySmall = base.bodySmall.rounded(),
            labelLarge = base.labelLarge.rounded(), labelMedium = base.labelMedium.rounded(), labelSmall = base.labelSmall.rounded(),
        ),
        content = content,
    )
}
