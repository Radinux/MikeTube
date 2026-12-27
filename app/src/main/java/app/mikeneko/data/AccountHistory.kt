package app.mikeneko.data

import android.content.Context
import app.mikeneko.BuildConfig
import app.mikeneko.settings.AppSettings
import app.mikeneko.settings.AppLocale
import java.io.IOException
import java.text.DateFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * L'historique des vidéos, entre MikeTube et le compte YouTube (4.6.0), dans les deux sens : les vidéos vues, et où on
 * s'est arrêté. Rien ne part ni n'arrive si l'historique est en pause. L'effacer ici n'efface pas celui du compte, et ce
 * qui a été effacé ne revient pas.
 *
 * - Lecture ([sync]) : la page Historique donne les vidéos par jour, sans l'heure. Ce qui est nouveau depuis la dernière
 *   lecture est en tête ([HistoryMerge.fresh]) : lui seul arrive ici.
 * - Envoi ([watched]) : comme le lecteur du site, une adresse de suivi dit qu'une vidéo est ouverte, une autre jusqu'où.
 */
object AccountHistory {
    private const val PREFS = "compte_youtube_synchro" // (celles de la synchro : oubliées avec le compte)
    private const val SEEN = "historique:vu"
    private const val READ_AT = "historique:lu"
    private const val WAITING = "historique:envoi"
    private const val MAX_PAGES = 6
    private const val MAX = 200
    /** Une vidéo quittée avant n'a pas été regardée. */
    private const val MIN_MS = 5_000L
    private const val FIRST_MS = 3_000L
    private const val NEXT_MS = 45_000L
    /** Regardée ici autour de la dernière lecture : le compte ne fait que nous la renvoyer. */
    private const val OURS_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var job: Job? = null

    /** Une vidéo en cours : ses adresses de suivi, et jusqu'où on l'a dit (secondes ; -1 : pas encore ouverte). */
    private class Session(val playback: HttpUrl, val watchtime: HttpUrl, val cpn: String, var told: Double = -1.0)

    private val sessions = ConcurrentHashMap<String, Session>()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun on() = !BuildConfig.MUSIC && YouTubeAccount.signedIn && !AppSettings.historyPaused.value

    /** Il reste quelque chose à dire au compte. */
    fun waiting(context: Context): Boolean = on() && prefs(context).getString(WAITING, null) != null

    /** La lecture de [videoId] en est là (appelé toutes les 10 s, à la pause, en changeant de vidéo). */
    fun watched(context: Context, videoId: String, positionMs: Long, durationMs: Long) {
        if (!on() || videoId.length != 11 || positionMs < MIN_MS || durationMs <= 0) return
        val app = context.applicationContext
        synchronized(this) {
            val waiting = queue(app)
            waiting.put(videoId, JSONArray().put(positionMs).put(durationMs))
            prefs(app).edit().putString(WAITING, waiting.toString()).apply()
            if (job?.isActive == true) return
            job = scope.launch {
                delay(if (sessions.containsKey(videoId)) NEXT_MS else FIRST_MS)
                runCatching { send(app) } // (raté : reste en attente, la prochaine synchro le reprend)
            }
        }
    }

    private fun queue(context: Context) = runCatching { JSONObject(prefs(context).getString(WAITING, null) ?: "{}") }.getOrDefault(JSONObject())

    /** Ce qui attend, puis ([full]) ce que le compte a de nouveau. */
    suspend fun sync(context: Context, full: Boolean) {
        if (!on()) return
        send(context)
        if (full) read(context)
    }

    private suspend fun send(context: Context) = lock.withLock {
        val waiting = synchronized(this) { queue(context) }
        for (id in waiting.keys().asSequence().toList()) {
            val at = waiting.optJSONArray(id)
            // Le réseau manque : on s'arrête, tout le reste attend. YouTube refuse (vidéo privée, supprimée) : on passe
            try {
                if (at != null) tell(id, at.optLong(0) / 1000.0, at.optLong(1) / 1000.0)
            } catch (e: IOException) {
                throw e
            } catch (e: YouTubeAccount.NotSignedIn) {
                throw e
            } catch (e: IllegalStateException) {
                sessions.remove(id)
            }
            synchronized(this) {
                // (avancée depuis : elle repartira)
                val now = queue(context)
                if (now.optJSONArray(id)?.toString() == at?.toString()) now.remove(id)
                prefs(context).edit().apply { if (now.length() == 0) remove(WAITING) else putString(WAITING, now.toString()) }.apply()
            }
        }
    }

