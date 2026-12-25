package app.mikeneko.ui

import android.graphics.drawable.Animatable
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import app.mikeneko.R

/**
 * Le vinyle de l'écran de démarrage de MikeTune (4.2.1) : le disque de l'icône (docs/miketune-logo.svg) qui
 * démarre comme sur une platine et tourne à 33 tours ; le chat, posé devant, ne tourne pas (4.8.0). Au départ, il est
 * exactement celui de l'écran de démarrage d'Android. Le disque est animé par Android sur le fil du rendu (4.9.0) : animé
 * par Compose, il sautait chaque fois que la construction de l'accueil, derrière, prenait plus d'une image.
 */
@Composable
internal fun BootVinyl(modifier: Modifier) {
    Box(modifier) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    setImageResource(R.drawable.boot_vinyl_spin)
                    (drawable as? Animatable)?.start()
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { (it.drawable as? Animatable)?.stop() },
        )
        Image(painterResource(R.drawable.boot_vinyl_cat), null, Modifier.fillMaxSize())
    }
}
