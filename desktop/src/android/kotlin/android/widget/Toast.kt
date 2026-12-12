package android.widget

import android.content.Context
import app.mikeneko.desktop.Desktop

/** Les petits messages d'Android : une bulle en bas de la fenêtre (voir Desktop.toast). */
class Toast private constructor(private val text: CharSequence) {
    fun show() = Desktop.toast(text.toString())

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1
        fun makeText(context: Context?, text: CharSequence, duration: Int) = Toast(text)
        fun makeText(context: Context?, resId: Int, duration: Int) = Toast(app.mikeneko.settings.AppLocale.string(resId))
    }
}
