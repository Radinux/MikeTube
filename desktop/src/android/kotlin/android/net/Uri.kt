package android.net

import java.io.File

/** Une adresse : un fichier local (file://) ou un lien. */
class Uri private constructor(private val text: String) {
    override fun toString() = text
    override fun equals(other: Any?) = other is Uri && other.text == text
    override fun hashCode() = text.hashCode()
    val scheme: String? get() = text.substringBefore(":", "").ifEmpty { null }
    val host: String? get() = runCatching { java.net.URI(text).host }.getOrNull()
    val path: String? get() = runCatching { java.net.URI(text).path }.getOrNull()
    val lastPathSegment: String? get() = path?.trimEnd('/')?.substringAfterLast('/')
    fun getQueryParameter(key: String): String? = runCatching { java.net.URI(text).rawQuery }.getOrNull()
        ?.split('&')?.map { it.split('=', limit = 2) }?.firstOrNull { it[0] == key }?.getOrNull(1)?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
    fun file(): File? = if (scheme == "file") File(java.net.URI(text)) else if (scheme == null) File(text) else null

    companion object {
        @JvmField val EMPTY = Uri("")
        fun parse(text: String) = Uri(text)
        fun fromFile(file: File) = Uri(file.toURI().toString())
        fun encode(s: String): String = java.net.URLEncoder.encode(s, Charsets.UTF_8)
    }
}
