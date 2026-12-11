package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeniusLyricsTest {
    private fun page(vararg boxes: String) = "<html><body>" + boxes.joinToString("") {
        """<div data-lyrics-container="true"><div data-exclude-from-selection="true"><span>Title Lyrics</span></div>$it</div>"""
    } + "</body></html>"

    @Test
    fun readsLinesBySectionWithoutHeadersOrNoise() {
        val sections = GeniusLyrics.parseLines(page("[Intro]<br>沈むように<br><a href=\"#\"><span>溶けてゆくように</span></a><br><br>[Verse 1]<br>「さよなら」だけだった"))
        assertEquals(listOf("[Intro]", "[Verse 1]"), sections.map { it.header })
        assertEquals(listOf("沈むように", "溶けてゆくように"), sections[0].lines)
        assertEquals(listOf("「さよなら」だけだった"), sections[1].lines)
    }

    @Test
    fun pairsLineByLineOrSectionBySection() {
        val a = GeniusLyrics.parseLines(page("[A]<br>一<br>二<br>[B]<br>三<br>四"))
        val b = GeniusLyrics.parseLines(page("[A]<br>one<br>two<br>[B]<br>three<br>four"))
        assertEquals(listOf("一" to "one", "二" to "two", "三" to "three", "四" to "four"), GeniusLyrics.pair(a, b))
        // Une partie qui ne colle pas est laissée de côté, les autres restent
        val c = GeniusLyrics.parseLines(page("[A]<br>one<br>two<br>[B]<br>three"))
        assertEquals(listOf("一" to "one", "二" to "two"), GeniusLyrics.pair(a, c))
    }

    @Test
    fun alignsOurLinesOnGeniusLines() {
        val pairs = listOf("沈むように溶けてゆくように" to "Like sinking, like melting", "二人だけの空が広がる夜に" to "On a night when our sky spreads")
        val out = GeniusLyrics.align(listOf("沈むように 溶けてゆくように", "", "二人だけの空が広がる夜に。", "まったく別の行"), pairs)
        assertEquals("Like sinking, like melting", out[0])
        assertNull(out[1])
        assertEquals("On a night when our sky spreads", out[2])
        assertNull(out[3])
    }

    @Test
    fun asianScriptsOnly() {
        assertTrue(GeniusLyrics.asian(listOf("hello", "夜に駆ける")))
        assertTrue(GeniusLyrics.asian(listOf("사랑해")))
        assertFalse(GeniusLyrics.asian(listOf("Bonjour", "Hola")))
    }

    @Test
    fun guestsInYouTubesLanguageAreRemoved() {
        assertEquals("ループザルーム", stripFeat("ループザルーム (avec Hatsune Miku)"))
        assertEquals("Song", stripFeat("Song (with Someone)"))
        assertEquals("Song", stripFeat("Song (feat. Someone)"))
        assertEquals("Avec toi", stripFeat("Avec toi"))
        assertEquals("ループザルーム", GeniusLyrics.bareTitle("ループザルーム (avec Hatsune Miku)"))
    }

    @Test
    fun aSectionSplitDifferentlyIsMatchedAsABlock() {
        // L'original de Genius : 6 lignes ; sa traduction : 4 ; nos paroles : 4 (deux lignes réunies en une)
        val a = listOf(GeniusLyrics.Section("[Chorus]", listOf("くるくるくるくる", "くりかえす、くりかえす", "くりかえす、くりかえす", "ふらふらふらふら", "ふらくたる、ふらくたる", "ふらくたる、ふらくたる")))
        val b = listOf(GeniusLyrics.Section("[Chorus]", listOf("Spinning round", "Round and round", "Dizzy", "Fracturing")), GeniusLyrics.Section("[Outro]", listOf("x")))
        val ours = listOf("くるくるくるくる", "くりかえす、くりかえす、くりかえす、くりかえす", "ふらふらふらふら", "ふらくたる、ふらくたる、ふらくたる、ふらくたる", "", "くるくるくるくる", "くりかえす、くりかえす、くりかえす、くりかえす", "ふらふらふらふら", "ふらくたる、ふらくたる、ふらくたる、ふらくたる")
        val out = GeniusLyrics.align(ours, GeniusLyrics.pair(a, b), GeniusLyrics.blocks(a, b))
        assertEquals(listOf("Spinning round", "Round and round", "Dizzy", "Fracturing", null, "Spinning round", "Round and round", "Dizzy", "Fracturing"), out)
    }

    @Test
    fun aSectionSplitInMoreLinesGetsOneTranslationPerRepetition() {
        // Les paroles de YouTube Music : le même refrain en 10 lignes, « くりかえす » et « ふらくたる » seuls quatre fois
        val a = listOf(GeniusLyrics.Section("[Chorus]", listOf("くるくるくるくる", "くりかえす、くりかえす", "くりかえす、くりかえす", "ふらふらふらふら", "ふらくたる、ふらくたる", "ふらくたる、ふらくたる")))
        val b = listOf(GeniusLyrics.Section("[Chorus]", listOf("Spinning round", "Round and round", "Dizzy", "Fracturing")), GeniusLyrics.Section("[Outro]", listOf("x")))
        val ours = listOf("出口はまだなの?", "くるくるくるくる", "くりかえす", "くりかえす", "くりかえす", "くりかえす", "ふらふらふらふら", "ふらくたる", "ふらくたる", "ふらくたる", "ふらくたる", "♪")
        val out = GeniusLyrics.align(ours, GeniusLyrics.pair(a, b), GeniusLyrics.blocks(a, b))
        assertEquals(listOf(null, "Spinning round", "Round and round", "", "", "", "Dizzy", "Fracturing", "", "", "", null), out)
    }

    @Test
    fun aGeniusLineSplitInOursIsTranslatedOnceNotUnderEachPiece() {
        val pairs = listOf("ふらくたる、ふらくたる、ふらくたる、ふらくたる" to "Dazed and fracturing", "空回るソウト" to "Spinning in vain")
        val out = GeniusLyrics.align(listOf("ふらくたる", "ふらくたる", "ふらくたる", "ふらくたる", "空回るソウト"), pairs)
        assertEquals(listOf("Dazed and fracturing", "", "", "", "Spinning in vain"), out)
    }
}
