package app.mikeneko.desktop

import app.mikeneko.R
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.settings.AppLocale
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType

/** L'adresse du son d'un morceau : même choix que l'appli Android (MediaSources.bestAudio). */
object Streams {
    suspend fun audioUrl(item: VideoItem): String {
        val info = YouTubeRepository.stream(item.url)
        return best(info.audioStreams)?.content ?: error(AppLocale.string(R.string.music_play_failed))
    }

    /** La piste d'origine (pas un doublage), sans le son « DRC » s'il y a mieux ; l'Opus d'abord, au plus haut débit. */
    internal fun best(streams: List<AudioStream>): AudioStream? {
        val all = streams.filter { it.isUrl }
        val playable = all.filter { it.itagItem?.isDrc != true }.ifEmpty { all }
        val original = playable.filter { it.audioTrackType == AudioTrackType.ORIGINAL }
            .ifEmpty { playable.filter { it.audioTrackType == null } }
            .ifEmpty { playable.filter { it.audioTrackType != AudioTrackType.DUBBED && it.audioTrackType != AudioTrackType.DESCRIPTIVE } }
            .ifEmpty { playable }
        val family = original.filter(::isOpus).ifEmpty { original.filter { it.format == MediaFormat.M4A } }.ifEmpty { original }
        return family.filter { it.averageBitrate > 0 }.maxByOrNull { it.averageBitrate } ?: family.firstOrNull()
    }

    private fun isOpus(stream: AudioStream): Boolean =
        stream.format == MediaFormat.WEBMA_OPUS || stream.format == MediaFormat.OPUS || stream.codec?.contains("opus", ignoreCase = true) == true
}
