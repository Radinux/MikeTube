package app.mikeneko.data

/**
 * Le niveau sonore que YouTube donne avec chaque vidéo (`loudnessDb`, l'écart à −14 LUFS). NewPipe ne le garde pas :
 * on le lit au passage dans la réponse du lecteur. [listener] : posé sur TV seulement (voir player/Loudness).
 */
object LoudnessReader {
    @Volatile var listener: ((videoId: String, db: Float) -> Unit)? = null

    private val ID = Regex("\"videoDetails\"\\s*:\\s*\\{\\s*\"videoId\"\\s*:\\s*\"([\\w-]{11})\"")
    private val WHOLE = Regex("\"audioConfig\"\\s*:\\s*\\{[^}]*?\"loudnessDb\"\\s*:\\s*(-?[\\d.]+)")
    private val STREAM = Regex("\"loudnessDb\"\\s*:\\s*(-?[\\d.]+)")

    fun read(url: String, answer: String?) {
        val tell = listener ?: return
        if (answer == null || "/youtubei/v1/player" !in url) return
        val (id, db) = find(answer) ?: return
        tell(id, db)
    }

    /** Celui de la vidéo entière, sinon celui de sa première piste. */
    internal fun find(answer: String): Pair<String, Float>? {
        val id = ID.find(answer)?.groupValues?.get(1) ?: return null
        val db = (WHOLE.find(answer) ?: STREAM.find(answer))?.groupValues?.get(1)?.toFloatOrNull() ?: return null
        return id to db
    }
}
