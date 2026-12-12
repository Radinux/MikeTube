package android.text.format

object Formatter {
    fun formatShortFileSize(context: android.content.Context?, bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f Go".format(bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%.0f Mo".format(bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> "%.0f ko".format(bytes / (1L shl 10).toDouble())
        else -> "$bytes o"
    }
    fun formatFileSize(context: android.content.Context?, bytes: Long) = formatShortFileSize(context, bytes)
}
