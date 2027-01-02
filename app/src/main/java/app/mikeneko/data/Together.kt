package app.mikeneko.data

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import app.mikeneko.R
import app.mikeneko.data.room.Room
import app.mikeneko.data.room.RoomNote
import app.mikeneko.data.room.RoomPlayer
import app.mikeneko.data.room.RoomRelays
import app.mikeneko.data.room.RoomSession
import app.mikeneko.data.room.RoomState
import app.mikeneko.player.AudioPreset
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.Repeat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * « Écouter ensemble » (4.18.0) : la même musique au même moment sur les téléphones de plusieurs personnes, où qu'elles soient.
 * Chacun lit le morceau lui-même sur YouTube ; seul ce qui joue, et où il en est, passe par des relais publics, chiffré
 * ([RoomRelays], [app.mikeneko.data.room.RoomSeal]). Repris d'InterTune (GPL-3.0) et réécrit pour MikeTune : ici tout le monde
 * commande, la file entière et les effets audio sont partagés.
 *
 * Une personne mène : son lecteur fait foi. Les autres ([guest]) le suivent ; ce qu'elles demandent (suivant, pause, un autre
 * morceau…) part chez elle. La salle ([RoomSession]) est posée par-dessus [PlayerHolder] : quand le son est sur un autre appareil du
 * compte ([NearbyPlay]), il suit aussi.
 */
object Together {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var app: Context? = null
    private val session = RoomSession(Player, scope, SystemClock::elapsedRealtime) { tag, key, onWord -> RoomRelays(tag, key, onWord = onWord) }

    /** La salle où on est ; null : aucune. */
    val room: StateFlow<Room?> get() = session.room
    /** La fenêtre de la salle est demandée. */
    val shown = MutableStateFlow(false)
    /** Le code d'une invitation ouverte (lien, QR code lu par l'appareil photo), à confirmer. */
    val invited = MutableStateFlow<String?>(null)

    val active: Boolean get() = session.active
    /** Quelqu'un d'autre mène, et on le suit. */
    val guest: Boolean get() = session.guest

    /** Le nom montré aux autres : celui de la dernière fois, sinon le pseudo, sinon l'appareil. */
    fun name(context: Context): String = prefs(context).getString("nom", null)?.ifBlank { null }
        ?: ProfileStore.load(context).value.pseudo.ifBlank { NearbyPlay.ownName(context) }.let(RoomState::name)

    fun setName(context: Context, name: String) = prefs(context).edit().putString("nom", RoomState.name(name)).apply()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("ensemble", Context.MODE_PRIVATE)

    fun create(context: Context) {
        app = context.applicationContext
        session.create()
    }

    fun join(context: Context, code: String) {
        app = context.applicationContext
        session.join(code)
    }

    fun leave() = session.leave()
    fun setOpen(open: Boolean) = session.setOpen(open)
    fun rejoin() = session.rejoin()

    // ---- Appelé par [PlayerHolder] quand quelqu'un touche quelque chose ici (voir [RoomSession])
    fun may(): Boolean = session.may()
    internal fun tell(what: String, more: JSONObject.() -> Unit = {}): Boolean = session.tell(what, more)
    internal fun tellSong(what: String, item: VideoItem): Boolean = session.tellSong(what, item)
    internal fun tellTrack(what: String, item: VideoItem?, at: VideoItem? = null): Boolean = session.tellTrack(what, item, at)
    internal fun tellPlay(url: String, atMs: Long): Boolean = session.tellPlay(url, atMs)
    internal fun asked(what: String, more: JSONObject.() -> Unit): Boolean = session.asked(what, more)
    internal fun toggled(): Boolean = session.toggled()
    internal fun closed() = session.closed()
    internal fun moved() = session.moved()
    internal fun quietly(block: () -> Unit) = session.quietly(block)

    /** Le vrai lecteur. */
    private object Player : RoomPlayer {
        private val context: Context get() = app!! // (donné en entrant dans la salle)

