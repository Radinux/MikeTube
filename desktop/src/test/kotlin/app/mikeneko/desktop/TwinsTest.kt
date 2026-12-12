package app.mikeneko.desktop

import android.content.DesktopContext
import android.content.DesktopPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.mikeneko.R
import app.mikeneko.settings.AppLocale
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les jumeaux Linux des outils Android dont l'appli se sert : mêmes réponses que sur le téléphone. */
class TwinsTest {
    /** Les textes d'Android : apostrophes échappées, retours à la ligne, guillemets qui entourent tout. */
    @Test fun androidEscapes() {
        assertEquals("Couldn't play", AppLocale.unescape("Couldn\\'t play"))
        assertEquals("a\nb", AppLocale.unescape("a\\nb"))
        assertEquals(" padded ", AppLocale.unescape("\" padded \""))
    }

    /** R est généré depuis les ressources de l'appli : les textes, les pluriels et le nom de l'appli s'y retrouvent. */
    @Test fun stringsFromTheApp() {
        assertTrue(AppLocale.string(R.string.queue).isNotBlank())
        assertTrue(AppLocale.plural(R.plurals.track_count, 3, 3).contains("3"))
        assertEquals("MikeTune", DesktopContext.getString(R.string.app_name))
    }

    /** Les réglages survivent à une relecture du fichier (comme les SharedPreferences). */
    @Test fun preferencesArePersisted() {
        val prefs = DesktopContext.getSharedPreferences("test_jumeaux", 0)
        prefs.edit().putString("texte", "chat").putInt("nombre", 7).putBoolean("vrai", true).putStringSet("ensemble", setOf("a", "b")).apply()
        DesktopPreferences.flush()
        assertEquals("chat", prefs.getString("texte", null))
        assertEquals(7, prefs.getInt("nombre", 0))
        assertTrue(prefs.getBoolean("vrai", false))
        assertEquals(setOf("a", "b"), prefs.getStringSet("ensemble", null))
    }

    /** Les conversions HSV d'Android (couleur des pochettes, du thème) : aller-retour fidèle. */
    @Test fun hsvRoundTrip() {
        for (color in listOf(0xFFE07A30.toInt(), 0xFF2B1A12.toInt(), 0xFF336699.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt())) {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(color, hsv)
            assertEquals(Integer.toHexString(color), Integer.toHexString(android.graphics.Color.HSVToColor(hsv)))
        }
    }

    /** Une image s'encode, se relit, et la réduction (inSampleSize) divise ses côtés. */
    @Test fun bitmapsDecodeAndScale() {
        val source = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().also { source.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        assertEquals(64, bounds.outWidth)
        assertEquals(32, bounds.outHeight)
        val half = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })!!
        assertEquals(32, half.width)
        assertEquals(16, half.height)
    }

    /** Les sauvegardes XML passent par android.util.Xml (kXML) : écrit puis relu. */
    @Test fun xmlRoundTrip() {
        val out = java.io.StringWriter()
        android.util.Xml.newSerializer().apply {
            setOutput(out)
            startDocument("UTF-8", true)
            startTag(null, "playlist").attribute(null, "nom", "Démo").text("chat").endTag(null, "playlist")
            endDocument()
        }
        val parser = android.util.Xml.newPullParser().apply { setInput(java.io.StringReader(out.toString())) }
        while (parser.next() != org.xmlpull.v1.XmlPullParser.START_TAG) Unit
        assertEquals("Démo", parser.getAttributeValue(null, "nom"))
        assertEquals("chat", parser.nextText())
    }
}
