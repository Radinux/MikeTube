package app.mikeneko.player

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.mikeneko.data.LoudnessReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Le niveau du son sur TV (4.8.0 / 4.5.0). L'appli jouait le son brut des fichiers : bien plus fort que les autres
 * applis de la TV. YouTube mesure chaque vidéo (`loudnessDb` : son écart à −14 LUFS) ; on s'en sert pour les mettre
 * toutes au même niveau : la musique à −14 LUFS comme les applis de musique, les vidéos à −23, le niveau de la télévision
 * (EBU R 128). On baisse seulement, jamais plus fort que l'original. Sur téléphone, rien ne change.
 */
object Loudness {
    private const val VIDEO_TRIM_DB = -9f
    /** Pas de mesure (un direct, une vieille copie hors connexion) : l'écart habituel. */
    private const val USUAL_MUSIC_DB = 5f
    private const val USUAL_VIDEO_DB = 0f
    private const val LOWEST_DB = -24f
    private const val MAX_KEPT = 3_000

    /** Le facteur à appliquer au son qui passe (1 : tel quel). */
    @Volatile var factor = 1f
        private set
    @Volatile var enabled = false
        private set
    private var prefs: SharedPreferences? = null

    fun init(context: Context, tv: Boolean) {
        enabled = tv
        if (!tv || prefs != null) return
        val kept = context.applicationContext.getSharedPreferences("niveaux", Context.MODE_PRIVATE)
        if (kept.all.size > MAX_KEPT) kept.edit().clear().apply() // (relues à la prochaine lecture)
        prefs = kept
        LoudnessReader.listener = { id, db -> kept.edit().putFloat(id, db).apply() }
    }

    /** Ce qui joue maintenant. */
    fun playing(videoId: String?, music: Boolean) {
        val db = videoId?.let { id -> prefs?.takeIf { it.contains(id) }?.getFloat(id, 0f) }
        factor = if (enabled) 10f.pow(gainDb(db, music) / 20f) else 1f
    }

    internal fun gainDb(loudnessDb: Float?, music: Boolean): Float {
        val over = loudnessDb ?: if (music) USUAL_MUSIC_DB else USUAL_VIDEO_DB
        return ((if (music) 0f else VIDEO_TRIM_DB) - over).coerceIn(LOWEST_DB, 0f)
    }
}

/** Applique [Loudness.factor], en dernier dans la sortie audio ; d'un morceau à l'autre le niveau glisse, sans saut. */
@OptIn(UnstableApi::class)
class LevelAudioProcessor : BaseAudioProcessor() {
    private var level = -1f // < 0 : rien n'a encore joué, on part directement au bon niveau

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (Loudness.enabled && (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)) inputAudioFormat
        else AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val channels = inputAudioFormat.channelCount
        val out = replaceOutputBuffer(inputBuffer.remaining())
        inputBuffer.order(ByteOrder.nativeOrder())
        out.order(ByteOrder.nativeOrder())
        val target = Loudness.factor
        if (level < 0f) level = target
        val step = 1f / (inputAudioFormat.sampleRate * GLIDE_SECONDS)
        while (inputBuffer.hasRemaining()) {
            level = if (level < target) minOf(level + step, target) else maxOf(level - step, target)
            repeat(channels) {
                if (float) out.putFloat(inputBuffer.float * level)
                else out.putShort((inputBuffer.short * level).toInt().toShort())
            }
        }
        out.flip()
    }

    override fun onReset() {
        level = -1f
    }

    private companion object {
        const val GLIDE_SECONDS = 0.3f
    }
}
