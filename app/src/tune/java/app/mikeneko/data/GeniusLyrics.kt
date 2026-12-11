package app.mikeneko.data

import java.net.URLEncoder
import java.text.Normalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Les traductions de paroles faites par des gens (4.2.3), sur Genius : pour les paroles en japonais, coréen
 * ou chinois, la traduction automatique se trompe souvent de sens. Genius a, pour beaucoup de chansons, des
 * traductions écrites à la main (anglais surtout, parfois espagnol, français…), alignées ligne à ligne sur
 * ses paroles d'origine. On cherche la chanson (artiste et titre seulement), on prend sa traduction dans la
 * langue de l'appli (sinon l'anglaise, que [LyricsTranslator] passe ensuite dans la langue de l'appli : de
 * l'anglais, la traduction automatique est bien plus juste que depuis le japonais), puis on retrouve chacune
 * de nos lignes dans les paroles d'origine de Genius pour lui donner la ligne traduite qui va avec. Les
 * lignes non retrouvées restent à la traduction automatique.
 */
object GeniusLyrics {
    private const val SITE = "https://genius.com"
    private val cache = TimedCache<Human>(6 * 60 * 60_000L)

    /** Une traduction de Genius : une ligne par ligne de nos paroles (null : pas trouvée), et sa langue. */
    class Human(val lines: List<String?>, val language: String)

    /** Paroles dans une écriture d'Asie de l'Est (kana, kanji, hangul) : celles pour qui on demande à Genius. */
    fun asian(lines: List<String>): Boolean = lines.any { line ->
        line.any { c ->
            val block = Character.UnicodeBlock.of(c)
            block == Character.UnicodeBlock.HIRAGANA || block == Character.UnicodeBlock.KATAKANA ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || block == Character.UnicodeBlock.HANGUL_SYLLABLES
        }
    }

    /**
     * Pour chacune de [lines], sa traduction par Genius en [target], sinon en anglais (null : pas trouvée pour
     * cette ligne). null en tout : pas de chanson, pas de traduction utile, ou pas de réseau.
     */
    suspend fun translate(artist: String, title: String, lines: List<String>, target: String): Human? {
        if (artist.isBlank() || title.isBlank()) return null
        val key = "$target|$artist|$title|${lines.joinToString("\n").hashCode()}"
        cache.peek(key)?.let { return it }
        val result = runCatching { withContext(Dispatchers.IO) { fetch(artist, title, lines, target) } }.getOrNull() ?: return null
        return cache.get(key) { result }
    }

    private fun fetch(artist: String, title: String, lines: List<String>, target: String): Human? {
        val song = findSong(artist, title) ?: return null
        val details = getJson("$SITE/api/songs/$song")?.optJSONObject("response")?.optJSONObject("song") ?: return null
        val translations = details.optJSONArray("translation_songs") ?: return null
        val all = (0 until translations.length()).map { translations.getJSONObject(it) }
        fun inLanguage(code: String) = all.firstOrNull { it.optString("language").substringBefore('-').equals(code, ignoreCase = true) }
        val candidates = listOfNotNull(inLanguage(target), inLanguage("en").takeIf { target != "en" })
        if (candidates.isEmpty()) return null
        val original = parseLines(getText(details.optString("url")) ?: return null)
        // Dans la langue de l'appli ; si elle est découpée trop autrement pour s'aligner, l'anglaise
        for (wanted in candidates) {
            val translated = parseLines(getText(wanted.optString("url")) ?: continue)
            val pairs = pair(original, translated)
            val blocks = blocks(original, translated)
            if (pairs.isEmpty() && blocks.isEmpty()) continue
            val found = align(lines, pairs, blocks)
            // Trop peu de lignes retrouvées : ce n'est sans doute pas la même version des paroles
            if (found.count { it != null } < lines.count { it.isNotBlank() } / 3) continue
            return Human(found, wanted.optString("language").substringBefore('-').lowercase())
        }
        return null
    }

