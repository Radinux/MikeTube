package app.mikeneko.data.room

import kotlin.math.abs

/**
 * L'écart entre l'horloge de celui qui mène et la nôtre : on envoie notre heure, il répond avec la sienne. La réponse la plus
 * rapide est la plus juste (aller et retour se valent à peu près) ; on garde la médiane des [BEST] plus rapides.
 */
class ClockGap {
    private class Look(val gap: Long, val trip: Long)
    private val looks = ArrayDeque<Look>()

    /** [sent] et [received] à notre horloge, [theirs] à la sienne. */
    fun heard(sent: Long, theirs: Long, received: Long) {
        val trip = received - sent
        if (trip !in 0..MAX_TRIP_MS) return
        looks.addLast(Look(theirs - (sent + trip / 2), trip))
        if (looks.size > KEPT) looks.removeFirst()
    }

    val known: Boolean get() = looks.isNotEmpty()
    val count: Int get() = looks.size

    /** À ajouter à notre heure pour avoir la sienne. */
    val ms: Long get() = looks.sortedBy { it.trip }.take(BEST).map { it.gap }.sorted().let { if (it.isEmpty()) 0L else it[it.size / 2] }

    fun clear() = looks.clear()

    private companion object {
        const val KEPT = 12
        const val BEST = 5
        const val MAX_TRIP_MS = 5_000L
    }
}

/**
 * Garder un morceau calé sur celui des autres sans que ça s'entende : rien tant que l'écart reste sous [CLOSE_MS] ; un peu plus
 * vite ou plus lentement, une seule fois et juste le temps qu'il faut, jusqu'à [SEEK_MS] ; un saut au-delà. Il ne décide que
 * sur la médiane de plusieurs regards : la place d'un lecteur tremble de quelques dizaines de ms. (Principe d'InterTune, GPL-3.0.)
 */
class PositionLock {
    sealed interface Act {
        /** Rien à faire (la vitesse normale). */
        data object Keep : Act
        data class Speed(val factor: Float) : Act
        data object Seek : Act
    }

    private val drifts = ArrayDeque<Long>()
    private var correcting = 1f
    private var until = 0L
    private var quietUntil = 0L
    private var lastSeek = Long.MIN_VALUE / 2

    /** [drift] : où sont les autres, moins où on en est (ms) ; positif : on est en retard. */
    fun look(drift: Long, now: Long): Act {
        if (until != 0L) {
            // Bien plus loin que prévu (les autres ont sauté ailleurs) : la correction n'a plus de sens
            if (now < until && abs(drift) < SEEK_MS * 2) return Act.Speed(correcting)
            until = 0L
            drifts.clear()
            quietUntil = now + SETTLE_MS
            return Act.Keep
        }
        if (now < quietUntil) return Act.Keep
        drifts.addLast(drift)
        if (drifts.size > LOOKS) drifts.removeFirst()
        // Très loin : deux regards suffisent
        if (drifts.size >= 2 && drifts.takeLast(2).all { abs(it) > FAR_MS }) return seek(now)
        if (drifts.size < LOOKS) return Act.Keep
        val middle = drifts.sorted()[LOOKS / 2]
        if (abs(middle) <= CLOSE_MS) return Act.Keep
        if (abs(middle) > SEEK_MS) return seek(now)
        // 2 à 4 % : on n'entend pas la différence (la hauteur ne bouge pas)
        val rate = (abs(middle) / 5_000f).coerceIn(0.02f, 0.04f)
        correcting = if (middle > 0) 1f + rate else 1f - rate
        until = now + (abs(middle) / rate).toLong()
        return Act.Speed(correcting)
    }

    private fun seek(now: Long): Act {
        // Un saut qui n'a pas suffi (le son n'était pas encore chargé) : pas de sauts en rafale
        if (now - lastSeek < SEEK_AGAIN_MS) return Act.Keep
        lastSeek = now
        drifts.clear()
        quietUntil = now + SETTLE_MS
        return Act.Seek
    }

    /** Autre morceau, pause, effet : on recommence à regarder après [quietMs]. */
    fun restart(now: Long, quietMs: Long = SETTLE_MS) {
        drifts.clear()
        until = 0L
        quietUntil = now + quietMs
    }

    companion object {
        const val CLOSE_MS = 60L
        const val SEEK_MS = 450L
        const val FAR_MS = 2_000L
        const val LOOKS = 7
        const val SETTLE_MS = 1_200L
        const val SEEK_AGAIN_MS = 6_000L
    }
}
