package app.mikeneko.cast

import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import app.mikeneko.player.PlayerHolder
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * L'appareil Cast vu comme un lecteur Media3 (4.6.1), pour la MediaSession : pendant un cast, elle montrait le
 * lecteur du téléphone, en pause à 0:00. Le rôle du `CastPlayer` de media3-cast, qui ne marche qu'avec le SDK Cast
 * de Google ; ici, c'est [Cast] qui parle à l'appareil (et à MikeTube sur une TV).
 *
 * Il ne garde rien : l'état est lu dans [Cast] et [PlayerHolder] (la file et l'index y sont les mêmes pour les deux
 * lecteurs), et les commandes y repartent. Suivant et précédent passent par `SkipPlayer`, comme pour le téléphone.
 */
@OptIn(UnstableApi::class)
class CastSessionPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Le volume d'avant « muet ». */
    private var unmuted = 0.3f

    init {
        scope.launch {
            combine(Cast.changes, Cast.session, Cast.volume, PlayerHolder.nowPlaying, PlayerHolder.loading) { _, _, _, _, _ -> }
                .collect { invalidateState() }
        }
    }

    fun close() = scope.cancel()

    override fun getState(): State {
        val now = PlayerHolder.nowPlaying.value
        val (position, duration) = Cast.progress()
        val waiting = Cast.waiting || PlayerHolder.loading.value
        val moving = Cast.isPlaying && !waiting
        val state = State.Builder()
            .setAvailableCommands(if (Cast.volumeFixed.value) COMMANDS else COMMANDS_WITH_LEVEL)
            .setPlayWhenReady(Cast.isPlaying, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setDeviceInfo(DEVICE)
            .setDeviceVolume((Cast.volume.value * STEPS).roundToInt().coerceIn(0, STEPS))
        if (now == null) return state.setPlaybackState(Player.STATE_IDLE).build()

        val metadata = MediaMetadata.Builder()
            .setTitle(now.title)
            .setArtist(now.channel)
            .setArtworkUri(now.thumbnail?.toUri())
            .build()
        val item = MediaItemData.Builder(now.url)
            .setMediaItem(MediaItem.Builder().setMediaId(now.url).setUri(now.url).setMediaMetadata(metadata).build())
            .setMediaMetadata(metadata)
            .setDurationUs(if (duration > 0 && !now.live) duration * 1000 else C.TIME_UNSET)
            .setIsSeekable(!now.live)
            .setIsDynamic(now.live)
            .build()
        return state
            .setPlaybackState(if (waiting) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlaylist(listOf(item))
            // (figée à chaque changement, puis avancée à l'horloge : Media3 voit ainsi les sauts et les annonce)
            .setContentPositionMs(if (moving) PositionSupplier.getExtrapolating(position, Cast.speed) else PositionSupplier.getConstant(position))
            .setPlaybackParameters(PlaybackParameters(Cast.speed.takeIf { it > 0f } ?: 1f))
            .build()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) Cast.play() else Cast.pause()
        return done()
    }

    override fun handlePrepare(): ListenableFuture<*> = done()

    override fun handleStop(): ListenableFuture<*> {
        Cast.pause()
        return done()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        Cast.seek(if (positionMs == C.TIME_UNSET) 0L else positionMs)
        return done()
    }

    // Les choix dans la bibliothèque (montre, voiture) sont pris avant par SkipPlayer ; le reste n'a pas de sens ici
    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> = done()
    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> = done()
    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> = done()
    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>): ListenableFuture<*> = done()
    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> = done()

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> {
        Cast.setVolume(deviceVolume.toFloat() / STEPS)
        return done()
    }

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        Cast.adjustVolume(1f / STEPS)
        return done()
    }

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        Cast.adjustVolume(-1f / STEPS)
        return done()
    }

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        if (Cast.volumeFixed.value) return done()
        if (muted) {
            if (Cast.volume.value > 0f) unmuted = Cast.volume.value
            Cast.setVolume(0f)
        } else if (Cast.volume.value == 0f) {
            Cast.setVolume(unmuted)
        }
        return done()
    }

    private companion object {
        /** Les crans du volume : 5 % chacun, comme les touches de volume dans l'appli. */
        const val STEPS = 20
        val DEVICE: DeviceInfo = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(STEPS).build()
        /** Sans niveau connu (le son d'une TV réglé par HDMI) : seulement plus et moins. */
        val COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
                Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS,
                Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
            ).build()
        val COMMANDS_WITH_LEVEL: Player.Commands = COMMANDS.buildUpon().add(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS).build()
    }
}
