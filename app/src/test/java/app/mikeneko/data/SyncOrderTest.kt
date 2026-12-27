package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncOrderTest {
    private fun l(keys: String) = keys.map { it.toString() }
    private fun target(local: String, remote: String, base: String?, fresh: String = "") =
        SyncOrder.target(l(local), l(remote), base?.let(::l), l(fresh).toSet()).joinToString("")

    @Test fun aSongAddedHereGoesOnTopThere() {
        assertEquals("xabc", target("xabc", "abc", "abc"))
        assertEquals(listOf(SyncOrder.Move("x", "a")), SyncOrder.moves(l("abcx"), l("xabc")))
    }

    @Test fun songsAddedThereComeOnTopTheLatestFirst() {
        assertEquals("yxabc", target("abc", "abcxy", "abc", "xy"))
        assertEquals("yxabc", target("abc", "yxabc", "abc", "xy")) // déjà mis en tête par un autre appareil
    }

    @Test fun theSideThatChangedWins() {
        assertEquals("cab", target("cab", "abc", "abc"))
        assertEquals("cab", target("abc", "cab", "abc"))
        assertEquals("cab", target("cab", "bca", "abc"))
        assertEquals("cab", target("cab", "abc", null))
    }

    @Test fun whatOneSideLacksKeepsItsNeighbour() {
        assertEquals(l("caxby"), SyncOrder.merge(l("cab"), l("axbyc")))
        assertEquals(l("ab"), SyncOrder.merge(l(""), l("ab")))
        assertFalse(SyncOrder.changed(l("xac"), l("abc")))
    }

    @Test fun movesLeadToTheWantedOrder() {
        listOf("abcdef" to "fabcde", "abcdef" to "fedcba", "abcdef" to "bcdefa", "abcdef" to "acbedf", "a" to "a", "" to "").forEach { (now, wanted) ->
            assertEquals(l(wanted), SyncOrder.moved(l(now), SyncOrder.moves(l(now), l(wanted))))
        }
        assertEquals(1, SyncOrder.moves(l("abcdef"), l("fabcde")).size)
        assertTrue(SyncOrder.moves(l("abc"), l("abc")).isEmpty())
    }

    @Test fun readsThePlacesOfAPlaylist() {
        val music = org.json.JSONObject("""{"a":[{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"v1","playlistSetVideoId":"P1"}}}]}""")
        val web = org.json.JSONObject("""{"a":[{"playlistVideoRenderer":{"videoId":"v2","setVideoId":"P2"}},{"lockupViewModel":{"contentId":"v3","menu":{"x":[{"setVideoId":"P3"}]}}}]}""")
        assertEquals(mapOf("v1" to "P1"), AccountParser.places(music))
        assertEquals(mapOf("v2" to "P2", "v3" to "P3"), AccountParser.places(web))
    }

    @Test fun suggestionsUnderAPlaylistAreNotItsSongs() {
        val row = { id: String -> """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"}}}""" }
        val end = { token: String -> """"continuations":[{"nextContinuationData":{"continuation":"$token"}}]""" }
        // Moins de 100 titres : la seule suite de la page est celle des suggestions
        val short = org.json.JSONObject("""{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${row("a")}]}}],${end("suggestions")}}}""")
        assertEquals("suggestions", AccountParser.continuation(short))
        assertEquals(null, AccountParser.continuation(AccountParser.shelf(short)))
        assertEquals(1, AccountParser.find(AccountParser.shelf(short), "musicResponsiveListItemRenderer").size)
        val more = org.json.JSONObject("""{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[${row("b")}],${end("next")}}}}""")
        assertEquals("next", AccountParser.continuation(AccountParser.shelf(more)))
        val suggestions = org.json.JSONObject("""{"continuationContents":{"sectionListContinuation":{"contents":[{"musicShelfRenderer":{"contents":[${row("x")}]}}]}}}""")
        assertTrue(AccountParser.find(AccountParser.shelf(suggestions), "musicResponsiveListItemRenderer").isEmpty())
    }

    @Test fun aBigCleanUpGoesThroughBothWays() {
        val base = (1..40).map { "v$it" }.toSet()
        val stay = base.take(12).toSet()
        assertEquals(base - stay, SyncMerge.plan(stay, null, base).removeRemote)
        assertEquals(base - stay, SyncMerge.plan(stay, base, base).removeRemote)
        assertEquals(base - stay, SyncMerge.plan(base, stay, base).removeLocal)
    }

    @Test fun anOldCopyBringsNothingBack() {
        val there = (1..40).map { "v$it" }.toSet()
        val local = there.drop(5).toSet() + (1..25).map { "old$it" }
        val plan = SyncMerge.follow(SyncMerge.plan(local, there, null), local, there)
        assertTrue(plan.addRemote.isEmpty())
        assertEquals(local - there, plan.removeLocal)
        assertEquals(there - local, plan.addLocal)
        // Une autre playlist du même nom : les deux se réunissent, comme avant
        val other = setOf("v1", "x", "y")
        assertEquals(setOf("x", "y"), SyncMerge.follow(SyncMerge.plan(other, there, null), other, there).addRemote)
    }
}
