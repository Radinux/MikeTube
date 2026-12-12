package app.mikeneko.desktop

import app.mikeneko.R
import app.mikeneko.settings.AppLocale
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopTest {
    /** Les textes d'Android : guillemets échappés, retours à la ligne, guillemets qui entourent tout. */
    @Test fun androidEscapes() {
        assertEquals("Couldn't play", AppLocale.unescape("Couldn\\'t play"))
        assertEquals("a\nb", AppLocale.unescape("a\\nb"))
        assertEquals(" padded ", AppLocale.unescape("\" padded \""))
    }

    /** Le R desktop est généré depuis les strings.xml de l'appli, et les textes s'y retrouvent. */
    @Test fun stringsFromTheApp() {
        assertTrue(AppLocale.string(R.string.queue).isNotBlank())
        assertTrue(AppLocale.plural(R.plurals.track_count, 3, 3).contains("3"))
        assertTrue(AppLocale.string(R.string.playlist_added_to, "Demo").contains("Demo"))
    }

    private fun backup(manifest: JSONObject, data: JSONObject): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.toString().toByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("data.json")); zip.write(data.toString().toByteArray()); zip.closeEntry()
        }
        return out.toByteArray()
    }

    /** Une sauvegarde .mikeneko du téléphone : ses playlists musique et ses Favoris se lisent. */
    @Test fun phoneBackup() {
        val song = JSONObject().put("url", "https://www.youtube.com/watch?v=abcdefghijk").put("title", "Song").put("channel", "Artist").put("duration", 120)
        val data = JSONObject()
            .put("favorites", JSONArray().put(song))
            .put("musicPlaylists", JSONArray().put(JSONObject().put("name", "Mine").put("items", JSONArray().put(song))))
        val read = Library.backupData(backup(JSONObject().put("format", "mikeneko-backup").put("version", 2), data))!!
        val items = Library.videos(read.optJSONArray("favorites"))
        assertEquals("Song", items.single().title)
        assertEquals(120L, items.single().durationSec)
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg", items.single().thumbnail)
        assertNull(Library.backupData(backup(JSONObject().put("format", "other"), data)))
        assertNull(Library.backupData("not a zip".toByteArray()))
    }
}
