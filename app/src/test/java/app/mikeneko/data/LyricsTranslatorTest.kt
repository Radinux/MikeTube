package app.mikeneko.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTranslatorTest {
    @Test fun joinsTheTranslatedPiecesAndReadsTheLanguage() {
        val json = JSONArray("""[[["Quinze ans plus tard, l'attente est terminée\n","十五年後、待ち時間は終わった\n",null,null,3],
            ["Il est impossible de laisser la terre derrière soi","それは大地を残すことは無理",null,null,3]],null,"ja",null,null,null,1]""")
        val (text, source) = LyricsTranslator.parse(json)
        assertEquals("Quinze ans plus tard, l'attente est terminée\nIl est impossible de laisser la terre derrière soi", text)
        assertEquals("ja", source)
    }

    @Test fun sameLanguageIgnoresTheRegion() {
        assertTrue(LyricsTranslator.Translation(emptyList(), "fr").sameLanguage("fr"))
        assertTrue(LyricsTranslator.Translation(emptyList(), "en-US").sameLanguage("en"))
        assertFalse(LyricsTranslator.Translation(emptyList(), "ja").sameLanguage("fr"))
        assertFalse(LyricsTranslator.Translation(emptyList(), null).sameLanguage("fr"))
    }
}
