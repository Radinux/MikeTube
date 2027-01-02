package app.mikeneko.ui.glass

import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

/**
 * Le « derrière » que le verre réfracte : on enregistre le contenu d'un écran
 * dans un GraphicsLayer, puis chaque morceau de verre le redessine déformé.
 *
 * Règle d'or : un LiquidGlass ne doit jamais être DANS la source qu'il réfracte.
 * Et la source doit être opaque (mettre son fond après backdropSource) : sinon ce qui est
 * réellement derrière le verre transparaît, net, à travers la copie déformée.
 */
class Backdrop internal constructor(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
        internal set
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

fun Modifier.backdropSource(backdrop: Backdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * Un morceau de liquid glass : réfraction sur les bords bombés (AGSL, Android 13+),
 * léger arc-en-ciel, reflet de bord. Sous Android 12 : verre dépoli. En dessous : verre teinté.
 *
 * 4.0.0 : toujours un léger verre dépoli en plus ([LIGHT_FROST] de flou sous la réfraction, et un voile
 * laiteux) : le verre se détache du fond partout, et reste visible avant Android 13 (avant Android 12,
 * sans flou possible, le voile est plus marqué).
 */
@Composable
fun LiquidGlass(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 34.dp,
    bezel: Dp = 22.dp,
    refraction: Dp = 22.dp,
    tint: Color = Color(0x4D100D0B),
    shadowElevation: Dp = 14.dp,
    /** Effet loupe au centre du verre (1 = aucun, 1.5 = grossi de 50 %). Android 13+ seulement. */
    magnification: Float = 1f,
    /** Verre dépoli : floute ce qui est derrière (avant la réfraction). Pour les panneaux avec du texte. */
    frost: Dp = 0.dp,
    /**
     * La part de verre liquide (4.4.2, lue au dessin) : 1 = la réfraction des bords ; 0 = plus de réfraction,
     * juste le verre dépoli (la fenêtre musique ouverte). Entre les deux, la réfraction s'atténue.
     */
    liquid: () -> Float = { 1f },
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    var position by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(cornerRadius)
    // Un seul shader pour tous les verres (4.0.0) : avant, chaque verre compilait le sien en apparaissant,
    // une quinzaine d'un coup à l'ouverture du lecteur (et de la page derrière à sa fermeture) : gels
    val shader = if (Build.VERSION.SDK_INT >= 33) sharedGlassShader else null

    // Appui (4.4.3, comme les boutons du lecteur de musique) : le verre s'enfonce d'un bloc avec une micro-vibration,
    // puis rebondit en gelée. Avant : il s'écrasait vers le bas comme une goutte.
    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current
    val squish = remember { Animatable(1f) }
    LaunchedEffect(interaction) {
        interaction.interactions.collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    squish.animateTo(PRESSED_SCALE, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessHigh))
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    // Même un tap très court doit se voir : on finit d'enfoncer avant de rebondir
                    if (squish.value > PRESSED_SCALE + 0.02f) squish.animateTo(PRESSED_SCALE, tween(70))
                    squish.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = Spring.StiffnessMediumLow))
                }
            }
        }
    }
    // Plus touchable alors qu'il est enfoncé (4.17.0 : la pilule de la musique devient la fenêtre) : le lâcher peut ne
    // jamais arriver, et le verre restait plus petit
    LaunchedEffect(onClick == null) {
        if (onClick == null && squish.value != 1f) squish.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
    }

    Box(
        modifier
            .graphicsLayer {
                scaleX = squish.value
                scaleY = squish.value
            }
            .onGloballyPositioned { position = it.positionInRoot() }
            .shadow(shadowElevation, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick) else Modifier),
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val part = liquid().coerceIn(0f, 1f)
                    renderEffect = when {
                        // Plus de liquide : le dépoli seul (le flou), sans le shader de réfraction
                        part <= 0f && Build.VERSION.SDK_INT >= 31 -> maxOf(frost, LIGHT_FROST).toPx().let { BlurEffect(it, it, TileMode.Clamp) }
                        shader != null && Build.VERSION.SDK_INT >= 33 -> {
                            val glass = shader.effect(size.width, size.height, cornerRadius.toPx(), bezel.toPx(), refraction.toPx() * part, magnification)
                            // D'abord le flou (au moins le léger dépoli), puis la réfraction des bords par-dessus
                            val radius = maxOf(frost, LIGHT_FROST).toPx()
                            val blur = android.graphics.RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                            android.graphics.RenderEffect.createChainEffect(glass, blur).asComposeRenderEffect()
                        }
                        Build.VERSION.SDK_INT >= 31 -> maxOf(18f, frost.toPx()).let { BlurEffect(it, it, TileMode.Clamp) }
                        else -> null
                    }
                }
                .drawBehind {
                    val offset = position - backdrop.origin
                    translate(-offset.x, -offset.y) { drawLayer(backdrop.layer) }
                },
        )
        Box(Modifier.matchParentSize().background(tint))
        // Le voile du verre dépoli (4.0.0)
        Box(Modifier.matchParentSize().background(Color.White.copy(alpha = if (Build.VERSION.SDK_INT >= 31) FROST_VEIL else FROST_VEIL_FLAT)))
        // Reflet blanc pendant l'appui
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = ((1f - squish.value) / (1f - PRESSED_SCALE)).coerceIn(0f, 1f) }
                .background(Color.White.copy(alpha = 0.22f)),
        )
        Box(
            Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.32f)),
                    ),
                    shape = shape,
                ),
        )
        content()
    }
}

