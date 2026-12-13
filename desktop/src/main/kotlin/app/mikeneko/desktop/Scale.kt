package app.mikeneko.desktop

import kotlin.math.floor

/**
 * L'échelle de l'interface. Sous GNOME Wayland, les applis X11 (Java en est une) sont priées de dessiner à
 * `Xft.dpi` / 96 (192 → ×2 pour un écran à 125 %, que GNOME réduit ensuite), mais Java ne lit que GDK_SCALE et
 * dessinait tout en ×1 : deux fois trop petit. Java ne sait mettre à l'échelle que par entiers : la partie entière
 * va à Java (`sun.java2d.uiScale`), le reste à Compose ([extra]). `MIKETUNE_SCALE=1.5` force une valeur.
 */
object Scale {
    val total: Float by lazy {
        System.getenv("MIKETUNE_SCALE")?.toFloatOrNull()?.takeIf { it in 0.5f..4f }
            ?: xftDpi()?.let { it / 96f }
            ?: System.getenv("GDK_SCALE")?.toFloatOrNull()
            ?: 1f
    }

    /** Ce que Java applique lui-même (fenêtre, souris, rendu net). */
    val awt: Int get() = floor(total).toInt().coerceAtLeast(1)

    /** Ce que Compose ajoute par-dessus (1,25 pour un écran à 125 % sans mise à l'échelle native). */
    val extra: Float get() = total / awt

    /**
     * Le zoom de l'interface, au clavier, retenu d'une fois sur l'autre. L'appli est dessinée pour un téléphone
     * tenu près des yeux : à l'échelle du bureau seule, elle paraît petite, d'où 125 % au départ.
     */
    private val prefs by lazy { android.content.DesktopPreferences.get("bureau") }
    private val steps = listOf(0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.4f, 1.6f, 1.8f, 2f)
    private const val DEFAULT_ZOOM = 1.25f
    val zoom: kotlinx.coroutines.flow.MutableStateFlow<Float> by lazy {
        val saved = prefs.getFloat("zoom", DEFAULT_ZOOM)
        // Trop fort pour cet écran : le plus grand cran qui tient
        kotlinx.coroutines.flow.MutableStateFlow(if (saved <= zoomLimit) saved else steps.lastOrNull { it <= zoomLimit } ?: steps.first())
    }

    /**
     * La plus petite surface où l'interface paysage tient sans se casser (rail, dock, rangées de pochettes), en dp.
     * La fenêtre ne descend pas en dessous ; le zoom s'arrête là où cette surface ne tiendrait plus à l'écran.
     */
    const val MIN_WIDTH_DP = 860
    const val MIN_HEIGHT_DP = 540

    /** Le zoom le plus fort qui laisse la place minimale dans [screenWidth] × [screenHeight] (unités de Java). */
    fun maxZoom(screenWidth: Int, screenHeight: Int): Float =
        minOf(screenWidth / (MIN_WIDTH_DP * extra), screenHeight / (MIN_HEIGHT_DP * extra))

    @Volatile var zoomLimit = 2f

    /** +1 : un cran plus grand, -1 : plus petit, 0 : le zoom de départ. Le nouveau zoom s'affiche un instant. */
    fun zoomBy(direction: Int): Boolean {
        val now = zoom.value
        val next = when {
            direction > 0 -> steps.firstOrNull { it > now + 0.001f && it <= zoomLimit } ?: now
            direction < 0 -> steps.lastOrNull { it < now - 0.001f } ?: steps.first()
            else -> DEFAULT_ZOOM
        }
        zoom.value = next
        prefs.edit().putFloat("zoom", next).apply()
        Desktop.toast("Zoom ${(next * 100).toInt()} %")
        return true
    }

    /** À appeler avant toute fenêtre (avant que Java lise ses réglages d'écran). */
    fun apply() {
        if (System.getProperty("sun.java2d.uiScale") == null) System.setProperty("sun.java2d.uiScale", awt.toString())
    }

    private fun xftDpi(): Float? = runCatching {
        val process = ProcessBuilder("xrdb", "-query").redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        Regex("""(?m)^Xft\.dpi:\s*([0-9.]+)""").find(text)?.groupValues?.get(1)?.toFloatOrNull()
    }.onFailure { if (System.getenv("MIKETUNE_DEBUG") != null) System.err.println("MikeTune : xrdb illisible ($it)") }
        .getOrNull()?.takeIf { it in 48f..384f }
}
