package android.os

object Build {
    @JvmField val MODEL = "Linux"
    @JvmField val MANUFACTURER = "Linux"
    object VERSION {
        @JvmField val SDK_INT = 36
        @JvmField val RELEASE = "16"
    }
    object VERSION_CODES {
        const val O = 26; const val P = 28; const val Q = 29; const val R = 30; const val S = 31; const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34; const val VANILLA_ICE_CREAM = 35; const val BAKLAVA = 36
    }
}

object SystemClock {
    private val start = System.nanoTime()
    fun elapsedRealtime(): Long = (System.nanoTime() - start) / 1_000_000
    fun uptimeMillis(): Long = elapsedRealtime()
}

/** Une boucle de messages : sur Linux, le fil de Swing (celui de Compose). */
class Looper private constructor() {
    companion object {
        private val main = Looper()
        fun getMainLooper(): Looper = main
        fun myLooper(): Looper? = if (javax.swing.SwingUtilities.isEventDispatchThread()) main else null
    }
}

class Handler(@Suppress("UNUSED_PARAMETER") looper: Looper = Looper.getMainLooper()) {
    private val timers = java.util.concurrent.ConcurrentHashMap<Runnable, javax.swing.Timer>()
    fun post(r: Runnable): Boolean { javax.swing.SwingUtilities.invokeLater(r); return true }
    fun postDelayed(r: Runnable, delayMs: Long): Boolean {
        val t = javax.swing.Timer(delayMs.toInt().coerceAtLeast(0)) { timers.remove(r); r.run() }.apply { isRepeats = false }
        timers[r] = t
        t.start()
        return true
    }
    fun removeCallbacks(r: Runnable) { timers.remove(r)?.stop() }
    fun removeCallbacksAndMessages(token: Any?) { timers.values.forEach { it.stop() }; timers.clear() }
}

object Environment {
    const val DIRECTORY_MUSIC = "Music"
    const val DIRECTORY_DOWNLOADS = "Download"
    const val DIRECTORY_MOVIES = "Videos"
    fun getExternalStoragePublicDirectory(type: String) = java.io.File(System.getProperty("user.home"), type)
}
