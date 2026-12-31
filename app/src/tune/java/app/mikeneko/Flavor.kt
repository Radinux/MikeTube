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

    /** Une radio de YouTube Music vient d'arriver : « Pour toi » s'en servira, sans la redemander (4.16.0). */
    fun radioReceived(videoId: String, tracks: List<app.mikeneko.data.VideoItem>) = app.mikeneko.data.TasteMemory.received(videoId, tracks)

    /** Ce que le mix automatique ajoute à la file [queue], sans ce que tu zappes ou viens d'entendre (4.16.0). */
    suspend fun tuneMix(context: android.content.Context, tracks: List<app.mikeneko.data.VideoItem>, queue: List<app.mikeneko.data.VideoItem>) =
        app.mikeneko.data.MusicForYou.tuneMix(context, tracks, queue)

    /** Parmi [tracks], les adresses de ceux que tu ne veux visiblement pas (4.16.0). */
    suspend fun unwanted(context: android.content.Context, tracks: List<app.mikeneko.data.VideoItem>): Set<String> = app.mikeneko.data.MusicForYou.unwanted(context, tracks)

    /** Le shader de la musique (la vague) compilé en fond, au lancement (4.4.2 : le halo n'en a plus). */
    fun warmUp() {
        app.mikeneko.ui.glass.liquidWaveSupported
    }

    /** Un fichier à importer que MikeTune reconnaît en plus : des playlists d'une autre appli de musique. */
    fun detectImport(text: String, fileName: String): app.mikeneko.data.Importer.Found? {
        val preview = runCatching { app.mikeneko.data.PlaylistImport.preview(text, fileName) }.getOrNull()
        return if (preview != null && preview.items.isNotEmpty()) app.mikeneko.data.PlaylistsFound(preview) else null
    }

    /** Un travail en fond à ne pas couper (l'import de playlists). */
    fun busy(): Boolean = app.mikeneko.data.PlaylistImport.busy

    /** Le logo de l'écran de démarrage (4.2.1) : le vinyle de l'icône, qui se met à tourner derrière le chat. */
    @androidx.compose.runtime.Composable
    fun BootLogo(modifier: androidx.compose.ui.Modifier) = app.mikeneko.ui.BootVinyl(modifier.size(BOOT_LOGO_SIZE))

    /** Les mix (radio d'un morceau, « Pour toi ») viennent de YouTube Music, en morceaux officiels (4.2.5). */
    const val MUSIC_RADIO = true

    /** MikeTube sur une TV se commande depuis MikeTube, pas d'ici. */
    const val TV_REMOTE = false

    /** La taille du vinyle, la même que dans drawable/splash_icon.xml (192 dp sur 288 : le rond qu'Android laisse voir). */
    val BOOT_LOGO_SIZE = androidx.compose.ui.unit.Dp(192f)

    /** Le tuto de MikeTune (4.2.4) : la musique, plus rien sur les vidéos (c'est MikeTube). */
    val TUTORIAL_PAGES = listOf(
        app.mikeneko.update.TutorialPage(null, R.string.tuto_welcome_title, listOf(R.string.tuto_tune_welcome_1, R.string.tuto_welcome_2)),
        app.mikeneko.update.TutorialPage(app.mikeneko.ui.icons.MkIcons.Download, R.string.tuto_import_title, listOf(R.string.tuto_import_2, R.string.tuto_import_3), import = true),
        app.mikeneko.update.TutorialPage(app.mikeneko.ui.icons.MkIcons.Lyrics, R.string.tuto_tune_lyrics_title, listOf(R.string.tuto_tune_lyrics_1, R.string.tuto_tune_lyrics_2, R.string.tuto_tune_lyrics_3)),
        app.mikeneko.update.TutorialPage(app.mikeneko.ui.icons.MkIcons.Equalizer, R.string.tuto_tune_sound_title, listOf(R.string.tuto_tune_sound_1, R.string.tuto_tune_sound_2)),
        app.mikeneko.update.TutorialPage(app.mikeneko.ui.icons.MkIcons.Music, R.string.tuto_music_title, listOf(R.string.tuto_music_3, R.string.tuto_music_4, R.string.tuto_tune_stats)),
        app.mikeneko.update.TutorialPage(app.mikeneko.ui.icons.MkIcons.Globe, R.string.tuto_devices_title, listOf(R.string.tuto_devices_1, R.string.tuto_devices_2, R.string.tuto_devices_3)),
        app.mikeneko.update.TutorialPage(app.mikeneko.ui.icons.MkIcons.Paw, R.string.tuto_ready_title, listOf(R.string.tuto_tune_ready_1)),
    )
}
