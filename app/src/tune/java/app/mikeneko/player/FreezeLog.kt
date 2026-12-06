package app.mikeneko.player

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * TEMPORAIRE (4.1.0) : trouver les gels (~0,35 à 1 s) vus sur le téléphone, où toute l'appli s'arrête
 * (on le voit surtout au vinyle de la capsule, la seule chose qui bouge). Le téléphone ne garde pas les
 * journaux de l'appli, donc tout va dans `Android/data/app.mikeneko/files/gels.log`.
 *
 * Un fil à part demande au fil principal de répondre toutes les 100 ms. Sans réponse depuis 300 ms, il
 * relève ce que fait le fil principal (sa pile d'appels) toutes les 100 ms jusqu'à ce qu'il réponde,
 * puis écrit la durée du gel, les piles différentes relevées et les pauses du ramasse-miettes (GC
 * bloquants) pendant ce temps. À RETIRER une fois la cause trouvée, avec son appel dans `Flavor.start`.
 */
object FreezeLog {
    private const val PING_MS = 100L
    private const val BLOCKED_MS = 300L
    private const val MAX_BYTES = 512 * 1024L

    @Volatile private var lastPong = SystemClock.uptimeMillis()
    private var file: File? = null

    fun start(context: Context) {
        if (file != null) return
        val dir = context.getExternalFilesDir(null) ?: return
        file = File(dir, "gels.log")
        val main = Handler(Looper.getMainLooper())
        val mainThread = Looper.getMainLooper().thread
        Thread({
            while (true) {
                main.post { lastPong = SystemClock.uptimeMillis() }
                Thread.sleep(PING_MS)
                val late = SystemClock.uptimeMillis() - lastPong
                if (late < BLOCKED_MS) continue
                // Bloqué : on relève les piles jusqu'au retour du fil principal
                val start = lastPong
                val gcCount = gc("art.gc.blocking-gc-count")
                val gcTime = gc("art.gc.blocking-gc-time")
                val stacks = LinkedHashMap<String, Int>()
                while (SystemClock.uptimeMillis() - lastPong >= BLOCKED_MS && lastPong == start) {
                    val stack = mainThread.stackTrace.take(25).joinToString("\n") { "    at $it" }
                    stacks[stack] = (stacks[stack] ?: 0) + 1
                    Thread.sleep(PING_MS)
                }
                val duration = lastPong - start
                write(duration, stacks, gc("art.gc.blocking-gc-count") - gcCount, gc("art.gc.blocking-gc-time") - gcTime)
            }
        }, "gels").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }.start()
    }

    private fun gc(stat: String): Long = Debug.getRuntimeStat(stat)?.toLongOrNull() ?: 0L

    private fun write(duration: Long, stacks: Map<String, Int>, gcCount: Long, gcMs: Long) {
        val f = file ?: return
        runCatching {
            if (f.length() > MAX_BYTES) f.renameTo(File(f.parentFile, "gels.old.log"))
            val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
            val text = buildString {
                append("$now GEL ${duration} ms, GC bloquants : $gcCount ($gcMs ms), relevés : ${stacks.values.sum()}\n")
                stacks.entries.sortedByDescending { it.value }.forEach { (stack, n) -> append("  ×$n\n$stack\n") }
                append('\n')
            }
            f.appendText(text)
        }
    }
}