    /**
     * La chanson de cet artiste à ce titre (pas une page de traduction ou de romanisation de Genius). Le titre
     * est comparé sans ce qui est entre parenthèses ni « feat. » (« ループザルーム (feat. 初音ミク) » =
     * « ループザルーム (Looping the Rooms) »). L'artiste peut être écrit autrement (« ルシノ » pour « rusino ») :
     * un titre identique suffit alors, pour le premier résultat seulement.
     */
    private fun findSong(artist: String, title: String): Long? {
        val q = URLEncoder.encode("$artist ${bareTitle(title)}", "UTF-8").replace("+", "%20")
        val sections = getJson("$SITE/api/search/multi?per_page=5&q=$q")?.optJSONObject("response")?.optJSONArray("sections") ?: return null
        val wantedArtist = key(artist)
        val wantedTitle = key(bareTitle(title))
        var first = true
        var translationPage: Long? = null
        for (s in 0 until sections.length()) {
            val hits = sections.getJSONObject(s).optJSONArray("hits") ?: continue
            for (h in 0 until hits.length()) {
                val hit = hits.getJSONObject(h)
                if (hit.optString("type") != "song") continue
                val result = hit.optJSONObject("result") ?: continue
                val name = key(result.optJSONObject("primary_artist")?.optString("name").orEmpty())
                if (name.startsWith("genius")) {
                    // Une page de traduction de Genius à ce titre (« ルシノ (rusino) - ループザルーム … ») : elle mène
                    // à la chanson, si la recherche ne la donne pas elle-même
                    if (translationPage == null && wantedTitle.isNotEmpty() && key(result.optString("title")).contains(wantedTitle)) {
                        translationPage = result.optLong("id").takeIf { it > 0 }
                    }
                    continue
                }
                if (name.isEmpty()) continue
                val names = key(result.optString("artist_names"))
                val full = key(result.optString("title"))
                val bare = key(bareTitle(result.optString("title")))
                val artistOk = wantedArtist.isNotEmpty() && (name.contains(wantedArtist) || wantedArtist.contains(name) || names.contains(wantedArtist))
                val titleOk = wantedTitle.isNotEmpty() && (bare == wantedTitle || full.contains(wantedTitle) || (bare.isNotEmpty() && wantedTitle.contains(bare)))
                if (titleOk && (artistOk || (first && bare == wantedTitle))) return result.optLong("id").takeIf { it > 0 }
                first = false
            }
        }
        val page = translationPage ?: return null
        val relations = getJson("$SITE/api/songs/$page")?.optJSONObject("response")?.optJSONObject("song")?.optJSONArray("song_relationships") ?: return null
        for (i in 0 until relations.length()) {
            val r = relations.getJSONObject(i)
            if (r.optString("relationship_type") != "translation_of") continue
            return r.optJSONArray("songs")?.optJSONObject(0)?.optLong("id")?.takeIf { it > 0 }
        }
        return null
    }

    /** Le titre sans ce qui est entre parenthèses ou crochets, ni « feat. … ». */
    internal fun bareTitle(title: String): String =
        title.replace(Regex("[(（\\[【][^)）\\]】]*[)）\\]】]"), " ")
            .replace(Regex("(?i)\\s(feat\\.?|ft\\.)\\s.*$"), "")
            .trim()

    private fun get(url: String): String? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", NewPipeDownloader.USER_AGENT).build()
        NewPipeDownloader.client.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    private fun getJson(url: String): JSONObject? = get(url)?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun getText(url: String): String? = url.takeIf { it.startsWith(SITE) }?.let(::get)

    /** Une partie des paroles ([Couplet 1], [Refrain]…) et ses lignes. */
    internal class Section(val header: String?, val lines: List<String>)

    /** Les paroles d'une page de Genius, par parties, sans lignes vides. */
    internal fun parseLines(html: String): List<Section> {
        val doc = Jsoup.parse(html)
        val raw = buildString {
            doc.select("div[data-lyrics-container=true]").forEach { box ->
                box.select("[data-exclude-from-selection=true]").remove()
                appendText(box, this)
                append('\n')
            }
        }
        val sections = mutableListOf<Section>()
        var header: String? = null
        var current = mutableListOf<String>()
        raw.lines().map { it.replace(Regex("[\\u2005\\u205f\\u00a0\\u2009\\u200a]"), " ").replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                if (line.startsWith("[") && line.endsWith("]")) {
                    if (current.isNotEmpty() || header != null) sections += Section(header, current)
                    header = line
                    current = mutableListOf()
                } else {
                    current += line
                }
            }
        if (current.isNotEmpty() || header != null) sections += Section(header, current)
        return sections.filter { it.lines.isNotEmpty() }
    }

