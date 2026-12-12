package app.mikeneko.data

import android.content.Context
import app.mikeneko.R

/** Jumeau Linux : pas d'écoute au micro pour reconnaître un morceau (pour l'instant) ; la playlist reste la même. */
object SongListener {
    sealed interface Outcome {
        data class Found(val song: RecognizedSong) : Outcome
        data object NotFound : Outcome
        data object Failed : Outcome
    }

    suspend fun listen(onProgress: (Float) -> Unit): Outcome = Outcome.Failed
}

object FoundSongs {
    private const val PREFS = "morceaux_trouves"
    private const val KEY = "playlist"

    fun add(context: Context, item: VideoItem): Pair<String, Boolean> {
        val lists = Playlists.get(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val name = context.getString(R.string.found_songs)
        val id = prefs.getString(KEY, null)?.takeIf { lists.get(it) != null }
            ?: lists.items.value.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
            ?: lists.create(name).id
        prefs.edit().putString(KEY, id).apply()
        return id to lists.add(id, item)
    }

    fun name(context: Context): String = context.getString(R.string.found_songs)
}
