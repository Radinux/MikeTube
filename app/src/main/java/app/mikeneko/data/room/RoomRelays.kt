package app.mikeneko.data.room

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray

/**
 * Plusieurs relais Nostr publics à la fois (l'idée d'InterTune, GPL-3.0) : pas de serveur à nous, et la salle tient tant qu'un seul
 * répond. Ils ne voient que l'étiquette de la salle, du texte chiffré et l'adresse IP de chacun. Les messages sont d'un genre
 * « de passage » (20000 à 29999) : les relais les transmettent sans les garder.
 */
internal class RoomRelays(
    private val tag: String,
    private val key: Schnorr.Key,
    private val urls: List<String> = RELAYS,
    private val client: OkHttpClient = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).connectTimeout(12, TimeUnit.SECONDS).build(),
    /** L'expéditeur et le texte (encore chiffré). Depuis les fils d'OkHttp. */
    private val onWord: (sender: String, content: String) -> Unit,
) : RoomLine {
    private val _connected = MutableStateFlow(0)
    /** Combien de relais sont là. */
    override val connected: StateFlow<Int> = _connected

    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { Thread(it, "salle").apply { isDaemon = true } }
    private val lines = urls.map(::Line)
    private val seen = LinkedHashSet<String>()
    @Volatile private var running = true

    init { lines.forEach { it.connect() } }

    /** À tous les relais ouverts. [content] est déjà chiffré. */
    override fun send(content: String) = post {
        val text = event(key, tag, content, System.currentTimeMillis() / 1000)
        lines.forEach { it.send(text) }
    }

    override fun close() {
        if (!running) return
        // (ce qui vient d'être envoyé part d'abord : « je m'en vais »)
        post {
            running = false
            lines.forEach { it.close() }
            _connected.value = 0
            worker.shutdown()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun post(block: () -> Unit) { runCatching { worker.execute { runCatching(block) } } }

    private fun count() { _connected.value = lines.count { it.open } }

    private fun isNew(id: String): Boolean = synchronized(seen) {
        if (!seen.add(id)) return false
        if (seen.size > 600) seen.remove(seen.first())
        true
    }

    private inner class Line(val url: String) : WebSocketListener() {
        private var socket: WebSocket? = null
        @Volatile var open = false
        /** Le relais a fini de donner ce qu'il gardait : la suite se passe maintenant. */
        @Volatile private var live = false
        private var tries = 0

        fun connect() {
            if (running) socket = client.newWebSocket(Request.Builder().url(url).build(), this)
        }

        fun send(text: String) { if (open) socket?.send("[\"EVENT\",$text]") }

        fun close() {
            open = false
            socket?.close(1000, null)
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("[\"REQ\",\"salle\",{\"kinds\":[$KIND],\"#t\":[\"$tag\"],\"since\":${System.currentTimeMillis() / 1000 - 5}}]")
            live = false
            open = true
            post { tries = 0; count() }
            // (un relais qui ne dit jamais qu'il a fini)
            runCatching { worker.schedule({ live = true }, 3, TimeUnit.SECONDS) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > RoomSeal.MAX_TEXT + 2_000) return
            val message = runCatching { JSONArray(text) }.getOrNull() ?: return
            when (message.optString(0)) {
                "EOSE" -> live = true
                "EVENT" -> {
                    val event = message.optJSONObject(2) ?: return
                    val sender = event.optString("pubkey")
                    if (!live || sender == key.public || event.optInt("kind") != KIND || !isNew(event.optString("id"))) return
                    onWord(sender, event.optString("content"))
                }
                // Il ne veut plus de l'abonnement : on recommence plus tard
                "CLOSED" -> webSocket.close(1000, null)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)

        private fun lost(from: WebSocket) = post {
            if (from !== socket) return@post
            open = false
            count()
            if (running) worker.schedule({ connect() }, (2L shl tries.coerceAtMost(5)).also { tries++ }, TimeUnit.SECONDS)
        }
    }

    companion object {
        const val KIND = 21_873
        val RELAYS = listOf("wss://relay.nostr.net", "wss://relay.snort.social", "wss://nostr.mom", "wss://relay.primal.net", "wss://nos.lol")

        /** L'événement signé, en JSON (NIP-01). [content] est en base64 et [tag] en hexadécimal : rien à échapper. */
        internal fun event(key: Schnorr.Key, tag: String, content: String, at: Long): String {
            val id = Schnorr.sha256("[0,\"${key.public}\",$at,$KIND,[[\"t\",\"$tag\"]],\"$content\"]".toByteArray())
            return "{\"id\":\"${id.hex()}\",\"pubkey\":\"${key.public}\",\"created_at\":$at,\"kind\":$KIND,\"tags\":[[\"t\",\"$tag\"]],\"content\":\"$content\",\"sig\":\"${key.sign(id).hex()}\"}"
        }
    }
}
