package app.mikeneko.ui.components

import android.content.Context
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import app.mikeneko.R
import app.mikeneko.ui.theme.Rounded
import app.mikeneko.ui.theme.GlassTextShadow
import app.mikeneko.data.at
import app.mikeneko.data.Chapter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.widthIn
import app.mikeneko.data.formatClock
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.VideoFrames
import app.mikeneko.ui.glass.backdropSource
import app.mikeneko.ui.glass.rememberBackdrop
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.stream.Frameset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * La vidéo du lecteur partagé (TextureView, pour que le verre puisse la réfracter).
 * [captionLift] : part du bas de l'image interdite aux sous-titres (0 à 1), pour les
 * remonter au-dessus des boutons posés sur la vidéo.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(
    modifier: Modifier = Modifier,
    zoom: Boolean = false,
    captionLift: Float = 0f,
    lastFrame: Boolean = true,
    /** Sa propre surface (la TV) : l'interface peut prendre du retard sans figer la vidéo. Ni verre, ni photo d'elle. */
    ownSurface: Boolean = false,
) {
    val context = LocalContext.current
    // La vidéo passe d'un écran à l'autre (mini-lecteur → grand lecteur, plein écran…) : le temps
    // qu'elle se rebranche, on montre sa dernière image au lieu d'un carré noir.
    // [lastFrame] = false (Shorts) : chaque page a sa propre vidéo, l'image de la précédente serait fausse
    val placeholder = remember { if (lastFrame) VideoFrames.snapshot()?.asImageBitmap() else null }
    val framesAtStart = remember { VideoFrames.firstFrames.value }
    val seeksAtStart = remember { VideoFrames.seeks.value }
    val frames by VideoFrames.firstFrames.collectAsState()
    val seeks by VideoFrames.seeks.collectAsState()
    val wantsToPlay by PlayerHolder.playRequested.collectAsState()
    var covering by remember { mutableStateOf(placeholder != null) }
    LaunchedEffect(frames, wantsToPlay, seeks) {
        // En pause, la première image sur ce nouvel écran est la suivante : on garde la photo exacte
        // tant que la lecture ne repart pas (ou qu'on ne saute pas ailleurs dans la vidéo).
        if (frames > framesAtStart && (wantsToPlay || seeks != seeksAtStart)) {
            delay(120) // la première image met encore quelques images d'écran à apparaître
            covering = false
        }
    }
    LaunchedEffect(Unit) {
        delay(1_000) // au cas où (vidéo en pause : pas de nouvelle image tant qu'on ne relance pas)
        if (PlayerHolder.isPlaying.value) covering = false
    }

    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(if (ownSurface) R.layout.player_surface else R.layout.player_texture, null) as PlayerView).apply {
                    resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    subtitleView?.let { captions ->
                        styleCaptions(ctx, captions)
                        // La hauteur de référence est celle de l'image (le parent), pas celle des sous-titres
                        (captions.parent as? View)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> liftCaptions(captions) }
                    }
                }
            },
            update = { view ->
                view.player = PlayerHolder.get(context)
                VideoFrames.attachTexture(view.videoSurfaceView as? TextureView)
                view.subtitleView?.let { captions ->
                    captions.tag = captionLift
                    liftCaptions(captions)
                }
            },
            onRelease = { view ->
                VideoFrames.detachTexture(view.videoSurfaceView as? TextureView)
                view.player = null
            },
        )
        if (covering && placeholder != null) {
            Image(
                placeholder,
                contentDescription = null,
                contentScale = if (zoom) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Les sous-titres de YouTube (TTML) arrivent souvent avec leur propre position, que le réglage
 * « bottomPaddingFraction » ignore. Une marge en bas raccourcit la zone où TOUS les sous-titres
 * se placent : ils remontent donc tous, positionnés ou non. (Un padding les fait disparaître.)
 */
@OptIn(UnstableApi::class)
private fun liftCaptions(view: SubtitleView) {
    val parentHeight = (view.parent as? View)?.height ?: return
    val px = ((view.tag as? Float ?: 0f) * parentHeight).toInt()
    val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
    if (params.bottomMargin != px) {
        params.bottomMargin = px
        view.post { view.layoutParams = params } // pas de nouvelle mise en page pendant une mise en page
    }
}

/**
 * Sous-titres à la Mikeneko (police arrondie, fond sombre adouci), sauf si la personne a
 * réglé ses sous-titres dans les paramètres d'accessibilité d'Android : on respecte alors les siens.
 */
@OptIn(UnstableApi::class)
private fun styleCaptions(context: Context, view: SubtitleView) {
    val captioning = context.getSystemService(CaptioningManager::class.java)
    if (captioning?.isEnabled == true) {
        view.setUserDefaultStyle()
        view.setUserDefaultTextSize()
        return
    }
    view.setStyle(
        CaptionStyleCompat(
            android.graphics.Color.WHITE,
            0xB3141210.toInt(), // fond « nuit » à 70 %
            android.graphics.Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_NONE,
            android.graphics.Color.TRANSPARENT,
            ResourcesCompat.getFont(context, R.font.mplus_rounded_bold),
        ),
    )
}

/**
 * Le mini-lecteur PiP dans l'app : la vidéo joue dans une petite fenêtre 16:9
 * avec des oreilles de chat. Un tap montre les commandes en liquid glass.
 */
@Composable
fun MiniPip(modifier: Modifier = Modifier, onExpand: () -> Unit, onClose: () -> Unit) {
    var controls by remember { mutableStateOf(false) }
    // Les commandes se cachent seules après quelques secondes ; chaque appui relance le minuteur
    var poke by remember { mutableIntStateOf(0) }
    LaunchedEffect(controls, poke) {
        if (controls) {
            delay(MINI_CONTROLS_MS)
            controls = false
        }
    }
    val playing by PlayerHolder.playRequested.collectAsState() // pas isPlaying : faux pendant un chargement
    var progress by remember { mutableFloatStateOf(0f) }
    val backdrop = rememberBackdrop()
    val hideLabel = stringResource(R.string.pip_hide_controls)
    val showLabel = stringResource(R.string.pip_show_controls)
    val scope = rememberCoroutineScope()
    // Photo de la vidéo posée par-dessus juste avant d'agrandir / fermer : sinon la surface
    // vidéo du mini-lecteur, qui perd sa source, ressort en partie noire le temps du changement.
    var frozen by remember { mutableStateOf<ImageBitmap?>(null) }
    var leaving by remember { mutableStateOf(false) }
    // Fermeture : 0 → 1, la bulle se gonfle puis éclate en gouttelettes
    val popping = remember { Animatable(0f) }

    /** Fermer en éclatant comme une bulle (le son se coupe tout de suite). */
    fun pop() {
        if (leaving) return
        leaving = true
        controls = false
        frozen = VideoFrames.snapshot()?.asImageBitmap()
        PlayerHolder.pause()
        scope.launch {
            popping.animateTo(1f, tween(POP_MS, easing = LinearEasing))
            onClose()
        }
    }

    fun leave(action: () -> Unit) {
        if (leaving) return
        leaving = true
        frozen = VideoFrames.snapshot()?.asImageBitmap()
        scope.launch {
            // Deux images : la photo est vraiment à l'écran avant que la vidéo change de surface
            withFrameNanos { }
            withFrameNanos { }
            action()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val (position, duration) = PlayerHolder.progress()
            progress = if (duration > 0) position.toFloat() / duration else 0f
            delay(500)
        }
    }

    DisposableEffect(Unit) { onDispose { VideoMorph.miniBounds = null } }

    // Pendant le morph vers le mini-lecteur, c'est la photo qui arrive : on le cache dessous
    Box(modifier.size(MiniPipSize).graphicsLayer { alpha = if (VideoMorph.hidesMini()) 0f else 1f }) {
        // Le corps du mini-lecteur : il se gonfle puis disparaît quand la bulle éclate
        Box(
            Modifier.matchParentSize().graphicsLayer {
                val p = popping.value
                val inflate = (p / POP_INFLATE).coerceIn(0f, 1f)
                val burst = ((p - POP_INFLATE) / (POP_BURST_END - POP_INFLATE)).coerceIn(0f, 1f)
                val grown = 1f + 0.16f * inflate * inflate
                scaleX = grown * (1f - burst)
                scaleY = (grown - 0.05f * inflate) * (1f - burst)
                alpha = 1f - burst
            },
        ) {
            // Les oreilles poussent en « boing » quand le mini-lecteur atterrit (après le morph)
            val hidden = VideoMorph.hidesMini()
            val ears = remember { Animatable(if (hidden) 0f else 1f) }
            LaunchedEffect(hidden) {
                if (!hidden && ears.value < 1f) ears.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 240f))
            }
            // La tête de chat (dessin de l'utilisateur, 05/11) : un cadre crème autour de la vidéo, dont
            // la silhouette monte en oreilles aux coins du haut, l'intérieur des oreilles en rose
            CatHeadFrame(Modifier.matchParentSize(), ears = { ears.value })
            val shape = RoundedCornerShape(MINI_VIDEO_CORNER)
            Box(
                Modifier
                    .padding(start = MINI_FRAME, top = MINI_EAR_HEIGHT + MINI_FRAME)
                    .size(MINI_VIDEO_WIDTH, MINI_VIDEO_WIDTH * 9f / 16f)
                    .onGloballyPositioned { VideoMorph.miniBounds = it.boundsInRoot() }
                    .border(1.2.dp, Pelage.Contour, shape)
                    .clip(shape)
                    .background(Pelage.Nuit),
            ) {
                Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                    VideoSurface(Modifier.fillMaxSize(), zoom = true)
                    frozen?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = if (controls) hideLabel else showLabel }
                        .clickable { controls = !controls },
                )
                // Les commandes et la barre de temps arrivent et repartent en fondu (comme sur le grand lecteur)
                androidx.compose.animation.AnimatedVisibility(
                    controls,
                    Modifier.matchParentSize(),
                    enter = fadeIn(tween(340, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(480, easing = FastOutSlowInEasing)),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().background(Color(0x61141210)))
                        // 3.2.1 : lecture/pause en haut à gauche, agrandir au centre (inversés)
                        GlassCircleButton(backdrop, MkIcons.Expand, stringResource(R.string.expand_video), Modifier.align(Alignment.Center), size = 44.dp) { leave(onExpand) }
                        GlassCircleButton(backdrop, if (playing) MkIcons.Pause else MkIcons.Play, stringResource(if (playing) R.string.pause else R.string.play), Modifier.align(Alignment.TopStart).padding(6.dp), size = 44.dp) {
                            PlayerHolder.togglePlay()
                            poke++
                        }
                        VideoIconButton(MkIcons.Close, stringResource(R.string.close_mini_player), Modifier.align(Alignment.TopEnd).padding(6.dp)) { pop() }
                        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.3f))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(Pelage.Creme))
                        }
                    }
                }
            }
        }
            // Les gouttelettes de l'éclatement (dessinées autour, hors du cadre)
            Canvas(Modifier.matchParentSize()) {
                val p = popping.value
                if (p <= POP_INFLATE) return@Canvas
                val d = ((p - POP_INFLATE) / (1f - POP_INFLATE)).coerceIn(0f, 1f)
                val travel = 1f - (1f - d) * (1f - d) // part vite, ralentit
                val center = Offset(size.width / 2f, size.height * 0.56f)
                val reach = size.width * 0.75f
                for (i in 0 until POP_DROPS) {
                    val angle = (i / POP_DROPS.toFloat()) * 2f * PI.toFloat() + 0.3f
                    val far = reach * (0.7f + 0.3f * ((i * 37) % 10) / 10f) // pas toutes à la même distance
                    val dropCenter = center + Offset(cos(angle), sin(angle) * 0.75f) * (far * travel)
                    val radius = 9.dp.toPx() * (1f - d) * (if (i % 2 == 0) 1f else 0.7f)
                    if (radius > 0f) {
                        drawCircle(if (i % 3 == 0) Pelage.Roux else Pelage.Creme, radius, dropCenter, alpha = 1f - d * d)
                    }
                }
            }
    }
}

