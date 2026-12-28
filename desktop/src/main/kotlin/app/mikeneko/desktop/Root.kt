package app.mikeneko.desktop

import android.content.DesktopContext
import android.content.DesktopPreferences
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.data.NewPipeDownloader
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.MikenekoRoot
import app.mikeneko.ui.theme.MikenekoTheme
import app.mikeneko.ui.theme.Pelage
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.MutableStateFlow
import okio.Path.Companion.toOkioPath

/*
 * La fenêtre de MikeTune pour Linux : elle affiche la vraie interface de l'appli Android (MikenekoRoot, compilé tel
 * quel), comme un téléphone posé en paysage. Ce fichier fait ce que MikenekoApp et MainActivity font sur Android.
 */

/** Ce que MikenekoApp.onCreate lance sur Android, dans le même ordre (sans ce qui n'existe que sur le téléphone). */
internal fun startApp() {
    val context = DesktopContext
    AppSettings.init(context)
    app.mikeneko.data.Deletions.init(context)
    app.mikeneko.data.AlbumArt.init(context)
    app.mikeneko.settings.AppLocale.init(context)
    app.mikeneko.Flavor.start(context)
    app.mikeneko.data.AutoSync.start(context)
    app.mikeneko.data.NotForMe.init(context)
    app.mikeneko.player.PlayerHolder.start()
}

/** Les miniatures : comme MikenekoApp.newImageLoader (mosaïques, pochettes à clé stable, cache disque de 64 Mo). */
@Composable
internal fun ImageLoaderSetup() {
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            .eventListener(app.mikeneko.ui.BootCovers)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { NewPipeDownloader.client }))
                add(app.mikeneko.ui.components.PlaylistArtFetcher.Factory())
                add(app.mikeneko.ui.components.PlaylistArtFetcher.Key())
                add(app.mikeneko.ui.components.ArtworkFetcher.Factory())
                add(app.mikeneko.ui.components.ArtworkFetcher.Key())
            }
            .diskCache { DiskCache.Builder().directory(File(Desktop.cacheDir, "images").toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
    }
}

