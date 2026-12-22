package app.mikeneko.cast

import android.content.Context
import app.mikeneko.data.LocalSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Le téléphone, côté session avec MikeTube sur une TV liée (4.3.0, voir [TvReceiver]). Coupée sans qu'on le
 * demande (Wi-Fi, appli gelée en arrière-plan…), elle se rouvre toute seule ; la TV, elle, continue de lire.
 */
class TvRemote(
    private val context: Context,
    val device: CastDevice,
    /** La session est ouverte ; vrai la première fois, faux quand elle se rouvre. */
    private val onOpen: suspend (first: Boolean) -> Unit,
    private val onState: (JSONObject) -> Unit,
    /** Finie sans qu'on le demande ; vrai si elle avait marché. */
    private val onEnd: (opened: Boolean) -> Unit,
) {
    /** Les commandes à envoyer, écrites une à une sur un fil d'arrière-plan (jamais le fil principal). */
    private val commands = Channel<JSONObject>(Channel.UNLIMITED)
    @Volatile private var closed = false
    @Volatile private var pipe: LocalSync.Pipe? = null

    fun send(name: String, extra: JSONObject.() -> Unit = {}) {
        if (!closed) commands.trySend(JSONObject().put("c", name).apply(extra))
    }

    /** Arrête la session, et la vidéo sur la TV. */
    fun close() {
        if (closed) return
        val live = pipe
        closed = true
        if (live != null) commands.trySend(JSONObject().put("c", "stop"))
    }

    fun start(scope: CoroutineScope) = scope.launch {
        var opened = false
        var tries = 0
        while (!closed) {
            LocalSync.openRemote(context, device.id, device.host, device.port) { live ->
                pipe = live
                tries = 0
                try {
                    if (closed) return@openRemote
                    onOpen(!opened)
                    opened = true
                    session(live)
                } finally {
                    pipe = null
                }
            }
            if (closed) return@launch
            if (!opened || ++tries > MAX_TRIES) {
                closed = true
                onEnd(opened)
                return@launch
            }
            delay(2_000)
        }
    }

    private suspend fun session(live: LocalSync.Pipe) = coroutineScope {
        val writer = launch {
            while (true) {
                // Rien à dire depuis 4 s : un signe de vie (la TV ferme après 15 s de silence)
                val command = withTimeoutOrNull(4_000) { commands.receive() } ?: JSONObject().put("c", "ping")
                if (runCatching { live.send(command) }.isFailure) break
                if (command.optString("c") == "stop") break
            }
            live.close()
        }
        try {
            while (true) onState(live.receive())
        } finally {
            writer.cancel()
            live.close()
        }
    }

    private companion object {
        const val MAX_TRIES = 6
    }
}
