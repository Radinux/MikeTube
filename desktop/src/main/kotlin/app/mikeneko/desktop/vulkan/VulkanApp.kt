@file:OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)

package app.mikeneko.desktop.vulkan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.LayoutDirection
import app.mikeneko.desktop.AppMotion
import app.mikeneko.desktop.AppScreen
import app.mikeneko.desktop.Desktop
import app.mikeneko.desktop.EDGE_CORNER_DP
import app.mikeneko.desktop.EDGE_DP
import app.mikeneko.desktop.FRAME_BUTTON_DP
import app.mikeneko.desktop.FrameHost
import app.mikeneko.desktop.ImageLoaderSetup
import app.mikeneko.desktop.Mpris
import app.mikeneko.desktop.Scale
import app.mikeneko.desktop.TITLE_BAR_DP
import app.mikeneko.desktop.WindowFrame
import app.mikeneko.desktop.quit
import app.mikeneko.desktop.startApp
import java.awt.event.KeyEvent as AwtKey
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.lwjgl.sdl.SDLError.SDL_GetError
import org.lwjgl.sdl.SDLEvents.*
import org.lwjgl.sdl.SDLHints.SDL_HINT_APP_ID
import org.lwjgl.sdl.SDLHints.SDL_SetHint
import org.lwjgl.sdl.SDLInit.SDL_INIT_EVENTS
import org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO
import org.lwjgl.sdl.SDLInit.SDL_Init
import org.lwjgl.sdl.SDLKeyboard.SDL_GetModState
import org.lwjgl.sdl.SDLKeyboard.SDL_StartTextInput
import org.lwjgl.sdl.SDLMouse.*
import org.lwjgl.sdl.SDLScancode.*
import org.lwjgl.sdl.SDLVideo.*
import org.lwjgl.sdl.SDL_Event
import org.lwjgl.sdl.SDL_HitTestI
import org.lwjgl.sdl.SDL_KeyboardEvent
import org.lwjgl.sdl.SDL_MouseWheelEvent
import org.lwjgl.sdl.SDL_Point
import org.lwjgl.sdl.SDL_Rect
import org.lwjgl.system.MemoryStack.stackPush

/**
 * `MikeTune --vulkan` : la même interface, sans la fenêtre de Compose Desktop. Une fenêtre SDL3 (Wayland natif, ou
 * X11 à défaut), dessinée par Skia en Vulkan ([VulkanRenderer]) ; la scène Compose y reçoit souris, clavier et
 * pavé tactile, et tourne sur le fil de cette boucle ([UiLoop]).
 *
 * Ce que Wayland natif apporte : le défilement au pixel du pavé tactile (avec l'inertie de Compose quand les doigts
 * se lèvent), la mise à l'échelle fractionnaire nette, et les gestes de fenêtre du compositeur (déplacer,
 * redimensionner, aimants de GNOME) par la zone de déplacement de SDL.
 */
fun runVulkanApp() {
    UiLoop.thread = Thread.currentThread()
    startApp()
    VulkanApp().run()
}

private class VulkanApp {
    private val window: Long
    private val renderer: VulkanRenderer
    private val wakeType: Int
    private val wakePending = AtomicBoolean(false)
    @Volatile private var needsFrame = true

    /** Pixels de l'image par unité de la fenêtre SDL (souris, tailles) ; 1,25 pour un écran à 125 % sous Wayland. */
    private var pixelDensity = 1f
    /** Pixels par dp pour Compose (l'échelle de l'écran). */
    private var displayScale = 1f
    private var pixelWidth = 0
    private var pixelHeight = 0
    private var maximized by mutableStateOf(false)
    /** Réduite ou cachée : on n'affiche rien jusqu'à ce qu'elle revienne. */
    private var hidden = false

