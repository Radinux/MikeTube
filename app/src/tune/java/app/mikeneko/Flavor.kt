package app.mikeneko

import androidx.compose.foundation.layout.size
import app.mikeneko.ui.screens.MusicSheet

/** Ce que le code commun demande à MikeTune (4.0.0 : chaque appli a ses propres écrans). */
object Flavor {
    /** Nouvelle ouverture de l'appli : aucun menu resté ouvert de la fois d'avant. */
    fun closeMenus() {
        MusicSheet.open.value = null
    }

    /** Langue ou région changée : rien de plus à recharger que le commun. */
    fun refreshContent() = Unit

    /** Au lancement : le tempo et la tonalité des morceaux écoutés (2.15.0), les paroles des morceaux téléchargés (4.1.0). */
    fun start(context: android.content.Context) {
        app.mikeneko.player.TrackAnalyzer.watch(context)
        app.mikeneko.data.OfflineLyrics.watch(context)
        app.mikeneko.data.Genres.watch(context) // le genre des artistes écoutés (4.2.0)
        // Le relevé des gels de 4.1.0 (FreezeLog) est retiré en 4.1.1 : les gels venaient d'Android 17 sur le
        // téléphone, pas de l'appli. On efface ses fichiers, hors du fil de l'écran
        Thread {
            context.getExternalFilesDir(null)?.let { dir -> listOf("gels.log", "gels.old.log").forEach { java.io.File(dir, it).delete() } }
        }.start()
    }

    /** Les shaders de la musique (vague, halo de la pochette) compilés en fond, au lancement. */
    fun warmUp() {
        app.mikeneko.ui.glass.liquidWaveSupported
        app.mikeneko.ui.screens.warmUpCoverLights()
    }

    /** Un fichier à importer que MikeTune reconnaît en plus : des playlists d'une autre appli de musique. */
    fun detectImport(text: String, fileName: String): app.mikeneko.data.Importer.Found? {
        val preview = runCatching { app.mikeneko.data.PlaylistImport.preview(text, fileName) }.getOrNull()
        return if (preview != null && preview.items.isNotEmpty()) app.mikeneko.data.PlaylistsFound(preview) else null
    }

    /** Un travail en fond à ne pas couper (l'import de playlists). */
    fun busy(): Boolean = app.mikeneko.data.PlaylistImport.busy

    /** Le logo de l'écran de démarrage (4.2.1) : le vinyle de l'icône, qui se met à tourner. */
    @androidx.compose.runtime.Composable
    fun BootLogo(modifier: androidx.compose.ui.Modifier) = app.mikeneko.ui.BootVinyl(modifier.size(BOOT_LOGO_SIZE))

    /** La taille du vinyle, la même que dans drawable/splash_icon.xml (160 dp sur 288). */
    val BOOT_LOGO_SIZE = androidx.compose.ui.unit.Dp(160f)
}
