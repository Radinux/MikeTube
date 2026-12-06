package app.mikeneko.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import app.mikeneko.R
import app.mikeneko.player.ChunkedDataSource
import app.mikeneko.player.MediaSources
import app.mikeneko.settings.AppLocale
import app.mikeneko.settings.AppSettings
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * Les téléchargements de MikeTune (4.1.0), sans yt-dlp, Python ni ffmpeg (~47 Mo de moins dans l'APK) :
 * le son du morceau tel que YouTube le donne (adresse trouvée par NewPipe, lue par morceaux comme dans
 * le lecteur), sans conversion, en Opus (fichier .opus) ou en AAC (fichier .m4a). MediaExtractor en sort
 * les paquets, [OggOpusWriter] / [M4aWriter] les rangent dans le fichier avec le titre, l'artiste,
 * l'album, la pochette de YouTube Music et les paroles (4.1.0). SponsorBlock : les paquets des passages coupés sont sautés.
 * Plus de MP3 ni de FLAC (Android ne sait pas encoder le MP3, et le FLAC d'un son de YouTube n'était
 * qu'une copie plus lourde). Mêmes noms que les téléchargements de MikeTube (écran commun).
 */
object Downloads {
    enum class Format(val label: String, val audio: Boolean) {
        OPUS("Opus", true), M4A("M4A", true)
    }

    /** Le format choisi en ouvrant l'écran : l'Opus, le meilleur son de YouTube. */
    val DEFAULT_FORMAT = Format.OPUS

    enum class Status { EN_ATTENTE, EN_COURS, TERMINE, ERREUR }

    data class Task(
        val id: String,
        val url: String,
        val format: Format,
        val progress: Float = 0f,
        val eta: Long = -1,
        val status: Status = Status.EN_ATTENTE,
        val file: File? = null,
        val error: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()
    private val jobs = ConcurrentHashMap<String, Job>()

    /** Rien à installer (c'était yt-dlp avant 4.1.0). */
    @Suppress("UNUSED_PARAMETER")
    fun prepare(context: Context) = Unit

    fun enqueue(context: Context, url: String, format: Format, cutSponsors: Boolean) {
        val task = Task(UUID.randomUUID().toString(), url, format)
        _tasks.update { listOf(task) + it }
        val app = context.applicationContext
        jobs[task.id] = scope.launch {
            val work = File(DownloadFolder.staging(app), task.id).apply { mkdirs() }
            try {
                change(task.id) { it.copy(status = Status.EN_COURS) }
                val file = download(app, task, cutSponsors, work)
                val published = DownloadFolder.publish(app, file, audio = true)
                change(task.id) { it.copy(status = Status.TERMINE, progress = 1f, file = published) }
                // Il apparaît tout de suite dans « Téléchargés » de la Musique
                runCatching { LocalMusic.refresh(app) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("Mikeneko", "Téléchargement raté (${task.url})", e)
                change(task.id) { it.copy(status = Status.ERREUR, error = describe(e)) }
            } finally {
                work.deleteRecursively()
                jobs.remove(task.id)
            }
        }
    }

    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        _tasks.update { list -> list.filterNot { it.id == id } }
    }

    private suspend fun download(context: Context, task: Task, cutSponsors: Boolean, work: File): File {
        val info = YouTubeRepository.stream(task.url)
        if (MediaSources.isLive(info)) error(AppLocale.string(R.string.no_playable_stream))
        val stream = MediaSources.fileAudio(info, opus = task.format == Format.OPUS)
            ?: error(AppLocale.string(R.string.no_playable_stream))
        // 1. Le son, tel quel (90 % de la barre)
        val raw = File(work, "son")
        fetch(stream.content, raw, stream.itagItem?.contentLength ?: -1L) { done ->
            change(task.id) { it.copy(progress = done * 0.9f) }
        }
        // 2. Les infos du morceau, sa pochette, les passages à couper
        val tags = tagsOf(info)
        val videoId = videoIdOf(info.url)
        val skip = AppSettings.skipCategories.value
        val cuts = if (cutSponsors && skip.isNotEmpty() && videoId != null) {
            SponsorBlock.segments(videoId).filter { it.category in skip }.map { it.startMs * 1000 until it.endMs * 1000 }
        } else emptyList()
        // 3. Rangé dans son fichier, paquet par paquet
        return remux(raw, File(work, fileName(tags)), tags, cuts) { done ->
            change(task.id) { it.copy(progress = 0.9f + done * 0.1f) }
        }
    }

    /** Lit [url] dans [target], par morceaux de 2 Mo (YouTube ralentit les lectures d'un seul tenant). */
    private suspend fun fetch(url: String, target: File, expected: Long, progress: (Float) -> Unit) {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(NewPipeDownloader.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)
        val source = ChunkedDataSource.Factory(http).createDataSource()
        try {
            val opened = source.open(DataSpec(Uri.parse(url)))
            val total = if (opened != C.LENGTH_UNSET.toLong()) opened else expected
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            var shown = -1
            target.outputStream().buffered().use { out ->
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val n = source.read(buffer, 0, buffer.size)
                    if (n == C.RESULT_END_OF_INPUT) break
                    out.write(buffer, 0, n)
                    done += n
                    if (total > 0) {
                        val step = (done * 100 / total).toInt()
                        if (step != shown) { shown = step; progress(step / 100f) }
                    }
                }
            }
            check(done > 0) { "vide" }
        } finally {
            runCatching { source.close() }
        }
    }

    /** Recopie les paquets de [raw] (WebM Opus ou MP4 AAC de YouTube) dans [target] (.opus ou .m4a). */
    private suspend fun remux(raw: File, target: File, tags: AudioTags, cuts: List<LongRange>, progress: (Float) -> Unit): File {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(raw.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error(AppLocale.string(R.string.no_playable_stream))
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else -1L
            fun csd(): ByteArray? = format.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } }
            val opus = mime == MediaFormat.MIMETYPE_AUDIO_OPUS
            check(opus || mime == MediaFormat.MIMETYPE_AUDIO_AAC) { "format inattendu : $mime" }
            val file = File(target.parentFile, target.name + if (opus) ".opus" else ".m4a")
            val m4a = if (opus) null else M4aWriter(file, rate, channels, csd() ?: error("config AAC absente"))
            val ogg = if (opus) {
                val head = csd()?.takeIf { it.size >= 19 && String(it, 0, 8, Charsets.US_ASCII) == "OpusHead" }
                OggOpusWriter(file, head ?: OggOpusWriter.opusHead(channels, rate), tags)
            } else null
            val buffer = ByteBuffer.allocate(if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxOf(format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), 64 * 1024) else 256 * 1024)
            var bytes = ByteArray(buffer.capacity())
            var shown = -1
            while (true) {
                kotlin.coroutines.coroutineContext.ensureActive()
                buffer.clear()
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) break
                val time = extractor.sampleTime
                if (cuts.none { time in it }) {
                    if (bytes.size < n) bytes = ByteArray(n)
                    buffer.get(bytes, 0, n)
                    if (ogg != null) ogg.write(bytes, n) else m4a!!.write(bytes, n)
                }
                if (durationUs > 0) {
                    val step = (time * 20 / durationUs).toInt()
                    if (step != shown) { shown = step; progress(step / 20f) }
                }
                extractor.advance()
            }
            if (ogg != null) ogg.finish() else m4a!!.finish(tags)
            return file
        } finally {
            extractor.release()
        }
    }

    /**
     * Le titre, l'artiste et l'album du morceau d'après YouTube Music (le même morceau, trouvé par son
     * titre), sinon ceux de la vidéo (chaîne sans « - Topic » ni « VEVO ») ; la pochette de son album.
     */
    private suspend fun tagsOf(info: StreamInfo): AudioTags {
        val id = videoIdOf(info.url)
        val artist = cleanArtist(info.uploaderName.orEmpty())
        val song = runCatching { YTMusic.songs("${info.name} $artist") }.getOrNull()
            ?.firstOrNull { id != null && videoIdOf(it.url) == id }
        val coverUrl = song?.let { AlbumArt.urlOf(it) } ?: info.thumbnails.maxByOrNull { it.height }?.url
        val cover = coverUrl?.let { runCatching { coverJpeg(it) }.getOrNull() }
        val title = song?.title?.ifBlank { null } ?: info.name
        val shownArtist = song?.channel?.ifBlank { null } ?: artist
        // Les paroles dans le fichier (4.1.0) : celles que montre le lecteur, synchronisées si possible
        val lyrics = runCatching { LyricsRepository.find(SongGuess(shownArtist, title), info.duration, id) }.getOrNull()
        return AudioTags(
            title = title,
            artist = shownArtist,
            album = song?.album,
            cover = cover?.first,
            coverWidth = cover?.second ?: 0,
            coverHeight = cover?.second ?: 0,
            lyrics = lyrics?.toLrc(),
        )
    }

    /** La pochette en JPEG carré (au plus 1000 px), recadrée au centre si c'est une vignette de vidéo. */
    private fun coverJpeg(url: String): Pair<ByteArray, Int>? {
        val bytes = NewPipeDownloader.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body!!.bytes()
        }
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val side = minOf(image.width, image.height)
        val square = Bitmap.createBitmap(image, (image.width - side) / 2, (image.height - side) / 2, side, side)
        val size = minOf(side, 1000)
        val scaled = if (size == side) square else Bitmap.createScaledBitmap(square, size, size, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray() to size
    }

    /** « Artiste - Titre », sans les caractères interdits dans un nom de fichier. */
    private fun fileName(tags: AudioTags): String {
        val name = listOf(tags.artist, tags.title).filter { it.isNotBlank() }.joinToString(" - ")
        return name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimEnd('.').take(120).ifBlank { "MikeTune" }
    }

    /** Une erreur lisible : son message, ou son genre ; et la cause s'il y en a une. */
    private fun describe(e: Throwable): String = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }
        .take(2)
        .joinToString(" ← ") { t -> t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName }

    private fun change(id: String, block: (Task) -> Task) {
        _tasks.update { list -> list.map { if (it.id == id) block(it) else it } }
    }
}