    private fun appendText(element: Element, out: StringBuilder) {
        element.childNodes().forEach { node ->
            when {
                node is TextNode -> out.append(node.wholeText)
                node is Element && node.tagName() == "br" -> out.append('\n')
                node is Element -> appendText(node, out)
            }
        }
    }

    /**
     * Les lignes d'origine et leur traduction : une à une si les deux ont autant de lignes, sinon partie par
     * partie, les parties retrouvées dans l'ordre par leur nom ([Refrain]…), là où elles ont autant de lignes.
     * Une partie qui ne colle pas est laissée de côté (un refrain répété est souvent retrouvé par le premier).
     */
    internal fun pair(original: List<Section>, translated: List<Section>): List<Pair<String, String>> {
        val a = original.flatMap { it.lines }
        val b = translated.flatMap { it.lines }
        if (a.size == b.size) return a.zip(b)
        return sameSections(original, translated).filter { (x, y) -> x.lines.size == y.lines.size }.flatMap { (x, y) -> x.lines.zip(y.lines) }
    }

    /** Les parties retrouvées dans l'ordre par leur nom ([Refrain]…), ici ou un peu plus loin (une partie absente). */
    private fun sameSections(original: List<Section>, translated: List<Section>): List<Pair<Section, Section>> {
        val out = mutableListOf<Pair<Section, Section>>()
        var j = 0
        for (x in original) {
            if (j >= translated.size) break
            val at = (j until minOf(j + 3, translated.size)).firstOrNull { key(translated[it].header.orEmpty()) == key(x.header.orEmpty()) }
                ?: continue
            out += x to translated[at]
            j = at + 1
        }
        return out
    }

    /**
     * Les parties dont la traduction est découpée autrement (4.2.6) : le refrain a 6 lignes dans l'original de
     * Genius, 4 dans sa traduction… et souvent 4 aussi dans nos paroles (« くりかえす、くりかえす » deux fois sur
     * une ligne). Chacune : le texte de toute la partie (clé), et ses lignes traduites, pour [align].
     */
    internal fun blocks(original: List<Section>, translated: List<Section>): List<Pair<String, List<String>>> =
        sameSections(original, translated).filter { (x, y) -> x.lines.size != y.lines.size && y.lines.isNotEmpty() }
            .map { (x, y) -> key(x.lines.joinToString("")) to y.lines }

