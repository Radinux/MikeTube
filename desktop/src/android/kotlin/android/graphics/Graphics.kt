package android.graphics

import java.io.InputStream
import java.io.OutputStream
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** Une image en mémoire (Android), sur une image Skia. */
class Bitmap internal constructor(internal val skia: org.jetbrains.skia.Bitmap) {
    val width: Int get() = skia.width
    val height: Int get() = skia.height
    fun getPixel(x: Int, y: Int): Int = skia.getColor(x, y)

    fun compress(format: CompressFormat, quality: Int, out: OutputStream): Boolean {
        val image = org.jetbrains.skia.Image.makeFromBitmap(skia)
        val data = image.encodeToData(if (format == CompressFormat.PNG) EncodedImageFormat.PNG else EncodedImageFormat.JPEG, quality) ?: return false
        out.write(data.bytes)
        return true
    }

    enum class Config { ARGB_8888, RGB_565 }
    enum class CompressFormat { JPEG, PNG, WEBP }

    companion object {
        fun createBitmap(width: Int, height: Int, config: Config): Bitmap =
            Bitmap(org.jetbrains.skia.Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(width, height)) })

        fun createScaledBitmap(src: Bitmap, width: Int, height: Int, filter: Boolean): Bitmap {
            val out = createBitmap(width, height, Config.ARGB_8888)
            org.jetbrains.skia.Canvas(out.skia).drawImageRect(
                org.jetbrains.skia.Image.makeFromBitmap(src.skia),
                org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()),
            )
            return out
        }

        fun fromSkia(bitmap: org.jetbrains.skia.Bitmap) = Bitmap(bitmap)
    }
}

object BitmapFactory {
    class Options {
        @JvmField var inJustDecodeBounds = false
        @JvmField var inSampleSize = 1
        @JvmField var outWidth = 0
        @JvmField var outHeight = 0
    }

    fun decodeByteArray(bytes: ByteArray, offset: Int, length: Int, opts: Options? = null): Bitmap? = runCatching {
        val image = org.jetbrains.skia.Image.makeFromEncoded(bytes.copyOfRange(offset, offset + length))
        if (opts != null) { opts.outWidth = image.width; opts.outHeight = image.height }
        if (opts?.inJustDecodeBounds == true) return null
        val sample = (opts?.inSampleSize ?: 1).coerceAtLeast(1)
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(image.width / sample, image.height / sample)) }
        org.jetbrains.skia.Canvas(bitmap).drawImageRect(image, org.jetbrains.skia.Rect.makeWH(bitmap.width.toFloat(), bitmap.height.toFloat()))
        Bitmap(bitmap)
    }.getOrNull()

    fun decodeStream(stream: InputStream?, outPadding: Rect? = null, opts: Options? = null): Bitmap? {
        val bytes = stream?.readBytes() ?: return null
        return decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun decodeFile(path: String, opts: Options? = null): Bitmap? = runCatching { java.io.File(path).readBytes() }.getOrNull()?.let { decodeByteArray(it, 0, it.size, opts) }
}

class Rect(@JvmField var left: Int = 0, @JvmField var top: Int = 0, @JvmField var right: Int = 0, @JvmField var bottom: Int = 0)

/** Un shader AGSL d'Android : c'est du SkSL, que Skia (le moteur de Compose sur Linux) compile tel quel. */
class RuntimeShader(source: String) {
    internal val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(source))
    fun setFloatUniform(name: String, value: Float) = builder.uniform(name, value)
    fun setFloatUniform(name: String, a: Float, b: Float) = builder.uniform(name, a, b)
    fun setFloatUniform(name: String, a: Float, b: Float, c: Float) = builder.uniform(name, a, b, c)
    fun setFloatUniform(name: String, a: Float, b: Float, c: Float, d: Float) = builder.uniform(name, a, b, c, d)
    fun setFloatUniform(name: String, values: FloatArray) = builder.uniform(name, values)
    fun setIntUniform(name: String, value: Int) = builder.uniform(name, value)
}

open class Shader {
    enum class TileMode(internal val skia: FilterTileMode) { CLAMP(FilterTileMode.CLAMP), REPEAT(FilterTileMode.REPEAT), MIRROR(FilterTileMode.MIRROR), DECAL(FilterTileMode.DECAL) }
}

/** Un effet de rendu d'Android : un filtre d'image Skia. */
class RenderEffect internal constructor(val filter: ImageFilter) {
    companion object {
        fun createRuntimeShaderEffect(shader: RuntimeShader, uniformShaderName: String) =
            RenderEffect(ImageFilter.makeRuntimeShader(shader.builder, uniformShaderName, null))

        fun createBlurEffect(radiusX: Float, radiusY: Float, edgeTreatment: Shader.TileMode) =
            RenderEffect(ImageFilter.makeBlur(radiusX, radiusY, edgeTreatment.skia, null, null))

        /** [outer] appliqué au résultat de [inner], comme sur Android. */
        fun createChainEffect(outer: RenderEffect, inner: RenderEffect) = RenderEffect(ImageFilter.makeCompose(outer.filter, inner.filter))
    }
}

/** Pour les ponts de Compose (autre package). */
object BitmapSkia {
    fun of(bitmap: Bitmap): org.jetbrains.skia.Bitmap = bitmap.skia
}

/** Les conversions de couleurs d'Android (HSV), même formules. */
object Color {
    fun colorToHSV(color: Int, hsv: FloatArray) = RGBToHSV((color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF, hsv)

    fun RGBToHSV(red: Int, green: Int, blue: Int, hsv: FloatArray) {
        val r = red / 255f
        val g = green / 255f
        val b = blue / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        var h = when {
            d == 0f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        if (h < 0f) h += 360f
        hsv[0] = h
        hsv[1] = if (max == 0f) 0f else d / max
        hsv[2] = max
    }

    fun HSVToColor(hsv: FloatArray): Int = HSVToColor(0xFF, hsv)

    fun HSVToColor(alpha: Int, hsv: FloatArray): Int {
        val h = ((hsv[0] % 360f) + 360f) % 360f
        val s = hsv[1].coerceIn(0f, 1f)
        val v = hsv[2].coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1 - kotlin.math.abs((h / 60f) % 2f - 1))
        val m = v - c
        val (r, g, b) = when {
            h < 60 -> Triple(c, x, 0f)
            h < 120 -> Triple(x, c, 0f)
            h < 180 -> Triple(0f, c, x)
            h < 240 -> Triple(0f, x, c)
            h < 300 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (alpha shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    fun rgb(r: Int, g: Int, b: Int) = argb(255, r, g, b)
    const val TRANSPARENT = 0
    const val BLACK = -0x1000000
    const val WHITE = -1
}
