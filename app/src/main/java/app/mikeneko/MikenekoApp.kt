package app.mikeneko

import app.mikeneko.data.LocalSync
import app.mikeneko.update.Notifier
import android.app.Application
import app.mikeneko.data.NewPipeDownloader
import app.mikeneko.player.OfflineCache
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.PlaylistDownloads
import app.mikeneko.settings.AppLocale
import app.mikeneko.settings.AppSettings
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okio.Path.Companion.toOkioPath
import org.schabi.newpipe.extractor.NewPipe

class MikenekoApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        AppSettings.init(this)
        app.mikeneko.data.Deletions.init(this) // avant les listes : ce qu'on retire est retenu pour la synchro (2.23.0)
        app.mikeneko.data.AlbumArt.init(this) // les pochettes d'album connues (4.0.0), avant le lecteur
        PlayerHolder.init(this)
        NewPipe.init(NewPipeDownloader.instance)
        AppLocale.init(this) // langue et pays des contenus, d'après les réglages
        // La sauvegarde hors ligne s'ouvre en fond (lire son index au premier morceau bloquerait l'écran)
        Thread { OfflineCache.warmUp(this) }.start()
        // Les shaders AGSL (verre, vague, halo) compilés en fond, une fois : plus de gel à l'ouverture du lecteur
        Thread {
            app.mikeneko.ui.glass.warmUpGlassShaders()
            Flavor.warmUp()
        }.start()
        PlaylistDownloads.init(this) // reprend les playlists à télécharger
        Notifier.createChannels(this) // notifications : mises à jour, nouvelles vidéos (2.10.0)
        Notifier.schedule(this)
        Flavor.start(this) // ce que cette appli lance en plus (MikeTune : l'analyse des morceaux)
        LocalSync.start(this) // les appareils liés se resynchronisent sur le même réseau (2.17.0)
        app.mikeneko.data.AutoSync.start(this) // et dès qu'on change quelque chose (2.19.2)
        app.mikeneko.data.YouTubeAccount.init(this) // le compte YouTube, s'il y en a un (4.3.0)
        app.mikeneko.data.NotForMe.init(this) // les morceaux écartés d'un appui sur la croix (4.3.2)
        app.mikeneko.data.AccountSync.start(this)
    }

    /**
     * Les miniatures : cache disque plafonné à 64 Mo (sinon Coil peut monter à 2 % du stockage, jusqu'à
     * 250 Mo), et le même client réseau que le reste de l'appli (connexions partagées).
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .eventListener(app.mikeneko.ui.BootCovers)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { NewPipeDownloader.client }))
                // Les GIF et WebP animés (les images des commentaires, 4.10.0). Avant Android 9, un WebP animé reste fixe
                if (android.os.Build.VERSION.SDK_INT >= 28) add(coil3.gif.AnimatedImageDecoder.Factory()) else add(coil3.gif.GifDecoder.Factory())
                // Les mosaïques des playlists perso (4 pochettes en une)
                add(app.mikeneko.ui.components.PlaylistArtFetcher.Factory())
                add(app.mikeneko.ui.components.PlaylistArtFetcher.Key())
                // Les pochettes des morceaux, sous une clé stable : la même image partout (4.0.0)
                add(app.mikeneko.ui.components.ArtworkFetcher.Factory())
                add(app.mikeneko.ui.components.ArtworkFetcher.Key())
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("coil3_disk_cache").toOkioPath())
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .build()
}
