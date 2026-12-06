package app.mikeneko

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
        app.mikeneko.player.FreezeLog.start(context) // TEMPORAIRE (4.1.0) : les gels, voir FreezeLog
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
}
