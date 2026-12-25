package app.mikeneko.settings

import android.content.Context
import android.content.res.Configuration
import app.mikeneko.R
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.w3c.dom.Element

/**
 * Jumeau Linux d'AppLocale : même API. La langue choisie dans les réglages, sinon celle du système si l'appli la
 * parle, sinon l'anglais. Les textes sont les strings.xml / arrays.xml de l'appli, copiés à la compilation.
 */
object AppLocale {
    val LANGUAGES = linkedMapOf("fr" to "Français", "en" to "English", "es" to "Español", "ja" to "日本語", "ru" to "Русский")
    val REGIONS = listOf("FR", "BE", "CH", "CA", "LU", "MA", "SN", "US", "GB", "IE", "AU", "DE", "ES", "MX", "AR", "CO", "IT", "PT", "BR", "JP", "RU", "UA", "KZ")

    fun init(@Suppress("UNUSED_PARAMETER") context: Context) = applyContentLocalization()

    fun language(): String {
        val chosen = runCatching { AppSettings.language.value }.getOrNull()
        if (chosen != null && chosen != AppSettings.LANGUAGE_SYSTEM && chosen in LANGUAGES) return chosen
        return Locale.getDefault().language.takeIf { it in LANGUAGES } ?: "en"
    }

    fun locale(): Locale = Locale.forLanguageTag(language())

    fun decimalComma(): Boolean = language() in setOf("fr", "es", "ru")

    fun region(): String {
        val chosen = runCatching { AppSettings.region.value }.getOrNull()
        if (chosen != null && chosen != AppSettings.REGION_AUTO) return chosen
        return Locale.getDefault().country.ifEmpty { if (language() == "fr") "FR" else "US" }
    }

    fun overrideConfiguration(@Suppress("UNUSED_PARAMETER") base: Context): Configuration? = null

    fun string(id: Int, vararg args: Any): String {
        val name = R.names[id]
        val text = texts()[name] as? String ?: texts("en")[name] as? String ?: name
        return if (args.isEmpty()) text else String.format(locale(), text, *args)
    }

    fun stringArray(id: Int): List<String> {
        val name = R.names[id]
        @Suppress("UNCHECKED_CAST")
        return (texts()["array:$name"] ?: texts("en")["array:$name"]) as? List<String> ?: emptyList()
    }

    fun plural(id: Int, count: Int, vararg args: Any): String {
        val name = R.names[id]
        @Suppress("UNCHECKED_CAST")
        val forms = (texts()[name] ?: texts("en")[name]) as? Map<String, String> ?: return name
        val form = when (language()) {
            "fr" -> if (count <= 1) "one" else "other"
            "ja" -> "other"
            "ru" -> when {
                count % 10 == 1 && count % 100 != 11 -> "one"
                count % 10 in 2..4 && count % 100 !in 12..14 -> "few"
                else -> "many"
            }
            else -> if (count == 1) "one" else "other"
        }
        val text = forms[form] ?: forms["other"] ?: forms.values.first()
        return String.format(locale(), text, *args.ifEmpty { arrayOf(count) })
    }

    fun refresh() = applyContentLocalization()

    fun regionName(code: String): String =
        Locale.Builder().setRegion(code).build().getDisplayCountry(locale()).replaceFirstChar { it.uppercase(locale()) }

    private fun applyContentLocalization() {
        // Langue seule (« fr ») : YouTube ne connaît pas « fr-FR » ; le pays passe à part
        NewPipe.setupLocalization(Localization(language()), ContentCountry(region()))
    }

    private val loaded = ConcurrentHashMap<String, Map<String, Any>>()
    private val files: List<String> by lazy {
        AppLocale::class.java.getResourceAsStream("/strings/index.txt")?.use { it.readBytes().decodeToString().lines().filter(String::isNotBlank) }.orEmpty()
    }

    private fun texts(lang: String = language()): Map<String, Any> = loaded.getOrPut(lang) {
        val dir = if (lang == "en") "values" else "values-$lang"
        val out = HashMap<String, Any>()
        files.filter { it.substringAfter('-').startsWith("$dir-") && it.substringAfter('-').removePrefix("$dir-").let { rest -> !rest.startsWith("v") || rest.endsWith(".xml") } }
            .filter { f -> f.removePrefix("main-").removePrefix("tune-").substringBeforeLast('-').let { it == dir } }
            .forEach { file -> AppLocale::class.java.getResourceAsStream("/strings/$file")?.use { read(it, out) } }
        out
    }

    private fun read(stream: java.io.InputStream, out: MutableMap<String, Any>) {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream)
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
                "string-array" -> {
                    val items = e.getElementsByTagName("item")
                    out["array:$name"] = (0 until items.length).map { j -> unescape(items.item(j).textContent) }
                }
            }
        }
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