    /** Ce que Compose sait de la fenêtre (focus, taille, touches de modification tenues). */
    private val windowInfo = object : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
        override var keyboardModifiers by mutableStateOf(PointerKeyboardModifiers())
        override var containerSize by mutableStateOf(IntSize.Zero)
        override val containerDpSize get() = with(Density(displayScale)) { containerSize.toSize().toDpSize() }
    }
    private val recomposer: FrameRecomposer
    private val scene: androidx.compose.ui.scene.ComposeScene
    private val hitTest: SDL_HitTestI

    private var pointer = Offset.Zero
    private var buttonMask = 0
    private val cursors = HashMap<Int, Long>()
    private val keySource = java.awt.Canvas()

    // Pavé tactile : SDL ne dit ni la source ni la fin du geste ; on les déduit (voir onWheel)
    private var touchpadStream = false
    private var panActive = false
    private var lastWheelNanos = 0L
    private var lastWheelMillis = 0L

    private val host: FrameHost = SdlFrameHost()

    // MIKETUNE_VULKAN_SNAPSHOT=fichier.png : l'image que la carte graphique a dessinée, lue telle quelle (vérification)
    private val snapshotTo = System.getenv("MIKETUNE_VULKAN_SNAPSHOT")?.let { java.io.File(it) }
    private var snapshotDone = false
    private val started = System.nanoTime()

    private fun snapshot(surface: org.jetbrains.skia.Surface, file: java.io.File) {
        val image = surface.makeImageSnapshot()
        val bitmap = org.jetbrains.skia.Bitmap()
        bitmap.allocN32Pixels(image.width, image.height)
        image.readPixels(renderer.context, bitmap, 0, 0)
        org.jetbrains.skia.Image.makeFromBitmap(bitmap).encodeToData()?.bytes?.let(file::writeBytes)
        System.err.println("MikeTune (Vulkan) : image lue sur la carte graphique → $file")
    }

    // MIKETUNE_DEBUG : images affichées (première, puis cadence toutes les 2 s d'activité)
    private val debug = System.getenv("MIKETUNE_DEBUG") != null
    private var frames = 0
    private var debugFrames = 0
    private var debugSince = System.nanoTime()

    init {
        // Wayland : l'identifiant de l'appli relie la fenêtre à miketune.desktop (icône, nom dans GNOME)
        SDL_SetHint(SDL_HINT_APP_ID, "miketune")
        // Sans bordure du système : pas besoin de libdecor (et de son greffon GTK)
        SDL_SetHint(org.lwjgl.sdl.SDLHints.SDL_HINT_VIDEO_WAYLAND_ALLOW_LIBDECOR, "0")
        check(SDL_Init(SDL_INIT_VIDEO or SDL_INIT_EVENTS)) { "SDL : ${SDL_GetError()}" }
        wakeType = SDL_RegisterEvents(1)

        val (width, height) = stackPush().use { s ->
            val bounds = SDL_Rect.malloc(s)
            if (SDL_GetDisplayUsableBounds(SDL_GetPrimaryDisplay(), bounds)) minOf(1280, bounds.w() * 9 / 10) to minOf(800, bounds.h() * 9 / 10)
            else 1280 to 800
        }
        window = SDL_CreateWindow(
            "MikeTune", width, height,
            SDL_WINDOW_VULKAN or SDL_WINDOW_RESIZABLE or SDL_WINDOW_HIGH_PIXEL_DENSITY or SDL_WINDOW_BORDERLESS or SDL_WINDOW_TRANSPARENT,
        )
        check(window != 0L) { "Fenêtre SDL : ${SDL_GetError()}" }
        renderer = VulkanRenderer(window, transparent = true)
        readScale()
        System.err.println("MikeTune (Vulkan) : ${renderer.gpuName}, pilote vidéo ${org.lwjgl.sdl.SDLVideo.SDL_GetCurrentVideoDriver()}, échelle $displayScale, densité $pixelDensity")

        UiLoop.wake = ::wake
        // Ce que la fenêtre de Compose Desktop fait d'elle-même : brancher le dessin de Compose sur Skia
        androidx.compose.ui.platform.registerSkikoComposeImplementation()
        recomposer = FrameRecomposer(UiLoop + AppMotion) { invalidate() }
        scene = CanvasLayersComposeScene(
            frameRecomposer = recomposer,
            density = Density(displayScale),
            layoutDirection = LayoutDirection.Ltr,
            size = IntSize(pixelWidth, pixelHeight),
            platformContext = object : PlatformContext.Empty() {
                override val windowInfo: WindowInfo get() = this@VulkanApp.windowInfo
                override val isWindowTransparent get() = true
                override fun setPointerIcon(pointerIcon: PointerIcon) = cursor(pointerIcon)
            },
            invalidateLayout = { invalidate() },
            invalidateDraw = { invalidate() },
        )
        scene.setContent { Content(host) }

        // La barre de titre et les bords : le compositeur prend la main (déplacer, redimensionner, aimants)
        hitTest = SDL_HitTestI { _, area, _ -> SDL_Point.create(area).let { hit(it.x().toFloat(), it.y().toFloat()) } }
        SDL_SetWindowHitTest(window, hitTest, 0L)
        SDL_StartTextInput(window)
        maximized = SDL_GetWindowFlags(window) and SDL_WINDOW_MAXIMIZED != 0L

        // Le zoom le plus fort qui laisse la place minimale à l'écran, puis la taille minimale à chaque zoom
        stackPush().use { s ->
            val bounds = SDL_Rect.malloc(s)
            if (SDL_GetDisplayUsableBounds(SDL_GetDisplayForWindow(window), bounds)) {
                val w = bounds.w() * pixelDensity / displayScale
                val h = bounds.h() * pixelDensity / displayScale - TITLE_BAR_DP
                Scale.zoomLimit = minOf(w / Scale.MIN_WIDTH_DP, h / Scale.MIN_HEIGHT_DP)
            }
        }
        CoroutineScope(UiLoop).launch {
            Scale.zoom.collect { zoom ->
                val toWindow = displayScale / pixelDensity
                SDL_SetWindowMinimumSize(
                    window,
                    (Scale.MIN_WIDTH_DP * zoom * toWindow).roundToInt(),
                    ((Scale.MIN_HEIGHT_DP * zoom + TITLE_BAR_DP) * toWindow).roundToInt(),
                )
            }
        }
        Mpris.start(
            onRaise = { UiLoop.post { SDL_RestoreWindow(window); SDL_RaiseWindow(window) } },
            onQuit = { UiLoop.post(::quit) },
        )
    }

    /** Le cadre dans la fenêtre SDL : barre et bords sont des zones du compositeur ([hit]), pas des gestes. */
    private inner class SdlFrameHost : FrameHost {
        override val maximized get() = this@VulkanApp.maximized
        override val barScale get() = 1f
        override fun minimize() { SDL_MinimizeWindow(window) }
        override fun toggleMaximized() { if (maximized) SDL_RestoreWindow(window) else SDL_MaximizeWindow(window) }
        override val drag: (suspend androidx.compose.ui.input.pointer.PointerInputScope.(() -> Unit) -> Unit)? get() = null
        override val drawsEdges get() = false
    }

    fun run() {
        val event = SDL_Event.malloc()
        while (true) {
            val wantsFrame = needsFrame || recomposer.hasPendingWork()
            val timeout = when {
                UiLoop.hasTasks || (wantsFrame && !hidden) -> 0
                wantsFrame -> HIDDEN_FRAME_MS
                panActive -> PAN_END_MS
                else -> -1
            }
            if (timeout == 0) {
                while (SDL_PollEvent(event)) handle(event)
            } else if (SDL_WaitEventTimeout(event, timeout)) {
                handle(event)
                while (SDL_PollEvent(event)) handle(event)
            }
            endPanIfIdle()
            UiLoop.drain()
            if (renderer.stale) {
                readScale()
                scene.size = IntSize(pixelWidth, pixelHeight)
                scene.density = Density(displayScale)
                renderer.resize(pixelWidth, pixelHeight)
                needsFrame = true
            }
            if (hidden && (needsFrame || recomposer.hasPendingWork())) {
                // Cachée : rien à l'écran (Vulkan y attendrait l'écran sans fin), l'interface avance quand même
                needsFrame = false
                recomposer.performFrame(System.nanoTime())
            } else if (needsFrame || recomposer.hasPendingWork()) {
                needsFrame = false
                val file = snapshotTo?.takeIf { !snapshotDone && System.nanoTime() - started > SNAPSHOT_AFTER_NS }
                if (file != null) snapshotDone = true
                val capture: ((org.jetbrains.skia.Surface) -> Unit)? = file?.let { f -> { surface -> snapshot(surface, f) } }
                val shown = renderer.frame(capture) { canvas ->
                    recomposer.performFrame(System.nanoTime())
                    scene.draw(canvas.asComposeCanvas())
                }
                if (!shown) needsFrame = true
                if (shown) frames++
                if (debug && shown) {
                    if (frames == 1) System.err.println("MikeTune (Vulkan) : première image ${pixelWidth} × ${pixelHeight} px")
                    val now = System.nanoTime()
                    if (now - debugSince > 2_000_000_000L) {
                        System.err.println("MikeTune (Vulkan) : ${frames - debugFrames} images en ${(now - debugSince) / 1_000_000} ms")
                        debugSince = now
                        debugFrames = frames
                    }
                }
            }
        }
    }

    private fun invalidate() {
        needsFrame = true
        wake()
    }

    /** Réveille la boucle endormie dans SDL_WaitEvent (depuis un autre fil ; sur le sien, elle n'attend pas). */
    private fun wake() {
        if (Thread.currentThread() === UiLoop.thread || !wakePending.compareAndSet(false, true)) return
        stackPush().use { s -> SDL_PushEvent(SDL_Event.calloc(s).type(wakeType)) }
    }

    private fun readScale() {
        stackPush().use { s ->
            val w = s.mallocInt(1)
            val h = s.mallocInt(1)
            SDL_GetWindowSizeInPixels(window, w, h)
            pixelWidth = w[0]
            pixelHeight = h[0]
        }
        pixelDensity = SDL_GetWindowPixelDensity(window).takeIf { it > 0f } ?: 1f
        displayScale = SDL_GetWindowDisplayScale(window).takeIf { it > 0f } ?: pixelDensity
        windowInfo.containerSize = IntSize(pixelWidth, pixelHeight)
    }

    // ---- Événements ----

    private fun handle(e: SDL_Event) {
        when (e.type()) {
            wakeType -> wakePending.set(false)
            SDL_EVENT_QUIT, SDL_EVENT_WINDOW_CLOSE_REQUESTED -> quit()
            SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED, SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED, SDL_EVENT_WINDOW_RESIZED -> renderer.stale = true
            SDL_EVENT_WINDOW_EXPOSED, SDL_EVENT_WINDOW_SHOWN, SDL_EVENT_WINDOW_RESTORED -> { hidden = false; needsFrame = true }
            SDL_EVENT_WINDOW_MAXIMIZED -> { hidden = false; maximized = true }
            // Réduite, ou cachée par GNOME (état « suspendu » de Wayland)
            SDL_EVENT_WINDOW_MINIMIZED, SDL_EVENT_WINDOW_OCCLUDED, SDL_EVENT_WINDOW_HIDDEN -> hidden = true
            SDL_EVENT_WINDOW_FOCUS_GAINED -> windowInfo.isWindowFocused = true
            SDL_EVENT_WINDOW_FOCUS_LOST -> windowInfo.isWindowFocused = false
            SDL_EVENT_WINDOW_MOUSE_ENTER -> send(PointerEventType.Enter, pointer, System.nanoTime())
            SDL_EVENT_WINDOW_MOUSE_LEAVE -> send(PointerEventType.Exit, pointer, System.nanoTime())
            SDL_EVENT_MOUSE_MOTION -> e.motion().let { send(PointerEventType.Move, it.x(), it.y(), it.timestamp()) }
            SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> e.button().let {
                val button = when (it.button().toInt()) {
                    SDL_BUTTON_LEFT -> PointerButton.Primary
                    SDL_BUTTON_RIGHT -> PointerButton.Secondary
                    SDL_BUTTON_MIDDLE -> PointerButton.Tertiary
                    SDL_BUTTON_X1 -> PointerButton.Back
                    SDL_BUTTON_X2 -> PointerButton.Forward
                    else -> return
                }
                val bit = 1 shl (it.button().toInt() - 1)
                buttonMask = if (it.down()) buttonMask or bit else buttonMask and bit.inv()
                send(if (it.down()) PointerEventType.Press else PointerEventType.Release, it.x(), it.y(), it.timestamp(), button)
                // Le bouton « précédent » de la souris : le retour d'Android
                if (it.down() && button == PointerButton.Back) Desktop.back()
            }
            SDL_EVENT_MOUSE_WHEEL -> onWheel(e.wheel())
            SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP -> onKey(e.key())
            SDL_EVENT_TEXT_INPUT -> onText(e.text().textString() ?: return)
        }
        if (e.type() == SDL_EVENT_WINDOW_RESTORED) maximized = SDL_GetWindowFlags(window) and SDL_WINDOW_MAXIMIZED != 0L
    }

    private fun send(type: PointerEventType, x: Float, y: Float, timestampNs: Long, button: PointerButton? = null) =
        send(type, Offset(x * pixelDensity, y * pixelDensity), timestampNs, button)

    private fun send(
        type: PointerEventType,
        position: Offset,
        timestampNs: Long,
        button: PointerButton? = null,
        scroll: Offset = Offset.Zero,
        pan: Offset = Offset.Zero,
    ) {
        pointer = position
        scene.sendPointerEvent(
            eventType = type,
            position = position,
            scrollDelta = scroll,
            timeMillis = timestampNs / 1_000_000,
            type = PointerType.Mouse,
            buttons = PointerButtons(
                isPrimaryPressed = buttonMask and 1 != 0,
                isSecondaryPressed = buttonMask and 4 != 0,
                isTertiaryPressed = buttonMask and 2 != 0,
                isBackPressed = buttonMask and 8 != 0,
                isForwardPressed = buttonMask and 16 != 0,
            ),
            keyboardModifiers = pointerModifiers(),
            button = button,
            panGestureOffset = pan,
        )
    }

    /**
     * La molette et le pavé tactile arrivent pareil de SDL. Sous Wayland, la molette donne des crans (multiples de
     * 1/120), le pavé des valeurs continues (1 = 10 px de la fenêtre) : une suite de valeurs continues est un geste
     * du pavé, envoyé à Compose comme un glissement (PanStart / PanMove / PanEnd), au pixel. SDL ne transmet pas la
     * levée des doigts : le geste finit après [PAN_END_MS] sans mouvement, et Compose lance l'inertie.
     */
    private fun onWheel(e: SDL_MouseWheelEvent) {
        val now = System.nanoTime()
        if (now - lastWheelNanos > STREAM_GAP_NS) touchpadStream = false
        if (continuous(e.x()) || continuous(e.y())) touchpadStream = true
        lastWheelNanos = now
        lastWheelMillis = e.timestamp() / 1_000_000
        val position = Offset(e.mouse_x() * pixelDensity, e.mouse_y() * pixelDensity)
        if (touchpadStream) {
            if (!panActive) {
                panActive = true
                send(PointerEventType.PanStart, position, e.timestamp())
            }
            val unit = 10f * pixelDensity
            send(PointerEventType.PanMove, position, e.timestamp(), pan = Offset(-e.x() * unit, e.y() * unit))
        } else {
            endPan()
            send(PointerEventType.Scroll, position, e.timestamp(), scroll = Offset(e.x(), -e.y()))
        }
    }

    private fun continuous(value: Float): Boolean {
        val steps = value * 120f
        return abs(steps - steps.roundToInt()) > 0.01f
    }

    private fun endPanIfIdle() {
        if (panActive && System.nanoTime() - lastWheelNanos > PAN_END_MS * 1_000_000L) endPan()
    }

    private fun endPan() {
        if (!panActive) return
        panActive = false
        send(PointerEventType.PanEnd, pointer, (lastWheelMillis + 1) * 1_000_000)
    }

    private fun onKey(e: SDL_KeyboardEvent) {
        val (code, location) = awtKey(e.key(), e.scancode())
        val modifiers = awtModifiers(e.mod().toInt())
        windowInfo.keyboardModifiers = pointerModifiers()
        if (e.down()) {
            val ctrl = modifiers and AwtKey.CTRL_DOWN_MASK != 0
            // Échap : le retour d'Android (le BackHandler le plus récent) ; Ctrl + / − / 0 : le zoom
            val shortcut = when {
                code == AwtKey.VK_ESCAPE -> Desktop.back()
                ctrl && (code == AwtKey.VK_EQUALS || code == AwtKey.VK_PLUS || code == AwtKey.VK_ADD) -> Scale.zoomBy(1)
                ctrl && (code == AwtKey.VK_MINUS || code == AwtKey.VK_SUBTRACT) -> Scale.zoomBy(-1)
                ctrl && (code == AwtKey.VK_0 || code == AwtKey.VK_NUMPAD0) -> Scale.zoomBy(0)
                else -> false
            }
            if (shortcut) return
        }
        val char = e.key().takeIf { it in 0x20..0x7e }?.toChar() ?: AwtKey.CHAR_UNDEFINED
        val awt = AwtKey(keySource, if (e.down()) AwtKey.KEY_PRESSED else AwtKey.KEY_RELEASED, e.timestamp() / 1_000_000, modifiers, code, char, location)
        scene.sendKeyEvent(KeyEvent(awt))
    }

    /** Le texte tapé (disposition du clavier, accents, méthode de saisie) : les KEY_TYPED d'AWT, un par caractère. */
    private fun onText(text: String) {
        val modifiers = awtModifiers(SDL_GetModState().toInt())
        // Ctrl + lettre est un raccourci, pas du texte (AltGr, lui, compose des caractères)
        if (modifiers and (AwtKey.CTRL_DOWN_MASK or AwtKey.META_DOWN_MASK) != 0 && modifiers and AwtKey.ALT_GRAPH_DOWN_MASK == 0) return
        val now = System.currentTimeMillis()
        text.forEach { c ->
            if (!Character.isISOControl(c)) {
                scene.sendKeyEvent(KeyEvent(AwtKey(keySource, AwtKey.KEY_TYPED, now, modifiers, AwtKey.VK_UNDEFINED, c, AwtKey.KEY_LOCATION_UNKNOWN)))
            }
        }
    }

    private fun pointerModifiers(): PointerKeyboardModifiers {
        val mod = SDL_GetModState().toInt()
        return PointerKeyboardModifiers(
            isCtrlPressed = mod and KMOD_CTRL != 0,
            isMetaPressed = mod and KMOD_GUI != 0,
            isAltPressed = mod and KMOD_LALT != 0,
            isShiftPressed = mod and KMOD_SHIFT != 0,
            isAltGraphPressed = mod and (KMOD_RALT or KMOD_MODE) != 0,
            isCapsLockOn = mod and KMOD_CAPS != 0,
            isNumLockOn = mod and KMOD_NUM != 0,
        )
    }

    private fun awtModifiers(mod: Int): Int {
        var m = 0
        if (mod and KMOD_SHIFT != 0) m = m or AwtKey.SHIFT_DOWN_MASK
        if (mod and KMOD_CTRL != 0) m = m or AwtKey.CTRL_DOWN_MASK
        if (mod and KMOD_LALT != 0) m = m or AwtKey.ALT_DOWN_MASK
        if (mod and (KMOD_RALT or KMOD_MODE) != 0) m = m or AwtKey.ALT_GRAPH_DOWN_MASK
        if (mod and KMOD_GUI != 0) m = m or AwtKey.META_DOWN_MASK
        return m
    }

    /** La touche de SDL en code de touche d'AWT (ce que Compose Desktop lit dans KeyEvent.key), avec son côté. */
    private fun awtKey(key: Int, scancode: Int): Pair<Int, Int> {
        val standard = AwtKey.KEY_LOCATION_STANDARD
        val left = AwtKey.KEY_LOCATION_LEFT
        val right = AwtKey.KEY_LOCATION_RIGHT
        val pad = AwtKey.KEY_LOCATION_NUMPAD
        when (scancode) {
            SDL_SCANCODE_LEFT -> return AwtKey.VK_LEFT to standard
            SDL_SCANCODE_RIGHT -> return AwtKey.VK_RIGHT to standard
            SDL_SCANCODE_UP -> return AwtKey.VK_UP to standard
            SDL_SCANCODE_DOWN -> return AwtKey.VK_DOWN to standard
            SDL_SCANCODE_HOME -> return AwtKey.VK_HOME to standard
            SDL_SCANCODE_END -> return AwtKey.VK_END to standard
            SDL_SCANCODE_PAGEUP -> return AwtKey.VK_PAGE_UP to standard
            SDL_SCANCODE_PAGEDOWN -> return AwtKey.VK_PAGE_DOWN to standard
            SDL_SCANCODE_INSERT -> return AwtKey.VK_INSERT to standard
            SDL_SCANCODE_DELETE -> return AwtKey.VK_DELETE to standard
            SDL_SCANCODE_BACKSPACE -> return AwtKey.VK_BACK_SPACE to standard
            SDL_SCANCODE_TAB -> return AwtKey.VK_TAB to standard
            SDL_SCANCODE_RETURN -> return AwtKey.VK_ENTER to standard
            SDL_SCANCODE_ESCAPE -> return AwtKey.VK_ESCAPE to standard
            SDL_SCANCODE_SPACE -> return AwtKey.VK_SPACE to standard
            SDL_SCANCODE_LSHIFT -> return AwtKey.VK_SHIFT to left
            SDL_SCANCODE_RSHIFT -> return AwtKey.VK_SHIFT to right
            SDL_SCANCODE_LCTRL -> return AwtKey.VK_CONTROL to left
            SDL_SCANCODE_RCTRL -> return AwtKey.VK_CONTROL to right
            SDL_SCANCODE_LALT -> return AwtKey.VK_ALT to left
            SDL_SCANCODE_RALT -> return AwtKey.VK_ALT_GRAPH to right
            SDL_SCANCODE_LGUI -> return AwtKey.VK_META to left
            SDL_SCANCODE_RGUI -> return AwtKey.VK_META to right
            SDL_SCANCODE_KP_ENTER -> return AwtKey.VK_ENTER to pad
            SDL_SCANCODE_KP_PLUS -> return AwtKey.VK_ADD to pad
            SDL_SCANCODE_KP_MINUS -> return AwtKey.VK_SUBTRACT to pad
            SDL_SCANCODE_KP_MULTIPLY -> return AwtKey.VK_MULTIPLY to pad
            SDL_SCANCODE_KP_DIVIDE -> return AwtKey.VK_DIVIDE to pad
            SDL_SCANCODE_KP_PERIOD -> return AwtKey.VK_DECIMAL to pad
            SDL_SCANCODE_KP_0 -> return AwtKey.VK_NUMPAD0 to pad
            in SDL_SCANCODE_KP_1..SDL_SCANCODE_KP_9 -> return AwtKey.VK_NUMPAD1 + (scancode - SDL_SCANCODE_KP_1) to pad
            in SDL_SCANCODE_F1..SDL_SCANCODE_F12 -> return AwtKey.VK_F1 + (scancode - SDL_SCANCODE_F1) to standard
        }
        val code = when (key) {
            in 'a'.code..'z'.code -> AwtKey.VK_A + (key - 'a'.code)
            in '0'.code..'9'.code -> AwtKey.VK_0 + (key - '0'.code)
            '-'.code -> AwtKey.VK_MINUS
            '='.code -> AwtKey.VK_EQUALS
            '+'.code -> AwtKey.VK_PLUS
            ','.code -> AwtKey.VK_COMMA
            '.'.code -> AwtKey.VK_PERIOD
            '/'.code -> AwtKey.VK_SLASH
            ';'.code -> AwtKey.VK_SEMICOLON
            '\''.code -> AwtKey.VK_QUOTE
            '['.code -> AwtKey.VK_OPEN_BRACKET
            ']'.code -> AwtKey.VK_CLOSE_BRACKET
            '\\'.code -> AwtKey.VK_BACK_SLASH
            '`'.code -> AwtKey.VK_BACK_QUOTE
            else -> AwtKey.VK_UNDEFINED
        }
        return code to standard
    }

    /** Le curseur que Compose demande (main, texte…), en curseur du système. */
    private fun cursor(icon: PointerIcon) {
        // PointerIcon de Compose Desktop : un curseur d'AWT (classe interne : lu par son accesseur public)
        val awt = runCatching { icon.javaClass.getMethod("getCursor").invoke(icon) as java.awt.Cursor }.getOrNull()
        val sdl = when (awt?.type) {
            java.awt.Cursor.HAND_CURSOR -> SDL_SYSTEM_CURSOR_POINTER
            java.awt.Cursor.TEXT_CURSOR -> SDL_SYSTEM_CURSOR_TEXT
            java.awt.Cursor.CROSSHAIR_CURSOR -> SDL_SYSTEM_CURSOR_CROSSHAIR
            java.awt.Cursor.E_RESIZE_CURSOR, java.awt.Cursor.W_RESIZE_CURSOR -> SDL_SYSTEM_CURSOR_EW_RESIZE
            java.awt.Cursor.N_RESIZE_CURSOR, java.awt.Cursor.S_RESIZE_CURSOR -> SDL_SYSTEM_CURSOR_NS_RESIZE
            else -> SDL_SYSTEM_CURSOR_DEFAULT
        }
        SDL_SetCursor(cursors.getOrPut(sdl) { SDL_CreateSystemCursor(sdl) })
    }

    /**
     * Ce que le compositeur fait d'un clic en ([x], [y]) (unités de la fenêtre) : les bords et les coins
     * redimensionnent, la barre de titre (hors boutons) déplace ; le reste va à l'appli.
     */
    private fun hit(x: Float, y: Float): Int {
        val px = x * pixelDensity
        val py = y * pixelDensity
        val dp = displayScale
        if (!maximized) {
            val edge = EDGE_DP * dp
            val corner = EDGE_CORNER_DP * dp
            val left = px < edge
            val right = px > pixelWidth - edge
            val top = py < edge
            val bottom = py > pixelHeight - edge
            val nearLeft = px < corner
            val nearRight = px > pixelWidth - corner
            val nearTop = py < corner
            val nearBottom = py > pixelHeight - corner
            when {
                (top && nearLeft) || (left && nearTop) -> return SDL_HITTEST_RESIZE_TOPLEFT
                (top && nearRight) || (right && nearTop) -> return SDL_HITTEST_RESIZE_TOPRIGHT
                (bottom && nearLeft) || (left && nearBottom) -> return SDL_HITTEST_RESIZE_BOTTOMLEFT
                (bottom && nearRight) || (right && nearBottom) -> return SDL_HITTEST_RESIZE_BOTTOMRIGHT
                top -> return SDL_HITTEST_RESIZE_TOP
                bottom -> return SDL_HITTEST_RESIZE_BOTTOM
                left -> return SDL_HITTEST_RESIZE_LEFT
                right -> return SDL_HITTEST_RESIZE_RIGHT
            }
        }
        val inBar = py < TITLE_BAR_DP * dp && px < pixelWidth - 3 * FRAME_BUTTON_DP * dp
        return if (inBar) SDL_HITTEST_DRAGGABLE else SDL_HITTEST_NORMAL
    }

    companion object {
        /** Sans mouvement du pavé depuis ce temps, les doigts sont levés (ms). */
        const val PAN_END_MS = 50
        /** Cachée, l'interface avance à 10 images par seconde, sans rien afficher. */
        const val HIDDEN_FRAME_MS = 100
        const val SNAPSHOT_AFTER_NS = 8_000_000_000L
        /** Une pause plus longue sépare deux gestes (molette puis pavé, par exemple). */
        const val STREAM_GAP_NS = 150_000_000L

        // SDL_Keymod
        const val KMOD_SHIFT = 0x0003
        const val KMOD_CTRL = 0x00c0
        const val KMOD_LALT = 0x0100
        const val KMOD_RALT = 0x0200
        const val KMOD_GUI = 0x0c00
        const val KMOD_NUM = 0x1000
        const val KMOD_CAPS = 0x2000
        const val KMOD_MODE = 0x4000
    }
}

@androidx.compose.runtime.Composable
private fun Content(host: FrameHost) {
    ImageLoaderSetup()
    WindowFrame(host, onClose = ::quit) { AppScreen(1f) }
}
