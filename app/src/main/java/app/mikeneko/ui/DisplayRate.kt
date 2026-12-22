package app.mikeneko.ui

import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import app.mikeneko.player.PlayerHolder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * La fréquence de l'écran (2.26.1) : 120 Hz pour l'appli (4.1.0 ; 60 en 4.0.0, 90 avant) ; pendant une vidéo, celle qui tombe juste
 * avec ses images par seconde (30 / 60 → 60 Hz, 25 / 50 → 50 Hz si l'écran l'a, 24 → 120 Hz), sinon
 * 60 Hz. Une vidéo à 30 i/s sur un écran à 90 Hz montre ses images 3 fois chacune : régulier, mais
 * pour rien ; une à 25 i/s sur 90 Hz saccade. Ce n'est qu'une préférence : le système (ou la gestion
 * de la fréquence du fabricant) peut en décider autrement.
 */
object DisplayRate {
    /**
     * 4.1.0 : 120 Hz pour toute l'appli, gardé pour sa fluidité. Essayé d'abord contre les gels relevés par
     * FreezeLog (l'appli attendait la fin du dessin) : sans effet sur eux, ils viennent du téléphone. 60 Hz en
     * 4.0.0, 90 avant.
     */
    private const val APP_HZ = 120f
    private const val VIDEO_FALLBACK_HZ = 60f
    private const val MIN_HZ = 49.5f

    /**
     * La fréquence voulue, que toute l'interface Compose demande à chaque image
     * (`Modifier.preferredFrameRate` à la racine, 4.0.0). Sur Android 15+, la vue Compose remplace à
     * chaque image la fréquence demandée par sa propre valeur (rien, sans ce modificateur) : la demande
     * posée une fois sur la vue s'effaçait, et le téléphone tournait à 120 Hz (images de ~8 ms, une
     * sur deux en retard à 120 Hz, saccades dans les animations).
     */
    var rate by androidx.compose.runtime.mutableFloatStateOf(APP_HZ)
        private set

    fun attach(activity: ComponentActivity) {
        activity.lifecycleScope.launch {
            combine(PlayerHolder.nowPlaying, PlayerHolder.videoFps) { now, fps ->
                // 0 : pas de vidéo (rien, ou de la musique) ; -1 : une vidéo dont on ne connaît pas le rythme
                if (now == null || now.audioOnly) 0 else fps.takeIf { it > 0 } ?: -1
            }.distinctUntilChanged().collect { apply(activity, it) }
        }
    }

    private fun apply(activity: ComponentActivity, videoFps: Int) {
        val display = (if (Build.VERSION.SDK_INT >= 30) activity.display else null)
            ?: @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
            ?: return
        val current = display.mode
        if (activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)) return applyOnTv(activity, display, videoFps)
        // Mêmes dimensions que maintenant : on ne change que la fréquence
        val modes = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        if (modes.isEmpty()) return
        val mode = when {
            videoFps == 0 -> closestBelow(modes, APP_HZ)
            videoFps < 0 -> closestBelow(modes, VIDEO_FALLBACK_HZ)
            else -> matching(modes.map { it.refreshRate }, videoFps)?.let { hz -> modes.first { it.refreshRate == hz } }
                ?: closestBelow(modes, VIDEO_FALLBACK_HZ)
        }
        val window = activity.window
        rate = mode.refreshRate
        if (window.attributes.preferredDisplayModeId != mode.modeId || window.attributes.preferredRefreshRate != mode.refreshRate) {
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = mode.modeId
                preferredRefreshRate = mode.refreshRate
            }
        }
        // Toucher l'écran ne fait plus passer au plus rapide (Android 15+) : la fréquence reste celle voulue
        if (Build.VERSION.SDK_INT >= 35) window.setFrameRateBoostOnTouchEnabled(false)
        // Le mode seul ne suffit pas (vu sur un Honor) : le système garde son plafond par défaut de 60 Hz
        // pour l'affichage. Une fréquence demandée par la vue (Android 15+) est un vote d'appli, que ce
        // plafond par défaut ne borne pas
        if (Build.VERSION.SDK_INT >= 35) {
            // Compté pour les vues qui se redessinent : la racine, et la vue Compose qui dessine tout
            window.decorView.requestedFrameRate = mode.refreshRate
            val content = window.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)
            content?.requestedFrameRate = mode.refreshRate
            content?.getChildAt(0)?.requestedFrameRate = mode.refreshRate
        }
    }

    /**
     * Sur une TV (4.3.1), changer de fréquence coupe l'image un instant, et l'utilisateur a un réglage système pour
     * ça : on ne demande rien, sauf pendant une vidéo si ce réglage est sur « toujours ». Avant, une vidéo à 25 i/s
     * mettait toute la TV à 25 Hz, réglage ou pas.
     */
    private fun applyOnTv(activity: ComponentActivity, display: Display, videoFps: Int) {
        val always = Build.VERSION.SDK_INT >= 31 &&
            activity.getSystemService(DisplayManager::class.java).matchContentFrameRateUserPreference ==
            DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS
        // Le rythme de la vidéo qui charge n'est pas encore connu : on reste où on est, sans aller-retour
        if (always && videoFps < 0) return
        val current = display.mode
        val mode = if (always && videoFps > 0) {
            val modes = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            matching(modes.map { it.refreshRate }, videoFps)?.let { hz -> modes.first { it.refreshRate == hz } }
        } else null
        rate = (mode ?: current).refreshRate
        val window = activity.window
        // 0 : le mode choisi dans les réglages de la TV
        val id = mode?.modeId ?: 0
        val hz = mode?.refreshRate ?: 0f
        if (window.attributes.preferredDisplayModeId != id || window.attributes.preferredRefreshRate != hz) {
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = id
                preferredRefreshRate = hz
            }
        }
    }

    /**
     * La fréquence la plus basse de [rates] qui tombe juste avec [fps], jamais sous 50 Hz : l'interface et les
     * commandes s'affichent au même rythme que la vidéo, et à 25 Hz elles saccadent.
     */
    internal fun matching(rates: List<Float>, fps: Int): Float? =
        rates.filter { it >= MIN_HZ && multipleOf(it, fps) }.minOrNull()

    /** [rate] Hz montre chaque image de la vidéo un nombre entier de fois (à 0,5 Hz près). */
    private fun multipleOf(rate: Float, fps: Int): Boolean {
        val times = rate / fps
        return times >= 0.99f && abs(times - times.roundToInt()) * fps < 0.5f
    }

    /** Le mode le plus rapide qui ne dépasse pas [hz] (sinon le plus lent qui existe). */
    private fun closestBelow(modes: List<Display.Mode>, hz: Float): Display.Mode =
        modes.filter { it.refreshRate <= hz + 0.5f }.maxByOrNull { it.refreshRate } ?: modes.minBy { it.refreshRate }
}