    private suspend fun tell(id: String, position: Double, duration: Double) {
        val session = sessions[id] ?: open(id).also {
            if (sessions.size > 20) sessions.clear()
            sessions[id] = it
        }
        if (session.told < 0) {
            YouTubeAccount.ping(HistoryMerge.address(session.playback, session.cpn, position, duration, from = null))
            session.told = 0.0
        }
        // (revenue en arrière : la position compte, pas le temps passé)
        YouTubeAccount.ping(HistoryMerge.address(session.watchtime, session.cpn, position, duration, from = minOf(session.told, position)))
        session.told = position
    }

    private suspend fun open(id: String): Session {
        val root = YouTubeAccount.call("player", JSONObject().put("videoId", id).put("contentCheckOk", true).put("racyCheckOk", true))
        val tracking = root.optJSONObject("playbackTracking")
        fun url(key: String) = checkNotNull(tracking?.optJSONObject(key)?.optString("baseUrl")?.toHttpUrlOrNull()) { "pas de suivi" }
        val letters = ('a'..'z') + ('A'..'Z') + ('0'..'9') + listOf('-', '_')
        return Session(url("videostatsPlaybackUrl"), url("videostatsWatchtimeUrl"), String(CharArray(16) { letters.random() }))
    }

    private suspend fun read(context: Context) {
        val prefs = prefs(context)
        val before = runCatching { JSONObject(prefs.getString(SEEN, null) ?: "") }.getOrNull()
        val seen = before?.optJSONArray("ids")?.let { a -> (0 until a.length()).map(a::getString) }
        val lastRead = prefs.getLong(READ_AT, 0L)
        val days = ArrayList<AccountParser.Day>()
        var root = YouTubeAccount.call("browse", JSONObject().put("browseId", "FEhistory"))
        for (page in 1..MAX_PAGES) {
            days += AccountParser.history(root)
            val found = days.sumOf { it.videos.size }
            if (found >= MAX || (seen != null && days.any { d -> d.videos.any { videoIdOf(it.url) in seen } })) break
            val token = AccountParser.continuation(root) ?: break
            if (page < MAX_PAGES) root = YouTubeAccount.call("browse", JSONObject().put("continuation", token))
        }
        if (AppSettings.historyPaused.value) return
        val now = System.currentTimeMillis()
        val dated = HistoryMerge.dated(days, now, ZoneId.systemDefault(), Locale.forLanguageTag(AppLocale.language()))
        val watched = days.flatMap { it.watched.entries }.associate { it.key to it.value }
        val fresh = HistoryMerge.fresh(dated.map { it.first }, seen)
        val store = WatchHistory.get(context)
        val here = store.snapshot().associateBy { videoIdOf(it.url) }
        val entries = dated.take(fresh).filter { (id, _, _) -> here[id].let { it == null || (seen != null && it.at < lastRead - OURS_MS) } }
        store.merge(entries.map { (id, video, at) -> WatchHistory.Entry(video.url, video.title, video.channel, video.channelId, at, emptyList(), watched[id] ?: -1f) })
        // Où on s'est arrêté : aussi pour une vidéo continuée ailleurs sans changer de place dans la liste
        val old = before?.optJSONObject("parts")
        val positions = WatchPositions.all(context).associateBy { it.id }
        val moved = dated.withIndex().filter { (i, it) -> i < fresh || old?.optDouble(it.first, -1.0)?.toFloat() != watched[it.first] ?: -1f }
        WatchPositions.merge(
            context,
            moved.mapNotNull { (i, it) ->
                val (id, video, at) = it
                val part = watched[id]?.takeIf { p -> p < 0.95f } ?: return@mapNotNull null
                val ours = positions[id]
                if (video.durationSec <= 0 || (ours != null && (seen == null || ours.at >= lastRead - OURS_MS))) return@mapNotNull null
                WatchPositions.Saved(id, (part * video.durationSec * 1000).toLong(), if (i < fresh) at else now, video.durationSec * 1000)
            },
        )
        val ids = HistoryMerge.remembered(dated.map { it.first }, seen).take(MAX)
        val parts = JSONObject()
        ids.forEach { id -> (watched[id] ?: old?.optDouble(id, -1.0)?.toFloat()?.takeIf { it > 0 })?.let { parts.put(id, it.toDouble()) } }
        prefs.edit().putString(SEEN, JSONObject().put("ids", JSONArray(ids)).put("parts", parts).toString()).putLong(READ_AT, now).apply()
    }
}