/**
 * Le relief d'un bord de verre bombé (4.11.0) : la lumière vient d'en haut à gauche, elle s'accroche au bord de ce côté
 * et l'ombre se pose en face ; le tout s'éteint sur [width] vers l'intérieur. [light] : la couleur de cette lumière. Des traits emboîtés, dessinés une fois :
 * rien n'est recalculé pendant que la musique joue.
 */
fun Modifier.convexEdge(cornerRadius: Dp, width: Dp, light: Color = Color.White): Modifier = drawWithCache {
    val brush = Brush.linearGradient(
        0f to light, 0.3f to light.copy(alpha = 0.35f), 0.5f to light.copy(alpha = 0f),
        0.7f to Color.Black.copy(alpha = 0.45f), 1f to Color.Black,
    )
    val step = width.toPx() / EDGE_STEPS
    onDrawBehind {
        for (i in 0 until EDGE_STEPS) {
            val inset = step * (i + 0.5f)
            val s = 1f - i / EDGE_STEPS.toFloat()
            drawRoundRect(
                brush,
                topLeft = Offset(inset, inset),
                size = Size(size.width - 2 * inset, size.height - 2 * inset),
                cornerRadius = CornerRadius((cornerRadius.toPx() - inset).coerceAtLeast(0f)),
                alpha = 0.42f * s * s * s,
                style = Stroke(step),
            )
        }
    }
}

private const val EDGE_STEPS = 20

/** Le léger dépoli de tout verre (4.0.0) : un flou discret, la réfraction reste lisible. */
private val LIGHT_FROST = 4.dp
/** Le voile laiteux du dépoli ; sans flou (avant Android 12), plus marqué pour que le verre se voie. */
private const val FROST_VEIL = 0.05f
private const val FROST_VEIL_FLAT = 0.12f

/** Taille du verre enfoncé (1 = pas d'écrasement). */
private const val PRESSED_SCALE = 0.89f

/**
 * Le shader du verre, compilé une fois pour toute l'appli ([warmUpGlassShaders] au démarrage, en
 * arrière-plan). Partagé sans risque : chaque verre règle ses valeurs puis crée son effet aussitôt, sur
 * le fil de l'écran, et l'effet garde une copie de ces valeurs.
 */
