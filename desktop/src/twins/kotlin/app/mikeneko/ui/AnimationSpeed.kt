package app.mikeneko.ui

/**
 * Les animations de l'appli sont écrites pour tourner deux fois plus vite que leurs durées (Android : horloge de
 * Compose accélérée). Sur Linux, la racine applique la même échelle (voir Root.kt, MotionDurationScale).
 */
const val ANIMATION_SPEED = 2f
