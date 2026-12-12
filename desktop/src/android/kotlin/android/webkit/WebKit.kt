package android.webkit

/** Pas de navigateur intégré sur Linux pour l'instant : rien à effacer. */
class CookieManager private constructor() {
    fun removeAllCookies(callback: Any?) = Unit
    fun flush() = Unit
    fun getCookie(url: String?): String? = null
    companion object {
        private val instance = CookieManager()
        fun getInstance() = instance
    }
}

class WebStorage private constructor() {
    fun deleteAllData() = Unit
    companion object {
        private val instance = WebStorage()
        fun getInstance() = instance
    }
}
