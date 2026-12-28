package app.mikeneko.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Le shader de la vague en verre marche-t-il sur ce téléphone ? (AGSL : Android 13+). Il est compilé
 * une fois pour essayer : s'il échoue, la vague est dessinée sans verre au lieu de faire planter.
 */
val liquidWaveSupported: Boolean by lazy { sharedWaveShader != null }

/** Le shader de la vague, compilé une fois (comme celui du verre, 4.0.0) ; null s'il échoue. */
private val sharedWaveShader: Any? by lazy {
    if (Build.VERSION.SDK_INT >= 33) runCatching { WaveShader() }.getOrNull() else null
}

/**
 * Une vague en liquid glass (2.6.4) : sous sa crête, le fond de [backdrop] est réfracté comme sous
 * les boutons en verre (bord bombé, petite frange arc-en-ciel), teinté de [color], avec un reflet
 * sur la crête, et le verre s'efface vers le bas. Dans la fenêtre musique, [backdrop] est la page
 * derrière la fenêtre (2.6.6) : avec le voile de la fenêtre, la vague le redoublait (opaque, et la
 * réfraction d'un dégradé flou ne se voit pas).
 *
 * [levels] : une hauteur entre 0 et 1 par point de la vague ([WAVE_POINTS] points, de gauche à
 * droite), modifiée sur place ; [frame] est relu à chaque image pour redessiner sans recomposer.
 * La forme est la même courbe que `Path.quadraticTo` par les milieux (B-spline quadratique).
 */
@Composable
fun LiquidWave(
    backdrop: Backdrop,
    levels: FloatArray,
    frame: () -> Int,
    color: () -> Color,
    modifier: Modifier = Modifier,
    floor: Dp = 3.dp,
    bezel: Dp = 34.dp,
    refraction: Dp = 44.dp,
    /** Le flou de ce qui est derrière, et le voile posé dessus (4.11.0). */
    soften: Dp = 0.dp,
    veil: Color = Color.Transparent,
) {
    require(levels.size == WAVE_POINTS)
    var position by remember { mutableStateOf(Offset.Zero) }
    val shader = if (Build.VERSION.SDK_INT >= 33) sharedWaveShader as WaveShader? else null
    val crest = remember { FloatArray(WAVE_POINTS) }
    Box(
        modifier
            .onGloballyPositioned { position = it.positionInRoot() }
            .graphicsLayer {
                frame()
                if (shader != null && Build.VERSION.SDK_INT >= 33) {
                    val min = floor.toPx()
                    val h = size.height
                    for (i in 0 until WAVE_POINTS) crest[i] = h - (min + levels[i] * (h - min)).coerceAtMost(h)
                    renderEffect = shader.effect(size.width, h, crest, bezel.toPx(), refraction.toPx(), color()).asComposeRenderEffect()
                }
            },
    ) {
        // Dans sa propre couche : la page floutée est gardée d'une image à l'autre, seule la vague change
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    clip = true
                    if (soften > 0.dp && Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(soften.toPx(), soften.toPx(), TileMode.Clamp)
                }
                .drawBehind {
                    val offset = position - backdrop.origin
                    translate(-offset.x, -offset.y) { drawLayer(backdrop.layer) }
                    drawRect(veil)
                },
        )
    }
}

const val WAVE_POINTS = 40

@RequiresApi(33)
private class WaveShader {
    private val shader = RuntimeShader(LIQUID_WAVE_AGSL)

    fun effect(width: Float, height: Float, crest: FloatArray, bezel: Float, refraction: Float, color: Color): android.graphics.RenderEffect {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("crest", crest)
        var top = height
        for (y in crest) if (y < top) top = y
        shader.setFloatUniform("top", top)
        shader.setFloatUniform("bezel", bezel)
        shader.setFloatUniform("refraction", refraction)
        shader.setFloatUniform("tint", color.red, color.green, color.blue, 1f)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
    }
}

/**
 * La crête est une B-spline quadratique : entre les milieux de deux points, la courbe passe près du
 * point du milieu (exactement ce que dessine `quadraticTo` par les milieux), et des segments droits
 * aux deux bouts. Sous la crête : réfraction vers l'intérieur près du bord, teinte qui s'efface vers
 * le bas, reflet clair sur le bord. Au-dessus : transparent.
 */
private const val LIQUID_WAVE_AGSL = """
uniform shader content;
uniform float2 size;
uniform float crest[40];
uniform float bezel;
uniform float refraction;
uniform float4 tint;

uniform float top;

// La crête et sa pente (en y par pixel) en x, en une seule boucle (3.11.5) : avant, trois recherches de
// trois points chacune (9 boucles de 40 tours par pixel), même dans le vide au-dessus de la vague
float2 crestAt(float x) {
    float stepX = size.x / 39.0;
    float u = clamp(x / stepX, 0.0, 39.0);
    if (u <= 0.5) { return float2(mix(crest[0], crest[1], u), (crest[1] - crest[0]) / stepX); }
    if (u >= 38.5) { return float2(mix(crest[38], crest[39], u - 38.0), (crest[39] - crest[38]) / stepX); }
    int i = int(floor(u + 0.5));
    float t = u - (float(i) - 0.5);
    float a = 0.0;
    float b = 0.0;
    float c = 0.0;
    for (int j = 0; j < 40; j++) {
        if (j == i - 1) { a = crest[j]; }
        if (j == i) { b = crest[j]; }
        if (j == i + 1) { c = crest[j]; break; }
    }
    float y = 0.5 * (1.0 - t) * (1.0 - t) * a + (-t * t + t + 0.5) * b + 0.5 * t * t * c;
    float dy = (t - 1.0) * a + (1.0 - 2.0 * t) * b + t * c;
    return float2(y, dy / stepX);
}

half4 main(float2 coord) {
    // Au-dessus de la plus haute crête : rien à dessiner, sans rien calculer
    if (coord.y < top - 2.0) { return half4(0.0); }
    float2 cs = crestAt(coord.x);
    float cy = cs.x;
    float slope = cs.y;
    float d = (coord.y - cy) / sqrt(1.0 + slope * slope);
    if (d <= -1.0) { return half4(0.0); }
    float edge = clamp(d + 1.0, 0.0, 1.0); // bord adouci sur un pixel
    float2 outward = normalize(float2(slope, -1.0));
    // 4.11.0 : un bord plus bombé (la courbure descend plus loin sous la crête)
    float s = 1.0 - clamp(d / bezel, 0.0, 1.0);
    float bend = s * s;
    float2 offset = -outward * bend * refraction;
    // 4.3.1 : plus de frange arc-en-ciel (un décalage par couleur)
    float3 glass = float3(content.eval(coord + offset).rgb);
    // De la crête vers le bas de la vague : la teinte puis le verre s'effacent
    float depth = clamp((coord.y - cy) / max(size.y - cy, 1.0), 0.0, 1.0);
    float3 col = mix(glass * 0.92, tint.rgb, 0.26 * (1.0 - depth));
    // Reflet sur la crête, clair et un peu teinté
    float rim = 1.0 - smoothstep(0.0, 3.0, d);
    col = mix(col, mix(float3(1.0), tint.rgb, 0.35), rim * 0.8);
    // La lumière prise dans l'épaisseur du verre, sous la crête
    col += mix(float3(1.0), tint.rgb, 0.5) * (bend * 0.28);
    col = min(col, float3(1.0));
    float alpha = edge * (1.0 - smoothstep(0.1, 1.0, depth)) * 0.9;
    return half4(half3(col * alpha), half(alpha));
}
"""
