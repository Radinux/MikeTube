package app.mikeneko.data

import com.atilika.kuromoji.ipadic.Tokenizer
import java.lang.ref.SoftReference

/**
 * La lecture des phrases japonaises (4.0.0, MikeTune) : Kuromoji (dictionnaire IPADIC) découpe la
 * phrase en mots et donne la lecture de chacun selon le contexte (un même kanji se lit de plusieurs
 * façons). Le dictionnaire est chargé à la première phrase (~1 à 2 s, hors de l'écran), et rendu si le
 * téléphone manque de mémoire.
 */
object JapaneseReadings {
    private var tokenizer: SoftReference<Tokenizer>? = null

    @Synchronized
    private fun tokenizer(): Tokenizer = tokenizer?.get() ?: Tokenizer().also { tokenizer = SoftReference(it) }

    /** Les mots de [text], ou null si le dictionnaire n'a pas pu être chargé. */
    fun words(text: String): List<JapaneseWord>? = runCatching {
        tokenizer().tokenize(text).map {
            JapaneseWord(it.surface, it.reading?.takeIf { r -> r != "*" }, it.partOfSpeechLevel1, it.partOfSpeechLevel2)
        }
    }.getOrNull()
}
