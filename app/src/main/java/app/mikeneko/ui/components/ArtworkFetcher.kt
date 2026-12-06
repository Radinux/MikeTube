package app.mikeneko.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.mikeneko.data.AlbumArt
import app.mikeneko.data.Artwork
import app.mikeneko.data.MusicCollection
import app.mikeneko.data.VideoItem
import coil3.ImageLoader
import coil3.fetch.Fetcher
import coil3.key.Keyer
import coil3.request.Options
import coil3.toUri

/**
 * Coil charge une [Artwork] comme son adresse, mais la range sous sa clé stable (4.0.0) : en mémoire
 * ([Key]) et sur le disque (la clé passée au téléchargement). La liste, la capsule et le lecteur
 * affichent ainsi exactement la même image d'un morceau.
 */
class ArtworkFetcher {
    class Factory : Fetcher.Factory<Artwork> {
        override fun create(data: Artwork, options: Options, imageLoader: ImageLoader): Fetcher? =
            imageLoader.components.newFetcher(data.url.toUri(), options.copy(diskCacheKey = KEY + data.key), imageLoader)?.first
    }

    class Key : Keyer<Artwork> {
        override fun key(data: Artwork, options: Options): String = KEY + data.key
    }

    private companion object {
        const val KEY = "pochette:"
    }
}

/**
 * La pochette d'un morceau à afficher (voir [AlbumArt]) ; suit les pochettes d'album apprises, et
 * demande celle de son album quand elle manque.
 */
@Composable
fun rememberArtwork(track: VideoItem?): Artwork? {
    val covers by AlbumArt.covers.collectAsState()
    val albumId = track?.albumId
    val cover = albumId?.let { covers[it] }
    if (albumId != null && cover == null && !AlbumArt.isGoogleImage(track.thumbnail)) {
        LaunchedEffect(albumId) { AlbumArt.want(albumId) }
    }
    return remember(track?.url, track?.thumbnail, albumId, cover) { track?.let(AlbumArt::of) }
}

/** Pareil à partir de ce qu'on sait du morceau en cours (adresse d'image, album, vidéo). */
@Composable
fun rememberArtwork(url: String?, albumId: String?, videoId: String?): Artwork? {
    val covers by AlbumArt.covers.collectAsState()
    val cover = albumId?.let { covers[it] }
    if (albumId != null && cover == null && !AlbumArt.isGoogleImage(url)) {
        LaunchedEffect(albumId) { AlbumArt.want(albumId) }
    }
    return remember(url, albumId, videoId, cover) { AlbumArt.of(url, albumId, videoId) }
}

/** La pochette d'un album (recherche, bibliothèque, page d'artiste). */
@Composable
fun rememberArtwork(album: MusicCollection): Artwork? {
    val covers by AlbumArt.covers.collectAsState()
    val cover = album.albumId?.let { covers[it] }
    return remember(album.url, album.thumbnail, album.albumId, cover) { AlbumArt.of(album) }
}

/** La pochette du morceau en cours (lecteur, capsule) : la même que dans les listes. */
fun app.mikeneko.player.NowPlaying.artwork(): Artwork? =
    if (app.mikeneko.data.LocalMusic.isLocal(url)) thumbnail?.let { Artwork(it, it) } else AlbumArt.of(thumbnail, albumId, videoId)

@Composable
fun rememberArtwork(now: app.mikeneko.player.NowPlaying?): Artwork? {
    val covers by AlbumArt.covers.collectAsState()
    val albumId = now?.albumId
    val cover = albumId?.let { covers[it] }
    if (albumId != null && cover == null && !AlbumArt.isGoogleImage(now.thumbnail)) {
        LaunchedEffect(albumId) { AlbumArt.want(albumId) }
    }
    return remember(now?.url, now?.thumbnail, albumId, cover) { now?.artwork() }
}
