package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 4.1.0 : [trackKey] dit « même morceau » exactement quand [sameTrack] le dit (la synchro s'en sert). */
class TrackKeyTest {
    private val urls = listOf(
        "https://www.youtube.com/watch?v=abcdefghijk",
        "https://music.youtube.com/watch?v=abcdefghijk&list=RDAMVM",
        "https://youtu.be/abcdefghijk",
        "https://www.youtube.com/shorts/abcdefghijk",
        "https://www.youtube.com/watch?v=ABCDEFGHIJK",
        "/storage/emulated/0/Music/Artiste - Titre.opus",
        "/storage/emulated/0/Music/Autre.m4a",
        "content://media/external/audio/media/42",
    )

    @Test fun sameKeyExactlyWhenSameTrack() {
        for (a in urls) for (b in urls) {
            assertEquals("$a / $b", sameTrack(a, b), trackKey(a) == trackKey(b))
        }
    }
}
