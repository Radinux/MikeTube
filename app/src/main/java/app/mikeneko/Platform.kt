package app.mikeneko

/**
 * Où tourne l'interface. Sur Android, toujours le téléphone ; MikeTune pour Linux (dossier desktop/) a un jumeau de ce
 * fichier où [DESKTOP] vaut true, pour les rares écrans qui diffèrent à la souris (pas de glissé pour rabattre le lecteur).
 */
object Platform {
    const val DESKTOP = false
}