        override val nowPlaying get() = PlayerHolder.nowPlaying
        override val isPlaying get() = PlayerHolder.isPlaying
        override val playRequested get() = PlayerHolder.playRequested
        override val loading get() = PlayerHolder.loading
        override val buffering get() = PlayerHolder.buffering
        override val queue get() = PlayerHolder.queue
        override val queueIndex get() = PlayerHolder.queueIndex
        override val shuffle get() = PlayerHolder.shuffle
        override val repeat get() = PlayerHolder.repeat
        override val autoMix get() = PlayerHolder.autoMix
        override val audioPreset get() = PlayerHolder.audioPreset
        override val keptPreset get() = PlayerHolder.keptPreset
        override val speed get() = PlayerHolder.speed
        override val plainOrder get() = PlayerHolder.plainOrder
        override val following get() = NearbyPlay.following
        override val playingHere get() = PlayerHolder.playingHere
        override val ready get() = PlayerHolder.ready
        override val ended get() = PlayerHolder.ended

        override fun ownName() = name(context)
        override fun say(note: RoomNote, about: String) {
            val text = when (note) {
                RoomNote.Joined -> context.getString(R.string.together_joined, about)
                RoomNote.Left -> context.getString(R.string.together_left, about)
                RoomNote.YouLead -> context.getString(R.string.together_you_lead)
                RoomNote.Closed -> context.getString(R.string.together_closed, about)
                RoomNote.FileOnly -> context.getString(R.string.together_file_only)
                RoomNote.Failed -> context.getString(R.string.error_play_video, about)
            }
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
        override fun progress() = PlayerHolder.progress()

        override fun seekTo(positionMs: Long) = PlayerHolder.seekTo(positionMs)
        override fun togglePlay() = PlayerHolder.togglePlay()
        override fun launchPlayback(onError: (Throwable) -> Unit, block: suspend () -> Unit): Job = PlayerHolder.launchPlayback(onError, block)
        override suspend fun chooseInQueue(position: Int, quick: Boolean) = PlayerHolder.chooseInQueue(context, position, quick)
        override suspend fun next() = PlayerHolder.next(context)
        override suspend fun resumeQueue(items: List<VideoItem>, start: Int, atMs: Long, mix: Boolean, plain: List<VideoItem>?) =
            PlayerHolder.resumeQueue(context, items, start, atMs, mix, plain)
        override fun playNext(item: VideoItem) = PlayerHolder.playNext(item)
        override fun addToQueue(item: VideoItem) = PlayerHolder.addToQueue(item)
        override fun removeFromQueue(index: Int) = PlayerHolder.removeFromQueue(index)
        override fun moveInQueue(from: Int, to: Int) = PlayerHolder.moveInQueue(from, to)
        override fun setShuffle(on: Boolean) = PlayerHolder.setShuffle(on)
        override fun setRepeat(mode: Repeat) = PlayerHolder.setRepeat(mode)
        override fun setAutoMix(on: Boolean) = PlayerHolder.setAutoMix(on)
        override fun setAudioPreset(preset: AudioPreset) = PlayerHolder.setAudioPreset(preset)
        override fun keepAudioPreset(preset: AudioPreset) = PlayerHolder.keepAudioPreset(preset)
        override fun takeModes(shuffled: Boolean, mode: Repeat) = PlayerHolder.takeModes(shuffled, mode)

        override fun launchForRoom(onError: (Throwable) -> Unit, block: suspend () -> Unit): Job = PlayerHolder.launchForRoom(onError, block)
        override suspend fun joinTrack(index: Int, atMs: Long, going: Boolean) = PlayerHolder.joinTrack(context, index, atMs, going)
        override fun pauseForRoom() = PlayerHolder.pauseForRoom()
        override fun playForRoom(atMs: Long?) = PlayerHolder.playForRoom(atMs)
        override fun roomPace(pace: Float?) = PlayerHolder.roomPace(pace)
        override fun mirrorQueue(items: List<VideoItem>, index: Int, plain: List<VideoItem>?) = PlayerHolder.mirrorQueue(items, index, plain)
        override fun mirrorModes(shuffled: Boolean, mode: Repeat, mix: Boolean) = PlayerHolder.mirrorModes(shuffled, mode, mix)
        override fun takeEffects(preset: AudioPreset, kept: AudioPreset, url: String) = PlayerHolder.takeEffects(preset, kept, url)
        override fun effectThere(preset: AudioPreset, keep: Boolean) = NearbyPlay.effect(preset, keep)
    }
}
