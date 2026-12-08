package app.mikeneko.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import app.mikeneko.R

/**
 * Le vinyle de l'écran de démarrage de MikeTune (4.2.1) : le disque de l'icône (docs/miketune-logo.svg) qui
 * démarre comme sur une platine et tourne à 33 tours ; les reflets, eux, ne tournent pas (ils viennent de la
 * lumière, pas du disque). Au départ, il est exactement celui de l'écran de démarrage d'Android.
 */
@Composable
internal fun BootVinyl(modifier: Modifier) {
    val angle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        var last = start
        while (true) {
            val now = withFrameNanos { it }
            // La platine prend sa vitesse en SPIN_UP_S, en douceur
            val t = ((now - start) / 1e9f / SPIN_UP_S).coerceIn(0f, 1f)
            val speed = DEGREES_PER_SECOND * t * t * (3f - 2f * t)
            angle.floatValue = (angle.floatValue + speed * (now - last) / 1e9f) % 360f
            last = now
        }
    }
    Box(modifier) {
        Image(painterResource(R.drawable.boot_vinyl_disc), null, Modifier.fillMaxSize().graphicsLayer { rotationZ = angle.floatValue })
        Image(painterResource(R.drawable.boot_vinyl_sheen), null, Modifier.fillMaxSize())
    }
}

/** 33 tours ⅓ par minute. */
private const val DEGREES_PER_SECOND = 200f
private const val SPIN_UP_S = 0.8f
