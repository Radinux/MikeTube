package android.app

/** Une activité d'Android : sur Linux, la fenêtre de MikeTune ([recreate] la redessine). */
open class Activity : android.content.Context() {
    open fun recreate() = app.mikeneko.desktop.Desktop.recreate()
    open fun finish() = Unit
}
