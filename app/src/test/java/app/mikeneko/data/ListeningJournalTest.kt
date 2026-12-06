package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** 4.2.0 : ce que vaut une écoute dans le journal. */
class ListeningJournalTest {
    private fun outcome(played: Long, duration: Long) = ListeningJournal.outcome(played * 1000, duration * 1000)

    @Test fun outcomes() {
        assertEquals(Outcome.Ignored, outcome(0, 200))
        assertEquals(Outcome.Skip, outcome(5, 200))
        assertEquals(Outcome.Skip, outcome(29, 200))
        assertEquals(Outcome.Partial, outcome(60, 200))
        assertEquals(Outcome.Complete, outcome(160, 200)) // 80 %
        assertEquals(Outcome.Complete, outcome(185, 200)) // la fin coupée (fondu, morceau suivant)
        assertEquals(Outcome.Complete, outcome(40, 45)) // un morceau court écouté presque en entier
        assertEquals(Outcome.Partial, outcome(25, 45)) // plus de la moitié d'un morceau court : pas un zappé
        assertEquals(Outcome.Skip, outcome(10, -1))
        assertEquals(Outcome.Complete, outcome(130, -1))
    }
}
