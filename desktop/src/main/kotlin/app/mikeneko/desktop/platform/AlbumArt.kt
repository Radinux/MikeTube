package app.mikeneko.data

/**
 * Sur Android, AlbumArt retient la pochette de chaque album pour les morceaux qui n'en ont pas (stockée dans les
 * préférences). Le prototype Linux n'en a pas besoin : YTMusic.kt l'appelle, rien n'est retenu.
 */
object AlbumArt {
    @Suppress("UNUSED_PARAMETER")
    fun learn(albumId: String?, url: String?, sure: Boolean = true) = Unit
}
