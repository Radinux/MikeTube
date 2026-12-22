package app.mikeneko.player

/**
 * Quand relancer seul une lecture en erreur (4.3.1) : au plus 3 fois par minute, tout de suite puis après 2 et 5 s.
 * Le compte repart quand la dernière erreur date de plus d'une minute.
 */
internal class AutoRetries {
    private var count = 0
    private var lastAt = Long.MIN_VALUE

    /** L'attente avant de relancer (ms), ou null : on arrête d'essayer. */
    fun next(now: Long): Long? {
        if (lastAt == Long.MIN_VALUE || now - lastAt > RESET_MS) count = 0
        lastAt = now
        return WAITS.getOrNull(count)?.also { count++ }
    }

    private companion object {
        const val RESET_MS = 60_000L
        val WAITS = listOf(0L, 2_000L, 5_000L)
    }
}
