package app.mikeneko.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/**
 * La barre de volume du téléphone est affichée par-dessus l'appli (3.11.1). Elle ne prend pas le focus
 * de la fenêtre (contrairement au volet des notifications ou au centre de contrôle) : on la devine à
 * chaque changement de volume (touches, ou curseur glissé dans la barre elle-même), et on la croit
 * affichée [PANEL_MS] après le dernier. Le lecteur musique coupe alors ses shaders (halo, vague) : le
 * téléphone a besoin de la puce graphique pour flouter et animer sa barre par-dessus, et elle ramait.
 */
object SystemOverlay {
    var volumePanel by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val hide = Runnable { volumePanel = false }

    /** Le volume vient de changer : la barre est (encore) affichée. */
    fun volumeChanged() {
        volumePanel = true
        main.removeCallbacks(hide)
        main.postDelayed(hide, PANEL_MS)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = volumeChanged()
    }
    private var registered = false

    /** À l'écran (onStart) : écoute les changements de volume. */
    fun start(context: Context) {
        if (registered) return
        registered = true
        // (Annonce du système, non documentée mais envoyée par toutes les versions d'Android)
        ContextCompat.registerReceiver(context, receiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_EXPORTED)
    }

    /** Plus à l'écran (onStop). */
    fun stop(context: Context) {
        if (!registered) return
        registered = false
        runCatching { context.unregisterReceiver(receiver) }
        main.removeCallbacks(hide)
        volumePanel = false
    }

    /** La barre reste affichée ~3 s après le dernier changement ; un peu de marge. */
    private const val PANEL_MS = 3_500L
}
