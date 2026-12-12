package app.mikeneko.desktop

import app.mikeneko.data.NewPipeDownloader
import java.net.URI
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import org.freedesktop.gstreamer.Bus
import org.freedesktop.gstreamer.ElementFactory
import org.freedesktop.gstreamer.Gst
import org.freedesktop.gstreamer.State
import org.freedesktop.gstreamer.Version
import org.freedesktop.gstreamer.elements.PlayBin
import org.freedesktop.gstreamer.elements.PlayFlags

/**
 * Le son, par GStreamer (déjà là sur les bureaux Linux ; gst-libav pour l'Opus et l'AAC) : un playbin en audio seul.
 * Les rappels ([onEnd], [onError]) arrivent sur un fil de GStreamer.
 */
object AudioEngine {
    private lateinit var bin: PlayBin
    var onEnd: () -> Unit = {}
    var onError: (String) -> Unit = {}

    /** Faux si GStreamer manque : l'appli s'ouvre quand même et le dit. */
    fun init(silent: Boolean = false): Boolean = runCatching {
        Gst.init(Version.of(1, 16), "MikeTune")
        bin = PlayBin("miketune")
        bin.setVideoSink(ElementFactory.make("fakesink", "image"))
        bin.setFlags(EnumSet.of(PlayFlags.AUDIO, PlayFlags.SOFT_VOLUME))
        if (silent) bin.setAudioSink(ElementFactory.make("fakesink", "muet").apply { set("sync", true) }) // --check
        // Le même navigateur que pour les requêtes de NewPipe
        bin.connect(PlayBin.SOURCE_SETUP { _, source -> runCatching { source.set("user-agent", NewPipeDownloader.USER_AGENT) } })
        bin.bus.connect(Bus.EOS { onEnd() })
        bin.bus.connect(Bus.ERROR { _, _, message -> onError(message) })
        true
    }.getOrElse { false }

    fun play(url: String) {
        bin.stop()
        bin.setURI(URI.create(url))
        bin.play()
    }

    fun resume() = bin.play()
    fun pause() = bin.pause()
    fun stop() = bin.stop()
    val playing: Boolean get() = ::bin.isInitialized && bin.state == State.PLAYING

    /** Où en est le morceau, et sa durée, en ms (-1 : pas encore connu). */
    val positionMs: Long get() = if (::bin.isInitialized) bin.queryPosition(TimeUnit.MILLISECONDS) else -1
    val durationMs: Long get() = if (::bin.isInitialized) bin.queryDuration(TimeUnit.MILLISECONDS) else -1

    fun seek(ms: Long) {
        bin.seek(ms.coerceAtLeast(0), TimeUnit.MILLISECONDS)
    }

    var volume: Double
        get() = if (::bin.isInitialized) bin.volume else 1.0
        set(value) { if (::bin.isInitialized) bin.volume = value.coerceIn(0.0, 1.0) }
}
