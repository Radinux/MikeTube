package app.mikeneko

import androidx.compose.foundation.layout.size
import app.mikeneko.data.Comments
import app.mikeneko.ui.components.VideoMenu
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.update.TutorialPage

/** Ce que le code commun demande à MikeTube (4.0.0 : chaque appli a ses propres écrans). */
object Flavor {
    /** Nouvelle ouverture de l'appli : aucun menu resté ouvert de la fois d'avant. */
    fun closeMenus() {
        VideoMenu.target.value = null
    }

    /** Langue ou région changée : « Pour toi » et les commentaires sont à recharger. */
    fun refreshContent() {
        app.mikeneko.data.ForYou.clearCache()
        Comments.reset()
    }

    /** Rien de plus à lancer au démarrage que le commun. */
    fun start(@Suppress("UNUSED_PARAMETER") context: android.content.Context) = Unit

    /** Les suggestions de musique, c'est MikeTune : ici, le mix de YouTube reste tel quel. */
    fun radioReceived(@Suppress("UNUSED_PARAMETER") videoId: String, @Suppress("UNUSED_PARAMETER") tracks: List<app.mikeneko.data.VideoItem>) = Unit

    fun tuneMix(@Suppress("UNUSED_PARAMETER") context: android.content.Context, tracks: List<app.mikeneko.data.VideoItem>, @Suppress("UNUSED_PARAMETER") queue: List<app.mikeneko.data.VideoItem>) = tracks

    fun unwanted(@Suppress("UNUSED_PARAMETER") context: android.content.Context, @Suppress("UNUSED_PARAMETER") tracks: List<app.mikeneko.data.VideoItem>): Set<String> = emptySet()

    /** Rien de plus à préparer au lancement que le commun. */
    fun warmUp() = Unit

    /** MikeTube ne reconnaît pas d'autre fichier à importer que les communs. */
    fun detectImport(@Suppress("UNUSED_PARAMETER") text: String, @Suppress("UNUSED_PARAMETER") fileName: String): app.mikeneko.data.Importer.Found? = null

    /** Pas de travail en fond propre à MikeTube. */
    fun busy(): Boolean = false

    /** Le logo de l'écran de démarrage (4.8.0) : le bouton lecture de l'icône, qui devient carré puis pause, derrière le chat. */
    @androidx.compose.runtime.Composable
    fun BootLogo(modifier: androidx.compose.ui.Modifier) = app.mikeneko.ui.BootPlay(modifier.size(BOOT_LOGO_SIZE))

    /** Les mix viennent de YouTube (des vidéos), pas de la radio de YouTube Music. */
    const val MUSIC_RADIO = false

    /** Commander MikeTube sur une TV liée (4.3.0). */
    const val TV_REMOTE = true

    /** La même taille que dans drawable/splash_icon.xml (192 dp sur 288 : le rond qu'Android laisse voir). */
    val BOOT_LOGO_SIZE = androidx.compose.ui.unit.Dp(192f)

    /** Le tuto de MikeTube : les vidéos (la musique est dans MikeTune). */
    val TUTORIAL_PAGES = listOf(
        TutorialPage(null, R.string.tuto_welcome_title, listOf(R.string.tuto_welcome_1, R.string.tuto_welcome_2)),
        TutorialPage(MkIcons.Download, R.string.tuto_import_title, listOf(R.string.tuto_import_1, R.string.tuto_import_3), import = true),
        TutorialPage(MkIcons.Video, R.string.tuto_player_title, listOf(R.string.tuto_player_1, R.string.tuto_player_2, R.string.tuto_player_3, R.string.tuto_player_4, R.string.tuto_player_5)),
        TutorialPage(MkIcons.Globe, R.string.tuto_devices_title, listOf(R.string.tuto_devices_1, R.string.tuto_devices_2, R.string.tuto_devices_3)),
        TutorialPage(MkIcons.Paw, R.string.tuto_ready_title, listOf(R.string.tuto_ready_1)),
    )
}
