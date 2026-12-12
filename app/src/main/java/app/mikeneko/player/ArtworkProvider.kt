package app.mikeneko.player

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.mikeneko.data.NewPipeDownloader
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import okhttp3.Request

/**
 * Les pochettes pour l'écran de la voiture (4.4.8, MikeTune) : il ne lit que des adresses `content://`, pas les
 * images d'internet. `content://<appli>.pochettes/?u=<adresse>` : l'image téléchargée une fois (seulement celles
 * des serveurs d'images de YouTube), gardée dans le cache de l'appli.
 */
class ArtworkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val url = uri.getQueryParameter("u") ?: throw FileNotFoundException()
        val host = Uri.parse(url).host.orEmpty()
        if (!url.startsWith("https://") || HOSTS.none { host == it || host.endsWith(".$it") }) throw FileNotFoundException()
        val dir = File(context!!.cacheDir, "pochettes_voiture").apply { mkdirs() }
        val file = File(dir, sha(url))
        if (!file.exists()) {
            val part = File(dir, file.name + ".part")
            NewPipeDownloader.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw FileNotFoundException()
                part.outputStream().use { out -> response.body!!.byteStream().copyTo(out) }
            }
            part.renameTo(file)
            trim(dir)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private val HOSTS = listOf("googleusercontent.com", "ytimg.com", "ggpht.com")
        private const val MAX_FILES = 400

        /** L'adresse `content://` d'une pochette, pour la voiture. */
        fun uriFor(packageName: String, url: String?): Uri? =
            url?.takeIf { it.startsWith("https://") }?.let { Uri.Builder().scheme("content").authority("$packageName.pochettes").appendQueryParameter("u", it).build() }

        private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

        /** Au-delà de [MAX_FILES] pochettes, les plus anciennes partent. */
        private fun trim(dir: File) {
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return
            if (files.size <= MAX_FILES) return
            files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
        }
    }
}
