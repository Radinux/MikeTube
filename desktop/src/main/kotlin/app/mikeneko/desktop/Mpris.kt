package app.mikeneko.desktop

import android.content.DesktopContext
import app.mikeneko.player.NowPlaying
import app.mikeneko.player.PlayerHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisRoot : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(offset: Long)
    fun SetPosition(trackId: DBusPath, position: Long)
    fun OpenUri(uri: String)
}

/**
 * MPRIS : le lecteur annoncé au bureau (touches média du clavier, widget de GNOME / KDE, casque Bluetooth). Ce que la
 * session média est sur Android. Sans bus D-Bus de session, rien ne se passe.
 */
object Mpris {
    private const val PATH = "/org/mpris/MediaPlayer2"
    private const val ROOT = "org.mpris.MediaPlayer2"
    private const val PLAYER = "org.mpris.MediaPlayer2.Player"
    private var connection: DBusConnection? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start(onRaise: () -> Unit, onQuit: () -> Unit) = runCatching {
        val c = DBusConnectionBuilder.forSessionBus().build()
        c.exportObject(PATH, Exported(onRaise, onQuit))
        c.requestBusName("org.mpris.MediaPlayer2.miketune")
        connection = c
        scope.launch {
            combine(PlayerHolder.nowPlaying, PlayerHolder.isPlaying, PlayerHolder.queue, PlayerHolder.loading) { now, playing, _, _ -> now to playing }
                .distinctUntilChanged()
                .collect { (now, playing) -> changed(mapOf("Metadata" to metadata(now), "PlaybackStatus" to status(now, playing)) + abilities()) }
        }
    }.onFailure { System.err.println("MikeTune : MPRIS indisponible (${it.message})") }

    fun stop() = runCatching { connection?.close() }

    private fun changed(values: Map<String, Variant<*>>) {
        val c = connection ?: return
        runCatching { c.sendMessage(Properties.PropertiesChanged(PATH, PLAYER, values, emptyList())) }
    }

    private fun status(item: NowPlaying?, playing: Boolean) = Variant(if (item == null) "Stopped" else if (playing) "Playing" else "Paused")

    private fun abilities(): Map<String, Variant<*>> {
        val q = PlayerHolder.queue.value
        val i = PlayerHolder.queueIndex.value
        return mapOf("CanGoNext" to Variant(i + 1 < q.size), "CanGoPrevious" to Variant(i >= 0))
    }

    private fun metadata(item: NowPlaying?): Variant<*> {
        val durationMs = PlayerHolder.progress().second
        val m = LinkedHashMap<String, Variant<*>>()
        if (item != null) {
            val id = item.videoId.replace(Regex("[^A-Za-z0-9_]"), "_")
            m["mpris:trackid"] = Variant(DBusPath("/app/miketune/track/$id"))
            m["xesam:title"] = Variant(item.title)
            m["xesam:artist"] = Variant(listOf(item.channel), "as")
            item.album?.let { m["xesam:album"] = Variant(it) }
            item.thumbnail?.let { m["mpris:artUrl"] = Variant(it) }
            if (durationMs > 0) m["mpris:length"] = Variant(durationMs * 1000)
        } else {
            m["mpris:trackid"] = Variant(DBusPath("/org/mpris/MediaPlayer2/TrackList/NoTrack"))
        }
        return Variant(m, "a{sv}")
    }

    private fun rootProperties(): Map<String, Variant<*>> = mapOf(
        "CanQuit" to Variant(true),
        "CanRaise" to Variant(true),
        "HasTrackList" to Variant(false),
        "Identity" to Variant("MikeTune"),
        "DesktopEntry" to Variant("miketune"),
        "SupportedUriSchemes" to Variant(listOf<String>(), "as"),
        "SupportedMimeTypes" to Variant(listOf<String>(), "as"),
    )

    private fun playerProperties(): Map<String, Variant<*>> {
        val item = PlayerHolder.nowPlaying.value
        return mapOf(
            "PlaybackStatus" to status(item, PlayerHolder.isPlaying.value),
            "LoopStatus" to Variant("None"),
            "Rate" to Variant(1.0),
            "Shuffle" to Variant(false),
            "Metadata" to metadata(item),
            "Volume" to Variant(AudioEngine.volume),
            "Position" to Variant(PlayerHolder.progress().first * 1000),
            "MinimumRate" to Variant(1.0),
            "MaximumRate" to Variant(1.0),
            "CanPlay" to Variant(item != null),
            "CanPause" to Variant(item != null),
            "CanSeek" to Variant(item != null),
            "CanControl" to Variant(true),
        ) + abilities()
    }

    private class Exported(private val onRaise: () -> Unit, private val onQuit: () -> Unit) : MprisRoot, MprisPlayer, Properties {
        override fun getObjectPath() = PATH
        override fun Raise() = onRaise()
        override fun Quit() = onQuit()
        override fun Next() { PlayerHolder.launchPlayback { PlayerHolder.next(DesktopContext) } }
        override fun Previous() { PlayerHolder.launchPlayback { PlayerHolder.previous(DesktopContext) } }
        override fun Pause() = PlayerHolder.pause()
        override fun PlayPause() = PlayerHolder.togglePlay()
        override fun Stop() = PlayerHolder.pause()
        override fun Play() = PlayerHolder.resume()
        override fun Seek(offset: Long) = PlayerHolder.seekBy(offset / 1000)
        override fun SetPosition(trackId: DBusPath, position: Long) = PlayerHolder.seekTo(position / 1000)
        override fun OpenUri(uri: String) = Unit

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(iface: String, name: String): A = GetAll(iface)[name] as A

        override fun GetAll(iface: String): Map<String, Variant<*>> = when (iface) {
            ROOT -> rootProperties()
            PLAYER -> playerProperties()
            else -> emptyMap()
        }

        override fun <A : Any?> Set(iface: String, name: String, value: A) {
            if (iface == PLAYER && name == "Volume") ((value as? Variant<*>)?.value ?: value).let { (it as? Double)?.let { v -> AudioEngine.volume = v } }
        }
    }
}
