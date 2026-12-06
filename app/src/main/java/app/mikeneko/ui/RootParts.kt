package app.mikeneko.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.mikeneko.R
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.theme.statusBarSpace
import kotlinx.coroutines.flow.first

/*
 * Ce que les racines des deux applis (MikeTune : src/tune, MikeTube : src/tube) font pareil (4.0.0).
 */

/**
 * Changement d'onglet : le nouvel écran arrive en glissant un peu dans le sens du dock, avec un
 * petit rebond, et apparaît en fondu (l'ancien disparaît tout de suite : un seul écran à la fois,
 * ça reste fluide). [animate] : faux pour les écrans qui ont leur propre transition (le lecteur vidéo).
 */
@Composable
internal fun rememberEnterLayer(route: Route, animate: (from: Route, to: Route) -> Boolean = { from, to -> from != to }): Modifier {
    val lastRoute = remember { arrayOf(route) }
    val fromRoute = lastRoute[0]
    val animateEnter = animate(fromRoute, route)
    val enter = remember(route) { Animatable(if (animateEnter) 0f else 1f) }
    val enterDirection = remember(route) { if (route.ordinal >= fromRoute.ordinal) 1f else -1f }
    SideEffect { lastRoute[0] = route }
    LaunchedEffect(enter) { enter.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 340f)) }
    return Modifier.graphicsLayer {
        val p = enter.value
        translationX = (1f - p) * enterDirection * 56.dp.toPx()
        val grow = 0.965f + 0.035f * p
        scaleX = grow
        scaleY = grow
        alpha = (p * 1.7f).coerceIn(0f, 1f)
    }
}

/** Le passage sauté par SponsorBlock dit ce qu'il était (3.2.0 : avant, toujours « Sponsor », même pour une intro). */
@Composable
internal fun SkippedToasts() {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        PlayerHolder.skipped.collect { category ->
            val text = when (category) {
                "selfpromo" -> R.string.sponsor_skipped_selfpromo
                "interaction" -> R.string.sponsor_skipped_interaction
                "intro" -> R.string.sponsor_skipped_intro
                "outro" -> R.string.sponsor_skipped_outro
                "preview" -> R.string.sponsor_skipped_preview
                "music_offtopic" -> R.string.sponsor_skipped_music_offtopic
                "filler" -> R.string.sponsor_skipped_filler
                else -> R.string.sponsor_skipped
            }
            Toast.makeText(context, context.getString(text), Toast.LENGTH_SHORT).show()
        }
    }
}

/** La permission des notifications (Android 13+), pas par-dessus le tuto (2.26.0) : on attend qu'il soit fermé. */
@Composable
internal fun AskNotifications() {
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < 33) return@LaunchedEffect
        app.mikeneko.update.Tutorial.check(context)
        app.mikeneko.update.Tutorial.open.first { !it }
        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** Rayon des coins arrondis inversés sous la bande noire de la barre d'état. */
private val STATUS_BAND_CORNER = 34.dp

/**
 * La bande noire derrière la barre d'état, avec des coins arrondis inversés : le noir descend en
 * quart de cercle sur les deux bords, comme si l'écran de l'appli avait des coins arrondis en haut.
 */
@Composable
internal fun StatusBarBand(modifier: Modifier) {
    val density = LocalDensity.current
    val bar = WindowInsets.statusBarSpace.getTop(density).toFloat()
    val corner = with(density) { STATUS_BAND_CORNER.toPx() }
    Canvas(modifier.fillMaxWidth().height(with(density) { (bar + corner).toDp() })) {
        val band = Path().apply { addRect(Rect(0f, 0f, size.width, bar + corner)) }
        val content = Path().apply {
            addRoundRect(RoundRect(Rect(0f, bar, size.width, bar + 2 * corner), topLeft = CornerRadius(corner), topRight = CornerRadius(corner)))
        }
        drawPath(Path.combine(PathOperation.Difference, band, content), Color.Black)
    }
}