/**
 * La vignette d'aperçu : l'image de la vidéo à [positionMs], découpée dans les planches de YouTube
 * (une planche = des dizaines d'images ; chacune n'est téléchargée qu'une fois), et dessous le chapitre et le temps.
 */
@Composable
fun SeekPreview(frames: Frameset?, positionMs: Long, chapters: List<Chapter> = emptyList()) {
    val context = LocalContext.current
    val bounds = frames?.let { runCatching { it.getFrameBoundsAt(positionMs) }.getOrNull() }
    val url = bounds?.let { frames.urls.getOrNull(it[0]) }
    val pages = remember(frames) { mutableStateMapOf<String, ImageBitmap>() }
    // La dernière image affichée reste pendant qu'une nouvelle planche arrive
    var shown by remember(frames) { mutableStateOf<Pair<ImageBitmap, IntArray>?>(null) }
    LaunchedEffect(url) {
        if (url == null || url in pages) return@LaunchedEffect
        val result = runCatching { SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).build()) }.getOrNull()
        (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()?.let { pages[url] = it }
    }
    val page = url?.let { pages[it] }
    if (page != null && bounds != null) shown = page to bounds
    val shape = RoundedCornerShape(12.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (frames != null) {
            Box(Modifier.size(160.dp, 90.dp).clip(shape).background(Color.Black).border(2.dp, Pelage.Creme, shape)) {
                shown?.let { (bitmap, b) ->
                    Canvas(Modifier.fillMaxSize()) {
                        val left = b[1].coerceIn(0, bitmap.width - 1)
                        val top = b[2].coerceIn(0, bitmap.height - 1)
                        val w = (b[3] - b[1]).coerceIn(1, bitmap.width - left)
                        val h = (b[4] - b[2]).coerceIn(1, bitmap.height - top)
                        drawImage(bitmap, srcOffset = IntOffset(left, top), srcSize = IntSize(w, h), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    }
                }
            }
        }
        chapters.at(positionMs)?.let {
            Text(
                it.title,
                Modifier.padding(top = 4.dp).widthIn(max = 220.dp),
                style = TextStyle(fontFamily = Rounded, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            formatClock(positionMs),
            Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 2.dp),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

// ---- La tête de chat du mini-lecteur ----

/** Combien de temps les commandes du mini-lecteur restent affichées sans qu'on y touche. */
private const val MINI_CONTROLS_MS = 3_000L

/** Hauteur des oreilles au-dessus du cadre, épaisseur du cadre, largeur et coins de la vidéo. */
private val MINI_EAR_HEIGHT = 30.dp
private val MINI_FRAME = 6.dp
private val MINI_VIDEO_WIDTH = 168.dp
private val MINI_VIDEO_CORNER = 18.dp
/** Largeur d'une oreille à sa base, retrait de sa pointe, et rayon des coins du bas de la tête. */
private val MINI_EAR_WIDTH = 52.dp
private val MINI_EAR_TIP_IN = 13.dp
private val MINI_HEAD_CORNER = MINI_VIDEO_CORNER + MINI_FRAME

/**
 * Le cadre en tête de chat calico du mini-lecteur, comme le chat du logo ([MiniPipSize] : oreilles
 * comprises) : tête blanche, oreille et tache gris foncé à gauche (intérieur plus foncé), oreille et
 * tache rousses à droite (intérieur clair), contour sombre. Les oreilles prolongent les côtés du
 * cadre. [ears] : 0 = pas d'oreilles (elles poussent en « boing » à l'atterrissage du morph), 1 = entières.
 */
@Composable
private fun CatHeadFrame(modifier: Modifier, ears: () -> Float) {
    Canvas(modifier) {
        val e = ears().coerceAtLeast(0f)
        val head = catHeadPath(this, e)
        val top = MINI_EAR_HEIGHT.toPx()
        val earW = MINI_EAR_WIDTH.toPx()
        // Une ombre douce sous la tête
        translate(top = 3.dp.toPx()) { drawPath(head, Color.Black.copy(alpha = 0.3f)) }
        drawPath(head, Pelage.Creme)
        // Les taches calico, découpées par la tête : grise sur l'oreille et le coin gauche, rousse à droite
        clipPath(head) {
            drawOval(
                Pelage.GrisChat,
                topLeft = Offset(-earW * 0.55f, -top),
                size = Size(earW * 1.75f, top * 2f + 22.dp.toPx()),
            )
            drawOval(
                Pelage.RouxChat,
                topLeft = Offset(size.width - earW * 1.15f, -top),
                size = Size(earW * 1.6f, top * 2f + 34.dp.toPx()),
            )
        }
        drawPath(head, Pelage.Contour, style = Stroke(width = 1.8.dp.toPx(), join = StrokeJoin.Round))
        // L'intérieur des oreilles : un triangle droit qui pointe vers la pointe de l'oreille
        // (plus foncé dans l'oreille grise, clair dans la rousse, comme le logo)
        if (e > 0.05f) {
            val tipY = top - top * e
            listOf(false, true).forEach { right ->
                fun x(v: Float) = if (right) size.width - v else v
                val a = Offset(x(7.dp.toPx()), top + 4.dp.toPx())
                val t = Offset(x(MINI_EAR_TIP_IN.toPx() + 3.dp.toPx()), tipY + 9.dp.toPx() * e)
                val c = Offset(x(earW - 17.dp.toPx()), top + 2.dp.toPx())
                val inner = roundedPolygon(listOf(a, t, c), listOf(3.dp.toPx(), 4.dp.toPx(), 3.dp.toPx()))
                drawPath(inner, if (right) Pelage.Creme else Pelage.Contour)
            }
        }
    }
}

/** La silhouette de la tête : grandes oreilles arrondies qui prolongent les côtés, coins du bas arrondis. */
private fun catHeadPath(scope: DrawScope, ears: Float): Path = with(scope) {
    val w = size.width
    val h = size.height
    val top = MINI_EAR_HEIGHT.toPx()
    val earW = MINI_EAR_WIDTH.toPx()
    val tipY = top - top * ears
    val side = top + 12.dp.toPx()
    val tipIn = MINI_EAR_TIP_IN.toPx()
    val points = listOf(
        Offset(0f, h),
        Offset(0f, side),
        Offset(tipIn, tipY),
        Offset(earW, top),
        Offset(w - earW, top),
        Offset(w - tipIn, tipY),
        Offset(w, side),
        Offset(w, h),
    )
    val corner = MINI_HEAD_CORNER.toPx()
    val side2 = 12.dp.toPx()
    val tip = 11.dp.toPx()
    val dip = 12.dp.toPx()
    roundedPolygon(points, listOf(corner, side2, tip, dip, dip, tip, side2, corner))
}

/** Un polygone aux coins arrondis : chaque coin est remplacé par une courbe de rayon (environ) [radii]. */
private fun roundedPolygon(points: List<Offset>, radii: List<Float>): Path {
    val path = Path()
    val n = points.size
    for (i in 0 until n) {
        val corner = points[i]
        val before = points[(i + n - 1) % n]
        val after = points[(i + 1) % n]
        val toBefore = before - corner
        val toAfter = after - corner
        // Pas plus de la moitié de chaque côté, pour que deux coins voisins ne se chevauchent pas
        val d1 = minOf(radii[i], toBefore.getDistance() / 2f)
        val d2 = minOf(radii[i], toAfter.getDistance() / 2f)
        val start = corner + toBefore * (d1 / toBefore.getDistance().coerceAtLeast(0.001f))
        val end = corner + toAfter * (d2 / toAfter.getDistance().coerceAtLeast(0.001f))
        if (i == 0) path.moveTo(start.x, start.y) else path.lineTo(start.x, start.y)
        path.quadraticTo(corner.x, corner.y, end.x, end.y)
    }
    path.close()
    return path
}
