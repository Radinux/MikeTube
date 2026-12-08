package app.mikeneko

import app.mikeneko.data.Comments
import app.mikeneko.ui.components.VideoMenu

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

    /** Rien de plus à préparer au lancement que le commun. */
    fun warmUp() = Unit

    /** MikeTube ne reconnaît pas d'autre fichier à importer que les communs. */
    fun detectImport(@Suppress("UNUSED_PARAMETER") text: String, @Suppress("UNUSED_PARAMETER") fileName: String): app.mikeneko.data.Importer.Found? = null

    /** Pas de travail en fond propre à MikeTube. */
    fun busy(): Boolean = false

    /** Le logo de l'écran de démarrage : le chat (la même taille que dans drawable/splash_icon.xml). */
    @androidx.compose.runtime.Composable
    fun BootLogo(modifier: androidx.compose.ui.Modifier) = app.mikeneko.ui.components.Mascot(modifier, size = BOOT_LOGO_SIZE)

    val BOOT_LOGO_SIZE = androidx.compose.ui.unit.Dp(110f)
}
