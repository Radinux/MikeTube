package app.mikeneko.ui

import coil3.EventListener
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

/** Les images en train de charger (4.11.0) : l'écran de démarrage de MikeTune attend que l'accueil ait ses pochettes. */
object BootCovers : EventListener() {
    private val loading = AtomicInteger(0)

    override fun onStart(request: ImageRequest) {
        loading.incrementAndGet()
    }

    override fun onSuccess(request: ImageRequest, result: SuccessResult) = done()
    override fun onError(request: ImageRequest, result: ErrorResult) = done()
    override fun onCancel(request: ImageRequest) = done()

    private fun done() {
        loading.decrementAndGet()
    }

    /** Attend que plus rien ne charge pendant [QUIET_MS] (une rangée qui arrive demande ses pochettes juste après). */
    suspend fun settled() {
        var quiet = 0L
        while (quiet < QUIET_MS) {
            delay(STEP_MS)
            quiet = if (loading.get() <= 0) quiet + STEP_MS else 0L
        }
    }

    private const val STEP_MS = 50L
    private const val QUIET_MS = 300L
}
