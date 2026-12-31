package app.mikeneko.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ce que les suggestions gardent sur le téléphone (4.16.0), à part du journal d'écoute :
 * - les radios déjà reçues (`files/radios.json`, [MAX_RADIOS] au plus) : celle d'un morceau change peu, et le mix
 *   automatique en apporte sans rien demander de plus. « Pour toi » se fait donc avec peu de demandes à YouTube ;
 * - les morceaux montrés dans « Pour toi » (`files/proposes.json`) : ceux qu'on laisse passer finissent par céder la place.
 */
class TasteMemory private constructor(private val dir: File) {
    class Radio(val at: Long, val tracks: List<VideoItem>)
    private class Shown(val times: Int, val last: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val radios = LinkedHashMap<String, Radio>()
    private val shown = HashMap<String, Shown>()
    private val seenNow = HashSet<String>()
    private var saving: Job? = null

    @Synchronized fun radio(key: String): Radio? = radios[key]

    @Synchronized fun radios(): Map<String, Radio> = LinkedHashMap(radios)

    @Synchronized
    fun keep(key: String, tracks: List<VideoItem>) {
        val kept = tracks.filter { !it.isLive && videoIdOf(it.url) != null }.distinctBy { trackKey(it.url) }.take(MAX_TRACKS)
        if (kept.size < 4) return
        radios.remove(key)
        radios[key] = Radio(System.currentTimeMillis(), kept)
        while (radios.size > MAX_RADIOS) radios.remove(radios.keys.first())
        save()
    }

    /** Une nouvelle rangée : chaque morceau y comptera une fois. */
    @Synchronized fun newRow() = seenNow.clear()

    /** Ce morceau de la rangée a été vu à l'écran. */
    @Synchronized
    fun seen(url: String) {
        val key = trackKey(url)
        if (!seenNow.add(key)) return
        val now = System.currentTimeMillis()
        shown[key] = Shown((shown[key]?.takeIf { now - it.last < WINDOW }?.times ?: 0) + 1, now)
        save()
    }

    /** Combien de fois chaque morceau a été montré ces 2 semaines, sans avoir été écouté depuis. */
    @Synchronized
    fun ignored(profile: TasteProfile): Map<String, Int> = shown
        .filter { (key, s) -> profile.now - s.last < WINDOW && (profile.songs[key]?.lastGood ?: 0L) < s.last }
        .mapValues { it.value.times }

    /** Dans quelques secondes, en une fois : la rangée qui défile en montre plusieurs. */
    private fun save() {
        saving?.cancel()
        saving = scope.launch {
            delay(3_000)
            val (a, b) = synchronized(this@TasteMemory) { radiosJson() to shownJson() }
            write("radios.json", a)
            write("proposes.json", b)
        }
    }

    private fun write(name: String, text: String) = runCatching {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(text)
        tmp.renameTo(File(dir, name))
    }

    private fun radiosJson() = JSONArray().apply {
        radios.forEach { (key, radio) ->
            put(JSONObject().put("k", key).put("a", radio.at).put("m", JSONArray().apply { radio.tracks.forEach { put(json(it)) } }))
        }
    }.toString()

    private fun shownJson() = JSONObject().apply {
        val now = System.currentTimeMillis()
        shown.forEach { (key, s) -> if (now - s.last < WINDOW) put(key, "${s.times};${s.last}") }
    }.toString()

    private fun load() {
        runCatching {
            val array = JSONArray(File(dir, "radios.json").readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val tracks = o.getJSONArray("m")
                radios[o.getString("k")] = Radio(o.getLong("a"), (0 until tracks.length()).map { item(tracks.getJSONObject(it)) })
            }
        }
        runCatching {
            val o = JSONObject(File(dir, "proposes.json").readText())
            o.keys().forEach { key -> o.getString(key).split(';').let { shown[key] = Shown(it[0].toInt(), it[1].toLong()) } }
        }
    }

    private fun json(t: VideoItem) = JSONObject().put("u", t.url).put("t", t.title).put("c", t.channel).put("i", t.thumbnail)
        .put("d", t.durationSec).put("al", t.album).put("ar", t.artistId).put("ab", t.albumId).put("mt", t.musicType)

    private fun item(o: JSONObject): VideoItem {
        fun text(name: String) = o.optString(name).ifEmpty { null }
        return VideoItem(o.getString("u"), o.optString("t"), o.optString("c"), text("i"), durationSec = o.optLong("d", -1), album = text("al"), artistId = text("ar"), albumId = text("ab"), musicType = text("mt"))
    }

    companion object {
        private const val MAX_RADIOS = 120
        private const val MAX_TRACKS = 30
        private const val WINDOW = 14 * 86_400_000L

        @Volatile private var instance: TasteMemory? = null

        /** Lit les fichiers la première fois : hors du fil de l'écran. */
        fun get(context: Context): TasteMemory = instance ?: synchronized(this) {
            instance ?: TasteMemory(context.applicationContext.filesDir).also { it.load(); instance = it }
        }

        /** Une radio reçue (rien si les fichiers ne sont pas encore lus). */
        fun received(videoId: String, tracks: List<VideoItem>) { instance?.keep(videoId, tracks) }

        /** Vu à l'écran (sans rien lire : la rangée existe, donc les fichiers sont lus). */
        fun seen(url: String) { instance?.seen(url) }
    }
}
