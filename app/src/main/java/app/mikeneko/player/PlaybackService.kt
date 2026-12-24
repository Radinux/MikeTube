package app.mikeneko.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import app.mikeneko.MainActivity
import app.mikeneko.cast.Cast
import app.mikeneko.cast.CastSessionPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import app.mikeneko.data.Downloads

/**
 * Garde la musique en vie écran éteint (mode radio) et affiche les contrôles
 * dans la notification et sur l'écran de verrouillage.
 */
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var cast: CastSessionPlayer? = null

    override fun onCreate() {
        super.onCreate()
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // 3.10.0 : une bibliothèque qu'on parcourt (les playlists, leurs morceaux), pour l'appli d'une montre
        // ou une appli compagnon : voir [MusicLibrary] et TECHNICAL-NOTES « The media API »
        val phone = SkipPlayer(PlayerHolder.get(this))
        val device = CastSessionPlayer().also { cast = it }
        val remote = SkipPlayer(device)
        val created = MediaLibrarySession.Builder(this, if (Cast.active) remote else phone, LibraryCallback(this))
            .setSessionActivity(openApp)
            .build()
        session = created
        // Pendant un cast, la session montre et commande l'appareil (4.6.1) ; ensuite, de nouveau le téléphone
        scope.launch {
            Cast.session.map { it?.phase == Cast.Phase.Connected }.distinctUntilChanged().collect { casting ->
                val player = if (casting) remote else phone
                if (created.player !== player) created.player = player
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /**
     * L'appli retirée des applis récentes : la musique s'arrête aussi, et l'appli quitte vraiment
     * (sa mémoire est libérée, la prochaine ouverture repart de zéro). Sauf si un téléchargement
     * tourne encore : lui doit pouvoir finir.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        PlayerHolder.reset()
        closeSession()
        stopSelf()
        val downloading = Downloads.tasks.value.any { it.status == Downloads.Status.EN_COURS || it.status == Downloads.Status.EN_ATTENTE } ||
            PlaylistDownloads.busy || app.mikeneko.Flavor.busy()
        if (!downloading) {
            // Le temps que la notification disparaisse, puis on quitte
            Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 300)
        }
    }

    private fun closeSession() {
        scope.cancel()
        cast?.close()
        cast = null
        session?.release()
        session = null
    }

    override fun onDestroy() {
        closeSession()
        super.onDestroy()
    }
}

/**
 * ExoPlayer ne joue qu'un élément à la fois (la file est dans [PlayerHolder]) : on annonce quand
 * même « suivant / précédent » au système, et on les renvoie vers la file de la radio (ou les
 * suggestions pour une vidéo). Les boutons apparaissent ainsi dans la notification, sur l'écran
 * de verrouillage et marchent avec les écouteurs.
 */
@OptIn(UnstableApi::class)
private class SkipPlayer(player: Player) : ForwardingPlayer(player) {
    private val skips = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    )

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon().addAll(*skips).build()

    override fun isCommandAvailable(command: Int): Boolean = command in skips || super.isCommandAvailable(command)

    /**
     * 3.10.0 : la playlist du morceau, pour les montres et les applis compagnon (voir TECHNICAL-NOTES,
     * « The media API ») : dans les extras (`app.mikeneko.PLAYLIST`, `app.mikeneko.PLAYLIST_ID`), et dans
     * l'album quand il est vide (c'est ce que les montres affichent sous le titre).
     */
    override fun getMediaMetadata(): MediaMetadata {
        val base = super.getMediaMetadata()
        val (id, name) = PlayerHolder.currentPlaylist() ?: return base
        val extras = android.os.Bundle(base.extras ?: android.os.Bundle()).apply {
            putString(EXTRA_PLAYLIST, name)
            putString(EXTRA_PLAYLIST_ID, id)
        }
        return base.buildUpon()
            .setExtras(extras)
            .apply { if (base.albumTitle.isNullOrBlank()) setAlbumTitle(name) }
            .build()
    }

    /** Le nom de la playlist comme titre de la file (le champ standard d'Android, `queueTitle`). */
    override fun getPlaylistMetadata(): MediaMetadata =
        PlayerHolder.currentPlaylist()?.let { (_, name) -> MediaMetadata.Builder().setTitle(name).build() } ?: super.getPlaylistMetadata()

    // Un morceau ou une playlist choisis depuis la bibliothèque (une montre…) : c'est Mikeneko qui lance
    // la lecture (sa file, ses sources), pas ExoPlayer avec des éléments sans adresse
    private fun library(items: List<MediaItem>): Boolean {
        val first = items.firstOrNull() ?: return false
        // La voix (4.4.9, « mets … sur MikeTune ») : un élément sans identifiant, avec ce qui a été dit
        val query = first.requestMetadata.searchQuery
        if (first.mediaId.isEmpty() && query != null) {
            PlayerHolder.playFromSearch(query)
            return true
        }
        if (VoiceSearch.isSearchId(first.mediaId)) {
            PlayerHolder.playFoundInSearch(first.mediaId)
            return true
        }
        val id = first.mediaId
        if (!MediaLibraryTree.isLibraryId(id)) return false
        PlayerHolder.playFromLibrary(id)
        return true
    }

    override fun setMediaItems(mediaItems: MutableList<MediaItem>) { if (!library(mediaItems)) super.setMediaItems(mediaItems) }
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) { if (!library(mediaItems)) super.setMediaItems(mediaItems, resetPosition) }
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) {
        if (!library(mediaItems.drop(startIndex.coerceAtLeast(0)).ifEmpty { mediaItems })) super.setMediaItems(mediaItems, startIndex, startPositionMs)
    }
    override fun setMediaItem(mediaItem: MediaItem) { if (!library(listOf(mediaItem))) super.setMediaItem(mediaItem) }
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) { if (!library(listOf(mediaItem))) super.setMediaItem(mediaItem, resetPosition) }
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) { if (!library(listOf(mediaItem))) super.setMediaItem(mediaItem, startPositionMs) }
    override fun addMediaItems(mediaItems: MutableList<MediaItem>) { if (!library(mediaItems)) super.addMediaItems(mediaItems) }
    override fun addMediaItems(index: Int, mediaItems: MutableList<MediaItem>) { if (!library(mediaItems)) super.addMediaItems(index, mediaItems) }

    override fun hasNextMediaItem() = true
    override fun hasPreviousMediaItem() = true
    override fun seekToNext() = PlayerHolder.skipFromSystem(forward = true)
    override fun seekToNextMediaItem() = PlayerHolder.skipFromSystem(forward = true)
    override fun seekToPrevious() = PlayerHolder.skipFromSystem(forward = false)
    override fun seekToPreviousMediaItem() = PlayerHolder.skipFromSystem(forward = false)
}

