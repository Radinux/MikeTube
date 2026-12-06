package app.mikeneko.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.mikeneko.R
import java.io.File
import java.net.URLEncoder
import java.text.Normalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Les grandes familles de genres (4.2.0), pour trier et regrouper : les genres de MusicBrainz sont très fins
 * (« city pop », « french hip hop »…), chacun est rangé dans la première famille dont un mot-clé y figure en
 * mot entier (« dub » n'attrape pas « dubstep »). L'ordre compte : le plus précis d'abord.
 */
enum class GenreFamily(val id: String, val label: Int, val keywords: List<String>) {
    JPop("jpop", R.string.genre_jpop, listOf("j-pop", "jpop", "j-rock", "anime", "vocaloid", "city pop", "visual kei", "enka", "kayōkyoku", "kayokyoku", "shibuya-kei", "japanese pop", "j-core")),
    KPop("kpop", R.string.genre_kpop, listOf("k-pop", "kpop", "korean pop", "k-rap", "korean hip hop")),
    Rap("rap", R.string.genre_rap, listOf("hip hop", "hip-hop", "rap", "trap", "drill", "grime", "boom bap", "cloud rap", "phonk")),
    Rnb("rnb", R.string.genre_rnb, listOf("r&b", "rnb", "soul", "neo soul", "contemporary r&b", "new jack swing", "gospel")),
    Metal("metal", R.string.genre_metal, listOf("metal", "metalcore", "deathcore", "djent", "nu metal")),
    Rock("rock", R.string.genre_rock, listOf("rock", "punk", "grunge", "emo", "shoegaze", "post-punk", "new wave", "alternative", "indie")),
    Electro("electro", R.string.genre_electro, listOf("electronic", "electronica", "edm", "house", "techno", "trance", "dubstep", "drum and bass", "electro", "synthwave", "hardstyle", "dance", "electropop", "future bass", "garage", "eurodance")),
    Chill("chill", R.string.genre_chill, listOf("lo-fi", "lofi", "chillhop", "ambient", "downtempo", "chillwave", "chill", "trip hop", "new age")),
    Latin("latin", R.string.genre_latin, listOf("latin", "reggaeton", "salsa", "bachata", "cumbia", "latin pop", "dembow", "bossa nova", "samba", "mpb")),
    Afro("afro", R.string.genre_afro, listOf("afrobeats", "afrobeat", "afropop", "amapiano", "afro", "zouk", "coupé-décalé", "kompa", "highlife")),
    Reggae("reggae", R.string.genre_reggae, listOf("reggae", "dancehall", "dub", "ska", "roots reggae")),
    Funk("funk", R.string.genre_funk, listOf("funk", "disco", "boogie", "nu-disco")),
    Jazz("jazz", R.string.genre_jazz, listOf("jazz", "blues", "swing", "bebop", "smooth jazz")),
    Soundtrack("soundtrack", R.string.genre_soundtrack, listOf("soundtrack", "film score", "video game music", "score", "musical")),
    Classical("classical", R.string.genre_classical, listOf("classical", "orchestral", "baroque", "opera", "romanticism", "contemporary classical", "modern classical", "piano")),
    Folk("folk", R.string.genre_folk, listOf("folk", "acoustic", "singer-songwriter", "country", "bluegrass", "americana")),
    Chanson("chanson", R.string.genre_chanson, listOf("chanson", "chanson française", "variété française", "french pop")),
    Pop("pop", R.string.genre_pop, listOf("pop", "synth-pop", "synthpop", "dance-pop", "teen pop", "europop", "art pop", "bedroom pop", "hyperpop"));

    companion object {
        fun byId(id: String?): GenreFamily? = entries.firstOrNull { it.id == id }

        /** La famille d'un genre de MusicBrainz, ou null. */
        fun of(genre: String): GenreFamily? {
            val g = genre.lowercase().trim()
            return patterns.firstOrNull { (_, keys) -> keys.any { it.containsMatchIn(g) } }?.first
        }

        /** Chaque mot-clé en mot entier (une lettre ou « & » juste avant ou après : pas le même mot). */
        private val patterns: List<Pair<GenreFamily, List<Regex>>> by lazy {
            entries.map { family -> family to family.keywords.map { k -> Regex("(^|[^\\p{L}&])" + Regex.escape(k) + "($|[^\\p{L}&])") } }
        }

        /**
         * Les familles d'un artiste d'après ses genres (le plus voté d'abord) : la première, et la deuxième si
         * elle pèse au moins moitié autant.
         */
        fun ofArtist(genres: List<Pair<String, Int>>): List<GenreFamily> {
            val weights = LinkedHashMap<GenreFamily, Int>()
            genres.forEach { (name, count) -> of(name)?.let { weights[it] = (weights[it] ?: 0) + count.coerceAtLeast(1) } }
            val sorted = weights.entries.sortedByDescending { it.value }
            if (sorted.isEmpty()) return emptyList()
            return sorted.take(2).filterIndexed { i, e -> i == 0 || e.value * 2 >= sorted[0].value }.map { it.key }
        }
    }
}

/**
 * Le genre des artistes (4.2.0), pris à MusicBrainz (base musicale ouverte, sans compte ni clé) : une
 * recherche par nom, puis les genres de l'artiste trouvé. Seul le nom de l'artiste est envoyé. Une demande par
 * seconde au plus (la règle de MusicBrainz), en fond, seulement avec du réseau ; gardé dans `files/genres.json`
 * (un artiste introuvable est retenté après 30 jours). Les artistes de ton journal d'écoute d'abord (les plus
 * écoutés en premier), puis ceux de tes playlists.
 */
object Genres {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val API = "https://musicbrainz.org/ws/2/artist"
    private const val PAUSE_MS = 1_100L
    private const val RETRY_MS = 30L * 86_400_000L

    /** Ce qu'on sait d'un artiste : ses genres (le plus voté d'abord, avec leurs votes) et ses familles. */
    class Info(val genres: List<Pair<String, Int>>, val at: Long) {
        val families: List<GenreFamily> = GenreFamily.ofArtist(genres)
    }

    private val _known = MutableStateFlow<Map<String, Info>>(emptyMap())
    /** Par artiste ([normalize] de son nom). */
    val known: StateFlow<Map<String, Info>> = _known.asStateFlow()

    private var file: File? = null
    private var userAgent = "MikeTune ( https://github.com/Radinux/MikeTune )"

    fun watch(context: Context) {
        val appContext = context.applicationContext
        if (file != null) return
        file = File(appContext.filesDir, "genres.json")
        userAgent = "MikeTune/${app.mikeneko.BuildConfig.VERSION_NAME} ( https://github.com/Radinux/MikeTune )"
        scope.launch {
            load()
            delay(20_000) // pas pendant le lancement de l'appli
            while (true) {
                runCatching { pass(appContext) }
                delay(10 * 60_000L) // de nouveaux artistes écoutés entre-temps
            }
        }
    }

    /** Les familles d'un artiste (nom tel que sur YouTube), si on les connaît. */
    fun families(artist: String): List<GenreFamily> = _known.value[normalize(cleanArtist(artist))]?.families.orEmpty()

    fun primary(artist: String): GenreFamily? = families(artist).firstOrNull()

    /** Le nom d'un artiste, comparable : minuscules, sans accents ni ponctuation. */
    fun normalize(name: String): String =
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Les artistes à chercher : ceux du journal (le plus écouté d'abord), puis ceux des playlists. */
    private suspend fun pass(context: Context) {
        val now = System.currentTimeMillis()
        val journal = ListeningJournal.get(context).snapshot().sortedByDescending { it.plays * 2 + it.partials }.map { it.artist }
        val playlists = Playlists.get(context).items.value.flatMap { p -> p.items.map { cleanArtist(it.channel) } }
        val wanted = (journal + playlists).filter { it.isNotBlank() }.distinctBy { normalize(it) }
        for (artist in wanted) {
            val key = normalize(artist)
            if (key.isEmpty()) continue
            val info = _known.value[key]
            if (info != null && (info.genres.isNotEmpty() || now - info.at < RETRY_MS)) continue
            if (!online(context)) return
            val genres = runCatching { lookup(artist) }.getOrElse {
                if (!online(context)) return
                null
            } ?: continue
            _known.value = _known.value + (key to Info(genres, System.currentTimeMillis()))
            save()
        }
    }

    /** Les genres d'un artiste (vide : introuvable ; null : erreur, à retenter). */
    private suspend fun lookup(artist: String): List<Pair<String, Int>>? {
        // Les espaces en %20 : MusicBrainz refuse les « + » de URLEncoder
        val query = URLEncoder.encode("artist:\"${artist.replace("\"", "")}\" OR alias:\"${artist.replace("\"", "")}\"", "UTF-8").replace("+", "%20")
        val found = get("$API?query=$query&fmt=json&limit=5") ?: return null
        delay(PAUSE_MS)
        val target = normalize(artist)
        val artists = found.optJSONArray("artists") ?: JSONArray()
        var best: JSONObject? = null
        for (i in 0 until artists.length()) {
            val a = artists.getJSONObject(i)
            val names = buildList {
                add(a.optString("name"))
                add(a.optString("sort-name"))
                a.optJSONArray("aliases")?.let { aliases -> for (j in 0 until aliases.length()) add(aliases.getJSONObject(j).optString("name")) }
            }
            if (a.optInt("score") >= 90 && names.any { normalize(it) == target }) {
                best = a
                break
            }
        }
        val id = best?.optString("id")?.takeIf { it.isNotEmpty() } ?: return emptyList()
        // « genres%20tags » : avec « + », MusicBrainz refuse la demande
        val details = get("$API/$id?inc=genres%20tags&fmt=json") ?: return null
        delay(PAUSE_MS)
        fun list(name: String): List<Pair<String, Int>> = details.optJSONArray(name)?.let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it) }.map { it.optString("name") to it.optInt("count") }
        }.orEmpty()
        // Les genres officiels ; sinon les étiquettes qui ressemblent à un genre
        val genres = list("genres").ifEmpty { list("tags").filter { GenreFamily.of(it.first) != null } }
        return genres.filter { it.first.isNotBlank() && it.second >= 0 }.sortedByDescending { it.second }.take(6)
    }

    private fun get(url: String): JSONObject? {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()
        NewPipeDownloader.client.newCall(request).execute().use { response ->
            if (response.code == 404) return JSONObject() // introuvable
            if (!response.isSuccessful) return null // trop de demandes (503), refusé… : on retentera
            return JSONObject(response.body?.string() ?: return null)
        }
    }

    private fun load() = runCatching {
        val f = file ?: return@runCatching
        if (!f.exists()) return@runCatching
        val o = JSONObject(f.readText())
        val map = HashMap<String, Info>()
        o.keys().forEach { key ->
            val e = o.getJSONObject(key)
            val g = e.optJSONArray("g") ?: JSONArray()
            map[key] = Info((0 until g.length()).map { g.getJSONArray(it).let { p -> p.getString(0) to p.optInt(1) } }, e.optLong("at"))
        }
        _known.value = map
    }

    private fun save() = runCatching {
        val f = file ?: return@runCatching
        val o = JSONObject()
        _known.value.forEach { (key, info) ->
            o.put(key, JSONObject().put("g", JSONArray().apply { info.genres.forEach { put(JSONArray().put(it.first).put(it.second)) } }).put("at", info.at))
        }
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    private fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)
}
