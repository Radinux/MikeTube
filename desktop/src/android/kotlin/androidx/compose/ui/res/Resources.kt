package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import app.mikeneko.R
import app.mikeneko.settings.AppLocale

@Composable
fun stringResource(id: Int, vararg formatArgs: Any): String = AppLocale.string(id, *formatArgs)

@Composable
fun pluralStringResource(id: Int, count: Int, vararg formatArgs: Any): String = AppLocale.plural(id, count, *formatArgs)

@Composable
fun stringArrayResource(id: Int): Array<String> = AppLocale.stringArray(id).toTypedArray()

/** Une image de l'appli (res/drawable*) : bitmap (png, webp) ou dessin vectoriel d'Android (xml). */
@Composable
fun painterResource(id: Int): Painter {
    val name = R.names[id]
    val png = listOf("png", "webp", "jpg").firstNotNullOfOrNull { ext -> R::class.java.getResourceAsStream("/drawable/$name.$ext") }
    if (png != null) return androidx.compose.runtime.remember(id) {
        BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(png.use { it.readBytes() }).toComposeImageBitmap())
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val vector = androidx.compose.runtime.remember(id) {
        R::class.java.getResourceAsStream("/drawable/$name.xml")!!.use { loadXmlImageVector(org.xml.sax.InputSource(it), density) }
    }
    return rememberVectorPainter(vector)
}
