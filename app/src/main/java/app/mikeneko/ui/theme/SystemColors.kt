package app.mikeneko.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.mikeneko.R

/**
 * Les couleurs Material du téléphone (4.11.0, Android 12+), tirées par Android du fond d'écran. Null : pas sur cet
 * appareil. Les vraies nuances du système, fonds compris, au lieu de nuances calculées depuis une seule couleur.
 */
fun systemAccent(context: Context): Accent? {
    if (Build.VERSION.SDK_INT < 31) return null
    fun c(id: Int) = Color(context.getColor(id))
    return runCatching {
        val neutral = c(android.R.color.system_neutral1_900)
        Accent(
            Accent.SYSTEM,
            R.string.accent_system,
            base = c(android.R.color.system_accent1_300),
            light = c(android.R.color.system_accent1_200),
            dark = c(android.R.color.system_accent1_600),
            night = c(android.R.color.system_accent1_800),
            surfaces = Surfaces(
                night = lerp(neutral, Color.Black, 0.35f),
                cushion = neutral,
                edge = c(android.R.color.system_neutral1_800),
                tonal = c(android.R.color.system_accent2_700),
                onTonal = c(android.R.color.system_accent2_100),
            ),
        )
    }.getOrNull()
}
