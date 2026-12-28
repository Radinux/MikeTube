package app.mikeneko.data

import kotlin.math.pow

/**
 * La vague et les coups de basse de l'appareil qui a le son (4.14.0), pour les lecteurs ouverts ailleurs. Il envoie d'avance
 * les niveaux de chaque bande, datés dans le morceau : chacun les montre quand sa propre position y arrive, sans trembler avec
 * le réseau. (Fil principal seulement.)
 */
object NearbyWave {
    const val BANDS = 40
    /** Entre deux images envoyées, en ms de morceau. */
    const val EVERY = 50
    private const val KEPT = 200
    /** Montrée un rien après le son : le réseau a le temps d'arriver, et l'œil ne le voit pas. */
    private const val LATE = 120L

    private class Frame(val at: Long, val bands: ByteArray)

    private val frames = ArrayDeque<Frame>()
    private val beats = ArrayDeque<Pair<Long, Float>>()
    private val smooth = FloatArray(BANDS)

    fun clear() {
        frames.clear()
        beats.clear()
    }

    /** Des images qui se suivent, la première à [at] ; [hits] : les coups (place, force). */
    fun take(at: Long, bytes: ByteArray, hits: List<Pair<Long, Float>>) {
        val last = frames.lastOrNull()?.at
        if (last != null && (at < last - 100 || at > last + 5_000)) clear() // (un saut, un autre morceau)
        for (i in 0 until bytes.size / BANDS) frames.addLast(Frame(at + i * EVERY, bytes.copyOfRange(i * BANDS, (i + 1) * BANDS)))
        while (frames.size > KEPT) frames.removeFirst()
        beats.addAll(hits)
        while (beats.size > KEPT) beats.removeFirst()
    }

    /** Comme `AudioSpectrum.bandsAt` : les hauteurs de 0 à 1 à [place], adoucies ; rien de connu : elles retombent. */
    fun bandsAt(place: Long, out: FloatArray, steps: Float) {
        val position = place - LATE
        while (frames.size > 1 && frames[1].at <= position) frames.removeFirst()
        val from = frames.firstOrNull()?.takeIf { position - it.at in -EVERY.toLong()..4L * EVERY }
        val to = frames.getOrNull(1) ?: from
        val part = if (from == null || to == null || to === from) 0f else ((position - from.at).toFloat() / (to.at - from.at)).coerceIn(0f, 1f)
        val rise = 1f - 0.45f.pow(steps)
        val fall = 1f - 0.86f.pow(steps)
        for (band in 0 until BANDS) {
            val v = if (from == null || to == null) 0f else (from.bands[band].toInt() and 255) / 255f * (1f - part) + (to.bands[band].toInt() and 255) / 255f * part
            smooth[band] += (v - smooth[band]) * if (v > smooth[band]) rise else fall
            out[band] = smooth[band]
        }
    }

    /** Le coup le plus fort que [place] vient de passer, ou 0. */
    fun beat(place: Long): Float {
        val position = place - LATE
        var best = 0f
        while (beats.isNotEmpty() && beats.first().first <= position) {
            val (at, hard) = beats.removeFirst()
            if (position - at < 250) best = maxOf(best, hard)
        }
        return best
    }
}
