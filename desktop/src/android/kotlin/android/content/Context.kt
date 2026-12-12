package android.content

import android.content.pm.PackageManager
import android.content.res.Resources
import app.mikeneko.desktop.Desktop
import java.io.File

/**
 * Le Context d'Android, pour Linux : ce que les fichiers de l'appli en utilisent. Les préférences deviennent des
 * fichiers JSON ([DesktopPreferences]), les dossiers ceux de MikeTune (~/.local/share, ~/.cache).
 */
open class Context {
    open val applicationContext: Context get() = this
    open val packageName: String get() = "app.mikeneko"
    open val filesDir: File get() = Desktop.dataDir
    open val cacheDir: File get() = Desktop.cacheDir
    open val resources: Resources get() = Resources
    open val contentResolver: ContentResolver get() = ContentResolver
    open val packageManager: PackageManager get() = PackageManager

    open fun getString(id: Int, vararg args: Any): String = app.mikeneko.settings.AppLocale.string(id, *args)
    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences = DesktopPreferences.get(name)
    open fun deleteSharedPreferences(name: String): Boolean = DesktopPreferences.delete(name)
    open fun getExternalFilesDir(type: String?): File? = File(Desktop.dataDir, type ?: "files").apply { mkdirs() }
    open fun getSystemService(name: String): Any? = null
    @Suppress("UNCHECKED_CAST")
    open fun <T> getSystemService(cls: Class<T>): T = when (cls) {
        android.net.ConnectivityManager::class.java -> android.net.ConnectivityManager.instance
        ClipboardManager::class.java -> ClipboardManager()
        else -> error("Pas de service ${cls.simpleName} sur Linux")
    } as T
    open fun startActivity(intent: Intent) = Desktop.open(intent)
    open fun checkSelfPermission(permission: String): Int = PackageManager.PERMISSION_GRANTED

    companion object {
        const val MODE_PRIVATE = 0
        const val CONNECTIVITY_SERVICE = "connectivity"
        const val AUDIO_SERVICE = "audio"
        const val CLIPBOARD_SERVICE = "clipboard"
        const val NOTIFICATION_SERVICE = "notification"
    }
}

open class ContextWrapper(val baseContext: Context) : Context()

/** Le seul Context de l'appli sur Linux. */
object DesktopContext : Context()

object ContentResolver {
    /** Seul le nom d'un fichier est demandé (OpenableColumns.DISPLAY_NAME). */
    fun query(uri: android.net.Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor? =
        uri.file()?.let { Cursor(listOf(it.name)) }

    fun openInputStream(uri: android.net.Uri): java.io.InputStream? = uri.file()?.inputStream()
    fun openOutputStream(uri: android.net.Uri, mode: String = "w"): java.io.OutputStream? = uri.file()?.outputStream()
    fun getType(uri: android.net.Uri): String? = null
}

class Cursor(private val values: List<String>) : java.io.Closeable {
    fun moveToFirst() = values.isNotEmpty()
    fun getString(index: Int): String? = values.getOrNull(index)
    fun getColumnIndex(name: String) = 0
    override fun close() = Unit
}

class ClipData private constructor(val text: CharSequence) {
    companion object {
        fun newPlainText(label: CharSequence?, text: CharSequence) = ClipData(text)
    }
}

class ClipboardManager {
    fun setPrimaryClip(clip: ClipData) {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(clip.text.toString()), null)
    }
}

abstract class BroadcastReceiver {
    abstract fun onReceive(context: Context, intent: Intent)
}
