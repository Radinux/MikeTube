package app.mikeneko.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.mikeneko.data.Music
import app.mikeneko.data.VideoItem
import app.mikeneko.data.folded
import app.mikeneko.data.videoIdOf
import java.util.concurrent.ConcurrentHashMap

/**
 * La voix et la recherche de la voiture (4.4.9, MikeTune) : « mets … sur MikeTune ». Dans l'ordre : une de ses
 * playlists à ce nom, un morceau de sa bibliothèque (titre, et artiste s'il est dit), sinon la recherche de YouTube
 * Music (le premier morceau et son mix). Rien de précis (« mets de la musique ») : ce qui jouait reprend, sinon
 * les Favoris en aléatoire.
 */
object VoiceSearch {
    /** Un morceau trouvé par la recherche de la voiture : `recherche:<identifiant de la vidéo>`. */
    private const val PREFIX = "recherche:"
    private val found = ConcurrentHashMap<String, VideoItem>()

    fun isSearchId(id: String) = id.startsWith(PREFIX)

    suspend fun play(context: Context, query: String) {
        val wanted = folded(query)
        val playlists = MediaLibraryTree.playlists(context)
        if (wanted.isEmpty()) {
            if (PlayerHolder.queue.value.isNotEmpty()) {
                if (!PlayerHolder.isPlaying.value) PlayerHolder.togglePlay()
                return
            }
            val favorites = playlists.first().third
            if (favorites.isEmpty()) return
            PlayerHolder.setShuffle(true)
            PlayerHolder.playQueue(context, favorites, favorites.indices.random())
            return
        }
        playlists.firstOrNull { folded(it.second) == wanted && it.third.isNotEmpty() }?.let { (_, _, items) ->
            PlayerHolder.playQueue(context, items, 0)
            return
        }
        libraryTracks(playlists).firstOrNull { matches(it, wanted) }?.let {
            PlayerHolder.startMix(context, it)
            return
        }
        val song = Music.songs(query).firstOrNull() ?: return
        PlayerHolder.startMix(context, song)
    }

    /** Un morceau choisi dans les résultats de la recherche de la voiture : lui, puis son mix. */
    suspend fun playFound(context: Context, mediaId: String) {
        val item = found[mediaId] ?: return
        PlayerHolder.startMix(context, item)
    }

    /** Les résultats pour l'écran de la voiture : ses playlists à ce nom, ses morceaux, puis ceux de YouTube Music. */
    suspend fun results(context: Context, query: String): List<MediaItem> {
        val wanted = folded(query)
        if (wanted.isEmpty()) return emptyList()
        val playlists = MediaLibraryTree.playlists(context)
        val mine = playlists.filter { folded(it.second).contains(wanted) }
            .mapNotNull { (id, _, _) -> MediaLibraryTree.item(context, "pl:$id") }
        val tracks = (libraryTracks(playlists).filter { matches(it, wanted) || folded(it.title).contains(wanted) }.take(MAX_LIBRARY) +
            runCatching { Music.songs(query) }.getOrDefault(emptyList()).take(MAX_SEARCH))
            .distinctBy { videoIdOf(it.url) ?: it.url }
        return mine + tracks.map { trackItem(context, it) }
    }

    private fun trackItem(context: Context, track: VideoItem): MediaItem {
        val id = PREFIX + (videoIdOf(track.url) ?: track.url)
        found[id] = track
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.channel)
                    .setArtworkUri(ArtworkProvider.uriFor(context.packageName, track.thumbnail))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build(),
            )
            .build()
    }

    private fun libraryTracks(playlists: List<Triple<String, String, List<VideoItem>>>): List<VideoItem> =
        playlists.flatMap { it.third }.distinctBy { videoIdOf(it.url) ?: it.url }

    /** Le titre dit en entier (un titre de 3 lettres au moins), et l'artiste s'il y a autre chose que le titre. */
    internal fun matches(track: VideoItem, wanted: String): Boolean {
        val title = folded(track.title)
        if (title.length < 3 || !wanted.contains(title)) return false
        val rest = wanted.replace(title, "")
        return rest.isEmpty() || folded(track.channel).let { it.isNotEmpty() && (rest.contains(it) || it.contains(rest)) }
    }

    private const val MAX_LIBRARY = 10
    private const val MAX_SEARCH = 15
}
