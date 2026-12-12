package app.mikeneko.player

import android.content.Context
import app.mikeneko.settings.AudioQuality

/** Jumeau Linux : pas encore de cache hors ligne (rien n'est gardé, rien à vider). */
object OfflineCache {
    enum class Store(val dir: String, val prefs: String, val maxBytes: Long, val persistent: Boolean, val audioOnly: Boolean) {
        Music("musique", "cache_musique", 0, false, true),
        Videos("videos", "cache_videos", 0, false, false),
        SavedMusic("musique_gardee", "gardes_musique", 0, true, true),
        SavedVideos("videos_gardees", "gardes_videos", 0, true, false),
    }
    data class Entry(
        val videoId: String,
        val url: String,
        val title: String,
        val channel: String,
        val thumbnail: String?,
        val audioKey: String,
        val videoKey: String?,
        val height: Int,
        val store: Store = Store.Music,
        val quality: AudioQuality = AudioQuality.High,
    )
    fun entry(context: Context, store: Store, videoId: String): Entry? = null
    fun ids(context: Context, store: Store): Set<String> = emptySet()
    fun size(context: Context, store: Store): Long = 0L
    fun clear(context: Context) = Unit
}