/** Les extras de la session média (3.10.0) : le nom et l'identifiant de la playlist du morceau. */
const val EXTRA_PLAYLIST = "app.mikeneko.PLAYLIST"
const val EXTRA_PLAYLIST_ID = "app.mikeneko.PLAYLIST_ID"

/**
 * La bibliothèque de la session (3.10.0) : la racine liste les playlists (Favoris d'abord, puis les
 * playlists perso), chaque playlist ses morceaux. Choisir un morceau lance sa playlist à partir de lui ;
 * une playlist, depuis le début (voir [SkipPlayer] et [PlayerHolder.playFromLibrary]).
 */
@OptIn(UnstableApi::class)
private class LibraryCallback(private val context: android.content.Context) : MediaLibrarySession.Callback {
    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (!MediaLibraryTree.isCar(browser.packageName)) return Futures.immediateFuture(LibraryResult.ofItem(MediaLibraryTree.root(context), params))
        // La voiture (4.4.8) : ses onglets, les playlists en grille et les morceaux en liste
        val extras = android.os.Bundle().apply {
            putBoolean("android.media.browse.SEARCH_SUPPORTED", true) // 4.4.9 : la recherche (clavier, voix)
            putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2)
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
        }
        val carParams = LibraryParams.Builder().setExtras(extras).build()
        return Futures.immediateFuture(LibraryResult.ofItem(MediaLibraryTree.carRoot(context), carParams))
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val all = MediaLibraryTree.children(context, parentId, car = MediaLibraryTree.isCar(browser.packageName))
            ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        val from = (page * pageSize).coerceIn(0, all.size)
        val to = (from + pageSize).coerceIn(from, all.size)
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params))
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val item = MediaLibraryTree.item(context, mediaId)
            ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        return Futures.immediateFuture(LibraryResult.ofItem(item, null))
    }

    // La recherche de la voiture (4.4.9) : les résultats sont cherchés, puis annoncés à la voiture qui les demande
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private val searches = java.util.concurrent.ConcurrentHashMap<String, List<MediaItem>>()

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        scope.launch {
            val results = runCatching { VoiceSearch.results(context, query) }.getOrDefault(emptyList())
            searches[query] = results
            session.notifySearchResultChanged(browser, query, results.size, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val future = com.google.common.util.concurrent.SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
        scope.launch {
            val all = searches[query] ?: runCatching { VoiceSearch.results(context, query) }.getOrDefault(emptyList()).also { searches[query] = it }
            val from = (page * pageSize).coerceIn(0, all.size)
            val to = (from + pageSize).coerceIn(from, all.size)
            future.set(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params))
        }
        return future
    }

    // Les éléments choisis n'ont pas d'adresse : on les garde tels quels, SkipPlayer s'en occupe
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(mediaItems)
}
