package app.mikeneko.data

import android.os.Build

/** Un mot japonais : tel qu'écrit, sa lecture en katakana (null : inconnue) et sa nature (IPADIC). */
data class JapaneseWord(val surface: String, val reading: String?, val pos: String, val pos2: String)

/**
 * Les paroles en alphabet latin (4.0.0), sous chaque ligne :
 * - japonais (un morceau dont les paroles ont des kana) : les mots et leur lecture ([JapaneseReadings]),
 *   puis le romaji (Hepburn, [kanaToRomaji]) ; les particules は / へ / を se lisent « wa », « e », « o » ;
 * - les autres écritures (coréen, chinois en pinyin, cyrillique, grec, arabe, hébreu, thaï…) : le
 *   translittérateur d'Android (ICU « Any-Latin », Android 10+).
 * Une ligne déjà en alphabet latin n'a pas de version romanisée (null).
 */
object Romanizer {
    /** Une lettre d'une autre écriture que le latin. */
    fun hasForeignLetters(text: String): Boolean = text.any { Character.isLetter(it) && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }

    /** Ces paroles ont-elles des lignes à romaniser ? */
    fun useful(lines: List<String>): Boolean = lines.any(::hasForeignLetters)

    /** La version romanisée de chaque ligne (null : rien à faire, ou pas possible sur ce téléphone). */
    fun romanize(lines: List<String>): List<String?> {
        val japanese = lines.any { line -> line.any(::isKana) }
        val icu by lazy { if (Build.VERSION.SDK_INT >= 29) runCatching { android.icu.text.Transliterator.getInstance("Any-Latin; NFC") }.getOrNull() else null }
        return lines.map { line ->
            if (!hasForeignLetters(line)) return@map null
            val out = if (japanese && line.any { isKana(it) || isHan(it) }) {
                JapaneseReadings.words(line)?.let(::wordsToRomaji)
            } else {
                icu?.transliterate(line)
            }
            out?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() && it != line.trim() }
        }
    }

    internal fun isKana(c: Char) = c in 'ぁ'..'ゟ' || c in '゠'..'ヿ' || c in 'ㇰ'..'ㇿ'
    private fun isHan(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN

    /** Les mots en romaji, séparés par des espaces ; les terminaisons (auxiliaires, suffixes) collées au mot. */
    internal fun wordsToRomaji(words: List<JapaneseWord>): String {
        val out = StringBuilder()
        // Un っ en fin de mot double la consonne du mot suivant (終わっ + た → owatta)
        var sokuon = false
        for (w in words) {
            val kana = (w.reading ?: w.surface).let { if (sokuon) "ッ$it" else it }
            val glued = sokuon
            sokuon = false
            val text = when {
                w.pos == "記号" || w.surface.none { isKana(it) || isHan(it) } -> punctuation(w.surface)
                w.pos == "助詞" && w.surface == "は" -> "wa"
                w.pos == "助詞" && w.surface == "へ" -> "e"
                w.pos == "助詞" && w.surface == "を" -> "o"
                else -> {
                    if (kana.length > 1 && (kana.last() == 'ッ' || kana.last() == 'っ')) {
                        sokuon = true
                        kanaToRomaji(kana.dropLast(1))
                    } else kanaToRomaji(kana)
                }
            }
            if (text.isBlank()) { out.append(' '); continue }
            val attach = glued || w.pos == "助動詞" || w.pos2 == "接尾" || w.pos2 == "接続助詞" && w.surface in setOf("て", "で", "ば") ||
                (w.pos == "記号" && text.first() in ",.!?)」』")
            if (out.isNotEmpty() && !attach && out.last() != ' ') out.append(' ')
            out.append(text)
        }
        return out.toString()
    }

    private fun punctuation(s: String): String = buildString {
        for (c in s) append(
            when (c) {
                '、' -> ","; '。' -> "."; '！' -> "!"; '？' -> "?"; '・', '　' -> " "; '「', '」', '『', '』' -> "\""
                '（' -> "("; '）' -> ")"; '～', '〜' -> "~"; '…' -> "..."
                else -> c.toString()
            },
        )
    }

    private val DIGRAPHS = mapOf(
        "キャ" to "kya", "キュ" to "kyu", "キョ" to "kyo", "ギャ" to "gya", "ギュ" to "gyu", "ギョ" to "gyo",
        "シャ" to "sha", "シュ" to "shu", "ショ" to "sho", "シェ" to "she", "ジャ" to "ja", "ジュ" to "ju", "ジョ" to "jo", "ジェ" to "je",
        "チャ" to "cha", "チュ" to "chu", "チョ" to "cho", "チェ" to "che", "ニャ" to "nya", "ニュ" to "nyu", "ニョ" to "nyo",
        "ヒャ" to "hya", "ヒュ" to "hyu", "ヒョ" to "hyo", "ビャ" to "bya", "ビュ" to "byu", "ビョ" to "byo",
        "ピャ" to "pya", "ピュ" to "pyu", "ピョ" to "pyo", "ミャ" to "mya", "ミュ" to "myu", "ミョ" to "myo",
        "リャ" to "rya", "リュ" to "ryu", "リョ" to "ryo", "ヂャ" to "ja", "ヂュ" to "ju", "ヂョ" to "jo",
        "ファ" to "fa", "フィ" to "fi", "フェ" to "fe", "フォ" to "fo", "ティ" to "ti", "ディ" to "di", "トゥ" to "tu", "ドゥ" to "du",
        "ウィ" to "wi", "ウェ" to "we", "ウォ" to "wo", "ヴァ" to "va", "ヴィ" to "vi", "ヴェ" to "ve", "ヴォ" to "vo", "ツァ" to "tsa",
    )
    private val SINGLES: Map<Char, String> = run {
        val kana = "アイウエオカキクケコガギグゲゴサシスセソザジズゼゾタチツテトダヂヅデドナニヌネノハヒフヘホバビブベボパピプペポマミムメモヤユヨラリルレロワヰヱヲンヴァィゥェォャュョヮ"
        val roman = listOf(
            "a", "i", "u", "e", "o", "ka", "ki", "ku", "ke", "ko", "ga", "gi", "gu", "ge", "go", "sa", "shi", "su", "se", "so",
            "za", "ji", "zu", "ze", "zo", "ta", "chi", "tsu", "te", "to", "da", "ji", "zu", "de", "do", "na", "ni", "nu", "ne", "no",
            "ha", "hi", "fu", "he", "ho", "ba", "bi", "bu", "be", "bo", "pa", "pi", "pu", "pe", "po", "ma", "mi", "mu", "me", "mo",
            "ya", "yu", "yo", "ra", "ri", "ru", "re", "ro", "wa", "i", "e", "o", "n", "vu", "a", "i", "u", "e", "o", "ya", "yu", "yo", "wa",
        )
        kana.toList().zip(roman).toMap()
    }

    /** Hiragana ou katakana → romaji (Hepburn) : っ double la consonne qui suit, ー allonge la voyelle. */
    fun kanaToRomaji(text: String): String {
        // Les hiragana en katakana (même ordre, décalés de 0x60)
        val k = text.map { if (it in 'ぁ'..'ゖ') it + 0x60 else it }.joinToString("")
        val out = StringBuilder()
        var double = false
        var i = 0
        while (i < k.length) {
            val c = k[i]
            if (c == 'ッ') { double = true; i++; continue }
            val pair = if (i + 1 < k.length) DIGRAPHS[k.substring(i, i + 2)] else null
            var piece = pair ?: SINGLES[c]
            if (piece == null) {
                piece = if (c == 'ー') out.lastOrNull { it in "aeiou" }?.toString() ?: "" else c.toString()
            }
            if (double && piece.isNotEmpty() && piece[0] !in "aeioun") out.append(if (piece.startsWith("ch")) 't' else piece[0])
            double = false
            out.append(piece)
            i += if (pair != null) 2 else 1
        }
        return out.toString()
    }
}
