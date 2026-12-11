package app.mikeneko.data

import android.content.Context
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Une ligne de paroles synchronisées : le moment où elle commence. */
data class LyricLine(val timeMs: Long, val text: String)

/** Les paroles d'un morceau : synchronisées si possible, sinon le texte brut. */
data class Lyrics(val synced: List<LyricLine>, val plain: String?, val instrumental: Boolean) {
    val isEmpty get() = synced.isEmpty() && plain.isNullOrBlank() && !instrumental
}

/** L'artiste et le titre devinés à partir d'un titre de vidéo YouTube et de sa chaîne. */
data class SongGuess(val artist: String, val track: String)

/**
 * Les paroles d'un morceau. 4.0.0 : d'abord celles de YouTube Music pour ce morceau précis
 * ([YTMusicLyrics.lyrics], synchronisées le plus souvent) ; sinon (ou s'il n'y a que le texte seul) LRCLIB
 * (https://lrclib.net) : base libre et gratuite, sans clé ni compte, cherchée par artiste et titre.
 * Gardées en mémoire.
 */
object LyricsRepository {
    private const val USER_AGENT = "Mikeneko (client YouTube libre pour Android)"
    private val cache = TimedCache<Lyrics>(60 * 60_000L)
    /** Les morceaux sans paroles trouvées : pas de nouvelle requête à chaque ouverture. */
    private val missing = HashSet<String>()

    fun cached(key: String): Lyrics? = cache.peek(key)

    /** null : rien trouvé. [videoId] : le morceau sur YouTube (ses paroles chez YouTube Music d'abord). */
    suspend fun find(guess: SongGuess, durationSec: Long, videoId: String? = null): Lyrics? {
        val key = videoId?.let { "yt:$it" } ?: "${guess.artist}|${guess.track}".lowercase()
        cache.peek(key)?.let { return it }
        // Gardées avec un morceau téléchargé (4.1.0) : lues sans réseau
        videoId?.let { id -> LyricsStore.get(id) }?.let { stored -> return cache.get(key) { stored } }
        if (synchronized(missing) { key in missing }) return null
        val youtube = videoId?.let { id -> runCatching { YTMusicLyrics.lyrics(id) }.getOrNull() }
        val found = if (youtube != null && youtube.synced.isNotEmpty()) youtube else withContext(Dispatchers.IO) {
            search(guess.artist, guess.track, durationSec)
                // Sans « feat. … » : LRCLIB ne range pas toujours les invités dans le titre
                ?: stripFeat(guess.track).takeIf { it != guess.track }?.let { search(guess.artist, it, durationSec) }
                // En dernier recours, une recherche libre « artiste titre »
                ?: searchFree("${guess.artist} ${guess.track}", durationSec)
        }?.let { lrclib ->
            // Le texte seul de YouTube Music vaut mieux que celui d'un homonyme ; pas mieux que des lignes synchronisées
            if (lrclib.synced.isEmpty() && youtube != null) youtube else lrclib
        } ?: youtube
        if (found == null) synchronized(missing) { missing += key } else cache.get(key) { found }
        return found
    }

    private fun search(artist: String, track: String, durationSec: Long): Lyrics? {
        if (track.isBlank()) return null
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", track)
            .apply { if (artist.isNotBlank()) addQueryParameter("artist_name", artist) }
            .build()
        return best(request(url.toString()), durationSec)
    }

    private fun searchFree(query: String, durationSec: Long): Lyrics? {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder().addQueryParameter("q", query.trim()).build()
        return best(request(url.toString()), durationSec)
    }

