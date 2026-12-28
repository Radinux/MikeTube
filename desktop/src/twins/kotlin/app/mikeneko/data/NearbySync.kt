package app.mikeneko.data

/** Pas de compte YouTube dans cette version pour ordinateur : personne à prévenir. */
object NearbySync {
    const val LISTS = "music"
    const val HISTORY = "music-history"
    fun setAccount(id: String?) = Unit
    fun changed(topic: String) = Unit
}
