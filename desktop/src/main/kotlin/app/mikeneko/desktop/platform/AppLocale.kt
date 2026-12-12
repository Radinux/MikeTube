package app.mikeneko.settings

import app.mikeneko.R
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * La langue de MikeTune pour Linux : celle du système si l'appli la parle, sinon l'anglais. Les textes sont ceux de
 * l'appli Android (ses strings.xml, copiés à la compilation) : même API que l'AppLocale d'Android, pour que les
 * fichiers partagés compilent tels quels.
 */
object AppLocale {
    val LANGUAGES = linkedMapOf("fr" to "Français", "en" to "English", "es" to "Español", "ja" to "日本語")

    fun language(): String = Locale.getDefault().language.takeIf { it in LANGUAGES } ?: "en"

    fun region(): String = Locale.getDefault().country.ifEmpty { if (language() == "fr") "FR" else "US" }

    fun decimalComma(): Boolean = language() == "fr" || language() == "es"

    fun string(id: Int, vararg args: Any): String {
        val name = R.names[id]
        val text = texts[name] as? String ?: fallback[name] as? String ?: name
        return if (args.isEmpty()) text else String.format(locale(), text, *args)
    }

    fun plural(id: Int, count: Int, vararg args: Any): String {
        val name = R.names[id]
        @Suppress("UNCHECKED_CAST")
        val forms = (texts[name] ?: fallback[name]) as? Map<String, String> ?: return name
        val one = if (language() == "fr") count <= 1 else count == 1
        val text = (if (one) forms["one"] else null) ?: forms["other"] ?: forms.values.first()
        return String.format(locale(), text, *args.ifEmpty { arrayOf(count) })
    }

    fun locale(): Locale = Locale.forLanguageTag(language())

    private val texts: Map<String, Any> by lazy { load(if (language() == "en") "values" else "values-${language()}") }
    private val fallback: Map<String, Any> by lazy { load("values") }

    /** Les textes d'un dossier (main puis tune) : nom → texte, ou nom → (quantité → texte) pour les pluriels. */
    private fun load(dir: String): Map<String, Any> {
        val out = HashMap<String, Any>()
        for (set in listOf("main", "tune")) {
            val stream = AppLocale::class.java.getResourceAsStream("/strings/$set-$dir.xml") ?: continue
            val doc = stream.use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                val name = e.getAttribute("name")
                when (e.tagName) {
                    "string" -> out[name] = unescape(e.textContent)
                    "plurals" -> {
                        val items = e.getElementsByTagName("item")
                        out[name] = (0 until items.length).associate { j -> (items.item(j) as Element).let { it.getAttribute("quantity") to unescape(it.textContent) } }
                    }
                }
            }
        }
        return out
    }

    internal fun unescape(text: String): String {
        val t = text.trim().let { if (it.length >= 2 && it.startsWith("\"") && it.endsWith("\"")) it.substring(1, it.length - 1) else it }
        val out = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '\\' && i + 1 < t.length) {
                out.append(when (val n = t[i + 1]) { 'n' -> '\n'; 't' -> '\t'; else -> n })
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