/** L'écran de l'appli à la taille de la fenêtre : LocalConfiguration suit, donc le mode paysage aussi. */
@Composable
internal fun AppScreen(extraScale: Float = 1f) {
    val links = remember { MutableStateFlow<String?>(null) }
    val generation by Desktop.generation.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // L'échelle de l'écran que Java ne sait pas appliquer seul (voir Scale)
        // et le zoom choisi au clavier (Ctrl + / Ctrl − / Ctrl 0)
        val base = LocalDensity.current
        val zoom by Scale.zoom.collectAsState()
        val density = Density(base.density * extraScale * zoom, base.fontScale)
        val configuration = Configuration((constraints.maxWidth / density.density).toInt(), (constraints.maxHeight / density.density).toInt(), density.density)
        Configuration.current = configuration
        // MIKETUNE_DEBUG=1 : l'échelle réellement appliquée (pour régler un écran)
        if (System.getenv("MIKETUNE_DEBUG") != null) {
            LaunchedEffect(density.density, configuration.screenWidthDp) {
                System.err.println("MikeTune : Java ×${base.density}, Compose ×$extraScale, zoom ×$zoom → densité ${density.density}, ${configuration.screenWidthDp} × ${configuration.screenHeightDp} dp (Scale.total=${Scale.total}, uiScale=${System.getProperty("sun.java2d.uiScale")})")
            }
        }
        CompositionLocalProvider(LocalConfiguration provides configuration, LocalDensity provides density) {
            MikenekoTheme {
                // Changer de langue redessine tout (Activity.recreate sur Android)
                key(generation) {
                    Box(Modifier.fillMaxSize()) {
                        MikenekoRoot(
                            inPip = false,
                            links = links,
                            onLinkHandled = { links.value = null },
                            onFullscreenChanged = { _, _ -> false },
                        )
                        app.mikeneko.ui.BootScreen.Overlay()
                        Toasts(Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }
}

/** Les Toast d'Android : une bulle en bas, 2,5 s. */
@Composable
private fun Toasts(modifier: Modifier) {
    var shown by remember { mutableStateOf<String?>(null) }
    // Un seul collecteur pour toute la vie de la fenêtre : un nouveau message remplace l'ancien et relance ses
    // secondes (avant, vider le message annulait aussi son effacement : il restait affiché pour toujours)
    LaunchedEffect(Unit) {
        Desktop.toasts.filterNotNull().collectLatest { text ->
            Desktop.toasts.value = null
            shown = text
            delay(if (text.length > 60) 4_500 else 2_500)
            shown = null
        }
    }
    shown?.let {
        Text(
            it,
            color = Pelage.Texte,
            fontSize = 14.sp,
            modifier = modifier.padding(bottom = 96.dp, start = 24.dp, end = 24.dp)
                .background(Pelage.Contour.copy(alpha = 0.96f), RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

/**
 * Les durées d'animation de l'appli sont écrites pour une horloge deux fois plus rapide (AnimationSpeed.kt) : la
 * fenêtre reçoit la même échelle que le recomposeur d'Android, sinon tout glisserait deux fois trop lentement.
 */
internal object AppMotion : MotionDurationScale {
    override val scaleFactor = 1f / app.mikeneko.ui.ANIMATION_SPEED
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun runApp(sound: Boolean) {
    startApp()
    SwingUtilities.invokeLater {
        val window = ComposeWindow(coroutineContext = AppMotion)
        window.title = "MikeTune"
        window.iconImage = javax.imageio.ImageIO.read(Pelage::class.java.getResourceAsStream("/miketune.png"))
        // 1280 × 800, sans dépasser l'écran
        val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        Scale.zoomLimit = Scale.maxZoom(screen.width, screen.height - (TITLE_BAR_DP * Scale.extra).toInt()) // moins la barre de titre
        window.setSize(minOf((1280 * Scale.extra).toInt(), screen.width * 9 / 10), minOf((800 * Scale.extra).toInt(), screen.height * 9 / 10))
        window.setLocationRelativeTo(null)
        // Coins arrondis : sans la décoration du système (WindowFrame dessine la barre de titre), sur fond transparent
        window.isUndecorated = true
        window.isTransparent = true
        // Les bords : le gestionnaire de fenêtres les prend (WindowFrame) ; le redimensionnement de Compose ne marchait pas
        if (WindowManager.available) window.undecoratedResizerThickness = 0.dp
        if (System.getenv("MIKETUNE_DEBUG") == "1") {
            val device = window.graphicsConfiguration.device
            println("[MikeTune] Transparence par pixel : " + device.isWindowTranslucencySupported(java.awt.GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT))
        }
        window.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        window.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent) = quit()
        })
        window.setContent(
            // Échap : le retour d'Android (le BackHandler le plus récent) ; Ctrl + / − / 0 : le zoom
            onPreviewKeyEvent = { event ->
                event.type == KeyEventType.KeyDown && when {
                    event.key == Key.Escape -> Desktop.back()
                    event.isCtrlPressed && (event.key == Key.Equals || event.key == Key.Plus || event.key == Key.NumPadAdd) -> Scale.zoomBy(1)
                    event.isCtrlPressed && (event.key == Key.Minus || event.key == Key.NumPadSubtract) -> Scale.zoomBy(-1)
                    event.isCtrlPressed && (event.key == Key.Zero || event.key == Key.NumPad0) -> Scale.zoomBy(0)
                    else -> false
                }
            },
        ) {
            // Pas plus petite que l'interface ne le supporte (à ce zoom) ; agrandie si le zoom vient de monter
            val zoom by Scale.zoom.collectAsState()
            LaunchedEffect(zoom) {
                val min = java.awt.Dimension(
                    (Scale.MIN_WIDTH_DP * Scale.extra * zoom).toInt(),
                    ((Scale.MIN_HEIGHT_DP * zoom + TITLE_BAR_DP) * Scale.extra).toInt(),
                )
                window.minimumSize = min
                if (window.width < min.width || window.height < min.height) {
                    window.setSize(maxOf(window.width, min.width), maxOf(window.height, min.height))
                }
            }
            ImageLoaderSetup()
            val host = remember { AwtFrameHost(window) }
            WindowFrame(host, onClose = ::quit) { AppScreen(Scale.extra) }
        }
        window.isVisible = true
        if (System.getenv("MIKETUNE_DEBUG") == "1") println("[MikeTune] Gestionnaire de fenêtres : " + WindowManager.probe(window))
        Mpris.start(
            onRaise = { SwingUtilities.invokeLater { window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv(); window.toFront() } },
            onQuit = { SwingUtilities.invokeLater(::quit) },
        )
    }
}

/**
 * `--snapshot fichier.png [recherche]` : l'appli dessinée hors écran (1280 × 800), avec des données vides dans un
 * dossier temporaire : pour voir l'interface sans ouvrir de fenêtre.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun snapshot(out: File, query: String) {
    System.setProperty("miketune.data", kotlin.io.path.createTempDirectory("miketune").toString())
    startApp()
    // Comme un habitué : ni tutoriel ni « Quoi de neuf », l'accueil directement
    DesktopContext.getSharedPreferences("tutoriel", 0).edit().putBoolean("vu", true).apply()
    app.mikeneko.update.WhatsNew.markSeen(DesktopContext)
    val scene = androidx.compose.ui.ImageComposeScene(1280, 800, density = androidx.compose.ui.unit.Density(1f), coroutineContext = kotlinx.coroutines.Dispatchers.Unconfined + AppMotion) {
        ImageLoaderSetup()
        AppScreen()
    }
    var image = scene.render(0)
    for (frame in 1..60) {
        Thread.sleep(100)
        image = scene.render(frame * 100_000_000L)
    }
    out.writeBytes(image.encodeToData()!!.bytes)
    scene.close()
}

/** Fermer : réglages écrits, puis le bus D-Bus et GStreamer (leurs fils gardent la JVM ouverte). */
fun quit() {
    DesktopPreferences.flush()
    Mpris.stop()
    runCatching { AudioEngine.stop() }
    kotlin.system.exitProcess(0)
}
