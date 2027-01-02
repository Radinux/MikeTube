package app.mikeneko.data.room

import app.mikeneko.data.VideoItem
import org.json.JSONArray
import org.json.JSONObject

/** Quelqu'un dans la salle : sa clé du moment et le nom qu'il a choisi. */
data class RoomMember(val key: String, val name: String)

/**
 * Ce que joue la salle, dit par celui qui mène. Tout ce qui arrive d'un autre téléphone est vérifié ici : identifiants de la bonne
 * forme, textes courts, pochettes de YouTube seulement (une autre adresse verrait les téléphones de la salle).
 */
data class RoomState(
    /** Qui mène, du premier (1) au suivant : le plus grand l'emporte quand deux croient mener. */
    val turn: Int,
    /** null : rien ne joue, ou un fichier que les autres n'ont pas ([fileOnly]). */
    val track: VideoItem?,
    val fileOnly: Boolean,
    val durationMs: Long,
    val positionMs: Long,
    /** L'heure de [positionMs], à l'horloge de celui qui mène. */
    val at: Long,
    val playing: Boolean,
    /** Le son n'est pas encore là : sa place n'avance pas. */
    val loading: Boolean,
    /** La vitesse à laquelle la place avance (effet compris). */
    val speed: Float,
    val effect: String,
    val keptEffect: String,
    val shuffle: Boolean,
    val repeat: String,
    val mix: Boolean,
    /** La version de la file. */
    val queue: String,
    /** Tout le monde choisit la musique ; sinon, seulement celui qui mène. */
    val open: Boolean,
    /** Dans l'ordre d'arrivée, celui qui mène en premier : c'est aussi l'ordre de qui prend la suite s'il disparaît. */
    val members: List<RoomMember>,
    /** La dernière commande obéie de chacun. */
    val obeyed: Map<String, Long>,
) {
    /** La place du morceau quand il est [now] à l'horloge de celui qui mène. */
    fun positionAt(now: Long): Long {
        val at = if (playing && !loading) positionMs + ((now - at) * speed).toLong() else positionMs
        return if (durationMs > 0) at.coerceIn(0L, durationMs) else at.coerceAtLeast(0L)
    }

    fun write(): JSONObject = JSONObject()
        .put("e", turn).put("z", fileOnly).put("l", durationMs).put("p", positionMs).put("h", at).put("j", playing).put("w", loading)
        .put("r", speed.toDouble()).put("fx", effect).put("fk", keptEffect).put("s", shuffle).put("b", repeat).put("x", mix).put("f", queue).put("o", open)
        .put("g", JSONArray().also { all -> members.forEach { all.put(JSONArray().put(it.key).put(it.name).put(obeyed[it.key] ?: 0L)) } })
        .apply { track?.let { put("v", RoomSongs.write(it)) } }

    companion object {
        fun read(from: JSONObject): RoomState? {
            val turn = from.optInt("e")
            if (turn !in 1..1_000_000) return null
            val members = ArrayList<RoomMember>()
            val obeyed = HashMap<String, Long>()
            val all = from.optJSONArray("g") ?: JSONArray()
            for (i in 0 until minOf(all.length(), MAX_MEMBERS)) {
                val one = all.optJSONArray(i) ?: continue
                val key = one.optString(0).takeIf(KEY::matches) ?: continue
                members += RoomMember(key, name(one.optString(1)))
                obeyed[key] = one.optLong(2)
            }
            return RoomState(
                turn = turn,
                track = from.optJSONArray("v")?.let(RoomSongs::read),
                fileOnly = from.optBoolean("z"),
                durationMs = from.optLong("l").coerceIn(0L, DAY_MS),
                positionMs = from.optLong("p").coerceIn(0L, DAY_MS),
                at = from.optLong("h"),
                playing = from.optBoolean("j"),
                loading = from.optBoolean("w"),
                speed = from.optDouble("r", 1.0).let { if (it.isFinite()) it.toFloat() else 1f }.coerceIn(0.25f, 3f),
                effect = from.optString("fx").take(40),
                keptEffect = from.optString("fk").take(40),
                shuffle = from.optBoolean("s"),
                repeat = from.optString("b").take(10),
                mix = from.optBoolean("x"),
                queue = from.optString("f").take(40),
                open = from.optBoolean("o", true),
                members = members,
                obeyed = obeyed,
            )
        }

        private const val DAY_MS = 86_400_000L
        const val MAX_MEMBERS = 30
        private val KEY = Regex("[0-9a-f]{64}")

        /** Un nom écrit par quelqu'un d'autre : une ligne, court, sans signes qui retournent ou cachent le texte. */
        fun name(text: String): String = text.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(24)
    }
}