/** Les calculs de [AccountHistory] (à part, pour les tests). */
internal object HistoryMerge {
    /**
     * Combien de vidéos en tête de [now] ont été vues depuis la dernière lecture ([before], null : jamais lu, toutes) : le
     * reste a gardé son ordre. Une vidéo revue remonte en tête, comme une nouvelle.
     */
    fun fresh(now: List<String>, before: List<String>?): Int {
        if (before == null) return now.size
        val place = before.withIndex().associate { (i, id) -> id to i }
        var last = Int.MAX_VALUE
        var i = now.size - 1
        while (i >= 0 && now[i] !in place) i-- // plus vieilles que ce qu'on avait lu
        if (i < 0) return now.size
        while (i >= 0) {
            val at = place[now[i]] ?: break
            if (at >= last) break
            last = at
            i--
        }
        return i + 1
    }

    /** L'ordre à retenir : celui qu'on vient de lire, puis ce qu'on savait de plus vieux. */
    fun remembered(now: List<String>, before: List<String>?): List<String> = (now + before.orEmpty()).distinct()

    /** Chaque vidéo une fois (la plus récente), avec une heure plausible : le bon jour, et dans l'ordre de la page. */
    fun dated(days: List<AccountParser.Day>, now: Long, zone: ZoneId, locale: Locale): List<Triple<String, VideoItem, Long>> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var day = today
        var at = now + STEP_MS
        val seen = HashSet<String>()
        val out = ArrayList<Triple<String, VideoItem, Long>>()
        days.forEachIndexed { i, d ->
            day = date(d.title, day, first = i == 0, locale)
            val evening = day.atTime(22, 0).atZone(zone).toInstant().toEpochMilli()
            for (video in d.videos) {
                val id = videoIdOf(video.url) ?: continue
                if (video.channel.endsWith(" - Topic") || !seen.add(id)) continue // (la musique n'est pas pour MikeTube)
                at = minOf(at - STEP_MS, evening)
                out += Triple(id, video, at)
            }
        }
        return out
    }

    private const val STEP_MS = 60_000L

    /**
     * Le jour du titre d'une section : « Mardi », « 19 déc. », « Dec 19 », « 12月19日 »… Les sections vont du plus récent au
     * plus vieux : le quantième suffit, en remontant depuis la précédente ([from]). « Aujourd'hui » en premier ; un autre titre
     * sans jour ni chiffre (« Hier ») : la veille.
     */
    fun date(title: String, from: LocalDate, first: Boolean, locale: Locale): LocalDate {
        val number = Regex("(\\d{1,2})日").find(title)?.groupValues?.get(1) ?: Regex("(?<!\\d)\\d{1,2}(?!\\d)").find(title)?.value
        val back = (0L..61L).asSequence().map(from::minusDays)
        number?.toInt()?.let { n -> return back.firstOrNull { it.dayOfMonth == n } ?: from }
        val name = title.trim().lowercase(locale)
        val weekday = DateFormatSymbols.getInstance(locale).weekdays.indexOfFirst { it.isNotEmpty() && it.lowercase(locale) == name }
        // (dimanche = 1 pour l'un, 7 pour l'autre)
        if (weekday > 0) return back.drop(if (first) 1 else 0).first { it.dayOfWeek.value % 7 + 1 == weekday }
        return if (first) from else from.minusDays(1)
    }

    /** L'adresse de suivi complétée comme le fait le lecteur. [from] : le début du passage regardé (null : l'ouverture). */
    fun address(base: HttpUrl, cpn: String, position: Double, duration: Double, from: Double?): HttpUrl {
        fun seconds(s: Double) = String.format(Locale.ROOT, "%.3f", s)
        return base.newBuilder().apply {
            setQueryParameter("ver", "2")
            setQueryParameter("cpn", cpn)
            setQueryParameter("el", "detailpage")
            setQueryParameter("cmt", seconds(position))
            setQueryParameter("len", seconds(duration))
            if (from != null) {
                setQueryParameter("st", seconds(from))
                setQueryParameter("et", seconds(position))
            }
        }.build()
    }
}