    private fun request(url: String): JSONArray? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        NewPipeDownloader.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else JSONArray(response.body?.string().orEmpty())
        }
    }.getOrNull()

    /**
     * Le résultat le plus proche en durée (à 8 s près quand on la connaît), synchronisé de préférence.
     * 2.24.0 : vraiment le plus proche. Avant, c'était le premier synchronisé dans l'ordre de LRCLIB,
     * qui pouvait être une autre version (intro plus longue : tout arrivait en retard).
     */
    private fun best(results: JSONArray?, durationSec: Long): Lyrics? {
        if (results == null || results.length() == 0) return null
        fun gap(o: JSONObject): Double {
            val d = o.optDouble("duration", 0.0)
            return if (durationSec <= 0 || d.isNaN() || d <= 0) 0.0 else abs(d - durationSec)
        }
        val candidates = (0 until results.length()).map { results.getJSONObject(it) }
            .filter { gap(it) <= 8 }
            .sortedBy(::gap)
        val pick = candidates.firstOrNull { !it.isNull("syncedLyrics") && it.optString("syncedLyrics").isNotBlank() }
            ?: candidates.firstOrNull { !it.isNull("plainLyrics") && it.optString("plainLyrics").isNotBlank() }
            ?: candidates.firstOrNull { it.optBoolean("instrumental") }
            ?: return null
        return pick.toLyrics()
    }

    private fun JSONObject.toLyrics() = Lyrics(
        synced = if (isNull("syncedLyrics")) emptyList() else parseLrc(optString("syncedLyrics")),
        plain = if (isNull("plainLyrics")) null else optString("plainLyrics").ifBlank { null },
        instrumental = optBoolean("instrumental"),
    )
}

/**
 * Le recalage des paroles synchronisées, par morceau (2.24.0), en ms ajoutées aux temps des lignes :
 * sur LRCLIB, une même version mal calée est parfois recopiée sur toutes les autres (vu : 13 s de
 * retard). Gardé sur ce téléphone seulement.
 */
object LyricsOffsets {
    private const val PREFS = "paroles_decalage"
    const val LIMIT = 120_000L

    fun get(context: Context, track: String): Long = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(track, 0L)

    fun set(context: Context, track: String, ms: Long) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (ms == 0L) edit.remove(track) else edit.putLong(track, ms.coerceIn(-LIMIT, LIMIT))
        edit.apply()
    }
}

/**
 * Les paroles gardées sur le téléphone avec les morceaux téléchargés (4.1.0) : un petit fichier JSON par
 * morceau (`paroles/<id>.json`, quelques Ko), lu avant le réseau, pour les avoir hors ligne. Un morceau sans
 * paroles trouvées a un fichier `.aucune` : on ne redemande qu'au bout d'une semaine.
 */
object LyricsStore {
    private var dir: File? = null
    private const val RETRY_MS = 7 * 24 * 60 * 60_000L

    fun init(context: Context) {
        dir = File(context.filesDir, "paroles").apply { mkdirs() }
    }

    private fun file(id: String, ext: String) = dir?.let { File(it, id.replace(Regex("[^\\w-]"), "_") + ext) }

    fun get(id: String): Lyrics? = runCatching {
        val f = file(id, ".json")?.takeIf { it.exists() } ?: return null
        val o = JSONObject(f.readText())
        val lines = o.optJSONArray("synced") ?: JSONArray()
        Lyrics(
            synced = (0 until lines.length()).map { i -> lines.getJSONArray(i).let { LyricLine(it.getLong(0), it.getString(1)) } },
            plain = o.optString("plain").ifBlank { null },
            instrumental = o.optBoolean("instrumental"),
        )
    }.getOrNull()

    /** Déjà gardées, ou cherchées sans succès il y a moins d'une semaine. */
    fun known(id: String): Boolean =
        file(id, ".json")?.exists() == true ||
            file(id, ".aucune")?.let { it.exists() && System.currentTimeMillis() - it.lastModified() < RETRY_MS } == true

    fun save(id: String, lyrics: Lyrics?) {
        runCatching {
            if (lyrics == null || lyrics.isEmpty) {
                file(id, ".aucune")?.writeText("")
                return
            }
            val lines = JSONArray().apply { lyrics.synced.forEach { put(JSONArray().put(it.timeMs).put(it.text)) } }
            val o = JSONObject().put("synced", lines).put("plain", lyrics.plain.orEmpty()).put("instrumental", lyrics.instrumental)
            file(id, ".json")?.writeText(o.toString())
            file(id, ".aucune")?.delete()
        }
    }

