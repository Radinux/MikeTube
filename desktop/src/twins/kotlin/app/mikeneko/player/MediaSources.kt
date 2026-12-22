package app.mikeneko.player

import app.mikeneko.desktop.Streams
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

/** Jumeau Linux : une langue du son d'une vidéo doublée. */
data class AudioLanguage(val id: String, val label: String, val original: Boolean)

/** Jumeau Linux : une piste de sous-titres (pour l'API du lecteur), et le choix du son d'un fichier. */
data class CaptionTrack(
    val id: String,
    val language: String,
    val label: String,
    val auto: Boolean,
    internal val url: String,
    internal val mimeType: String,
)

object MediaSources {
    fun isLive(info: StreamInfo) = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
    fun fileAudio(info: StreamInfo, opus: Boolean): AudioStream? = Streams.best(info.audioStreams)
}
