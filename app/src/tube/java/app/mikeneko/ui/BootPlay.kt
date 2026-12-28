package app.mikeneko.ui

import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.Drawable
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
 * Le démarrage de MikeTube (4.8.0) : le bouton lecture de l'icône devient un carré, puis un bouton pause, et recommence ; le
 * chat dort devant. Au départ, il est exactement celui de l'écran de démarrage d'Android. Animé par Android sur le fil du rendu,
 * comme le vinyle de MikeTune ; relancé à la fin de chaque tour, pendant que la forme est immobile.
 */
@Composable
internal fun BootPlay(modifier: Modifier) {
    Box(modifier) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    setImageResource(R.drawable.boot_play_morph)
                    (drawable as? AnimatedVectorDrawable)?.run {
                        registerAnimationCallback(object : Animatable2.AnimationCallback() {
                            override fun onAnimationEnd(drawable: Drawable?) = start()
                        })
                        start()
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = {
                (it.drawable as? AnimatedVectorDrawable)?.run {
                    clearAnimationCallbacks()
                    stop()
                }
            },
        )
        Image(painterResource(R.drawable.boot_play_cat), null, Modifier.fillMaxSize())
    }
}