    /** Plus téléchargé : ses paroles partent aussi. */
    fun forget(id: String) {
        file(id, ".json")?.delete()
        file(id, ".aucune")?.delete()
    }

    /** Les morceaux dont on a gardé (ou cherché) les paroles. */
    fun ids(): Set<String> = dir?.listFiles().orEmpty().map { it.nameWithoutExtension }.toSet()
}

/** Les paroles en texte LRC (« [01:23.45] texte ») si elles sont synchronisées, sinon le texte seul. */
fun Lyrics.toLrc(): String? = when {
    synced.isNotEmpty() -> synced.joinToString("\n") { l ->
        val cs = l.timeMs / 10
        "[%02d:%02d.%02d]%s".format(cs / 6000, cs / 100 % 60, cs % 100, l.text)
    }
    else -> plain?.takeIf { it.isNotBlank() }
}

/** Des paroles écrites dans un fichier (LRC ou texte seul). */
fun lyricsFromText(text: String): Lyrics? {
    val lines = parseLrc(text)
    return when {
        lines.isNotEmpty() -> Lyrics(lines, null, false)
        text.isNotBlank() -> Lyrics(emptyList(), text.trim(), false)
        else -> null
    }
}

private val LRC_TIME = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")

/** « [01:23.45] texte » → lignes triées par temps (une ligne peut avoir plusieurs temps). */
fun parseLrc(text: String): List<LyricLine> = text.lines().flatMap { line ->
    val times = LRC_TIME.findAll(line).toList()
    if (times.isEmpty()) return@flatMap emptyList()
    val words = line.substring(times.last().range.last + 1).trim()
    times.map { m ->
        val (min, sec, frac) = m.destructured
        val ms = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + ms, words)
    }
}.sortedBy { it.timeMs }

/** Ce qu'on retire des titres de vidéos : « (Official Video) », « [HD] », « (Paroles) »… */
private val NOISE = Regex(
    "\\s*[(\\[][^)\\]]*\\b(official|officiel|video|vidéo|clip|audio|lyrics?|paroles|visuali[sz]er|hd|4k|hq|remaster(ed)?|mv)\\b[^)\\]]*[)\\]]",
    RegexOption.IGNORE_CASE,
)
private val FEAT = Regex("\\s*[(\\[]?\\b(feat\\.?|ft\\.?|featuring)\\s[^)\\]]*[)\\]]?", RegexOption.IGNORE_CASE)
private val DASH = Regex("\\s+[-–—]\\s+")

/**
 * L'invité écrit dans la langue de YouTube (4.2.4) : « ループザルーム (avec Hatsune Miku) » en français,
 * « (with …) », « (con …) »… Seulement entre parenthèses, pour ne pas couper « Avec toi ».
 */
private val GUEST = Regex("\\s*[(\\[](avec|with|con|com|mit|met|z|с)\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)

internal fun stripFeat(text: String) = GUEST.replace(FEAT.replace(text, ""), "").trim()

/**
 * Devine l'artiste et le titre. « Artiste - Topic » (YouTube Music) : la chaîne est l'artiste et le
 * titre est propre. Sinon, « Artiste - Titre (Official Video) » est découpé au tiret. [official] (4.4.4) : un
 * morceau officiel de YouTube Music (ATV), dont l'artiste et le titre sont déjà les bons : pas de découpe (avant,
 * « Titre - Remastered 2011 » devenait l'artiste « Titre »).
 */
fun guessSong(title: String, channel: String, official: Boolean = false): SongGuess {
    val cleanTitle = NOISE.replace(title, "").replace("|", " ").trim()
    val artistFromChannel = cleanArtist(channel).removeSuffix("VEVO").removeSuffix(" Official").trim()
    if (official || channel.endsWith("Topic")) return SongGuess(artistFromChannel, cleanTitle)
    val parts = DASH.split(cleanTitle, limit = 2)
    return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
        SongGuess(stripFeat(parts[0]), parts[1].trim().trim('"', '«', '»', ' '))
    } else {
        SongGuess(artistFromChannel, cleanTitle.trim('"', '«', '»', ' '))
    }
}
