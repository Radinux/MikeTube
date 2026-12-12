package android.content.res

import app.mikeneko.settings.AppLocale

/** Les ressources : les textes de l'appli (voir le jumeau d'AppLocale). */
object Resources {
    fun getString(id: Int, vararg args: Any): String = AppLocale.string(id, *args)
    fun getQuantityString(id: Int, count: Int, vararg args: Any): String = AppLocale.plural(id, count, *args)
    fun getStringArray(id: Int): Array<String> = AppLocale.stringArray(id).toTypedArray()
    val configuration: Configuration get() = Configuration.current
    val displayMetrics = DisplayMetrics()
    fun getSystem(): Resources = this

    class DisplayMetrics {
        val density: Float get() = Configuration.current.density
        val widthPixels: Int get() = (Configuration.current.screenWidthDp * density).toInt()
        val heightPixels: Int get() = (Configuration.current.screenHeightDp * density).toInt()
    }
}

/** La configuration : la fenêtre de MikeTune, en paysage dès qu'elle est plus large que haute. */
class Configuration(
    @JvmField var screenWidthDp: Int = 1280,
    @JvmField var screenHeightDp: Int = 800,
    @JvmField var density: Float = 1f,
) {
    @JvmField var fontScale: Float = 1f
    val orientation: Int get() = if (screenWidthDp >= screenHeightDp) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT
    val smallestScreenWidthDp: Int get() = minOf(screenWidthDp, screenHeightDp)
    val locales = java.util.Locale.getDefault().let { listOf(it) }
    val uiMode = UI_MODE_NIGHT_YES

    companion object {
        const val ORIENTATION_PORTRAIT = 1
        const val ORIENTATION_LANDSCAPE = 2
        const val UI_MODE_NIGHT_YES = 0x20
        @Volatile var current = Configuration()
    }
}
