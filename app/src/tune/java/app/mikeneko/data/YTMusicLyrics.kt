package app.mikeneko.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Les paroles de YouTube Music (4.0.0, MikeTune) : celles du morceau précis, pas d'un homonyme.
 * Le reste de YouTube Music (recherche, albums, artistes) est dans [YTMusic].
 */
object YTMusicLyrics {
    /**
     * Les paroles du morceau [videoId] chez YouTube Music (4.0.0) : celles de ce morceau précis, pas d'un
     * homonyme. Synchronisées ligne par ligne quand YouTube Music les a (elles ne sont données qu'à son
     * appli Android), sinon le texte seul ; null s'il n'en a pas (vidéo, morceau sans paroles).
     */
    suspend fun lyrics(videoId: String): Lyrics? {
        val id = lyricsBrowseId(YTMusic.call("next", JSONObject().put("videoId", videoId))) ?: return null
        val body = { JSONObject().put("browseId", id) }
        val synced = runCatching { timedLyrics(YTMusic.call("browse", body(), android = true)) }.getOrNull().orEmpty()
        if (synced.isNotEmpty()) return Lyrics(synced, synced.joinToString("\n") { it.text }, instrumental = false)
        val plain = plainLyrics(YTMusic.call("browse", body())) ?: return null
        return Lyrics(emptyList(), plain, instrumental = false)
    }

    /** L'onglet « Paroles » de la page de lecture (`next`) : son identifiant `MPLYt…`, s'il y en a. */
    internal fun lyricsBrowseId(next: JSONObject): String? = findString(next, "browseId") { it.startsWith("MPLYt") }

    /**
     * Les paroles synchronisées (réponse du client Android) : `timedLyricsData`, une ligne et son début
     * en ms. Les « ♪ » (passages sans voix) deviennent des lignes vides, comme dans les fichiers LRC.
     */
    internal fun timedLyrics(root: JSONObject): List<LyricLine> {
        val lines = findArray(root, "timedLyricsData") ?: return emptyList()
        return lines.objects().mapNotNull { o ->
            val start = o.optJSONObject("cueRange")?.optString("startTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null
            val text = o.optString("lyricLine").trim()
            LyricLine(start, if (text == "♪") "" else text)
        }.sortedBy { it.timeMs }
    }

    /** Le texte seul (réponse du client web) : la description du `musicDescriptionShelfRenderer`. */
    internal fun plainLyrics(root: JSONObject): String? {
        val shelf = findObject(root, "musicDescriptionShelfRenderer") ?: return null
        return shelf.optJSONObject("description")?.optJSONArray("runs")?.objects()
            ?.joinToString("") { it.optString("text") }?.trim()?.ifEmpty { null }
    }

    private fun findString(o: Any?, key: String, accept: (String) -> Boolean): String? = when (o) {
        is JSONObject -> o.optString(key).takeIf { o.opt(key) is String && accept(it) }
            ?: o.keys().asSequence().firstNotNullOfOrNull { findString(o.opt(it), key, accept) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findString(o.opt(it), key, accept) }
        else -> null
    }

    private fun findArray(o: Any?, key: String): JSONArray? = when (o) {
        is JSONObject -> o.optJSONArray(key) ?: o.keys().asSequence().firstNotNullOfOrNull { findArray(o.opt(it), key) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findArray(o.opt(it), key) }
        else -> null
    }

    private fun findObject(o: Any?, key: String): JSONObject? = when (o) {
        is JSONObject -> o.optJSONObject(key) ?: o.keys().asSequence().firstNotNullOfOrNull { findObject(o.opt(it), key) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findObject(o.opt(it), key) }
        else -> null
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
}
