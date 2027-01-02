package app.mikeneko.data

import kotlin.math.abs

/**
 * Les paroles d'une chanson qui existe à plusieurs vitesses (4.17.0) : originale, « Slowed », « Sped Up »… Chez YouTube
 * Music, une version porte parfois les temps d'une autre (l'originale de 1:20 avec ceux de la « Slowed » de 1:30 : 7 s
 * de retard à la fin, qu'aucun décalage ne rattrape), ou n'a pas de temps du tout.
 *
 * Deux versions ne diffèrent que par la vitesse : leurs temps sont dans le rapport de leurs durées. Si la même ligne
 * tombe au même moment dans les deux, l'une des deux a les temps de l'autre. On compare donc toutes celles qu'on
 * trouve, et on remet à l'échelle.
 */
internal object LyricsTempo {
    /** Une version de la chanson : sa durée, sa vitesse annoncée ([speedOf]) et ses paroles. */
    class Take(val seconds: Double, val speed: String?, val lines: List<LyricLine>)

    private val SPEED = Regex("""\b(?:(ultra|super|extra|hyper|mega)[\s-]+)?(slowed|sped[\s-]?up|speed[\s-]?up|nightcore|daycore)\b""", RegexOption.IGNORE_CASE)
    private val SPEED_BRACKETS = Regex("""\s*[(\[][^)\]]*\b(slowed|sped[\s-]?up|speed[\s-]?up|nightcore|daycore)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val SPEED_END = Regex("""\s*[-–—~|,]?\s*\b((ultra|super|extra|hyper|mega)[\s-]+)?(slowed|sped[\s-]?up|speed[\s-]?up|nightcore|daycore)\b.*$""", RegexOption.IGNORE_CASE)

    /** « slowed », « ultra slowed », « sped up »… ; null : la vitesse d'origine. */
    fun speedOf(title: String): String? = SPEED.find(title)?.let { m ->
        val kind = m.groupValues[2].lowercase().replace(Regex("[\\s-]"), "").replace("speedup", "spedup")
        (m.groupValues[1].lowercase() + " " + kind).trim()
    }

    /** Le titre sans sa vitesse : « Song (Ultra Slowed) » → « Song ». */
    fun baseOf(title: String): String = SPEED_END.replace(SPEED_BRACKETS.replace(title, ""), "").trim().ifEmpty { title.trim() }

    /** Les durées disent la même vitesse. */
    private const val SAME = 0.03
    /** Une ligne est à sa place si elle tombe à moins de ça (s). */
    private const val NEAR = 0.7
    /** Assez de lignes à leur place pour dire que les deux paroles vont ensemble. */
    private const val ENOUGH = 0.6
    private const val MIN_LINES = 6

    /** La part des lignes de [a] qu'on retrouve dans [b] au même moment, une fois les temps de [b] multipliés par [scale]. */
    private fun fit(a: Take, b: Take, scale: Double): Double {
        val there = b.lines.groupBy({ folded(it.text) }, { it.timeMs / 1000.0 * scale })
        val common = a.lines.filter { it.text.isNotBlank() && folded(it.text) in there }
        if (common.size < MIN_LINES) return 0.0
        return common.count { line -> there.getValue(folded(line.text)).any { abs(it - line.timeMs / 1000.0) <= NEAR } } / common.size.toDouble()
    }

    /**
     * 1 : les temps de [a] et [b] vont avec leurs durées. −1 : mêmes temps pour deux vitesses différentes, l'un des deux
     * est faux. 0 : on ne peut rien dire (trop peu de lignes en commun, ou deux montages : là, mêmes temps est normal).
     */
    fun agreement(a: Take, b: Take): Int {
        val ratio = a.seconds / b.seconds
        val same = fit(a, b, 1.0)
        if (abs(ratio - 1) <= SAME) return if (same >= ENOUGH) 1 else 0
        if (a.speed == b.speed) return 0
        val scaled = fit(a, b, ratio)
        return when {
            scaled >= ENOUGH && scaled > same -> 1
            same >= ENOUGH && same > scaled -> -1
            else -> 0
        }
    }

    /**
     * [own] a les temps d'une autre version : celles de [others] qui le disent, sinon vide. Une seule qui confirme [own]
     * suffit à le garder. Pour l'originale, il en faut deux : une « Slowed » mise en ligne avec les paroles de l'originale
     * est courante.
     */
    fun intruders(own: Take, others: List<Take>): List<Take> {
        val said = others.map { it to agreement(own, it) }
        if (said.any { it.second > 0 }) return emptyList()
        return said.filter { it.second < 0 }.map { it.first }.takeIf { it.size >= if (own.speed == null) 2 else 1 }.orEmpty()
    }

    /**
     * La version dont les temps sont les plus sûrs : celle que les autres confirment le plus, d'abord parmi [preferred].
     * null si elles se contredisent.
     */
    fun surest(preferred: List<Take>, others: List<Take>): Take? {
        val all = preferred + others
        fun score(take: Take) = all.sumOf { if (it === take) 0 else agreement(take, it) }
        return preferred.maxByOrNull(::score)?.takeIf { score(it) > 0 } ?: all.maxByOrNull(::score)?.takeIf { score(it) >= 0 }
    }

    /** Les paroles de [from], aux temps d'une version qui dure [seconds]. */
    fun at(seconds: Double, from: Take): List<LyricLine> {
        val ratio = seconds / from.seconds
        return from.lines.map { it.copy(timeMs = (it.timeMs * ratio).toLong()) }
    }
}
