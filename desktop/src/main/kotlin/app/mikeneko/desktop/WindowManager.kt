package app.mikeneko.desktop

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.Window
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/**
 * Déplacer et redimensionner la fenêtre sans décoration en le demandant au gestionnaire de fenêtres
 * (`_NET_WM_MOVERESIZE`), comme GTK, Chromium ou Electron pour leurs fenêtres sans bordure : c'est lui qui suit la
 * souris, avec ses aimants (moitié d'écran, plein écran en haut). Redimensionner nous-mêmes (setBounds) ne marchait
 * pas sous XWayland.
 *
 * Il faut parler au serveur X par la connexion de Java (celle qui tient le pointeur depuis l'appui : elle doit le
 * lâcher pour que le gestionnaire le prenne), sous le verrou d'AWT ; d'où les `--add-opens` de build.gradle.kts.
 */
object WindowManager {
    /** Les directions de `_NET_WM_MOVERESIZE`. */
    enum class Edge(val code: Long) {
        TopLeft(0), Top(1), TopRight(2), Right(3), BottomRight(4), Bottom(5), BottomLeft(6), Left(7), Move(8),
    }

    // (Des Int, pas des Boolean : JNA passe « vrai » en -1, que le serveur X refuse)
    @Suppress("FunctionName")
    private interface Xlib : Library {
        fun XInternAtom(display: Pointer, name: String, onlyIfExists: Int): Long
        fun XDefaultRootWindow(display: Pointer): Long
        fun XUngrabPointer(display: Pointer, time: Long): Int
        fun XSendEvent(display: Pointer, window: Long, propagate: Int, mask: Long, event: Pointer): Int
        fun XFlush(display: Pointer): Int
    }

    private val x11: Xlib? by lazy { runCatching { Native.load("X11", Xlib::class.java) }.getOrNull() }

    private val toolkit: Class<*>? by lazy { runCatching { Class.forName("sun.awt.X11.XToolkit") }.getOrNull() }

    /** Faux hors de X11 (ou si Java ne laisse pas atteindre sa connexion) : on se débrouille alors seuls. */
    val available: Boolean
        get() = x11 != null && toolkit != null && java.awt.Toolkit.getDefaultToolkit().javaClass == toolkit

    private fun awtLock(lock: Boolean) {
        Class.forName("sun.awt.SunToolkit").getMethod(if (lock) "awtLock" else "awtUnlock").invoke(null)
    }

    /** La fenêtre X de [window], celle que gère le gestionnaire de fenêtres. */
    private fun xWindow(window: Window): Long {
        val field = java.awt.Component::class.java.getDeclaredField("peer").apply { isAccessible = true }
        val peer = field.get(window) ?: error("pas de fenêtre X")
        var type: Class<*>? = peer.javaClass
        while (type != null) {
            type.declaredMethods.firstOrNull { it.name == "getWindow" && it.parameterCount == 0 }?.let {
                it.isAccessible = true
                return it.invoke(peer) as Long
            }
            type = type.superclass
        }
        error("pas de getWindow")
    }

    /** Pour MIKETUNE_DEBUG : ce qu'on atteint de X11 (sans rien envoyer). */
    fun probe(window: Window): String = runCatching {
        val display = toolkit!!.getMethod("getDisplay").invoke(null) as Long
        val atom = x11!!.XInternAtom(Pointer(display), "_NET_WM_MOVERESIZE", 1)
        "X11 ok, fenêtre 0x" + xWindow(window).toString(16) + ", atome " + atom
    }.getOrElse { "X11 indisponible : $it" }

    /**
     * Le gestionnaire de fenêtres prend la main, depuis la position actuelle de la souris (bouton gauche enfoncé).
     * Faux si ça n'a pas pu se faire.
     */
    fun start(window: Window, edge: Edge): Boolean {
        val lib = x11 ?: return false
        if (!available) return false
        val pointer = java.awt.MouseInfo.getPointerInfo()?.location ?: return false
        // MouseInfo est en unités de Java ; le serveur X compte en pixels
        val scale = window.graphicsConfiguration.defaultTransform.scaleX
        return runCatching {
            val id = xWindow(window)
            awtLock(true)
            try {
                val display = Pointer(toolkit!!.getMethod("getDisplay").invoke(null) as Long)
                val event = Memory(192).apply { clear() }
                // XClientMessageEvent (64 bits) : type, serial, send_event, display, window, message_type, format, data.l[5]
                event.setInt(0, 33) // ClientMessage
                event.setInt(16, 1)
                event.setPointer(24, display)
                event.setLong(32, id)
                event.setLong(40, lib.XInternAtom(display, "_NET_WM_MOVERESIZE", 0))
                event.setInt(48, 32)
                event.setLong(56, Math.round(pointer.x * scale))
                event.setLong(64, Math.round(pointer.y * scale))
                event.setLong(72, edge.code)
                event.setLong(80, 1) // bouton gauche
                event.setLong(88, 1) // demandé par une appli ordinaire
                // Java tient le pointeur depuis l'appui : il le lâche, le gestionnaire le prend
                lib.XUngrabPointer(display, 0)
                val mask = (1L shl 19) or (1L shl 20) // SubstructureNotify | SubstructureRedirect
                lib.XSendEvent(display, lib.XDefaultRootWindow(display), 0, mask, event)
                lib.XFlush(display)
            } finally {
                awtLock(false)
            }
            // Le bouton sera relâché chez le gestionnaire : Compose ne le saura jamais, on le lui dit (sinon il croit
            // le bouton encore enfoncé, et le clic suivant se perd)
            releaseButton(window, pointer)
            true
        }.getOrElse {
            if (System.getenv("MIKETUNE_DEBUG") == "1") println("[MikeTune] _NET_WM_MOVERESIZE impossible : $it")
            false
        }
    }

    private fun releaseButton(window: Window, screen: java.awt.Point) {
        val local = java.awt.Point(screen).also { SwingUtilities.convertPointFromScreen(it, window) }
        val target = SwingUtilities.getDeepestComponentAt(window, local.x, local.y) ?: return
        val at = SwingUtilities.convertPoint(window, local, target)
        val release = MouseEvent(
            target, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), 0, at.x, at.y, screen.x, screen.y, 1, false, MouseEvent.BUTTON1,
        )
        java.awt.Toolkit.getDefaultToolkit().systemEventQueue.postEvent(release)
    }
}