    /**
     * Pour chacune de nos lignes, la traduction de la ligne de Genius qui lui correspond (même texte, ou très proche).
     * "" : la ligne fait partie d'une ligne de Genius traduite sous une ligne plus haut (rien à afficher, pas de
     * traduction automatique non plus).
     */
    internal fun align(lines: List<String>, pairs: List<Pair<String, String>>, blocks: List<Pair<String, List<String>>> = emptyList()): List<String?> {
        val exact = HashMap<String, String>()
        pairs.forEach { (o, t) -> exact.putIfAbsent(key(o), t) }
        val keyed = pairs.map { (o, t) -> key(o) to t }.map { (k, t) -> Triple(bigrams(k), k.length, t) }
        val keys = lines.map(::key)
        val out = MutableList<String?>(lines.size) { i -> keys[i].takeIf { it.isNotEmpty() }?.let { exact[it] } }
        // Une ligne de Genius coupée en plusieurs chez nous (4.4.5, « ふらくたる、ふらくたる、… » en 4 lignes) : sa
        // traduction sous la première, rien sous les autres. Avant, chaque morceau ressemblait assez à la ligne
        // entière pour en prendre toute la traduction : « 'Round and 'round » sous chaque « くりかえす ».
        val filled = lines.indices.filter { keys[it].isNotEmpty() }
        var f = 0
        while (f < filled.size) {
            if (out[filled[f]] != null) { f++; continue }
            val joined = StringBuilder()
            var match = 0
            for (n in 1..minOf(MAX_SPLIT, filled.size - f)) {
                val index = filled[f + n - 1]
                if (n > 1 && out[index] != null) break
                joined.append(keys[index])
                if (n > 1 && exact[joined.toString()] != null) { match = n; break }
            }
            if (match > 1) {
                out[filled[f]] = exact[joined.toString()]
                for (k in 1 until match) out[filled[f + k]] = ""
                f += match
            } else {
                f++
            }
        }
        // Le reste : la ligne de Genius la plus proche, d'une longueur voisine (pas une ligne deux fois plus longue)
        for (i in lines.indices) {
            if (out[i] != null || keys[i].isEmpty()) continue
            val mine = bigrams(keys[i])
            val length = keys[i].length
            out[i] = keyed.filter { (_, l, _) -> l * 2 <= length * 3 && length * 2 <= l * 3 }
                .maxByOrNull { dice(mine, it.first) }?.takeIf { dice(mine, it.first) >= 0.6 }?.third
        }
        // Les parties découpées autrement : autant de nos lignes (non vides, à la suite) que de lignes traduites,
        // dont le texte mis bout à bout est celui de la partie → une ligne traduite chacune, dans l'ordre
        for ((whole, translation) in blocks) {
            val n = translation.size
            val target = bigrams(whole)
            var i = 0
            while (i < filled.size) {
                val run = blockRun(filled, keys, i, n, whole, target)
                if (run == null) { i++; continue }
                if (run.size == n) {
                    run.forEachIndexed { k, index -> out[index] = translation[k] }
                } else {
                    // La partie en plus de lignes chez nous (4.4.5 : le refrain en 10 lignes, « くりかえす » seul quatre
                    // fois) : chaque ligne traduite au début d'une répétition, rien sous les autres
                    run.forEach { out[it] = "" }
                    anchors(run, keys, n).forEachIndexed { k, index -> out[index] = translation[k] }
                }
                i += run.size
            }
        }
        return out
    }

    /**
     * Nos lignes (non vides, à la suite, à partir de la [from]-ième) dont le texte bout à bout est celui de la partie
     * [whole] : exactement [n] lignes si possible, sinon plus (jusqu'à 4 fois plus). null : pas ici.
     */
    private fun blockRun(filled: List<Int>, keys: List<String>, from: Int, n: Int, whole: String, target: List<String>): List<Int>? {
        if (from + n <= filled.size) {
            val run = filled.subList(from, from + n)
            val text = run.joinToString("") { keys[it] }
            if (text == whole || dice(bigrams(text), target) >= 0.85) return run
        }
        val joined = StringBuilder()
        for (k in from until minOf(filled.size, from + n * 4)) {
            joined.append(keys[filled[k]])
            if (joined.length > whole.length) return null
            if (k - from + 1 > n && joined.toString() == whole) return filled.subList(from, k + 1)
        }
        return null
    }

    /**
     * Où poser [n] lignes traduites sur une partie plus découpée : au début de chaque répétition (une ligne qui
     * n'est pas la même que celle d'avant) s'il y en a juste autant, sinon réparties le long de la partie.
     */
    private fun anchors(run: List<Int>, keys: List<String>, n: Int): List<Int> {
        val starts = run.filterIndexed { k, index -> k == 0 || keys[index] != keys[run[k - 1]] }
        if (starts.size == n) return starts
        return (0 until n).map { j -> run[(j * run.size) / n] }
    }

    /** Une ligne de Genius coupée en au plus tant de nos lignes. */
    private const val MAX_SPLIT = 6

    /** Pour comparer : sans accents ni ponctuation ni espaces, en minuscules, en largeur normale. */
    internal fun key(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().filter { it.isLetterOrDigit() }

    private fun bigrams(s: String): List<String> = if (s.length < 2) listOf(s) else (0 until s.length - 1).map { s.substring(it, it + 2) }

    private fun dice(a: List<String>, b: List<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val pool = b.groupingBy { it }.eachCount().toMutableMap()
        var common = 0
        a.forEach { g -> val n = pool[g] ?: 0; if (n > 0) { common++; pool[g] = n - 1 } }
        return 2.0 * common / (a.size + b.size)
    }
}
