package app.mikeneko.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Jumeau Linux : les morceaux du téléphone (MediaStore) n'existent pas ici ; un fichier local reste un fichier. */
object LocalMusic {
    val tracks: StateFlow<List<VideoItem>?> = MutableStateFlow(emptyList())
    fun isLocal(url: String?) = url?.startsWith("file:") == true
    fun fileOf(url: String): File? = android.net.Uri.parse(url).path?.let(::File)
    suspend fun refresh(context: Context) = Unit
    suspend fun delete(context: Context, url: String) = Unit
}
