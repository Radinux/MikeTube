package app.mikeneko.ui.components

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import app.mikeneko.data.Playlist
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.toBitmap
import java.io.File

// Jumeau Linux de PlaylistArt.kt : la mosaïque dessinée avec Skia au lieu des Bitmap d'Android.

/**
 * La pochette d'une playlist perso, en mosaïque : les pochettes de ses 4 premiers morceaux (2.4.0).
 * Coil la fabrique comme n'importe quelle image (voir [PlaylistArtFetcher]), donc elle s'affiche
 * partout où une pochette s'affiche.
 */
data class PlaylistArt(val urls: List<Any>)

/**
 * Ce qu'il faut afficher comme pochette d'une playlist : la photo choisie, sinon la mosaïque des
 * 4 premières pochettes (différentes), sinon la seule pochette, sinon rien (icône).
 */
fun Playlist.coverModel(): Any? {
    cover?.let { path -> File(path).takeIf { it.exists() }?.let { return it } }
    val thumbs = items.mapNotNull { app.mikeneko.data.AlbumArt.of(it) }.distinctBy { it.key }
    return if (thumbs.size >= 4) PlaylistArt(thumbs.take(4)) else thumbs.firstOrNull()
}

class PlaylistArtFetcher(
    private val art: PlaylistArt,
    private val options: Options,
    private val imageLoader: ImageLoader,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val half = SIDE / 2
        val out = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(SIDE, SIDE)) }
        val canvas = Canvas(out)
        canvas.clear(0xFF2B1A12.toInt()) // roux sombre, le temps qu'une case manque
        art.urls.take(4).forEachIndexed { i, url ->
            val request = ImageRequest.Builder(options.context).data(url).size(half, half).build()
            val bitmap = (imageLoader.execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@forEachIndexed
            // Chaque pochette recadrée au carré, au centre
            val side = minOf(bitmap.width, bitmap.height)
            val src = Rect.makeXYWH(((bitmap.width - side) / 2).toFloat(), ((bitmap.height - side) / 2).toFloat(), side.toFloat(), side.toFloat())
            val x = (i % 2) * half
            val y = (i / 2) * half
            canvas.drawImageRect(Image.makeFromBitmap(bitmap), src, Rect.makeXYWH(x.toFloat(), y.toFloat(), half.toFloat(), half.toFloat()))
        }
        return ImageFetchResult(image = out.asImage(), isSampled = false, dataSource = DataSource.MEMORY)
    }

    class Factory : Fetcher.Factory<PlaylistArt> {
        override fun create(data: PlaylistArt, options: Options, imageLoader: ImageLoader): Fetcher =
            PlaylistArtFetcher(data, options, imageLoader)
    }

    /** La clé du cache mémoire : les 4 adresses (la mosaïque change quand les premiers morceaux changent). */
    class Key : Keyer<PlaylistArt> {
        override fun key(data: PlaylistArt, options: Options): String =
            "mosaique:" + data.urls.joinToString("|") { if (it is app.mikeneko.data.Artwork) it.key else it.toString() }
    }

    private companion object {
        const val SIDE = 512
    }
}
