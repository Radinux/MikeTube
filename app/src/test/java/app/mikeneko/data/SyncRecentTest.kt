package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les lectures en retard ou incomplètes du compte (4.7.0) ne défont pas ce que l'appli vient de faire. */
class SyncRecentTest {
    private val now = 1_800_000_000_000L
    private val base = setOf("a", "b", "c")

    @Test fun aSongJustSentIsNotTakenForARemoval() {
        val recent = SyncRecent(null, now).apply { added(listOf("c")) }
        val there = recent.settle(setOf("a", "b"), base, base)
        assertEquals(base, there)
        assertTrue(SyncMerge.plan(base, there, base).removeLocal.isEmpty())
    }

    @Test fun aSongJustRemovedDoesNotComeBack() {
        val recent = SyncRecent(null, now).apply { removed(listOf("c")) }
        val here = setOf("a", "b")
        assertTrue(SyncMerge.plan(here, recent.settle(base, here, here), here).addLocal.isEmpty())
    }

    @Test fun onceSeenOnTheAccountARemovalElsewhereCounts() {
        val recent = SyncRecent(null, now).apply { added(listOf("c")) }
        recent.confirm(base)
        assertFalse(recent.isAdded("c"))
        assertEquals(setOf("c"), SyncMerge.plan(base, recent.settle(setOf("a", "b"), base, base), base).removeLocal)
    }

    @Test fun theMarksAreForgottenAfterAWhile() {
        val json = SyncRecent(null, now).apply { added(listOf("a")); removed(listOf("b")) }.json()
        val soon = SyncRecent(json, now + 1_000)
        assertTrue(soon.isAdded("a") && soon.isRemoved("b"))
        val later = SyncRecent(json, now + SyncRecent.TTL_MS)
        assertFalse(later.isAdded("a") || later.isRemoved("b"))
    }

    @Test fun aListNotReadToTheEndRemovesNothingHere() {
        val recent = SyncRecent(null, now)
        assertTrue(SyncMerge.plan(base, recent.settle(setOf("a"), base, base, complete = false), base).removeLocal.isEmpty())
        // Une ligne sans titre (morceau indisponible) : toujours dans la playlist
        assertTrue(SyncMerge.plan(base, recent.settle(setOf("a", "b"), base, base, hidden = setOf("c")), base).removeLocal.isEmpty())
        // … mais un morceau inconnu ici n'entre pas dans la base sans être importé
        assertEquals(setOf("a", "b"), recent.settle(setOf("a", "b"), setOf("a", "b"), setOf("a", "b"), hidden = setOf("z")))
    }
}
