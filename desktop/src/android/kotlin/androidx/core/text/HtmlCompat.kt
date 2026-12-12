package androidx.core.text

/** Le HTML des descriptions YouTube en texte : retours à la ligne gardés, balises retirées, entités décodées. */
object HtmlCompat {
    const val FROM_HTML_MODE_LEGACY = 0
    const val FROM_HTML_MODE_COMPACT = 63
    fun fromHtml(source: String, flags: Int): CharSequence {
        val text = source.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("(?i)</p>"), "\n\n").replace(Regex("<[^>]+>"), "")
        return org.jsoup.parser.Parser.unescapeEntities(text, false)
    }
}
