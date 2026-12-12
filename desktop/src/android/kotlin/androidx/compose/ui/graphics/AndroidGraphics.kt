package androidx.compose.ui.graphics

/** Les ponts Android → Compose, version Linux (Skia des deux côtés). */
fun android.graphics.RenderEffect.asComposeRenderEffect(): RenderEffect = filter.asComposeRenderEffect()

fun android.graphics.Bitmap.asImageBitmap(): ImageBitmap = skia.asComposeImageBitmap()

internal val android.graphics.Bitmap.skia: org.jetbrains.skia.Bitmap get() = android.graphics.BitmapSkia.of(this)
