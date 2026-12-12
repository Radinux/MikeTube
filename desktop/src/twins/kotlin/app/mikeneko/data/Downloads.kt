package app.mikeneko.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Jumeau Linux : le téléchargement de morceaux en fichiers n'est pas encore là. */
object Downloads {
    enum class Format(val label: String, val audio: Boolean) {
        OPUS("Opus", true),
        M4A("M4A", true),
    }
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
    val tasks: StateFlow<List<Task>> = MutableStateFlow(emptyList())
    fun prepare(context: Context) = Unit
    fun enqueue(context: Context, url: String, format: Format, cutSponsors: Boolean) = Unit
    fun cancel(id: String) = Unit
}
