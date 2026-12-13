package app.mikeneko.desktop

import java.awt.AWTEvent
import java.awt.Component
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * Le défilement à la molette et au pavé tactile, avec de l'inertie. Sous XWayland, Java ne reçoit que des crans
 * entiers (même du pavé tactile) et rien quand le doigt se lève : Compose avançait cran par cran, saccadé.
 *
 * Les crans sont retenus avant Compose (une file d'événements à nous), puis rejoués en petits morceaux, un par
 * image de la fenêtre ([Driver], sur l'horloge d'images de Compose : avec une minuterie à part, certaines images
 * recevaient un morceau et d'autres deux, des à-coups) : chaque cran glisse en ~0,1 s, et un défilement rapide continue sur sa lancée quand les crans s'arrêtent
 * (vitesse qui retombe doucement). Un clic arrête le glissé. L'animation de molette de Compose est coupée (elle
 * referait la sienne par-dessus).
 */
object SmoothScroll {
    /** Temps de glisse d'un cran (s). */
    private const val STEP_S = 0.09

    /** Temps de retombée de la lancée (s) : plus grand = plus d'inertie. */
    private const val FLING_S = 0.42

    /** Sans cran depuis ce temps (ms), le geste est fini : la lancée part. */
    private const val END_MS = 70L

    /** La fenêtre (ms) sur laquelle on mesure la vitesse des crans. */
    private const val RATE_WINDOW_MS = 120L

    /** Sous cette vitesse (crans/s), pas de lancée : un cran isolé de molette reste un cran. */
    private const val FLING_MIN_RATE = 7.0

    /** Un morceau de cran rejoué : il passe la file sans être retenu. */
    private class Glided(source: Component, model: MouseWheelEvent, amount: Double) : MouseWheelEvent(
        source, MOUSE_WHEEL, System.currentTimeMillis(), model.modifiersEx, model.x, model.y, model.xOnScreen, model.yOnScreen,
        0, false, WHEEL_UNIT_SCROLL, model.scrollAmount, 0, amount,
    )

    private var model: MouseWheelEvent? = null
    /** Ce qui reste à rejouer des crans reçus (en crans, signé). */
    private var pending = 0.0
    /** La lancée (crans/s, signée). */
    private var velocity = 0.0
    private var lastInput = 0L
    private var flung = true
    private var lastFrame = 0L
    private val recent = ArrayDeque<Pair<Long, Double>>()
    private var rate = 0.0
    /** Un glissé en cours : [Driver] avance à chaque image (et seulement à ce moment-là, pas d'images pour rien). */
    private val running = mutableStateOf(false)

    /** À poser dans la fenêtre : rejoue le glissé, un morceau par image. */
    @Composable
    fun Driver() {
        val active by running
        LaunchedEffect(active) {
            if (!active) return@LaunchedEffect
            lastFrame = 0L
            while (isActive && running.value) withFrameNanos(::frame)
        }
    }

    /** À appeler au tout début (avant que Compose lise ses réglages de défilement). */
    fun install() {
        System.setProperty("compose.scrolling.smooth.enabled", "false")
        Toolkit.getDefaultToolkit().systemEventQueue.push(object : EventQueue() {
            override fun dispatchEvent(event: AWTEvent) {
                when {
                    event is MouseWheelEvent && event !is Glided && event.scrollType == MouseWheelEvent.WHEEL_UNIT_SCROLL -> {
                        feed(event)
                        return
                    }
                    event.id == MouseEvent.MOUSE_PRESSED -> stop()
                }
                super.dispatchEvent(event)
            }
        })
    }

    private fun feed(event: MouseWheelEvent) {
        val amount = event.preciseWheelRotation
        if (amount == 0.0) return
        val previous = model
        // Autre sens, autre axe (Maj = horizontal) ou autre endroit de la fenêtre : on repart de zéro
        val going = pending + velocity
        val reversed = going != 0.0 && sign(amount) != sign(going)
        if (previous == null || previous.component !== event.component || previous.isShiftDown != event.isShiftDown || reversed) stop()
        model = event
        val now = System.currentTimeMillis()
        recent.addLast(now to amount)
        while (recent.isNotEmpty() && now - recent.first().first > RATE_WINDOW_MS) recent.removeFirst()
        rate = recent.sumOf { it.second } / (RATE_WINDOW_MS / 1000.0)
        pending += amount
        lastInput = now
        flung = false
        running.value = true
    }

    private fun frame(frameNanos: Long) {
        val event = model ?: return stop()
        val dt = if (lastFrame == 0L) 1 / 60.0 else ((frameNanos - lastFrame) / 1e9).coerceIn(0.0, 0.05)
        lastFrame = frameNanos
        // Le geste est fini : la lancée part, à la vitesse des derniers crans
        if (!flung && System.currentTimeMillis() - lastInput > END_MS) {
            flung = true
            if (abs(rate) >= FLING_MIN_RATE) velocity = rate * 0.8
            recent.clear()
        }
        val stepPart = pending * (1 - exp(-dt / STEP_S))
        pending -= stepPart
        val flingPart = velocity * FLING_S * (1 - exp(-dt / FLING_S))
        velocity *= exp(-dt / FLING_S)
        val move = stepPart + flingPart
        if (abs(move) > 1e-4) {
            Toolkit.getDefaultToolkit().systemEventQueue.postEvent(Glided(event.component, event, move))
        }
        if (flung && abs(pending) < 0.002 && abs(velocity) < 0.05) stop()
    }

    private fun stop() {
        pending = 0.0
        velocity = 0.0
        flung = true
        recent.clear()
        running.value = false
    }
}
