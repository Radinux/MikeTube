package app.mikeneko.data

/**
 * Les paroles telles qu'affichées avec leur traduction (4.4.6). Une ligne de Genius coupée en plusieurs dans nos
 * paroles (YouTube Music écrit « くりかえす » seul quatre fois, Genius « くりかえす、くりかえす、… » sur une ligne) :
 * [GeniusLyrics.align] met sa traduction sous la première et "" sous les suivantes. Ces lignes sont réunies en une,
 * au temps de la première, comme dans les paroles qui l'écrivent ainsi : la même chanson se lit pareil, morceau de
 * l'album ou clip.
 */
object LyricsJoin {
    class Shown(val lyrics: Lyrics?, val lines: List<String>, val roman: List<String?>?, val translated: List<String?>?)

    fun join(lyrics: Lyrics?, lines: List<String>, translated: List<String?>?, roman: List<String?>?): Shown {
        val groups = groups(lines.size, translated)
        if (groups.size == lines.size) return Shown(lyrics, lines, roman, translated)
        fun texts(g: IntRange, list: List<String>) = g.map { list[it] }.filter { it.isNotBlank() }
        val joinedLines = groups.map { g -> joinText(texts(g, lines)) }
        val joinedRoman = roman?.let { r -> groups.map { g -> g.mapNotNull { r.getOrNull(it)?.takeIf(String::isNotBlank) }.joinToString(", ").ifEmpty { null } } }
        val joinedTranslated = translated?.let { t -> groups.map { g -> t.getOrNull(g.first) } }
        val joinedLyrics = lyrics?.let { l ->
            if (l.synced.size == lines.size) l.copy(synced = groups.mapIndexed { k, g -> LyricLine(l.synced[g.first].timeMs, joinedLines[k]) }) else l
        }
        return Shown(joinedLyrics, joinedLines, joinedRoman, joinedTranslated)
    }

    /** Les lignes à réunir : une ligne et celles qui la suivent marquées "" (sa traduction est sous elle). */
    internal fun groups(size: Int, translated: List<String?>?): List<IntRange> {
        val out = ArrayList<IntRange>(size)
        var start = 0
        for (i in 1..size) {
            if (i < size && translated?.getOrNull(i) == "" && translated.getOrNull(start)?.isNotEmpty() == true) continue
            out += start until i
            start = i
        }
        return out
    }

    /** « くりかえす、くりかえす » en japonais, chinois ou coréen ; « a, b » sinon. */
    private fun joinText(parts: List<String>): String {
        val asian = parts.any { GeniusLyrics.asian(listOf(it)) }
        return parts.joinToString(if (asian) "、" else ", ")
    }
}
