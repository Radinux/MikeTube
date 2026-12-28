package app.mikeneko.data

import android.content.Context
import app.mikeneko.BuildConfig
import app.mikeneko.settings.AppSettings
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * « Récemment écoutés » de MikeTune et l'historique YouTube Music du compte (4.10.0), dans les deux sens. Rien ne part ni
 * n'arrive si l'historique est en pause (l'interrupteur de la carte du compte).
 *
 * - Envoi ([heard]) : un morceau écouté 10 s, comme le fait le lecteur du site (une adresse de suivi).
 * - Lecture ([sync]) : la page n'a pas d'heures, juste un ordre. Ce qui est nouveau est en tête ([HistoryMerge.fresh]) et reçoit
 *   une heure juste après le morceau d'en dessous ([ListensMerge.times]) : il se range parmi ceux joués ici.
 */
object AccountListens {
    private const val PREFS = "compte_youtube_synchro" // (oubliées avec le compte)
    private const val SEEN = "ecoutes:vu"
    private const val READ_AT = "ecoutes:lu"
    private const val WAITING = "ecoutes:envoi"
    private const val MAX = 200
    private const val MAX_WAITING = 50
    /** La première lecture n'en apporte que quelques-uns : ce qui a été joué ici avant n'a pas d'heure à comparer. */
    private const val FIRST = 10

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun on() = BuildConfig.MUSIC && YouTubeAccount.signedIn && !AppSettings.historyPaused.value

    fun waiting(context: Context): Boolean = on() && prefs(context).getString(WAITING, null) != null

    /** Le morceau a été écouté : le compte le saura, tout de suite ou au retour du réseau. */
    fun heard(context: Context, videoId: String) {
        if (!on() || videoId.length != 11) return
        val app = context.applicationContext
        change(app) { (it - videoId + videoId).takeLast(MAX_WAITING) }
        scope.launch { runCatching { lock.withLock { send(app) } } }
    }

    private fun ids(text: String?): List<String>? = text?.let { runCatching { JSONArray(it).let { a -> (0 until a.length()).map(a::getString) } }.getOrNull() }

    @Synchronized
    private fun change(context: Context, with: (List<String>) -> List<String>) {
        val next = with(ids(prefs(context).getString(WAITING, null)).orEmpty())
        prefs(context).edit().apply { if (next.isEmpty()) remove(WAITING) else putString(WAITING, JSONArray(next).toString()) }.apply()
    }

    suspend fun sync(context: Context, full: Boolean) {
        if (!on()) return
        lock.withLock {
            send(context)
            if (full) read(context)
        }
    }

    private suspend fun send(context: Context) {
        for (id in ids(prefs(context).getString(WAITING, null)).orEmpty()) {
            // Pas de réseau ou plus connecté : il attend (l'erreur sort d'ici). YouTube n'en veut pas : on passe
            try {
                tell(id)
            } catch (e: YouTubeAccount.NotSignedIn) {
                throw e
            } catch (_: IllegalStateException) {
            }
            change(context) { it - id }
        }
    }

    private suspend fun tell(id: String) {
        // (sans ce numéro de jour, YouTube Music répond « la page doit être actualisée »)
        val stamp = System.currentTimeMillis() / 86_400_000 - 1
        val root = YouTubeAccount.call(
            "player",
            JSONObject().put("videoId", id).put("contentCheckOk", true).put("racyCheckOk", true)
                .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("signatureTimestamp", stamp))),
            music = true,
        )
        val base = root.optJSONObject("playbackTracking")?.optJSONObject("videostatsPlaybackUrl")?.optString("baseUrl")?.toHttpUrlOrNull()
        checkNotNull(base) { "pas de suivi" }
        val letters = ('a'..'z') + ('A'..'Z') + ('0'..'9') + listOf('-', '_')
        YouTubeAccount.ping(
            base.newBuilder().setQueryParameter("ver", "2").setQueryParameter("c", "WEB_REMIX")
                .setQueryParameter("cpn", String(CharArray(16) { letters.random() })).build(),
            music = true,
        )
    }

    private suspend fun read(context: Context) {
        val prefs = prefs(context)
        val root = YouTubeAccount.call("browse", JSONObject().put("browseId", "FEmusic_history"), music = true)
        val songs = AccountParser.find(root, "musicResponsiveListItemRenderer").mapNotNull { YTMusicParser.song(it) }
            .mapNotNull { song -> videoIdOf(song.url)?.let { it to song } }.distinctBy { it.first }.take(MAX)
        if (AppSettings.historyPaused.value) return
        val seen = ids(prefs.getString(SEEN, null))
        val order = songs.map { it.first }
        val fresh = HistoryMerge.fresh(order, seen).let { if (seen == null) minOf(it, FIRST) else it }
        val history = MusicHistory.get(context)
        val times = ListensMerge.times(order.take(fresh), history.times(), prefs.getLong(READ_AT, 0L))
        history.merge(songs.map { it.second }.zip(times))
        prefs.edit().putString(SEEN, JSONArray(HistoryMerge.remembered(order, seen).take(MAX)).toString())
            .putLong(READ_AT, System.currentTimeMillis()).apply()
    }
}

/** Le calcul de [AccountListens] (à part, pour les tests). */
internal object ListensMerge {
    /** Joué ici un peu avant la dernière lecture : le compte ne le montre peut-être que maintenant. */
    private const val LATE_MS = 10 * 60_000L
    /** Plus que les numéros d'ordre des anciens morceaux sans heure ([MusicHistory]). */
    private const val FLOOR = 1_000L

    /** Quand ont été joués les morceaux [new] (le dernier d'abord) : l'heure connue ici, sinon juste après celui d'en dessous. */
    fun times(new: List<String>, here: Map<String, Long>, lastRead: Long): List<Long> {
        var previous = maxOf(lastRead, FLOOR)
        return new.asReversed().map { id ->
            val at = here[id]?.takeIf { it > maxOf(lastRead - LATE_MS, FLOOR) }
            previous = if (at != null) maxOf(previous, at) else previous + 1
            previous
        }.asReversed()
    }
}
