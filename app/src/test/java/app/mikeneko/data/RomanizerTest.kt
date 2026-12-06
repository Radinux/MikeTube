package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RomanizerTest {
    @Test fun kanaToHepburn() {
        assertEquals("kokoro", Romanizer.kanaToRomaji("こころ"))
        assertEquals("kitto", Romanizer.kanaToRomaji("きっと"))
        assertEquals("matcha", Romanizer.kanaToRomaji("マッチャ"))
        assertEquals("toukyou", Romanizer.kanaToRomaji("トウキョウ"))
        assertEquals("suupaa", Romanizer.kanaToRomaji("スーパー"))
        assertEquals("shinjitsu", Romanizer.kanaToRomaji("シンジツ"))
        assertEquals("fantajii", Romanizer.kanaToRomaji("ファンタジー"))
    }

    @Test fun japaneseLineWithKanjiReadsWordsAndParticles() {
        val words = JapaneseReadings.words("君の名は、東京へ行く")!!
        assertEquals("kimi no na wa, toukyou e iku", Romanizer.wordsToRomaji(words))
    }

    @Test fun verbEndingsStickToTheirWord() {
        val words = JapaneseReadings.words("忘れないで")!!
        assertEquals("wasurenaide", Romanizer.wordsToRomaji(words))
    }

    @Test fun latinLinesAreLeftAlone() {
        assertFalse(Romanizer.hasForeignLetters("Let go and beg for freedom"))
        assertTrue(Romanizer.hasForeignLetters("사랑해"))
        assertTrue(Romanizer.hasForeignLetters("愛してる"))
    }
}
