package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** MikeTune reconnaît en plus, parmi les fichiers à importer, les playlists d'une autre appli de musique. */
class MusicImportDetectTest {
    @Test fun detectsAMusicExport() {
        val csv = "Track name,Artist name,Album,Playlist name,Type,ISRC\nRain Song,Calm Artist,Album,Chill,Playlist,XX\nWind Song,Calm Artist,Album,Chill,Playlist,YY\n"
        val found = Importer.detect(csv.toByteArray(), "My Library.csv")
        assertTrue(found.toString(), found is PlaylistsFound)
        assertEquals(2, (found as PlaylistsFound).preview.items.size)
    }
}
