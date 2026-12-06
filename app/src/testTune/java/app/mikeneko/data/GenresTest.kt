package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 4.2.0 : les genres de MusicBrainz rangés en grandes familles. */
class GenresTest {
    @Test fun familiesOfGenres() {
        assertEquals(GenreFamily.JPop, GenreFamily.of("city pop"))
        assertEquals(GenreFamily.JPop, GenreFamily.of("J-Pop"))
        assertEquals(GenreFamily.Rap, GenreFamily.of("french hip hop"))
        assertEquals(GenreFamily.Rap, GenreFamily.of("trap"))
        assertEquals(GenreFamily.Electro, GenreFamily.of("dubstep")) // pas « dub » (reggae)
        assertEquals(GenreFamily.Reggae, GenreFamily.of("dancehall")) // pas « dance » (électro)
        assertEquals(GenreFamily.Rnb, GenreFamily.of("contemporary r&b"))
        assertEquals(GenreFamily.Pop, GenreFamily.of("synth-pop"))
        assertEquals(GenreFamily.Chill, GenreFamily.of("lo-fi hip hop".replace("hip hop", "beats")))
        assertEquals(GenreFamily.Rock, GenreFamily.of("indie rock"))
        assertNull(GenreFamily.of("seen live"))
    }

    @Test fun familiesOfAnArtist() {
        assertEquals(listOf(GenreFamily.Rap), GenreFamily.ofArtist(listOf("hip hop" to 10, "trap" to 4, "pop" to 2)))
        assertEquals(listOf(GenreFamily.JPop, GenreFamily.Rock), GenreFamily.ofArtist(listOf("j-pop" to 6, "rock" to 4)))
        assertEquals(emptyList<GenreFamily>(), GenreFamily.ofArtist(listOf("seen live" to 3)))
    }

    @Test fun normalizedNames() {
        assertEquals(Genres.normalize("Beyoncé"), Genres.normalize("BEYONCE"))
        assertEquals("ado", Genres.normalize("Ado"))
        assertEquals("yoasobi", Genres.normalize("YOASOBI"))
    }
}
