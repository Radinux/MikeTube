package app.mikeneko.cast

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import app.mikeneko.data.LocalSync
import app.mikeneko.data.VideoItem
import app.mikeneko.data.sameTrack
import app.mikeneko.player.PlayerHolder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * MikeTube sur la TV, commandé par MikeTube sur un téléphone lié (4.3.0) : une session ouverte tant que le
 * téléphone caste ([serve]). Il envoie ses commandes ([TvRemote]), la TV lit elle-même la vidéo et lui dit
 * en retour ce qu'elle joue, où elle en est et son volume. Plusieurs téléphones peuvent la suivre à la fois.
 */
object TvReceiver {
    /** Le téléphone arrête le cast : la TV ferme son lecteur (TvRoot). */
    val stops = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // (tout ce qui suit : sur le fil principal)
    /** La vidéo demandée, pas encore affichée : c'est elle qu'on annonce, pas celle d'avant. */
    private var pending: String? = null
    private var pendingAt = 0L
    private var failures = 0

    /** La TV lance [url] (demandée par un téléphone, ou choisie à la télécommande). */
    fun opening(url: String) {
        pending = url
        pendingAt = SystemClock.elapsedRealtime()
    }

    /** La vidéo demandée n'a pas pu se lire : les téléphones le disent. */
    fun failed() {
        pending = null
        failures++
    }

    /** Une session avec un téléphone, jusqu'à ce qu'il parte ou que le réseau se coupe. */
    suspend fun serve(context: Context, from: String, pipe: LocalSync.Pipe) = coroutineScope {
        // Le dernier « lire » reçu de ce téléphone, répété dans l'état : il sait alors que l'état en tient compte
        var number = 0L
        val writer = launch(Dispatchers.IO) {
            var last: JSONObject? = null
            var lastAt = 0L
            var failuresSeen = withContext(Dispatchers.Main) { failures }
            while (isActive) {
                val state = withContext(Dispatchers.Main) {
                    state(context).put("n", number).put("erreur", failures != failuresSeen).also { failuresSeen = failures }
                }
                val now = SystemClock.elapsedRealtime()
                if (last == null || now - lastAt >= 1_000 || changed(last, state, now - lastAt)) {
                    if (runCatching { pipe.send(state) }.isFailure) break
                    last = state
                    lastAt = now
                }
                delay(200)
            }
            pipe.close()
        }
        try {
            while (true) {
                val command = pipe.receive()
                withContext(Dispatchers.Main) {
                    if (command.optString("c") == "lire") number = command.optLong("n")
                    handle(context, from, command)
                }
            }
        } finally {
            writer.cancel()
            pipe.close()
        }
    }

    private fun handle(context: Context, from: String, command: JSONObject) {
        when (command.optString("c")) {
            "lire" -> {
                val url = command.optString("url").takeIf { it.startsWith("https://") } ?: return
                opening(url)
                LocalSync.requestCast(
                    LocalSync.CastRequest(url, command.optLong("pos").coerceAtLeast(0L), from, readList(command), command.optString("titre").ifEmpty { null }),
                )
            }
            "reprendre" -> if (!PlayerHolder.playRequested.value) PlayerHolder.togglePlay()
            "pause" -> PlayerHolder.pause()
            "aller" -> PlayerHolder.seekTo(command.optLong("pos").coerceAtLeast(0L))
            "vitesse" -> PlayerHolder.setSpeed(command.optDouble("v", 1.0).toFloat().coerceIn(0.25f, 3f))
            "volume" -> audio(context) {
                val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val level = (command.optDouble("v", 0.0).coerceIn(0.0, 1.0) * max).roundToInt()
                it.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
            }
            // Un cran (touches du téléphone) : passe aussi quand c'est la télé ou l'ampli qui règle le son (HDMI)
            "cran" -> audio(context) {
                val direction = if (command.optInt("d") > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                it.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            }
            "stop" -> stops.tryEmit(Unit)
        }
    }

    private fun audio(context: Context, block: (AudioManager) -> Unit) {
        runCatching { context.getSystemService(AudioManager::class.java)?.let(block) }
    }

    /** Ce que joue la TV en ce moment. */
    private fun state(context: Context): JSONObject {
        val now = PlayerHolder.nowPlaying.value
        val loading = PlayerHolder.loading.value
        pending?.let { asked ->
            val shown = sameTrack(now?.url, asked)
            if (shown || (!loading && SystemClock.elapsedRealtime() - pendingAt > 2_000)) pending = null
        }
        val asked = pending
        val (position, duration) = if (asked == null) PlayerHolder.progress() else 0L to 0L
        val audio = context.getSystemService(AudioManager::class.java)
        val volume = if (audio == null || audio.isVolumeFixed) -1.0
        else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return JSONObject()
            .put("url", asked ?: now?.url ?: "")
            .put("pos", position)
            .put("dur", duration)
            // « veut lire » (le bouton) et « avance vraiment » (la barre) : différents pendant un chargement
            .put("joue", asked != null || PlayerHolder.playRequested.value)
            .put("avance", asked == null && PlayerHolder.isPlaying.value)
            .put("vit", PlayerHolder.playbackSpeed().toDouble())
            .put("vol", volume)
    }

    /** Quelque chose à dire tout de suite (sinon, une fois par seconde) : autre vidéo, pause, saut, volume. */
    internal fun changed(before: JSONObject, after: JSONObject, elapsedMs: Long): Boolean {
        if (listOf("url", "joue", "avance", "vit", "vol", "n").any { before.get(it) != after.get(it) } || after.optBoolean("erreur")) return true
        val expected = before.getLong("pos") + if (before.getBoolean("avance")) (elapsedMs * before.getDouble("vit")).toLong() else 0L
        return abs(after.getLong("pos") - expected) > 1_000
    }

    /** La playlist en cours sur le téléphone : la TV l'enchaîne toute seule. */
    internal fun writeList(command: JSONObject, list: List<VideoItem>) {
        if (list.isEmpty()) return
        val array = org.json.JSONArray()
        list.forEach {
            array.put(
                JSONObject().put("u", it.url).put("t", it.title).put("c", it.channel).put("m", it.thumbnail ?: "").put("d", it.durationSec),
            )
        }
        command.put("liste", array)
    }

    internal fun readList(command: JSONObject): List<VideoItem> {
        val array = command.optJSONArray("liste") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val url = item.optString("u").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            VideoItem(url, item.optString("t"), item.optString("c"), item.optString("m").ifEmpty { null }, durationSec = item.optLong("d", -1))
        }
    }
}
