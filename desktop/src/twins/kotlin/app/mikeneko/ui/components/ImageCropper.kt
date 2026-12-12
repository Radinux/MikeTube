package app.mikeneko.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * Jumeau Linux : pas encore d'écran de recadrage ; l'image choisie est recadrée au centre, au bon rapport, et
 * réduite à [maxSide].
 */
@Composable
fun ImageCropper(
    uri: Uri,
    aspect: Float,
    round: Boolean,
    maxSide: Int,
    onDismiss: () -> Unit,
    onCrop: (Bitmap) -> Unit,
) {
    LaunchedEffect(uri) {
        val file = uri.file()
        val source = file?.let { BitmapFactory.decodeFile(it.path) }
        if (source == null) return@LaunchedEffect onDismiss()
        val w = source.width
        val h = source.height
        val (cw, ch) = if (w / h.toFloat() > aspect) (h * aspect).toInt() to h else w to (w / aspect).toInt()
        val scale = minOf(1f, maxSide / maxOf(cw, ch).toFloat())
        val out = Bitmap.createBitmap((cw * scale).toInt(), (ch * scale).toInt(), Bitmap.Config.ARGB_8888)
        org.jetbrains.skia.Canvas(android.graphics.BitmapSkia.of(out)).drawImageRect(
            org.jetbrains.skia.Image.makeFromBitmap(android.graphics.BitmapSkia.of(source)),
            org.jetbrains.skia.Rect.makeXYWH(((w - cw) / 2).toFloat(), ((h - ch) / 2).toFloat(), cw.toFloat(), ch.toFloat()),
            org.jetbrains.skia.Rect.makeWH(out.width.toFloat(), out.height.toFloat()),
        )
        onCrop(out)
    }
}
