package app.mikeneko.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray

/**
 * La traduction des paroles dans la langue de l'appli (4.0.0) : un service de traduction en ligne
 * gratuit, sans clé ni compte (seules les paroles lui sont envoyées, en une requête par morceau). Il
 * reconnaît lui-même la langue des paroles.
 */
object LyricsTranslator {
    private const val URL = "https://translate.googleapis.com/translate_a/single"
    private val cache = TimedCache<Translation>(6 * 60 * 60_000L)

    /**
     * [lines] traduites : une par ligne (null : ligne vide ou rien de changé), et la langue reconnue.
     * [sameLanguage] : les paroles sont déjà dans la langue demandée.
     */
    data class Translation(val lines: List<String?>, val source: String?, val genius: Boolean = false) {
        fun sameLanguage(target: String) = source != null && source.substringBefore('-').equals(target, ignoreCase = true)
    }

    /**
     * null : pas de réseau, ou le service n'a pas répondu. Paroles en japonais, coréen ou chinois (4.2.3) : la
     * traduction écrite à la main de Genius ([GeniusLyrics]) passe avant, ligne par ligne, quand [artist] et
     * [title] y retrouvent la chanson ; la traduction automatique ne sert qu'aux lignes qu'elle n'a pas. Genius
     * n'a la chanson qu'en anglais : ses lignes anglaises sont traduites dans la langue de l'appli.
     */
    suspend fun translate(lines: List<String>, target: String, artist: String = "", title: String = ""): Translation? = coroutineScope {
        val human = if (GeniusLyrics.asian(lines)) async { GeniusLyrics.translate(artist, title, lines, target) } else null
        val machine = machine(lines, target)
        val genius = human?.await()?.let { h ->
            if (h.language == target) h.lines
            else {
                // De l'anglais vers la langue de l'appli
                val english = h.lines.map { it.orEmpty() }
                val relay = machine(english, target) ?: return@let null
                h.lines.indices.map { i -> if (h.lines[i] == null) null else relay.lines.getOrNull(i) ?: h.lines[i] }
            }
        }
        when {
            genius == null -> machine
            machine == null -> Translation(genius, null, genius = true)
            else -> Translation(lines.indices.map { genius.getOrNull(it) ?: machine.lines.getOrNull(it) }, machine.source, genius = true)
        }
    }

    private suspend fun machine(lines: List<String>, target: String): Translation? {
        val key = target + "|" + lines.joinToString("\n").hashCode()
        cache.peek(key)?.let { return it }
        val result = runCatching { withContext(Dispatchers.IO) { fetch(lines, target) } }.getOrNull() ?: return null
        return cache.get(key) { result }
    }

    private suspend fun fetch(lines: List<String>, target: String): Translation {
        // Les lignes vides (passages sans voix) ne sont pas envoyées
        val sent = lines.indices.filter { lines[it].isNotBlank() }
        if (sent.isEmpty()) return Translation(lines.map { null }, null)
        val (text, source) = request(sent.joinToString("\n") { lines[it].trim() }, target)
        var translated = text.split('\n')
        // Le service garde les retours à la ligne ; sinon (rare), une ligne à la fois, quelques-unes en même temps
        if (translated.size != sent.size) {
            val gate = Semaphore(4)
            translated = coroutineScope {
                sent.map { i -> async { gate.withPermit { request(lines[i].trim(), target).first.replace('\n', ' ') } } }.awaitAll()
            }
        }
        val out = arrayOfNulls<String>(lines.size)
        sent.forEachIndexed { k, i ->
            val t = translated[k].trim()
            out[i] = t.takeIf { it.isNotEmpty() && !it.equals(lines[i].trim(), ignoreCase = true) }
        }
        return Translation(out.toList(), source)
    }

    /** Le texte traduit et la langue reconnue. */
    private fun request(text: String, target: String): Pair<String, String?> {
        val body = FormBody.Builder().add("q", text).build()
        val request = Request.Builder()
            .url("$URL?client=gtx&sl=auto&tl=$target&dt=t")
            .post(body)
            .header("User-Agent", NewPipeDownloader.USER_AGENT)
            .build()
        val json = NewPipeDownloader.client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "traduction : ${response.code}" }
            JSONArray(response.body!!.string())
        }
        return parse(json)
    }

    /** `[[["traduit", "original", …], …], null, "ja", …]` : les morceaux de texte bout à bout, et la langue. */
    internal fun parse(json: JSONArray): Pair<String, String?> {
        val parts = json.optJSONArray(0)
        val text = buildString {
            if (parts != null) for (i in 0 until parts.length()) append(parts.optJSONArray(i)?.optString(0).orEmpty())
        }
        return text to json.optString(2).takeIf { it.isNotBlank() && it != "null" }
    }
}