/** Un morceau, en court ; lu avec méfiance. */
object RoomSongs {
    private val ID = Regex("[A-Za-z0-9_-]{11}")
    private val BROWSE = Regex("[A-Za-z0-9_-]{1,60}")
    private val IMAGE = Regex("https://([a-z0-9-]+\\.)*(ytimg\\.com|ggpht\\.com|googleusercontent\\.com)/\\S{1,400}")

    fun idOf(item: VideoItem): String? = app.mikeneko.data.videoIdOf(item.url)?.takeIf(ID::matches)

    fun write(item: VideoItem): JSONArray = JSONArray()
        .put(idOf(item).orEmpty()).put(item.title.take(150)).put(item.channel.take(100)).put(item.thumbnail?.takeIf(IMAGE::matches) ?: "").put(item.durationSec)
        .put(item.album?.take(100) ?: "").put(item.albumId ?: "").put(item.artistId ?: "").put(item.musicType ?: "").put(if (item.isLive) 1 else 0)

    fun read(from: JSONArray): VideoItem? {
        fun text(at: Int, most: Int) = from.optString(at).filterNot { it.isISOControl() }.take(most).ifBlank { null }
        fun browse(at: Int) = from.optString(at).takeIf(BROWSE::matches)
        val id = from.optString(0).takeIf(ID::matches) ?: return null
        return VideoItem(
            "https://www.youtube.com/watch?v=$id", text(1, 150).orEmpty(), text(2, 100).orEmpty(), from.optString(3).takeIf(IMAGE::matches),
            durationSec = from.optLong(4, -1).coerceIn(-1L, 86_400L), isLive = from.optInt(9) == 1,
            album = text(5, 100), albumId = browse(6), artistId = browse(7), musicType = browse(8),
        )
    }

    /** Une file entière et ce qui va avec : son ordre d'avant l'aléatoire ([plain]) et sa place de départ. */
    class Queue(val items: List<VideoItem>, val plain: List<VideoItem>?, val index: Int, val more: JSONObject)

    /** Les fichiers du téléphone n'en font pas partie. */
    fun writeQueue(items: List<VideoItem>, plain: List<VideoItem>?, index: Int, more: JSONObject = JSONObject()): String {
        val list = JSONArray()
        items.forEach { list.put(write(it)) }
        val order = JSONArray()
        if (plain != null) {
            val places = HashMap<String, Int>()
            items.forEachIndexed { at, item -> places[item.url] = at }
            plain.forEach { item -> places[item.url]?.let(order::put) }
        }
        return more.put("q", list).put("u", order).put("i", index).toString()
    }

    fun readQueue(text: String): Queue? {
        val from = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val list = from.optJSONArray("q") ?: return null
        if (list.length() > MAX) return null
        val items = (0 until list.length()).map { list.optJSONArray(it)?.let(::read) ?: return null }
        val order = from.optJSONArray("u") ?: JSONArray()
        val plain = (0 until minOf(order.length(), MAX)).mapNotNull { items.getOrNull(order.optInt(it, -1)) }.distinct().takeIf { it.isNotEmpty() }
        return Queue(items, plain, from.optInt("i").coerceIn(0, maxOf(0, items.lastIndex)), from)
    }

    /** Le plus de morceaux qu'une file partagée peut avoir. */
    const val MAX = 500
}

/** Un long message arrive en plusieurs morceaux, dans n'importe quel ordre. */
class RoomParts {
    private class Coming(val from: String, val number: String, count: Int) {
        val parts = arrayOfNulls<String>(count)
    }
    private val coming = ArrayDeque<Coming>()

    /** Le texte entier quand le dernier morceau manquant arrive. */
    fun take(from: String, number: String, count: Int, at: Int, part: String): String? {
        if (number.isEmpty() || number.length > 40 || count !in 1..MOST || at !in 0 until count) return null
        val one = coming.firstOrNull { it.from == from && it.number == number && it.parts.size == count }
            ?: Coming(from, number, count).also { coming.addLast(it); if (coming.size > 6) coming.removeFirst() }
        one.parts[at] = part
        if (one.parts.any { it == null }) return null
        coming.remove(one)
        return app.mikeneko.data.PlayPacket.join(one.parts.filterNotNull())
    }

    companion object {
        const val MOST = 20
        /** Un message reste bien sous ce que les relais acceptent (64 Ko pour la plupart, 16 pour les plus stricts). */
        const val PART_BYTES = 7_000
        fun split(text: String): List<String> = app.mikeneko.data.PlayPacket.split(text, PART_BYTES)
    }
}
