package app.mikeneko.player

import app.mikeneko.data.MusicCollection
import app.mikeneko.data.VideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Jumeau Linux : pas encore de téléchargement de playlists (les cercles restent vides). */
class PlaylistDownloads private constructor(@Suppress("unused") private val audioOnly: Boolean) {
    val playlists: StateFlow<Set<String>> = MutableStateFlow(emptySet())
    val saved: StateFlow<Set<String>> = MutableStateFlow(emptySet())
    val current: StateFlow<String?> = MutableStateFlow(null)
    val progress: StateFlow<Float> = MutableStateFlow(0f)
    val albumTracks: StateFlow<Map<String, List<VideoItem>>> = MutableStateFlow(emptyMap())
    val unavailable: StateFlow<Set<String>> = MutableStateFlow(emptySet())
    val working: StateFlow<Boolean> = MutableStateFlow(false)
    val busy: Boolean get() = false

    fun setAlbumDownloaded(album: MusicCollection, tracks: List<VideoItem>, on: Boolean) = Unit
    fun refreshAlbum(album: MusicCollection, tracks: List<VideoItem>) = Unit
    fun setDownloaded(id: String, on: Boolean) = Unit

    companion object {
        private const val ALBUM = "album:"
        fun albumId(url: String) = ALBUM + url
        val music = PlaylistDownloads(audioOnly = true)
        val videos = PlaylistDownloads(audioOnly = false)
    }
}