private val sharedGlassShader: GlassShader? by lazy { if (Build.VERSION.SDK_INT >= 33) runCatching { GlassShader() }.getOrNull() else null }

/** Compile le shader du verre hors de l'écran (au lancement de l'appli ; ceux de MikeTune : [app.mikeneko.Flavor.warmUp]). */
fun warmUpGlassShaders() {
    sharedGlassShader
}

@RequiresApi(33)
private class GlassShader {
    // 4.3.1 : le verre allégé ; s'il ne compile pas sur un téléphone, l'ancien (éprouvé) plutôt que pas de verre
    private val shader = runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrElse { RuntimeShader(LIQUID_GLASS_AGSL_SAFE) }

    fun effect(width: Float, height: Float, radius: Float, bezel: Float, refraction: Float, zoom: Float): android.graphics.RenderEffect {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("radius", minOf(radius, minOf(width, height) / 2f))
        shader.setFloatUniform("bezel", bezel)
        shader.setFloatUniform("refraction", refraction)
        shader.setFloatUniform("zoom", zoom.coerceAtLeast(0.1f))
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
    }
}

/**
 * Même idée que la maquette : bord bombé façon squircle, l'image près du bord est prise plus vers l'intérieur
 * (comme une lentille). 4.3.1, à la demande : plus de frange arc-en-ciel (un décalage par couleur, invisible),
 * un verre plus léger pour le GPU et un bord plus bombé :
 * - une seule lecture de l'image par pixel (trois avant), et aucune au-delà du bord : le milieu du verre lit
 *   l'image directement, sans calculer de normale ;
 * - la normale du bord se calcule d'un coup sur le rectangle arrondi (avant : quatre distances de plus par pixel) ;
 * - la courbure descend plus loin dans le bord et dévie 1,5 fois plus : le bord paraît plus bombé.
 */
private const val LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float refraction;
uniform float zoom;

half4 main(float2 coord) {
    float2 center = size * 0.5;
    float2 p = coord - center;
    // Distance au bord du rectangle arrondi (positive dedans)
    float2 q = abs(p) - center + float2(radius);
    float dist = radius - length(max(q, float2(0.0))) - min(max(q.x, q.y), 0.0);
    if (dist <= 0.0) {
        return content.eval(coord);
    }
    // Effet loupe : on lit l'image plus près du centre, elle paraît donc plus grande
    float2 base = center + p / zoom;
    if (dist >= bezel) {
        return content.eval(base);
    }
    // La normale : dans un coin, depuis le centre de l'arrondi ; le long d'un côté, perpendiculaire à lui
    float2 n = (q.x > 0.0 && q.y > 0.0) ? q : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float2 normal = normalize(n) * sign(p);
    float s = 1.0 - dist / bezel;
    float bend = s * s;
    return content.eval(base - normal * (bend * refraction * 1.5));
}
"""

/** Le verre d'avant 4.3.1 (sans la frange arc-en-ciel) : la roue de secours de [LIQUID_GLASS_AGSL]. */
private const val LIQUID_GLASS_AGSL_SAFE = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float refraction;
uniform float zoom;

float roundedBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 coord) {
    float2 center = size * 0.5;
    float2 p = coord - center;
    float dist = -roundedBox(p, center, radius);
    if (dist <= 0.0) {
        return content.eval(coord);
    }
    float2 grad = float2(
        roundedBox(p + float2(1.0, 0.0), center, radius) - roundedBox(p - float2(1.0, 0.0), center, radius),
        roundedBox(p + float2(0.0, 1.0), center, radius) - roundedBox(p - float2(0.0, 1.0), center, radius)
    );
    float2 normal = normalize(grad + float2(0.0001));
    float t = clamp(dist / bezel, 0.0, 1.0);
    float bend = pow(1.0 - t, 2.5);
    float2 base = center + p / zoom;
    return content.eval(base - normal * bend * refraction);
}
"""
