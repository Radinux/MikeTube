package app.mikeneko.data

import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryMergeTest {
    private val monday = LocalDate.of(2026, 12, 28)

    @Test fun onlyWhatIsNewSinceTheLastReadComes() {
        val before = listOf("a", "b", "c", "d")
        assertEquals(4, HistoryMerge.fresh(before, null))
        assertEquals(0, HistoryMerge.fresh(before, before))
        assertEquals(2, HistoryMerge.fresh(listOf("x", "y", "a", "b", "c", "d"), before))
        assertEquals(1, HistoryMerge.fresh(listOf("c", "a", "b", "d"), before)) // revue
        assertEquals(1, HistoryMerge.fresh(listOf("x", "a", "b", "c", "d", "old"), before)) // plus vieille : pas nouvelle
        assertEquals(1, HistoryMerge.fresh(listOf("x", "b", "d"), before)) // effacées du compte
        assertEquals(2, HistoryMerge.fresh(listOf("x", "y"), before))
    }

    @Test fun theDaysAreFoundInEveryLanguage() {
        fun day(title: String, lang: String, first: Boolean = false, from: LocalDate = monday) = HistoryMerge.date(title, from, first, Locale.forLanguageTag(lang))
        assertEquals(monday, day("Aujourd'hui", "fr", first = true))
        assertEquals(monday.minusDays(1), day("Hier", "fr"))
        assertEquals(LocalDate.of(2026, 12, 22), day("Mardi", "fr", first = true))
        assertEquals(LocalDate.of(2026, 12, 22), day("Tuesday", "en"))
        assertEquals(LocalDate.of(2026, 12, 21), day("Lundi", "fr", from = LocalDate.of(2026, 12, 22)))
        for ((title, lang) in listOf("19 déc." to "fr", "Dec 19" to "en", "Dec 19, 2026" to "en", "12月19日" to "ja", "19 дек." to "ru", "19 dic" to "es"))
            assertEquals(title, LocalDate.of(2026, 12, 19), day(title, lang))
        assertEquals(LocalDate.of(2026, 11, 29), day("29 nov.", "fr", from = LocalDate.of(2026, 12, 3)))
    }

    private fun card(id: String, part: Int?): String {
        val bar = part?.let { ""","bar":{"thumbnailOverlayProgressBarViewModel":{"startPercent":$it}}""" }.orEmpty()
        return """{"lockupViewModel":{"contentId":"$id","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
            "contentImage":{"badge":{"thumbnailBadgeViewModel":{"text":"10:00"}}$bar},
            "metadata":{"lockupMetadataViewModel":{"title":{"content":"Video $id"}}}}}"""
    }

    @Test fun aHistoryPageIsRead() {
        val root = JSONObject("""{"contents":[
            {"itemSectionRenderer":{"header":{"itemSectionHeaderRenderer":{"title":{"runs":[{"text":"Aujourd'hui"}]}}},"contents":[${card("aaaaaaaaaaa", 40)},${card("bbbbbbbbbbb", null)}]}},
            {"itemSectionRenderer":{"header":{"itemSectionHeaderRenderer":{"title":{"runs":[{"text":"19 déc."}]}}},"contents":[${card("ccccccccccc", 100)},${card("aaaaaaaaaaa", 40)}]}}]}""")
        val days = AccountParser.history(root)
        assertEquals(listOf(2, 2), days.map { it.videos.size })
        assertEquals(mapOf("aaaaaaaaaaa" to 0.4f), days[0].watched)
        val now = monday.atTime(15, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dated = HistoryMerge.dated(days, now, ZoneOffset.UTC, Locale.FRENCH)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc"), dated.map { it.first })
        assertEquals(now, dated[0].third)
        assertTrue(dated.zipWithNext().all { (a, b) -> a.third > b.third })
        assertEquals(LocalDate.of(2026, 12, 19), java.time.Instant.ofEpochMilli(dated[2].third).atZone(ZoneOffset.UTC).toLocalDate())
    }

    @Test fun theTrackingAddressSaysHowFar() {
        val url = HistoryMerge.address("https://s.youtube.com/api/stats/watchtime?docid=x&el=embedded&len=19".toHttpUrl(), "cpn", 12.5, 600.0, from = 2.0)
        assertEquals("detailpage", url.queryParameter("el"))
        assertEquals(listOf("2.000", "12.500", "12.500", "600.000"), listOf("st", "et", "cmt", "len").map(url::queryParameter))
        assertEquals("x", url.queryParameter("docid"))
    }
}
