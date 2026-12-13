package app.mikeneko.player

import android.content.Context
import app.mikeneko.desktop.AudioEngine

/** Jumeau Linux : le volume du lecteur GStreamer (le volume du système reste à part). */
object AppVolume {
    fun get(context: Context): Float = AudioEngine.volume.toFloat()

    fun set(context: Context, level: Float) {
        AudioEngine.volume = level.coerceIn(0f, 1f).toDouble()
    }
}
