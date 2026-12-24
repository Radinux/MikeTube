package app.mikeneko.data

/** De quelle liste vient la file (à part, pour les tests) : une playlist, les favoris… */
internal object QueueSource {
    fun keyOf(url: String): String = videoIdOf(url) ?: url

    /**
     * Ce qu'il faut retirer de la file lancée avec [source] quand une liste passe de [before] à [after] : rien si
     * la file ne vient pas de cette liste. Elle en vient si tous ses morceaux y étaient, et au moins la moitié de la
     * liste : un album dont les morceaux sont aussi dans une grande playlist reste entier.
     */
    fun gone(source: Set<String>, before: List<String>, after: List<String>): Set<String> {
        if (source.isEmpty()) return emptySet()
        val was = before.mapTo(HashSet(), ::keyOf)
        if (source.size * 2 < was.size || !was.containsAll(source)) return emptySet()
        return was - after.mapTo(HashSet(), ::keyOf)
    }
}
