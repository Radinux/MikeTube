package app.mikeneko.player

import android.content.Context
import android.media.AudioManager

/**
 * Le volume de la musique, pour la réglette de la barre de lecture du grand écran (0 → 1). Sur Android, c'est le
 * volume « médias » du système (les touches de volume le changent aussi).
 */
object AppVolume {
    private fun audio(context: Context) = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun get(context: Context): Float {
        val audio = audio(context)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    fun set(context: Context, level: Float) {
        val audio = audio(context)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, kotlin.math.round(level.coerceIn(0f, 1f) * max).toInt(), 0)
    }
}
