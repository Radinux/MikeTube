package app.mikeneko.player

import app.mikeneko.data.AlbumArt
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import app.mikeneko.settings.AudioQuality
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import app.mikeneko.data.Chapter
import app.mikeneko.data.Feedback
import app.mikeneko.data.LocalMusic
import app.mikeneko.data.Music
import app.mikeneko.data.MusicHistory
import app.mikeneko.data.ReturnDislike
import app.mikeneko.data.Segment
import app.mikeneko.data.SponsorBlock
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.TrackTags
import app.mikeneko.data.albumNameFrom
import app.mikeneko.data.QueueSource
import app.mikeneko.data.VideoItem
import app.mikeneko.data.WatchHistory
import app.mikeneko.data.WatchPositions
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.data.channelIdFrom
import app.mikeneko.data.cleanArtist
import app.mikeneko.data.sameTrack
import app.mikeneko.data.toVideo
import app.mikeneko.data.videoIdOf
import app.mikeneko.settings.AppSettings
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Un seul ExoPlayer pour toute l'app : vidéo, mini-lecteur PiP et mode radio. */
object PlayerHolder {
    private var player: ExoPlayer? = null
    private var appContext: Context? = null
    private val scope = MainScope()

    /**
     * La vidéo dont le lecteur contient vraiment le flux (pour la reprise, [WatchPositions]). Remise
     * à null dès qu'on change de flux ([setCurrent]) : sinon, pendant le changement, la position de
     * la nouvelle vidéo serait gardée sous le nom de l'ancienne.
     */
    private var positionOwner: String? = null

    /** La vidéo en cours est un short (voir [play]) : en boucle, sans reprise. */
    private var playingShort = false

    /**
     * Le journal d'écoute (4.2.0, [ListeningJournal]) : le temps vraiment joué de chaque morceau (pauses
     * exclues, × la vitesse de lecture), noté quand le morceau suivant prend sa place. Sa durée : celle de la
     * file, sinon celle du lecteur quand il démarre.
     */
    private fun watchListening(context: Context) {
        scope.launch {
            val journal = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.mikeneko.data.ListeningJournal.get(context) }
            var current: NowPlaying? = null
            var item: VideoItem? = null
            var played = 0.0
            var since = 0L
            var durationMs = 0L
            var auto = false
            fun stopClock() {
                if (since > 0L) played += (android.os.SystemClock.elapsedRealtime() - since) * speed.value
                since = 0L
            }
            combine(
                heardHere.map { it?.takeIf { now -> now.audioOnly && !now.live } }.distinctUntilChanged { a, b -> a?.url == b?.url },
                isPlaying,
            ) { now, playing -> now to playing }.collect { (now, playing) ->
                if (now?.url != current?.url) {
                    stopClock()
                    val done = item
                    if (done != null) {
                        val ms = played.toLong()
                        val total = durationMs
                        val brought = auto
                        launch(kotlinx.coroutines.Dispatchers.IO) {
                            val outcome = journal.record(done, ms, total, auto = brought)
                            if (outcome == app.mikeneko.data.ListeningJournal.Outcome.Skip) launch(kotlinx.coroutines.Dispatchers.Main) { retuneMix(context) }
                        }
                    }
                    current = now
                    item = now?.let { n ->
                        queue.value.firstOrNull { sameTrack(it.url, n.url) }
                            ?: VideoItem(n.url, n.title, cleanArtist(n.channel), n.thumbnail)
                    }
                    auto = now != null && now.url in mixAdded
                    played = 0.0
                    durationMs = (item?.durationSec ?: -1L).takeIf { it > 0 }?.times(1000) ?: 0L
                }
                if (now == null) return@collect
                if (playing && since == 0L) {
                    since = android.os.SystemClock.elapsedRealtime()
                    if (durationMs <= 0L) {
                        durationMs = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
                        // 4.4.0 : le morceau n'avait pas de durée : on la garde dans les playlists et les favoris
                        val known = item
                        if (durationMs > 0L && known != null) {
                            val seconds = durationMs / 1000
                            launch(kotlinx.coroutines.Dispatchers.IO) { app.mikeneko.data.TrackDurations.learned(context, known.url, seconds) }
                        }
                    }
                } else if (!playing) {
                    stopClock()
                }
            }
        }
    }

    /** Retient où on en est dans la vidéo en cours (reprise, même après fermeture de l'appli). */
    private fun saveVideoPosition() {
        val owner = positionOwner ?: return
        val now = nowPlaying.value ?: return
        if (now.audioOnly || now.live || now.videoId != owner) return
        val p = player ?: return
        val c = appContext ?: return
        if (p.mediaItemCount == 0) return
        val duration = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        WatchPositions.save(c, owner, p.currentPosition, duration)
        WatchHistory.get(c).recordProgress(owner, p.currentPosition, duration) // le temps regardé nourrit le « Pour toi »
        app.mikeneko.data.AccountHistory.watched(c, owner, p.currentPosition, duration)
    }

    /** La vidéo [now] est maintenant celle du lecteur : sa position sera gardée. */
    private fun ownPosition(now: NowPlaying?) {
        positionOwner = now?.takeIf { !it.audioOnly && !it.live && !playingShort }?.videoId?.takeIf { it.isNotBlank() }
    }
    // ---- Une lecture pour tous les appareils (4.13.0, voir NearbyPlay) ----
    //
    // Le son est sur un autre appareil du compte ([following]) : ce lecteur-ci est vide, et tout ce que lisent les écrans
    // (morceau, file, position, modes) est la copie du sien ; les commandes partent là-bas.

    private val following: Boolean get() = app.mikeneko.data.NearbyPlay.following

    /** Le morceau affiché n'est pas (ou pas encore) dans ce lecteur : il ne compte pas dans les écoutes d'ici. */
    private val silent = MutableStateFlow(false)

    /** Où reprendre (position, durée) le morceau affiché quand il n'est pas dans ce lecteur : l'autre appareil a disparu. */
    internal var parked: Pair<Long, Long>? = null
        private set

    /** Ce qui joue vraiment ici. */
    private val heardHere by lazy { combine(nowPlaying, silent) { now, away -> now.takeIf { !away } } }

    /** La file d'avant l'aléatoire. */
    internal val plainOrder: List<VideoItem>? get() = unshuffled

    /** La musique joue ici, pas sur un autre appareil. */
    val playingHere: Boolean get() = isPlaying.value && !following

    /** Le son est ailleurs : ce lecteur se vide (sa notification part avec), les écrans suivent l'autre. */
    internal fun follow() {
        parked = null
        silent.value = true
        ticket++
        endCrossfade()
        endSwitchFade()
        dropPreload()
        kept = null
        mixJob?.cancel()
        if (app.mikeneko.cast.Cast.active) app.mikeneko.cast.Cast.disconnect(resumeLocally = false)
        info = null
        watcher?.cancel()
        player?.run {
            pause()
            stop()
            clearMediaItems()
        }
    }

    /** L'état de [device], celui qui a le son. [inQueue] : sa file est déjà là. */
    internal fun mirror(context: Context, device: app.mikeneko.data.NearbyPlay.Device, inQueue: Boolean) {
        appContext = context.applicationContext
        val items = queue.value
        val url = device.track?.let { "https://www.youtube.com/watch?v=$it" } ?: "mikeneko-ailleurs://${device.id}/${device.title.hashCode()}"
        if (inQueue && device.index in items.indices) queueIndex.value = device.index
        val item = items.firstOrNull { sameTrack(it.url, url) }
        val shown = nowPlaying.value
        if (shown == null || !shown.audioOnly || !sameTrack(shown.url, url)) {
            nowPlaying.value = NowPlaying(
                url = item?.url ?: url,
                videoId = device.track.orEmpty(),
                title = device.title,
                channel = device.artist,
                thumbnail = item?.thumbnail ?: device.image,
                audioOnly = true,
                live = device.live,
                views = -1,
                likes = -1,
                album = item?.album,
                albumId = item?.albumId,
                artistId = item?.artistId,
            )
        } else if (item != null && shown.artistId == null && item.artistId != null) {
            nowPlaying.value = shown.copy(album = item.album, albumId = item.albumId, artistId = item.artistId)
        }
        takeEffects(device.effect, device.keptEffect, item?.url ?: url)
        shuffle.value = device.shuffle
        repeat.value = device.repeat
        autoMix.value = device.mix
        autoMixOffered.value = device.mix || items.size <= 1
        loading.value = device.loading
        playRequested.value = device.playing
        isPlaying.value = device.playing && !device.loading
    }

    /** La file de l'appareil copié. */
    internal fun mirrorQueue(items: List<VideoItem>, index: Int, plain: List<VideoItem>?) {
        val list = items.distinctBy { it.url }
        unshuffled = plain
        queueSource = emptySet()
        queue.value = list
        queueIndex.value = index.coerceIn(-1, list.lastIndex)
    }

    /** On ne copie plus. [at] : où en est le morceau ; null : tout est arrêté. [still] : le son arrive ici, l'écran ne change pas. */
    internal fun unfollow(at: Pair<Long, Long>?, still: Boolean = false) {
        parked = at
        if (still) return
        loading.value = false
        isPlaying.value = false
        playRequested.value = false
        if (at == null) {
            nowPlaying.value = null
            queue.value = emptyList()
            queueIndex.value = -1
            unshuffled = null
            resetAudioPreset()
        }
    }

    /** Le morceau affiché joue ici, là où il en était. */
    internal fun resumeParked(context: Context) {
        val now = nowPlaying.value ?: return
        val at = parked?.first ?: 0L
        val place = queue.value.indexOfFirst { sameTrack(it.url, now.url) }
        if (place < 0) {
            queue.value = listOf(VideoItem(now.url, now.title, now.channel, now.thumbnail, isLive = now.live, album = now.album, albumId = now.albumId, artistId = now.artistId))
            queueIndex.value = 0
        } else if (place != queueIndex.value && !sameTrack(queue.value.getOrNull(queueIndex.value)?.url, now.url)) {
            queueIndex.value = place
        }
        launchForRoom(onError = {
            isPlaying.value = false
            playRequested.value = false
            android.widget.Toast.makeText(context, context.getString(app.mikeneko.R.string.error_play_video, it.message.orEmpty()), android.widget.Toast.LENGTH_SHORT).show()
        }) {
            play(context, now.url, audioOnly = true, startAtMs = if (now.live) 0L else at)
            prefetchMix()
        }
    }

    /** Les effets de l'appareil copié, ou ceux d'une file qui arrive : [preset] pour [url], [kept] pour tous les morceaux. */
    internal fun takeEffects(preset: AudioPreset, kept: AudioPreset, url: String) {
        keptPreset.value = kept
        presetTrack = if (preset == kept) null else app.mikeneko.data.trackKey(url)
        if (preset != audioPreset.value) applyPreset(preset)
    }

    // ---- « Écouter ensemble » (4.18.0, voir [app.mikeneko.data.Together])
    //
    // Dans la salle de quelqu'un d'autre, ce qu'on touche ici se fait ici ET part chez celui qui mène ; ce que la salle fait faire à
    // ce lecteur (et ses enchaînements tout seuls) ne lui est pas redit : ces lectures-là portent [FromRoom].

    private object FromRoom : kotlin.coroutines.AbstractCoroutineContextElement(FromRoomKey)
    private object FromRoomKey : kotlin.coroutines.CoroutineContext.Key<FromRoom>

    private suspend fun fromRoom(): Boolean = kotlinx.coroutines.currentCoroutineContext()[FromRoomKey] != null

    /** Comme [launchPlayback], pour une lecture que personne n'a demandée ici (la salle, une reprise après une erreur…). */
    internal fun launchForRoom(onError: (Throwable) -> Unit = {}, block: suspend () -> Unit): Job = launchPlayback(FromRoom, onError, block)

    /** Le morceau de la file à la place [index], là où en est la salle ; [going] : il joue, sinon il attend, prêt. */
    internal suspend fun joinTrack(context: Context, index: Int, atMs: Long, going: Boolean) {
        val item = queue.value.getOrNull(index) ?: return
        val pre = preloaded
        // Le suivant déjà prêt, pris à son début : il enchaîne sans rien recharger
        if (going && atMs < 3_000 && pre != null && pre.index == index && sameTrack(pre.url, item.url)) return chooseInQueue(context, index, quick = true)
        queueIndex.value = index
        withSwitchFade(quick = true) { play(context, item.url, audioOnly = true, startAtMs = atMs, autoPlay = going) }
    }

    internal fun pauseForRoom() {
        if (following) app.mikeneko.data.NearbyPlay.pause() else if (app.mikeneko.cast.Cast.active) app.mikeneko.cast.Cast.pause() else player?.pause()
    }

    internal fun playForRoom(atMs: Long?) {
        if (following || app.mikeneko.cast.Cast.active || parked != null) {
            app.mikeneko.data.Together.quietly {
                atMs?.let(::seekTo)
                if (!playRequested.value) togglePlay()
            }
            return
        }
        val p = player ?: return
        if (atMs != null) p.seekTo(atMs)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    internal fun mirrorModes(shuffled: Boolean, mode: Repeat, mix: Boolean) {
        shuffle.value = shuffled
        repeat.value = mode
        autoMix.value = mix
        autoMixOffered.value = mix || queue.value.size <= 1
        val now = nowPlaying.value
        if (now != null && now.audioOnly) player?.let { p -> repeatModeFor(now.live).let { if (p.repeatMode != it) p.repeatMode = it } }
    }

    /** Le morceau est allé au bout (et rien ne l'a suivi). */
    internal val ended: Boolean get() = !following && player?.playbackState == Player.STATE_ENDED

    /** Le morceau affiché est chargé ici, ou joue sur l'appareil qui a le son. Faux : copié d'un appareil disparu, ou en erreur. */
    internal val ready: Boolean
        get() = following || app.mikeneko.cast.Cast.active ||
            (parked == null && player?.let { it.mediaItemCount > 0 && it.playerError == null } == true)

    /** La vitesse que demande la salle, à la place de la nôtre : celle de celui qui mène, et un rien de plus ou de moins pour le rattraper. */
    private var roomPace: Float? = null

    internal fun roomPace(pace: Float?) {
        if (roomPace == pace) return
        roomPace = pace
        if (nowPlaying.value?.audioOnly == true && nowPlaying.value?.live != true) player?.let { applySpeed(it, speed.value) }
    }

    // ---- Le volume de la musique elle-même (4.14.0) : sur une TV, celui du système ne change pas le son (HDMI, toujours à fond)

    /** De 0 à 1, par-dessus les fondus ([level]). */
    val gain = MutableStateFlow(1f)
    private val levels = java.util.WeakHashMap<ExoPlayer, Float>()

    private var ExoPlayer.level: Float
        get() = levels[this] ?: 1f
        set(value) {
            levels[this] = value
            volume = value * gain.value * gain.value // (au carré : l'oreille entend une réglette régulière)
        }

    internal fun setGain(value: Float) {
        gain.value = value.coerceIn(0f, 1f)
        levels.keys.toList().forEach { it.level = it.level }
    }

    /** L'aléatoire et la répétition d'une file qui arrive déjà rangée. */
    internal fun takeModes(shuffled: Boolean, mode: Repeat) {
        shuffle.value = shuffled
        setRepeat(mode)
    }

    private var watcher: Job? = null

    private const val HEARD_SECONDS = 10

    /** Numéro de la dernière demande de lecture : une demande plus ancienne qui finit après abandonne. */
    private var ticket = 0

    /** La vidéo en cours telle que NewPipe l'a lue (pour reconstruire la source : qualité, sous-titres). */
    private var info: StreamInfo? = null
    private var prefs: SharedPreferences? = null
    private var sleepJob: Job? = null
    /** Langue des sous-titres choisie : réutilisée pour les vidéos suivantes (comme YouTube). */
    private var captionLanguage: String? = null

    // ---- Réglages du lecteur (menu ⚙) ----
    val settingsPage = MutableStateFlow<SettingsPage?>(null)

    /** La file de la radio (stations, morceaux, fichiers téléchargés) et la position dedans. */
    val queue = MutableStateFlow<List<VideoItem>>(emptyList())
    val queueIndex = MutableStateFlow(-1)
    val repeat = MutableStateFlow(Repeat.Off)
    val shuffle = MutableStateFlow(false)
    /** L'ordre d'avant le mélange, pour le retrouver quand on coupe l'aléatoire. */
    private var unshuffled: List<VideoItem>? = null
    /** Les morceaux de la liste qui a lancé la file ([QueueSource.keyOf]) : pour la suivre si on en retire (4.6.1). */
    private var queueSource: Set<String> = emptySet()
    /** Mix auto : la file se remplit toute seule de titres proches quand on arrive au bout. */
    val autoMix = MutableStateFlow(false)

    /**
     * Si la file propose le Mix auto (4.9.0) : lancée d'un seul morceau ou d'un mix. Pas d'une playlist, d'un album
     * ou des favoris : on a choisi ces morceaux-là, rien ne doit s'y ajouter.
     */
    val autoMixOffered = MutableStateFlow(true)
    /** Le mix en cours de YouTube (morceau de départ + page suivante), pour continuer la même suite. */
    private var mixSeed: String? = null
    /** Les morceaux de la file amenés par le mix automatique, pas choisis (4.16.0). */
    private val mixAdded = HashSet<String>()
    private var mixNext: Page? = null
    private var mixJob: Job? = null
    private const val MAX_VIDEO_HISTORY = 50
    /** Les vidéos regardées avant celle en cours (la plus récente à la fin), pour « Vidéo précédente ». */
    val videoHistory = MutableStateFlow<List<VideoItem>>(emptyList())
    /** Qualités proposées pour la vidéo en cours (ex. 1080, 720, 480…). */
    val qualities = MutableStateFlow<List<Int>>(emptyList())
    /** Qualité voulue : null = Auto. Gardée d'une vidéo à l'autre. */
    val quality = MutableStateFlow<Int?>(null)
    /** Qualité réellement jouée (pour afficher « Auto (720p) »). */
    val playingQuality = MutableStateFlow(0)
    /** Les images par seconde de la vidéo en cours (0 : inconnu), pour la fréquence de l'écran ([app.mikeneko.ui.DisplayRate]). */
    val videoFps = MutableStateFlow(0)

    /** Le son qui joue (3.2.0), montré dans le lecteur musique : codec, débit (kb/s, null si inconnu), fréquence (Hz). */
    data class AudioDetails(val codec: String, val kbps: Int?, val sampleRate: Int)
    val audioDetails = MutableStateFlow<AudioDetails?>(null)
    /** Largeur / hauteur de la vidéo en cours (0 : inconnue), pour placer la lueur dans les bandes noires du plein écran (3.0.2). */
    val videoAspect = MutableStateFlow(0f)
    val captionTracks = MutableStateFlow<List<CaptionTrack>>(emptyList())

    /** Les langues du son de la vidéo (4.3.1 ; vide : une seule), et le doublage choisi (null = l'origine). */
    val audioLanguages = MutableStateFlow<List<AudioLanguage>>(emptyList())
    val audioLanguage = MutableStateFlow<AudioLanguage?>(null)
    /** Le doublage choisi, avec sa vidéo : gardé si elle se recharge après une erreur. */
    private var wantedDub: Pair<String?, String>? = null
    val caption = MutableStateFlow<CaptionTrack?>(null)
    val speed = MutableStateFlow(1f)
    val loop = MutableStateFlow(false)
    val ambient = MutableStateFlow(true)
    val stableVolume = MutableStateFlow(false)
    val sleepTimer = MutableStateFlow<SleepTimer>(SleepTimer.Off)

    val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val isPlaying = MutableStateFlow(false)
    /**
     * Lecture demandée (pas en pause, pas finie), même pendant un chargement. C'est elle qui choisit
     * l'icône lecture / pause : [isPlaying] passe à false à chaque chargement, ce qui ferait croire à une pause.
     */
    val playRequested = MutableStateFlow(false)
    val loading = MutableStateFlow(false)
    /** ExoPlayer attend des données (démarrage, saut, réseau lent). */
    val buffering = MutableStateFlow(false)
    val autoSkip = MutableStateFlow(true)

    /** Émis à chaque coup de patte sur un sponsor. */
    val skipped = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Les réglages du lecteur, relus (au démarrage, et après l'import d'un fichier `.mikeneko`, 3.7.0). */
    fun readSettings(context: Context) {
        val p = context.getSharedPreferences("lecteur", Context.MODE_PRIVATE)
        ambient.value = p.getBoolean("ambiant", true)
        stableVolume.value = p.getBoolean("volume_stable", false) && StableVolume.supported
        quality.value = p.getInt("qualite", 0).takeIf { it > 0 } // 0 = Auto
        autoSkip.value = p.getBoolean("sponsorblock_auto", true)
        autoplay.value = p.getBoolean("lecture_auto", true)
        // 4.2.8 : chaque lancement repart sur « Normal » (l'effet gardé ne survit pas à la sortie de l'appli)
        p.edit().remove("effet_audio").apply()
        keptPreset.value = AudioPreset.Normal
        audioPreset.value = AudioPreset.Normal
        AudioEffects.preset = AudioPreset.Normal
    }

    /** Au démarrage de l'app : relit les réglages gardés (mode ambiant, volume stable). */
    fun init(context: Context) {
        val p = context.getSharedPreferences("lecteur", Context.MODE_PRIVATE)
        prefs = p
        readSettings(context)
        repeat.value = runCatching { Repeat.valueOf(p.getString("repeter", null) ?: "Off") }.getOrDefault(Repeat.Off)
        shuffle.value = p.getBoolean("aleatoire", false)
        // Musique ↔ vidéo (3.3.0) : les effets audio et leur vitesse ne s'appliquent qu'à la musique
        scope.launch {
            nowPlaying.map { it != null && it.audioOnly && !it.live }.distinctUntilChanged().collect { music ->
                AudioEffects.musicPlaying = music
                player?.let { applySpeed(it, if (nowPlaying.value?.live == true) 1f else speed.value) }
            }
        }
        // La position de la vidéo, gardée de temps en temps (si l'appli est tuée sans prévenir)
        scope.launch {
            while (true) {
                delay(10_000)
                if (isPlaying.value) saveVideoPosition()
            }
        }
        // Le morceau suivant, préparé à l'avance : revu à chaque changement de file, de morceau, de mode
        scope.launch {
            combine(
                queue,
                queueIndex,
                repeat,
                sleepTimer,
                nowPlaying.map { now -> now?.let { Triple(it.url, it.audioOnly, it.live) } }.distinctUntilChanged(),
            ) { _, _, _, _, _ -> Unit }.collect { syncPreload() }
        }
        // La pochette de l'album du morceau en cours vient d'être apprise (4.0.0) : le lecteur la prend
        scope.launch {
            AlbumArt.covers.collect { covers ->
                val now = nowPlaying.value ?: return@collect
                val cover = now.albumId?.let { covers[it] } ?: return@collect
                if (now.audioOnly && now.thumbnail != cover) nowPlaying.value = now.copy(thumbnail = cover)
            }
        }
        // « Récemment écoutés » : chaque morceau ou direct qui démarre en audio
        val history = MusicHistory.get(context)
        scope.launch {
            heardHere.map { it?.takeIf { now -> now.audioOnly } }.distinctUntilChanged { a, b -> a?.url == b?.url }.collect { now ->
                if (now == null) return@collect
                val item = queue.value.firstOrNull { sameTrack(it.url, now.url) }
                    ?: VideoItem(now.url, now.title, cleanArtist(now.channel), now.thumbnail, isLive = now.live)
                history.add(item)
            }
        }
        // Écouté 10 s (pauses exclues) : il va dans l'historique du compte (4.10.0)
        scope.launch {
            heardHere.map { now -> now?.takeIf { it.audioOnly && !it.live }?.videoId }.distinctUntilChanged().collectLatest { id ->
                if (id.isNullOrBlank()) return@collectLatest
                var seconds = 0
                while (seconds < HEARD_SECONDS) {
                    isPlaying.first { it }
                    delay(1_000)
                    if (isPlaying.value) seconds++
                }
                app.mikeneko.data.AccountListens.heard(context, id)
            }
        }
        watchListening(context.applicationContext)
        watchCrossfade()
        watchPresetTrack()
        // Pendant le cast (3.4.0) : chaque nouveau morceau / vidéo part sur l'appareil
        scope.launch {
            nowPlaying.map { it?.url }.distinctUntilChanged().collect { url ->
                val now = nowPlaying.value
                if (url != null && now != null && app.mikeneko.cast.Cast.active && url != app.mikeneko.cast.Cast.loadedUrl) {
                    player?.pause()
                    val cast = app.mikeneko.cast.Cast
                    if (cast.onTv) {
                        // (déjà sur la TV, sous une autre écriture de la même adresse : le téléphone la suit)
                        // Sinon elle part d'où elle devait partir ici (lien avec un horodatage, reprise)
                        if (!sameTrack(url, cast.loadedUrl)) cast.load(context.applicationContext, now, if (now.live) 0L else player?.currentPosition ?: 0L)
                    } else {
                        cast.load(context.applicationContext, now)
                    }
                }
            }
        }
        // Sur TV, le son au niveau des autres applis (4.8.0 / 4.5.0, voir Loudness)
        Loudness.init(context, app.mikeneko.ui.tv.Tv.detect(context))
        scope.launch { nowPlaying.collect { Loudness.playing(it?.videoId, music = it?.audioOnly == true) } }
        // Musique ↔ vidéo : le volume stable est coupé pour la musique, remis pour les vidéos
        scope.launch {
            nowPlaying.map { it?.audioOnly == true }.distinctUntilChanged().collect { applyStableVolume() }
        }
    }

    /**
     * Le volume stable ne s'applique qu'aux vidéos : la musique est déjà mixée à un volume régulier,
     * la compresser l'aplatit. Le réglage ([stableVolume]) reste gardé pour la prochaine vidéo.
     */
    private fun applyStableVolume(session: Int = player?.audioSessionId ?: 0): Boolean =
        StableVolume.apply(stableVolume.value && nowPlaying.value?.audioOnly != true, session)

    @OptIn(UnstableApi::class)
    fun get(context: Context): ExoPlayer = player ?: ExoPlayer.Builder(context.applicationContext, SpectrumRenderersFactory(context.applicationContext))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setLoadControl(MusicLoadControl()) // un morceau se charge en entier (sauvegarde hors ligne)
        .build()
        .also { created ->
            // Sur la TV, la vidéo a sa propre surface (4.3.2) : ExoPlayer pourrait par elle faire changer la fréquence
            // de l'écran. C'est DisplayRate qui décide, d'après le réglage de la TV
            if (context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)) {
                created.videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            }
            player = created
            appContext = context.applicationContext
            MediaSources.appContext = context.applicationContext
            created.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    VideoFrames.firstFrames.value++
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    if (app.mikeneko.cast.Cast.active || silent.value) return // l'état vient de l'appareil (castState, mirror)
                    isPlaying.value = playing
                    if (!playing) saveVideoPosition() // pause, appli quittée…
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady) endSwitchFade() // en pause : le fondu s'arrête (volume rendu)
                    // Lecteur vide, son ailleurs : « lecture » (écouteurs…) commande l'autre appareil
                    if (silent.value && created.mediaItemCount == 0) {
                        if (playWhenReady) {
                            created.pause()
                            if (!playRequested.value) togglePlay()
                        }
                        return
                    }
                    // Pendant le cast (3.4.0) : le téléphone ne joue pas ; « lecture » (notification,
                    // écouteurs…) part vers l'appareil
                    if (playWhenReady && app.mikeneko.cast.Cast.active) {
                        created.pause()
                        // (une vidéo s'ouvre pour la TV : ne pas y relancer celle d'avant en attendant)
                        val opening = app.mikeneko.cast.Cast.onTv && loading.value
                        if (!opening && app.mikeneko.cast.Cast.loadedUrl == nowPlaying.value?.url) app.mikeneko.cast.Cast.play()
                        return
                    }
                    if (playWhenReady) VideoFrames.forgetPausedFrame()
                    updatePlayRequested(created)
                }

                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                        VideoFrames.forgetPausedFrame()
                        VideoFrames.seeks.value++
                        app.mikeneko.data.Together.moved() // (la barre de la notification aussi)
                    }
                }

                override fun onPlaybackStateChanged(state: Int) {
                    buffering.value = state == Player.STATE_BUFFERING && !silent.value
                    updatePlayRequested(created)
                    // (un lecteur vide n'a rien « fini » : ce n'est pas la fin d'un morceau)
                    if (state == Player.STATE_ENDED && created.mediaItemCount > 0) {
                        saveVideoPosition() // finie : on repartira du début
                        if (sleepTimer.value == SleepTimer.EndOfVideo) sleepTimer.value = SleepTimer.Off else onTrackEnded()
                    }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // Le morceau préparé à l'avance prend le relais (fin du précédent, ou « suivant ») ;
                    // ou on revient sur le morceau gardé (« précédent », tap sur l'ancien morceau)
                    val jump = jumping
                    jumping = null
                    if (preloaded != null && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && jump == Jump.Forward))) {
                        adoptPreloaded(created)
                        return
                    }
                    if (kept != null && reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && jump == Jump.Back) {
                        adoptKept(created)
                        return
                    }
                    // En boucle, la vidéo ne « finit » jamais : le minuteur « fin de la vidéo » coupe au retour au début
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && sleepTimer.value == SleepTimer.EndOfVideo) {
                        created.pause()
                        sleepTimer.value = SleepTimer.Off
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoAspect.value = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    }
                    // En direct, la qualité change toute seule (HLS) : on affiche celle reçue
                    if (nowPlaying.value?.live == true && videoSize.height > 0) {
                        playingQuality.value = MediaSources.qualityTier(videoSize.width, videoSize.height)
                    }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    if (nowPlaying.value?.live == true) qualities.value = liveQualities(tracks)
                }

                override fun onPlayerError(error: PlaybackException) {
                    // YouTube refuse parfois un flux un instant (403) : jusqu'à 3 relances automatiques, de plus en plus
                    // espacées (4.3.1 ; une seule avant, et la vidéo restait arrêtée) ; ensuite, le bouton lecture relance
                    val wait = autoRetries.next(android.os.SystemClock.elapsedRealtime()) ?: return
                    val failed = ticket
                    scope.launch {
                        delay(wait)
                        if (failed == ticket) retry(automatic = true)
                    }
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    applyStableVolume(audioSessionId)
                }
            })
            // Le format du son du morceau en cours (3.2.0), pour le lecteur musique : pris dans ses pistes, qui
            // changent pile à la transition (le décodeur, lui, lit déjà le suivant quelques secondes avant)
            created.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) = refreshAudioDetails(created)
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) refreshAudioDetails(created) // la durée est connue
                }
            })
            applySpeed(created, speed.value)
            created.level = 1f
            applyStableVolume(created.audioSessionId)
        }

    /**
     * Nouvelle file (une grille de stations, un album, une playlist…). En aléatoire, le morceau choisi
     * passe en premier et le reste est mélangé. [mix] : la file se prolongera toute seule (Mix auto).
     */
    fun setQueue(list: List<VideoItem>, first: Int, mix: Boolean = false) {
        // Pas deux fois le même élément : la file s'en sert comme clé
        val chosen = list.getOrNull(first)
        val items = list.distinctBy { it.url }
        val start = if (chosen == null) first else items.indexOfFirst { it.url == chosen.url }
        mixJob?.cancel()
        mixAdded.clear()
        autoMix.value = mix
        autoMixOffered.value = mix || items.size <= 1
        mixSeed = null
        mixNext = null
        queueSource = items.mapTo(HashSet()) { QueueSource.keyOf(it.url) }
        if (shuffle.value && items.size > 1 && start in items.indices) {
            unshuffled = items
            queue.value = listOf(items[start]) + (items.toMutableList().apply { removeAt(start) }).shuffled()
            queueIndex.value = 0
        } else {
            unshuffled = null
            queue.value = items
            queueIndex.value = start
        }
    }

    /**
     * Lance une lecture qui survit à l'écran qui l'a demandée (changer de page ne l'annule pas).
     * [onError] est appelé sur le thread principal si elle échoue.
     */
    fun launchPlayback(onError: (Throwable) -> Unit = {}, block: suspend () -> Unit): Job = launchPlayback(kotlin.coroutines.EmptyCoroutineContext, onError, block)

    private fun launchPlayback(with: kotlin.coroutines.CoroutineContext, onError: (Throwable) -> Unit, block: suspend () -> Unit): Job = scope.launch(with) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("Mikeneko", "lecture impossible : ${e.javaClass.simpleName} : ${e.message}")
            onError(e)
        }
    }

    /** Lance la file [items] à partir de [start] (en audio seul, pour la Musique). */
    suspend fun playQueue(context: Context, items: List<VideoItem>, start: Int, mix: Boolean = false) {
        if (items.isEmpty()) return
        setQueue(items, start.coerceIn(items.indices), mix)
        val target = queueIndex.value
        withSwitchFade { play(context, queue.value[target].url, audioOnly = true) }
        prefetchMix()
    }

    /** Reprend une file venue d'un autre appareil ([app.mikeneko.data.NearbyPlay]) : dans son ordre à lui, à l'endroit où il en était. */
    suspend fun resumeQueue(context: Context, items: List<VideoItem>, start: Int, atMs: Long, mix: Boolean, plain: List<VideoItem>? = null) {
        val chosen = items.getOrNull(start) ?: return
        setQueue(items, start, mix)
        // (déjà mélangée là-bas, si elle l'était)
        queue.value = items.distinctBy { it.url }
        queueIndex.value = queue.value.indexOfFirst { it.url == chosen.url }
        unshuffled = plain
        withSwitchFade { play(context, chosen.url, audioOnly = true, startAtMs = atMs) }
        prefetchMix()
    }

    /** Lance un morceau suivi de son mix : une file sans fin de titres proches. */
    suspend fun startMix(context: Context, item: VideoItem) {
        setQueue(listOf(item), 0, mix = true)
        withSwitchFade { play(context, item.url, audioOnly = true) }
        prefetchMix()
    }

    /** Coupe ou relance le mix auto sur la file en cours. */
    fun setAutoMix(on: Boolean) {
        if (app.mikeneko.data.Together.asked("mix") { put("j", on) }) return
        if (following) return app.mikeneko.data.NearbyPlay.mix(on)
        autoMix.value = on
        if (!on) {
            mixJob?.cancel()
        } else {
            mixSeed = null
            mixNext = null
            prefetchMix()
        }
    }

    // ---- Aléatoire / répéter ----

    fun setShuffle(on: Boolean) {
        if (app.mikeneko.data.Together.asked("melange") { put("j", on) }) return
        if (following) return app.mikeneko.data.NearbyPlay.shuffle(on)
        shuffle.value = on
        prefs?.edit()?.putBoolean("aleatoire", on)?.apply()
        val items = queue.value
        val index = queueIndex.value
        if (on) {
            if (items.size < 2) return
            unshuffled = items
            val current = items.getOrNull(index)
            val rest = items.filterIndexed { i, _ -> i != index }.shuffled()
            queue.value = listOfNotNull(current) + rest
            queueIndex.value = if (current != null) 0 else -1
        } else {
            val original = unshuffled ?: return
            unshuffled = null
            // Ce qui a été ajouté pendant le mélange (mix, « à la suite »…) reste, à la fin
            val added = items.filter { item -> original.none { it.url == item.url } }
            val restored = original.filter { item -> items.any { it.url == item.url } } + added
            val current = items.getOrNull(index)
            queue.value = restored
            queueIndex.value = restored.indexOfFirst { it.url == current?.url }
        }
    }

    fun setRepeat(mode: Repeat) {
        if (app.mikeneko.data.Together.asked("repete") { put("b", mode.name) }) return
        if (following) return app.mikeneko.data.NearbyPlay.repeat(mode)
        repeat.value = mode
        prefs?.edit()?.putString("repeter", mode.name)?.apply()
        val now = nowPlaying.value
        if (now != null && now.audioOnly) player?.repeatMode = repeatModeFor(now.live)
    }

    /** Off → Tout → Un → Off. */
    fun cycleRepeat() = setRepeat(Repeat.entries[(repeat.value.ordinal + 1) % Repeat.entries.size])

    private fun repeatModeFor(live: Boolean) =
        if (!live && repeat.value == Repeat.One) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF

    // ---- Modifier la file ----

    /** Déplace un élément de la file (glisser-déposer), la lecture continue. */
    fun moveInQueue(from: Int, to: Int) {
        val items = queue.value.toMutableList()
        if (from !in items.indices || to !in items.indices || from == to) return
        if (!app.mikeneko.data.Together.tellTrack("deplace", items[from], items[to])) return
        if (following) app.mikeneko.data.NearbyPlay.move(items[from], items[to]) // (et ici tout de suite : le doigt la tient)
        val current = queueIndex.value
        items.add(to, items.removeAt(from))
        queue.value = items
        queueIndex.value = when {
            current == from -> to
            from < current && to >= current -> current - 1
            from > current && to <= current -> current + 1
            else -> current
        }
    }

    /** Retire un élément de la file (pas celui en cours). */
    fun removeFromQueue(index: Int) {
        val items = queue.value
        if (index !in items.indices || index == queueIndex.value) return
        val removed = items[index]
        if (!app.mikeneko.data.Together.tellTrack("retire", removed)) return
        if (following) app.mikeneko.data.NearbyPlay.remove(removed)
        queue.value = items.toMutableList().apply { removeAt(index) }
        unshuffled = unshuffled?.filterNot { it.url == removed.url }
        if (index < queueIndex.value) queueIndex.value--
    }

    /**
     * Des morceaux retirés d'une playlist ou des favoris ([before] : la liste d'avant), ici ou par la synchro
     * (4.6.1) : si la file vient de cette liste, ils en partent aussi. Le morceau en cours finit. Avant, la file
     * restait la copie faite au lancement. Le morceau suivant déjà préparé se refait tout seul ([syncPreload]).
     */
    fun removedFromList(before: List<VideoItem>, after: List<VideoItem>) {
        scope.launch { // (la synchro appelle depuis un autre fil)
            if (following) return@launch // (l'appareil qui joue le fait de son côté)
            val gone = QueueSource.gone(queueSource, before.map { it.url }, after.map { it.url })
            if (gone.isEmpty()) return@launch
            queueSource = queueSource - gone
            val items = queue.value
            val current = queueIndex.value
            val kept = items.filterIndexed { i, item -> i == current || QueueSource.keyOf(item.url) !in gone }
            unshuffled = unshuffled?.filter { item -> item.url == items.getOrNull(current)?.url || QueueSource.keyOf(item.url) !in gone }
            if (kept.size == items.size) return@launch
            val earlier = items.take(current.coerceAtLeast(0)).count { QueueSource.keyOf(it.url) in gone }
            queue.value = kept
            queueIndex.value = current - earlier
        }
    }

    /** « Lire ensuite » : juste après le morceau en cours. */
    fun playNext(item: VideoItem) {
        val current = queue.value.getOrNull(queueIndex.value)
        if (current != null && sameTrack(current.url, item.url)) return
        if (!app.mikeneko.data.Together.tellSong("ensuite", item)) return
        if (following) app.mikeneko.data.NearbyPlay.queueNext(item)
        val items = queue.value.filterNot { sameTrack(it.url, item.url) }.toMutableList()
        val index = items.indexOfFirst { it.url == current?.url } // -1 : rien en cours, il passe en premier
        items.add(index + 1, item)
        queue.value = items
        queueIndex.value = index
        unshuffled = unshuffled?.let { list -> list.filterNot { sameTrack(it.url, item.url) } + item }
    }

    /** « Ajouter à la file » : à la fin. */
    fun addToQueue(item: VideoItem) {
        if (queue.value.any { it.url == item.url }) return
        if (!app.mikeneko.data.Together.tellSong("ajoute", item)) return
        if (following) app.mikeneko.data.NearbyPlay.queueLast(item)
        queue.value = queue.value + item
        unshuffled = unshuffled?.let { it + item }
    }

    /** À appeler depuis le thread principal (c'est le cas de tous les scopes Compose). */
    suspend fun play(
        context: Context,
        url: String,
        audioOnly: Boolean,
        rememberPrevious: Boolean = true,
        startAtMs: Long = 0L,
        autoPlay: Boolean = true,
        short: Boolean = false,
    ) {
        // « Écouter ensemble » (4.18.0) : tout le monde l'écoute
        if (audioOnly && app.mikeneko.data.Together.guest && !fromRoom()) {
            val at = queue.value.indexOfFirst { sameTrack(it.url, url) }
            if (at < 0) setQueue(listOf(VideoItem(url, url, "", null)), 0) else if (!sameTrack(queue.value.getOrNull(queueIndex.value)?.url, url)) queueIndex.value = at
            if (!app.mikeneko.data.Together.tellPlay(url, startAtMs)) return
            // (prêt ici, il part quand celui qui mène le joue : tout le monde l'entend en même temps)
            return kotlinx.coroutines.withContext(FromRoom) { play(context, url, audioOnly = true, startAtMs = startAtMs, autoPlay = startAtMs > 0) }
        }
        // Le son est sur un autre appareil : le morceau part là-bas, avec sa file (4.13.0)
        if (following && audioOnly) {
            val at = queue.value.indexOfFirst { sameTrack(it.url, url) }
            if (at < 0) setQueue(listOf(VideoItem(url, url, "", null)), 0)
            else if (!sameTrack(queue.value.getOrNull(queueIndex.value)?.url, url)) queueIndex.value = at
            if (app.mikeneko.data.NearbyPlay.playThere()) return
        }
        endCrossfade() // une autre lecture : le morceau qui finissait en fondu s'arrête
        if (!audioOnly) endSwitchFade() // une vidéo : pas de fondu de musique en cours
        // Un short : il tourne en boucle, repart toujours du début et ne prend pas de place dans la reprise
        playingShort = short && !audioOnly
        // Le morceau déjà en cours (musique), touché à nouveau : il repart du début, sans rien
        // recharger (pas de nouvelle requête à YouTube). En erreur, on recharge vraiment.
        val current = nowPlaying.value
        val loaded = player
        if (audioOnly && current != null && current.audioOnly && sameTrack(current.url, url) && startAtMs == 0L && autoPlay &&
            loaded != null && loaded.playerError == null && loaded.mediaItemCount > 0 && !loading.value
        ) {
            if (!current.live) loaded.seekTo(loaded.currentMediaItemIndex, 0L)
            loaded.play()
            return
        }
        // Une vidéo déjà commencée (parmi les 10 dernières) reprend où on l'avait laissée
        @Suppress("NAME_SHADOWING")
        val startAtMs = if (startAtMs == 0L && !audioOnly && !playingShort) WatchPositions.get(context, videoIdOf(url)) ?: 0L else startAtMs
        val mine = ++ticket
        // Une autre lecture est demandée : le morceau préparé à l'avance ne doit pas prendre le relais
        dropPreload()
        if (LocalMusic.isLocal(url)) {
            playLocal(context, url, startAtMs, autoPlay)
            return
        }
        // Un morceau entier dans la sauvegarde hors ligne : il part tout de suite, sans flux à demander à YouTube
        // Pareil pour une vidéo d'une playlist téléchargée
        val ready = if (audioOnly) {
            OfflineCache.playable(context, url, audioOnly = true)
        } else {
            videoIdOf(url)?.let { OfflineCache.entry(context, OfflineCache.Store.SavedVideos, it) }
        }
        if (ready != null) {
            playOffline(context, ready, audioOnly, startAtMs, autoPlay, mine)
            return
        }
        loading.value = true
        try {
            val info = try {
                // Un short préparé d'avance (2.20.0) : sa fiche est déjà là, ou presque
                (if (playingShort) ShortsPreload.info(url) else null) ?: takeAhead(url) ?: YouTubeRepository.stream(url)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Pas de réseau, ou YouTube refuse : la vidéo, si elle est entière hors ligne
                val entry = if (!audioOnly && mine == ticket) OfflineCache.playable(context, url, audioOnly = false) else null
                if (entry == null) throw e
                playOffline(context, entry, audioOnly = false, startAtMs, autoPlay, mine)
                return
            }
            if (mine != ticket) return // une autre vidéo a été demandée entre-temps
            // La vidéo qu'on quitte rejoint l'historique de « Vidéo précédente »
            val leaving = nowPlaying.value
            if (rememberPrevious && !audioOnly && leaving != null && !leaving.audioOnly && leaving.url != info.url) {
                val item = VideoItem(leaving.url, leaving.title, leaving.channel, leaving.thumbnail, isLive = leaving.live)
                videoHistory.value = (videoHistory.value + item).takeLast(MAX_VIDEO_HISTORY)
            }
            val p = get(context)
            val live = MediaSources.isLive(info)
            val leavingInfo = this.info // pour garder le morceau qu'on quitte avec ses infos
            this.info = info
            if (playingShort) ShortsPreload.remember(info)
            val tracks = if (audioOnly || live) emptyList() else MediaSources.captions(info)
            captionTracks.value = tracks
            audioLanguages.value = if (audioOnly || live) emptyList() else MediaSources.audioLanguages(info)
            audioLanguage.value = wantedDub?.takeIf { it.first == videoIdOf(info.url) }?.let { (_, id) -> audioLanguages.value.find { it.id == id } }
            caption.value = captionLanguage?.let { pickCaption(tracks, listOf(it)) }
            qualities.value = if (audioOnly || live) emptyList() else MediaSources.qualities(info)
            loop.value = playingShort
            p.repeatMode = if (playingShort) Player.REPEAT_MODE_ONE else if (audioOnly) repeatModeFor(live) else Player.REPEAT_MODE_OFF

            val track = if (audioOnly && !live) canonicalTrack(url) else null
            if (track?.albumId != null) AlbumArt.want(track.albumId)
            val built = MediaSources.build(
                info, audioOnly, quality.value, caption.value,
                cache = if (live) null else OfflineCache.cache(context, audioOnly),
                audioQuality = AppSettings.musicQuality(context),
                track = track,
                audioTrack = audioLanguage.value?.id,
            )
            playingQuality.value = built.height
            videoFps.value = built.fps
            setCurrent(p, audioOnly && !live, startAtMs.takeIf { !live } ?: 0L, leavingInfo, source = built.source)
            applyVideoSizeLimit(p, live)
            applySpeed(p, if (live) 1f else speed.value)
            p.prepare()
            if (autoPlay) p.play() else p.pause()
            nowPlaying.value = nowPlayingFrom(context, info, audioOnly, live)
            ownPosition(nowPlaying.value)
            // Une chaîne suivie sans image (importée) : la vidéo nous donne son avatar, sans requête de plus
            if (!audioOnly) nowPlaying.value?.let { now ->
                now.channelUrl?.let(::channelIdFrom)?.let { id -> SubscriptionStore.get(context).setAvatar(id, now.channelAvatar) }
            }
            if (!live) rememberOffline(context, info, audioOnly, built, track)
            // Un morceau : son album est dans sa fiche, déjà lue (pour le tri par album, 2.15.0) ; celui de
            // YouTube Music d'abord (4.0.0)
            if (audioOnly && !live && TrackTags.get(context, info.url)?.albumChecked != true) {
                TrackTags.setAlbum(context, info.url, track?.album ?: albumNameFrom(info.description?.content.orEmpty()))
            }
            SubscriptionStore.get(context).markWatched(info.url)
            // Le « Pour toi » apprend des vidéos (pas de la radio, qui tourne en fond)
            if (!audioOnly && !live) WatchHistory.get(context).add(info)

            loadExtras(info, mine)
        } finally {
            if (mine == ticket) loading.value = false
        }
    }

    /**
     * Le morceau de la file d'attente qui correspond à [url] : ses infos (titre, artiste, album,
     * pochette, venues de YouTube Music, d'une playlist ou d'un album) font foi pour la musique (4.0.0).
     */
    private fun canonicalTrack(url: String): VideoItem? {
        val q = queue.value
        val t = q.getOrNull(queueIndex.value)?.takeIf { sameTrack(it.url, url) } ?: q.firstOrNull { sameTrack(it.url, url) }
        return t?.takeIf { it.title.isNotBlank() && !it.isLive && !LocalMusic.isLocal(it.url) }
    }

    /**
     * Les infos d'un morceau ne bougent plus une fois chargées (4.0.0) : la fiche de la vidéo YouTube
     * (son titre, sa chaîne « Artiste - Topic » ou « VEVO », sa vignette) ne remplace jamais le titre,
     * l'artiste, l'album ni la pochette du morceau de la file d'attente ; elle ne sert qu'au son et aux
     * extras (suggestions, chapitres…). Avec l'artiste de YouTube Music, sa page remplace la chaîne.
     */
    private fun NowPlaying.canonical(): NowPlaying {
        if (!audioOnly || live) return this
        // Pas dans la file (ouvert d'ailleurs) : au moins le nom de la chaîne sans « - Topic » ni « VEVO »
        val t = canonicalTrack(url) ?: return copy(channel = cleanArtist(channel))
        return copy(
            title = t.title,
            channel = t.channel.ifBlank { cleanArtist(channel) },
            // La pochette de son album (carré 544 px), jamais la vignette de la vidéo quand on l'a
            thumbnail = AlbumArt.urlOf(t) ?: thumbnail,
            album = t.album,
            albumId = t.albumId,
            artistId = t.artistId,
            channelUrl = t.artistId?.let { "https://www.youtube.com/channel/$it" } ?: channelUrl,
            channelAvatar = if (t.artistId != null) null else channelAvatar,
            channelSubscribers = if (t.artistId != null) -1 else channelSubscribers,
        )
    }

    private fun nowPlayingFrom(context: Context, info: StreamInfo, audioOnly: Boolean, live: Boolean) = nowPlayingOf(context, info, audioOnly, live).canonical()

    private fun nowPlayingOf(context: Context, info: StreamInfo, audioOnly: Boolean, live: Boolean) = NowPlaying(
        url = info.url,
        videoId = info.id,
        title = info.name,
        channel = info.uploaderName.orEmpty(),
        thumbnail = info.thumbnails.maxByOrNull { it.height }?.url,
        audioOnly = audioOnly,
        live = live,
        views = info.viewCount,
        likes = info.likeCount,
        chapters = info.streamSegments.map { Chapter(it.title, it.startTimeSeconds * 1000L) },
        description = info.description?.content.orEmpty(),
        descriptionHtml = info.description?.type == Description.Type.HTML,
        uploadedAt = info.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli(),
        related = Feedback.get(context).let { feedback ->
            info.relatedItems.filterIsInstance<StreamInfoItem>()
                .map { it.toVideo() }
                .filter { !it.isLive && it.url != info.url && feedback.allows(it) }
        },
        channelUrl = info.uploaderUrl?.takeIf { it.isNotBlank() },
        channelAvatar = info.uploaderAvatars.maxByOrNull { it.height }?.url,
        channelSubscribers = info.uploaderSubscriberCount,
        // Les plus nettes jusqu'à 320 px de large (au-delà, des planches lourdes pour une vignette)
        previewFrames = info.previewFrames.filter { it.frameWidth in 1..320 }.maxByOrNull { it.frameWidth }
            ?: info.previewFrames.minByOrNull { it.frameWidth },
        isShort = !audioOnly && !live && isShort(info),
    )

    /**
     * Un short ? YouTube le dit (`isShortFormContent`), mais pas toujours selon le client utilisé :
     * sinon, une vidéo en hauteur de 3 min au plus en est un aussi.
     */
    private fun isShort(info: StreamInfo): Boolean {
        if (runCatching { info.isShortFormContent }.getOrDefault(false)) return true
        if (info.duration !in 1..180) return false
        val stream = (info.videoStreams + info.videoOnlyStreams).maxByOrNull { it.height } ?: return false
        return stream.width in 1 until stream.height
    }

    /**
     * La vidéo en cours s'avère être un short (reconnu une fois chargée) : elle passe en boucle et
     * ne compte plus dans la reprise des vidéos, comme si elle avait été ouverte avec `short = true`.
     */
    fun becomeShort() {
        if (playingShort || nowPlaying.value?.isShort != true) return
        playingShort = true
        positionOwner = null
        setLoop(true)
    }

    /** SponsorBlock et dislikes de la vidéo en cours (ignorés si une autre lecture a commencé entre-temps). */
    private suspend fun loadExtras(info: StreamInfo, mine: Int) {
        val (segments, votes) = coroutineScope {
            val segments = async { SponsorBlock.segments(info.id) }
            val votes = async { ReturnDislike.votes(info.id) }
            segments.await() to votes.await()
        }
        if (mine != ticket) return
        nowPlaying.value = nowPlaying.value?.copy(segments = segments, dislikes = votes?.dislikes)
        startWatcher()
    }

    // ---- Le morceau suivant, chargé à l'avance ----
    //
    // Dès qu'un morceau de la file joue, le suivant est résolu (adresse du son) et ajouté derrière lui
    // dans ExoPlayer : la transition est instantanée, sans les ~2 s de chargement ni l'arrêt du lecteur
    // (pendant lequel le téléphone pouvait endormir l'appli). « Suivant » y saute aussi tout de suite.

    private class Preloaded(val index: Int, val url: String, val info: StreamInfo?, val offline: OfflineCache.Entry? = null)

    private var preloaded: Preloaded? = null
    private var preloadJob: Job? = null

    private fun canPreload(): Boolean {
        val now = nowPlaying.value ?: return false
        return player != null && !silent.value && now.audioOnly && !now.live && repeat.value != Repeat.One &&
            sleepTimer.value != SleepTimer.EndOfVideo && sameTrack(queue.value.getOrNull(queueIndex.value)?.url, now.url)
    }

    /** L'élément de la file qui suit le morceau en cours (la file repart au début en « répéter tout »). */
    private fun expectedNextIndex(): Int? {
        val index = queueIndex.value
        val size = queue.value.size
        return when {
            index + 1 < size -> index + 1
            repeat.value == Repeat.All && size > 1 -> 0
            else -> null // en mix, la suite arrivera (prefetchMix) et relancera la préparation
        }
    }

    /** Le morceau préparé n'est plus le bon (file modifiée, mode changé…) : on le retire et on prépare le bon. */
    private fun syncPreload() {
        val pre = preloaded
        val wanted = expectedNextIndex()
        val ok = pre != null && canPreload() && pre.index == wanted && sameTrack(queue.value.getOrNull(pre.index)?.url, pre.url)
        if (pre != null && !ok) dropPreload()
        if (preloaded == null && canPreload() && wanted != null && preloadJob?.isActive != true) {
            val context = appContext ?: return
            preloadJob = scope.launch { runCatching { preloadNext(context) } }
        }
    }

    private fun dropPreload() {
        preloadJob?.cancel()
        preloadJob = null
        if (preloaded != null) {
            player?.let { p ->
                val after = p.currentMediaItemIndex + 1
                if (p.mediaItemCount > after) p.removeMediaItems(after, p.mediaItemCount)
            }
        }
        preloaded = null
    }

    /**
     * Codec, débit et fréquence du son en cours. Le débit : celui annoncé par le flux, sinon la taille du
     * fichier (dans la clé de cache, « id:a251:taille », ou le fichier du téléphone) divisée par la durée.
     */
    @OptIn(UnstableApi::class)
    private fun refreshAudioDetails(p: ExoPlayer) {
        val group = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
        val format = group?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let(g::getTrackFormat) }
        if (format == null) {
            audioDetails.value = null
            return
        }
        val codec = when (format.sampleMimeType) {
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_RAW -> "PCM"
            MimeTypes.AUDIO_AC3 -> "AC-3"
            MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
            else -> format.sampleMimeType?.substringAfter('/')?.uppercase() ?: "?"
        }
        val declared = (if (format.averageBitrate > 0) format.averageBitrate else format.bitrate).takeIf { it > 0 }?.let { it / 1000 }
        val kbps = declared ?: run {
            val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return@run null
            val config = p.currentMediaItem?.localConfiguration
            val bytes = config?.customCacheKey?.substringAfterLast(':')?.toLongOrNull()
                ?: config?.uri?.takeIf { LocalMusic.isLocal(it.toString()) }?.let { LocalMusic.fileOf(it.toString())?.length() }
            bytes?.takeIf { it > 0 }?.let { (it * 8 / duration).toInt() } // octets → kbit par seconde (ms)
        }
        audioDetails.value = AudioDetails(codec, kbps, format.sampleRate)
    }

    /** Un morceau ou une playlist choisis dans la bibliothèque de la session (une montre…, 3.10.0). */
    /** « Mets … sur MikeTune » (4.4.9 : la voix, dans la voiture ou au téléphone ; voir [VoiceSearch]). */
    fun playFromSearch(query: String) {
        val context = appContext ?: return
        launchPlayback { VoiceSearch.play(context, query) }
    }

    /** Un résultat de la recherche de la voiture. */
    fun playFoundInSearch(mediaId: String) {
        val context = appContext ?: return
        launchPlayback { VoiceSearch.playFound(context, mediaId) }
    }

    fun playFromLibrary(mediaId: String) {
        val context = appContext ?: return
        val (items, start) = MediaLibraryTree.toPlay(context, mediaId) ?: return
        launchPlayback { playQueue(context, items, start) } // (playQueue fait déjà le fondu de changement)
    }

    // ---- La playlist du morceau en cours (3.10.0, pour la session média : montres, applis compagnon) ----

    private var playlistMemo: Triple<Any?, Any?, Any?>? = null
    private var playlistAnswer: Pair<String, String>? = null

    /**
     * La playlist d'où vient le morceau en cours : (identifiant, nom), ou null. Celle des playlists perso
     * (et des Favoris) qui contient le morceau et recouvre le mieux la file d'attente : pas besoin de
     * savoir d'où la lecture a été lancée. Gardée tant que le morceau, la file et les playlists ne changent pas.
     */
    fun currentPlaylist(): Pair<String, String>? {
        val context = appContext ?: return null
        val now = nowPlaying.value?.takeIf { it.audioOnly } ?: return null
        val store = app.mikeneko.data.Playlists.get(context).items.value
        val favorites = app.mikeneko.data.Favorites.get(context).items.value
        val key = Triple(now.url, queue.value, store to favorites)
        if (key == playlistMemo) return playlistAnswer
        fun id(url: String) = videoIdOf(url) ?: url
        val current = id(now.url)
        val inQueue = queue.value.mapTo(HashSet()) { id(it.url) }
        val candidates = store.map { Triple(it.id, it.name, it.items) } +
            Triple(app.mikeneko.data.Favorites.PLAYLIST_ID, context.getString(app.mikeneko.R.string.favorites_title), favorites.filter { !it.isLive })
        val answer = candidates
            .filter { (_, _, items) -> items.any { id(it.url) == current } }
            .maxByOrNull { (_, _, items) -> items.count { id(it.url) in inQueue } }
            ?.let { (pid, name, _) -> pid to name }
        playlistMemo = key
        playlistAnswer = answer
        return answer
    }

    // ---- Le Chromecast (3.4.0, voir app.mikeneko.cast.Cast) ----
    // Les rappels de l'appareil arrivent sur un autre fil : tout repasse par le fil principal.

    /** Le StreamInfo de [now] s'il est déjà chargé (sinon, Cast le redemande). */
    internal fun castInfo(now: NowPlaying): StreamInfo? = info?.takeIf { videoIdOf(it.url) == videoIdOf(now.url) }

    /** Le lecteur muet de [hearCast]. */
    private var castEar: ExoPlayer? = null

    /** La vitesse du son que montre la vague. */
    fun waveSpeed(): Float = castEar?.playbackParameters?.speed ?: playbackSpeed()

    /**
     * Pendant un cast, le son ne passe pas par ce téléphone : la vague et la pochette bougeaient une demi-seconde (le son d'avant),
     * puis plus rien. Tant que le lecteur est affiché (4.18.0), le morceau est relu ici, muet, depuis la réserve, calé sur
     * l'appareil. Ne finit que quand on l'annule.
     */
    suspend fun hearCast() {
        combine(app.mikeneko.cast.Cast.session, nowPlaying) { session, now ->
            now?.takeIf { session?.phase == app.mikeneko.cast.Cast.Phase.Connected && it.audioOnly && !it.live }?.url
        }.distinctUntilChanged().collectLatest { url -> if (url != null) hearCast(url) }
    }

    @OptIn(UnstableApi::class)
    private suspend fun hearCast(url: String) {
        val context = appContext ?: return
        // Le morceau arrive dans le lecteur un peu après son nom
        var source: MediaSource? = null
        for (i in 0 until 20) {
            source = castEarSource(context, url)
            if (source != null) break
            delay(500)
        }
        val cast = app.mikeneko.cast.Cast
        val ear = ExoPlayer.Builder(context, CastWaveRenderersFactory(context)).build()
        try {
            ear.volume = 0f
            ear.setMediaSource(source ?: return, cast.progress().first)
            ear.prepare()
            castEar = ear
            var lead = 200L // le temps d'un saut, corrigé à chaque essai
            var jumpedAt = 0L
            while (ear.playerError == null) {
                val going = cast.isPlaying && !cast.waiting
                if (going && cast.speed in 0.25f..4f && ear.playbackParameters.speed != cast.speed) ear.setPlaybackSpeed(cast.speed)
                if (ear.playWhenReady != going) ear.playWhenReady = going
                val clock = android.os.SystemClock.elapsedRealtime()
                if (going && ear.isPlaying && clock - jumpedAt > 2_000) {
                    val place = cast.progress().first
                    val ahead = ear.currentPosition - place
                    if (kotlin.math.abs(ahead) > 200) {
                        if (jumpedAt > 0 && kotlin.math.abs(ahead) < 1_500) lead = (lead - ahead).coerceIn(0, 1_500)
                        ear.seekTo(place + lead)
                        jumpedAt = clock
                    }
                }
                delay(250)
            }
        } finally {
            if (castEar === ear) castEar = null
            ear.release()
        }
    }

    /** [url] tel qu'il est dans le lecteur en pause, sinon dans la réserve ; jamais de demande en plus à YouTube. */
    private fun castEarSource(context: Context, url: String): MediaSource? {
        val item = player?.currentMediaItem
        val id = videoIdOf(url)
        val same = item != null && (sameTrack(item.mediaId, url) || (id != null && item.localConfiguration?.customCacheKey?.startsWith("$id:") == true))
        if (same) return tailSource(context, item)
        if (LocalMusic.isLocal(url)) return null
        return OfflineCache.playable(context, url, audioOnly = true)?.let { OfflineCache.source(context, it, audioOnly = true) }
    }

    /** Une session commence : le téléphone se met en pause (le fondu en cours s'arrête). */
    fun castStarted() {
        scope.launch {
            if (following) app.mikeneko.data.NearbyPlay.takeOver() // c'est ce téléphone qui a le son, sur l'appareil choisi
            endCrossfade()
            endSwitchFade()
            player?.pause()
        }
    }

    /** La session est finie ; [atMs] : le téléphone reprend là (en lecture si [play]), sinon il reste où il était. */
    fun castStopped(atMs: Long?, play: Boolean = false) {
        scope.launch {
            if (following) return@launch
            val now = nowPlaying.value
            // Le morceau n'a jamais été dans ce lecteur (casté depuis la musique d'un autre appareil)
            if (silent.value && now != null) {
                parked = (atMs ?: 0L) to (parked?.second ?: 0L)
                isPlaying.value = false
                playRequested.value = false
                appContext?.takeIf { play }?.let(::resumeParked)
                return@launch
            }
            if (atMs != null && now != null && !now.live) player?.seekTo(atMs)
            isPlaying.value = false
            playRequested.value = false
            if (play && now != null) player?.play()
        }
    }

    /** La TV commandée par ce téléphone est passée à [url] (4.3.0) : sa fiche s'ouvre ici, sans lecture. */
    fun followTv(url: String) {
        scope.launch {
            val context = appContext ?: return@launch
            runCatching { play(context, url, audioOnly = false, autoPlay = false) }
        }
    }

    /** L'appareil joue ou est en pause. */
    fun castState(playing: Boolean) {
        scope.launch {
            isPlaying.value = playing
            playRequested.value = playing
        }
    }

    /** L'appareil a fini le morceau / la vidéo : la file continue (ou « répéter le morceau »). */
    fun castFinished() {
        scope.launch {
            val now = nowPlaying.value ?: return@launch
            if (now.audioOnly && repeat.value == Repeat.One) {
                app.mikeneko.cast.Cast.seek(0)
                app.mikeneko.cast.Cast.play()
            } else {
                onTrackEnded()
            }
        }
    }

    /** La connexion à l'appareil s'est coupée toute seule (3.6.0) : on le dit, plutôt que de faire comme si de rien n'était. */
    fun castLost(device: String) {
        scope.launch {
            val context = appContext ?: return@launch
            android.widget.Toast.makeText(context, context.getString(app.mikeneko.R.string.cast_lost, device), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** L'appareil n'a pas pu lire : on le dit. */
    fun castFailed() {
        scope.launch {
            val context = appContext ?: return@launch
            android.widget.Toast.makeText(context, context.getString(app.mikeneko.R.string.cast_failed), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Le fondu enchaîné (3.2.0 ; refait en 4.2.1) ----
    //
    // Les dernières secondes d'un morceau ([AppSettings.crossfadeSeconds]) : le morceau en cours finit
    // tranquillement dans le lecteur principal, sans être touché, en baissant ; le suivant démarre du début
    // dans un second lecteur, [incoming], en montant (à puissance égale : pas de creux au milieu). Quand le
    // premier est fini, le lecteur principal passe au suivant (file et écran compris), muet, se cale à
    // l'endroit où en est [incoming], puis reprend la main par un fondu très court entre les deux copies du
    // même morceau. Avant 4.2.1, c'était l'inverse : le principal sautait au suivant dès le début du fondu et
    // le morceau qu'on quittait était repris dans le second lecteur, avec un raccord audible à plein volume.
    // Seulement pour la musique, quand le suivant est préparé (pas en « répéter le morceau », ni au bout de
    // la file).

    private var incoming: ExoPlayer? = null
    /** Le second lecteur est préparé ce temps-là avant le début du fondu. */
    private const val CROSSFADE_PREPARE_MS = 3_000L
    private var crossfadeJob: Job? = null
    /** Le morceau pour lequel un fondu a déjà été tenté (un seul essai par fin de morceau). */
    private var crossfadeTried: MediaItem? = null

    private fun watchCrossfade() {
        scope.launch {
            // Relevé seulement pendant une lecture
            isPlaying.collectLatest { playing ->
                if (!playing) return@collectLatest
                while (true) {
                    delay(100)
                    maybeStartCrossfade()
                }
            }
        }
    }

    private fun maybeStartCrossfade() {
        val fade = AppSettings.crossfadeSeconds.value * 1_000L
        // (pas de fondu entre les morceaux à plusieurs : chacun peut avoir réglé le sien, et ils ne tomberaient plus ensemble)
        if (fade <= 0 || app.mikeneko.data.Together.active || crossfadeJob?.isActive == true || app.mikeneko.cast.Cast.active) return
        val p = player ?: return
        val now = nowPlaying.value ?: return
        if (!now.audioOnly || now.live || preloaded == null || !p.playWhenReady) return
        if (p.mediaItemCount <= p.currentMediaItemIndex + 1) return
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (duration < fade * 2 + 5_000) return // un morceau très court : pas de fondu
        val remaining = duration - p.currentPosition
        if (remaining > fade + CROSSFADE_PREPARE_MS || remaining < 1_500) return
        val context = appContext ?: return
        if (crossfadeTried === p.currentMediaItem) return
        crossfadeTried = p.currentMediaItem
        crossfadeJob = scope.launch {
            try {
                crossfade(context, p, duration, fade)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // (un fondu raté ne doit jamais couper la musique)
            } finally {
                releaseIncoming()
                if (player === p) p.level = 1f
            }
        }
    }

    private suspend fun crossfade(context: Context, p: ExoPlayer, duration: Long, fadeMs: Long) {
        // 4.2.7 : les morceaux suivis par eux-mêmes, pas par leur place dans la liste du lecteur : à la
        // transition, adoptPreloaded retire l'ancien morceau gardé et tout recule d'un cran ; le fondu croyait
        // alors être encore sur le morceau qui finit (même place), remettait le principal à plein volume au
        // début du suivant et coupait le second lecteur
        val leavingItem = p.currentMediaItem ?: return
        val next = p.getMediaItemAt(p.currentMediaItemIndex + 1)
        val source = tailSource(context, next) ?: return
        // Le suivant, prêt au début, en pause
        val b = ExoPlayer.Builder(context, EffectsRenderersFactory(context))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .build()
        incoming = b
        b.playbackParameters = p.playbackParameters
        b.level = 0f
        b.setMediaSource(source)
        b.prepare()
        fun same() = player === p && p.playWhenReady && p.currentMediaItem == leavingItem
        // Jusqu'au début du fondu ; un saut en arrière, une pause, un autre morceau : pas de fondu
        while (true) {
            if (!same()) return
            val remaining = duration - p.currentPosition
            if (remaining > fadeMs + CROSSFADE_PREPARE_MS + 500) return
            if (remaining <= fadeMs) break
            delay(10)
        }
        if (b.playbackState != Player.STATE_READY) return // pas prêt à temps : enchaînement normal
        val fade = (duration - p.currentPosition).coerceAtLeast(500)
        b.play()
        // Le fondu, réglé sur le temps du morceau qui finit (il suit la vitesse et une attente de chargement)
        while (true) {
            if (player !== p || !p.playWhenReady) return
            if (p.currentMediaItem != leavingItem) break // fini : le principal est passé au suivant
            val left = duration - p.currentPosition
            val f = (1f - left.toFloat() / fade).coerceIn(0f, 1f)
            p.level = if (left < 120) 0f else kotlin.math.cos(f * Math.PI / 2).toFloat()
            b.level = kotlin.math.sin(f * Math.PI / 2).toFloat()
            delay(15)
        }
        p.level = 0f
        b.level = 1f
        if (p.currentMediaItem != next) return
        handOver(p, b, next)
    }

    /**
     * Le principal, muet, sur le morceau que joue [b] : il se cale à l'endroit où en est [b] (à quelques
     * millisecondes près : on mesure le retard d'un saut, puis on vise en en tenant compte), puis reprend le
     * son par un fondu de [HANDOVER_MS] entre les deux copies du même morceau.
     */
    private suspend fun handOver(p: ExoPlayer, b: ExoPlayer, item: MediaItem) {
        fun same() = player === p && p.playWhenReady && p.currentMediaItem == item
        var latency = 250L // le retard d'un saut (temps du morceau), mesuré au premier essai
        repeat(HANDOVER_TRIES) { attempt ->
            if (!same()) return
            p.seekTo(b.currentPosition + latency)
            // Le second lecteur continue de jouer pendant ce temps : on attend le principal autant qu'il faut
            // (4.2.7 : avant, au bout de 3 s, le second lecteur était coupé pendant que le principal chargeait)
            withTimeoutOrNull(15_000) { while (!(p.playbackState == Player.STATE_READY && p.isPlaying)) delay(10) } ?: return
            delay(350) // la position annoncée se stabilise
            if (!same()) return
            val offset = p.currentPosition - b.currentPosition // > 0 : le principal est en avance
            val close = kotlin.math.abs(offset) <= HANDOVER_TOLERANCE_MS
            // Calé, ou dernier essai (4.2.7 : avant, un raccord sec, qui coupait le son le temps du saut) : le
            // principal, qui joue déjà, reprend le son par un fondu ; un peu plus long s'il est moins bien calé
            if (close || attempt == HANDOVER_TRIES - 1) {
                val length = if (close) HANDOVER_MS else HANDOVER_LOOSE_MS
                val start = android.os.SystemClock.uptimeMillis()
                while (true) {
                    if (!same()) return
                    val f = ((android.os.SystemClock.uptimeMillis() - start).toFloat() / length).coerceIn(0f, 1f)
                    p.level = kotlin.math.sin(f * Math.PI / 2).toFloat()
                    b.level = kotlin.math.cos(f * Math.PI / 2).toFloat()
                    if (f >= 1f) break
                    delay(8)
                }
                p.level = 1f
                return
            }
            latency = (latency - offset).coerceIn(0, 1_500)
        }
    }

    private const val HANDOVER_MS = 120L
    private const val HANDOVER_LOOSE_MS = 400L
    private const val HANDOVER_TOLERANCE_MS = 12L
    private const val HANDOVER_TRIES = 6

    // ---- Le fondu au changement de morceau (3.8.0 ; 3.8.1 : un simple fondu rapide) ----
    //
    // Suivant, précédent, un autre morceau choisi (liste, file) : le morceau en cours baisse vite
    // ([SWITCH_OUT_MS]), puis le nouveau monte dès qu'il joue ([SWITCH_IN_MS]). 3.8.0 faisait se croiser
    // les deux morceaux (l'ancien continuait dans un second lecteur) : l'utilisateur n'en voulait pas.
    // Pas pour la fin naturelle d'un morceau (c'est le fondu enchaîné, plus haut, s'il est réglé).

    private const val SWITCH_OUT_MS = 300L
    private const val SWITCH_IN_MS = 700L
    private var switchJob: Job? = null

    /** [quick] : demandé depuis un autre appareil, où on l'attend déjà (4.14.0). */
    private suspend fun <T> withSwitchFade(quick: Boolean = false, block: suspend () -> T): T {
        endSwitchFade()
        val p = player
        val now = nowPlaying.value
        if (p == null || now == null || !now.audioOnly || now.live || !p.isPlaying || app.mikeneko.cast.Cast.active) return block()
        endCrossfade()
        // L'ancien baisse vite
        val start = android.os.SystemClock.uptimeMillis()
        while (true) {
            val f = ((android.os.SystemClock.uptimeMillis() - start).toFloat() / (if (quick) 100L else SWITCH_OUT_MS)).coerceIn(0f, 1f)
            if (player !== p || !p.playWhenReady) break
            p.level = 1f - f
            if (f >= 1f) break
            delay(16)
        }
        p.level = 0f
        val result = try {
            block()
        } catch (e: Throwable) {
            p.level = 1f
            throw e
        }
        // Le nouveau monte dès qu'il joue (il se charge peut-être encore : au plus 8 s, sinon plein volume)
        switchJob = scope.launch {
            try {
                withTimeoutOrNull(8_000) {
                    while (player === p && p.playWhenReady && !(p.isPlaying && !loading.value)) delay(20)
                }
                val from = android.os.SystemClock.uptimeMillis()
                while (player === p && p.playWhenReady) {
                    val f = ((android.os.SystemClock.uptimeMillis() - from).toFloat() / (if (quick) 250L else SWITCH_IN_MS)).coerceIn(0f, 1f)
                    p.level = f * f // monte doucement au début, comme l'oreille
                    if (f >= 1f) break
                    delay(16)
                }
            } finally {
                if (player === p) p.level = 1f
            }
        }
        return result
    }

    /** Arrête un fondu de changement en cours : le nouveau morceau reprend tout son volume. */
    private fun endSwitchFade() {
        val active = switchJob != null
        switchJob?.cancel()
        switchJob = null
        if (active) player?.level = 1f
    }

    /** Le son d'un morceau de la file pour [incoming] : depuis le cache (avec le réseau derrière), ou le fichier du téléphone. */
    @OptIn(UnstableApi::class)
    private fun tailSource(context: Context, item: MediaItem): MediaSource? {
        val config = item.localConfiguration ?: return null
        val key = config.customCacheKey
        return when {
            config.uri.scheme == "mikeneko-hors-ligne" && key != null -> OfflineCache.sourceForKey(context, key, item)
            key != null -> MediaSources.cachedAudio(OfflineCache.musicCache(context), item)
            else -> androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context).createMediaSource(item)
        }
    }

    private fun releaseIncoming() {
        incoming?.release()
        incoming = null
    }

    /** Arrête un fondu en cours : le second lecteur se tait, le principal reprend tout son volume. */
    private fun endCrossfade() {
        val active = crossfadeJob != null || incoming != null
        crossfadeJob?.cancel()
        crossfadeJob = null
        releaseIncoming()
        // (seulement si un fondu tournait : sinon, il couperait le fondu de changement de morceau)
        if (active) player?.level = 1f
    }

    // ---- Le morceau précédent, gardé ----
    //
    // Le dernier morceau joué reste chargé juste avant le morceau en cours : « précédent » (ou un tap
    // dessus dans la file) y revient tout de suite. Un seul : le lecteur garde au plus
    // [précédent] [en cours] [suivant préparé].

    private class Kept(val url: String, val info: StreamInfo?, val nowPlaying: NowPlaying)

    private enum class Jump { Forward, Back }

    private var kept: Kept? = null
    /** Le saut demandé (suivant / précédent) que la prochaine transition d'ExoPlayer doit adopter. */
    private var jumping: Jump? = null

    /**
     * Pose le nouveau morceau. [keepPrevious] (musique) : le morceau qu'on quitte reste chargé juste
     * avant ; sinon (vidéo, direct) le lecteur ne contient plus que le nouveau.
     */
    private fun setCurrent(
        p: ExoPlayer,
        keepPrevious: Boolean,
        startAtMs: Long,
        leavingInfo: StreamInfo?,
        source: MediaSource? = null,
        item: MediaItem? = null,
    ) {
        silent.value = false // le morceau est ici (4.13.0)
        parked = null
        // La vidéo qu'on quitte : sa position est gardée avant que le lecteur change de flux
        saveVideoPosition()
        positionOwner = null
        val leaving = nowPlaying.value
        val canKeep = keepPrevious && leaving != null && leaving.audioOnly && !leaving.live && p.mediaItemCount > 0
        if (!canKeep) {
            // Remplacer d'un seul coup : vider puis remplir ferait passer le lecteur par « terminé »,
            // et la fin du morceau d'avant lancerait le suivant de la file (par-dessus une vidéo)
            kept = null
            if (source != null) p.setMediaSource(source, startAtMs) else if (item != null) p.setMediaItem(item, startAtMs)
            return
        }
        fun add() {
            if (source != null) p.addMediaSource(source) else if (item != null) p.addMediaItem(item)
        }
        val cur = p.currentMediaItemIndex
        if (p.mediaItemCount > cur + 1) p.removeMediaItems(cur + 1, p.mediaItemCount)
        if (cur > 0) p.removeMediaItems(0, cur)
        kept = Kept(leaving.url, leavingInfo, leaving)
        add()
        p.seekTo(1, startAtMs)
    }

    /** On est revenu sur le morceau gardé : il redevient le morceau en cours, celui qu'on quitte devient le suivant. */
    private fun adoptKept(p: ExoPlayer) {
        val back = kept ?: return
        kept = null
        ++ticket
        val leaving = nowPlaying.value
        val leavingInfo = info
        // [gardé = en cours] [celui qu'on quitte] [ancien suivant préparé] → on garde les deux premiers
        val cur = p.currentMediaItemIndex
        if (p.mediaItemCount > cur + 2) p.removeMediaItems(cur + 2, p.mediaItemCount)
        if (cur > 0) p.removeMediaItems(0, cur)
        VideoFrames.forgetPausedFrame()
        val index = queue.value.indexOfFirst { sameTrack(it.url, back.url) }
        if (index >= 0) queueIndex.value = index
        info = back.info
        nowPlaying.value = back.nowPlaying
        if (back.info == null) watcher?.cancel() else startWatcher()
        // Celui qu'on quitte est déjà chargé juste après : c'est le suivant tout trouvé
        preloaded = leaving?.let { now ->
            val at = queue.value.indexOfFirst { sameTrack(it.url, now.url) }
            if (p.mediaItemCount > p.currentMediaItemIndex + 1 && at >= 0) Preloaded(at, now.url, leavingInfo) else null
        }
        syncPreload()
    }

    private class Ahead(val url: String, val info: StreamInfo, val at: Long)

    /** La fiche du morceau d'après le suivant (4.14.0) : deux « suivant » de suite n'attendent plus YouTube. Elle sert une fois. */
    private var ahead: Ahead? = null
    private var aheadJob: Job? = null

    private fun takeAhead(url: String): StreamInfo? {
        val known = ahead?.takeIf { sameTrack(it.url, url) } ?: return null
        ahead = null
        return known.info.takeIf { android.os.SystemClock.elapsedRealtime() - known.at < 30 * 60_000L }
    }

    private fun lookAhead(context: Context, index: Int) {
        val item = queue.value.getOrNull(index) ?: return
        if (item.isLive || sameTrack(ahead?.url, item.url) || LocalMusic.isLocal(item.url)) return
        aheadJob?.cancel()
        aheadJob = scope.launch {
            delay(1_500) // (le suivant d'abord)
            if (OfflineCache.playable(context, item.url, audioOnly = true) != null) return@launch
            runCatching { YouTubeRepository.stream(item.url, background = true) }.onSuccess { ahead = Ahead(item.url, it, android.os.SystemClock.elapsedRealtime()) }
        }
    }

    private suspend fun preloadNext(context: Context) {
        val mine = ticket
        val index = queueIndex.value
        val target = expectedNextIndex() ?: return
        val item = queue.value.getOrNull(target) ?: return
        val local = LocalMusic.isLocal(item.url)
        val offline = if (local) null else OfflineCache.playable(context, item.url, audioOnly = true)
        val info = if (local || offline != null) null else takeAhead(item.url) ?: YouTubeRepository.stream(item.url, background = true)
        if (info != null && MediaSources.isLive(info)) return // un direct ne se prépare pas
        // Entre-temps, rien n'a bougé ?
        val p = player ?: return
        if (mine != ticket || queueIndex.value != index || expectedNextIndex() != target || !canPreload()) return
        if (!sameTrack(queue.value.getOrNull(target)?.url, item.url) || p.mediaItemCount != p.currentMediaItemIndex + 1) return
        when {
            offline != null -> p.addMediaSource(OfflineCache.source(context, offline, audioOnly = true))
            info == null -> p.addMediaItem(localMediaItem(item.url))
            else -> {
                val built = MediaSources.build(info, audioOnly = true, cache = OfflineCache.musicCache(context), audioQuality = AppSettings.musicQuality(context), track = item)
                p.addMediaSource(built.source)
                rememberOffline(context, info, audioOnly = true, built, item)
            }
        }
        preloaded = Preloaded(target, item.url, info, offline)
        lookAhead(context, target + 1)
    }

    /** Le morceau préparé joue maintenant : il devient le morceau en cours, et on prépare le suivant. */
    private fun adoptPreloaded(p: ExoPlayer) {
        val next = preloaded ?: return
        preloaded = null
        val context = appContext ?: return
        val mine = ++ticket
        // [ancien gardé] [celui qu'on quitte] [en cours] → on ne garde que celui qu'on quitte avant
        val cur = p.currentMediaItemIndex
        if (cur > 1) p.removeMediaItems(0, cur - 1)
        val leaving = nowPlaying.value
        kept = leaving?.takeIf { it.audioOnly && !it.live && p.currentMediaItemIndex > 0 }?.let { Kept(it.url, info, it) }
        VideoFrames.forgetPausedFrame()
        queueIndex.value = next.index
        val info = next.info
        if (info == null) {
            this.info = null
            watcher?.cancel()
            val offline = next.offline ?: if (LocalMusic.isLocal(next.url)) null else OfflineCache.playable(context, next.url, audioOnly = true)
            if (offline != null) {
                nowPlaying.value = offlineNowPlaying(offline, audioOnly = true)
                scope.launch { runCatching { fillDetails(context, offline.url, mine) } }
            } else {
                nowPlaying.value = localNowPlaying(next.url)
            }
        } else {
            this.info = info
            nowPlaying.value = nowPlayingFrom(context, info, audioOnly = true, live = false)
            SubscriptionStore.get(context).markWatched(info.url)
            scope.launch { runCatching { loadExtras(info, mine) } }
        }
        prefetchMix()
        syncPreload()
    }

    // ---- La sauvegarde hors ligne (voir OfflineCache) ----

    /** Retient le morceau / la vidéo qui vient d'être lancé : une fois entier dans le cache, il se relira hors ligne. */
    private fun rememberOffline(context: Context, info: StreamInfo, audioOnly: Boolean, built: MediaSources.Built, track: VideoItem? = null) {
        val key = built.audioKey ?: return
        runCatching {
            OfflineCache.remember(
                context,
                audioOnly,
                OfflineCache.Entry(
                    videoId = info.id,
                    url = info.url,
                    // Le morceau garde ses infos à lui (4.0.0, voir canonical)
                    title = track?.title ?: info.name,
                    channel = track?.channel?.ifBlank { null } ?: info.uploaderName.orEmpty(),
                    thumbnail = track?.let(AlbumArt::urlOf) ?: info.thumbnails.maxByOrNull { it.height }?.url,
                    audioKey = key,
                    videoKey = built.videoKey,
                    height = built.height,
                    quality = built.audioQuality,
                ),
            )
        }
    }

    /** Relit depuis la sauvegarde hors ligne, sans réseau. */
    private fun playOffline(context: Context, entry: OfflineCache.Entry, audioOnly: Boolean, startAtMs: Long, autoPlay: Boolean, mine: Int) {
        loading.value = false
        val leavingInfo = info
        val p = get(context)
        info = null
        captionTracks.value = emptyList()
        audioLanguages.value = emptyList()
        audioLanguage.value = null
        caption.value = null
        qualities.value = emptyList()
        loop.value = playingShort
        p.repeatMode = if (playingShort) Player.REPEAT_MODE_ONE else if (audioOnly) repeatModeFor(live = false) else Player.REPEAT_MODE_OFF
        playingQuality.value = entry.height
        setCurrent(p, keepPrevious = audioOnly, startAtMs, leavingInfo, source = OfflineCache.source(context, entry, audioOnly))
        applyVideoSizeLimit(p, live = false)
        applySpeed(p, speed.value)
        p.prepare()
        if (autoPlay) p.play() else p.pause()
        watcher?.cancel()
        nowPlaying.value = offlineNowPlaying(entry, audioOnly)
        ownPosition(nowPlaying.value)
        // En ligne, les détails (artiste, album, suggestions, SponsorBlock…) arrivent ensuite, sans toucher à la lecture
        scope.launch { runCatching { fillDetails(context, entry.url, mine, audioOnly) } }
    }

    private fun offlineNowPlaying(entry: OfflineCache.Entry, audioOnly: Boolean) = offlineNowPlayingOf(entry, audioOnly).canonical()

    private fun offlineNowPlayingOf(entry: OfflineCache.Entry, audioOnly: Boolean) = NowPlaying(
        url = entry.url,
        videoId = entry.videoId,
        title = entry.title,
        channel = entry.channel,
        thumbnail = entry.thumbnail,
        audioOnly = audioOnly,
        live = false,
        views = -1,
        likes = -1,
    )

    /** Les infos complètes d'un morceau lu hors ligne, si le réseau répond (la lecture n'est pas touchée). */
    private suspend fun fillDetails(context: Context, url: String, mine: Int, audioOnly: Boolean = true) {
        val info = YouTubeRepository.stream(url, background = true)
        if (mine != ticket || !sameTrack(nowPlaying.value?.url, url)) return
        this.info = info
        nowPlaying.value = nowPlayingFrom(context, info, audioOnly, live = false)
        loadExtras(info, mine)
    }

    /** Un fichier téléchargé : lu directement, sans YouTube (ni SponsorBlock, ni historique). */
    private fun playLocal(context: Context, url: String, startAtMs: Long = 0L, autoPlay: Boolean = true) {
        loading.value = false
        val leavingInfo = info
        val p = get(context)
        info = null
        captionTracks.value = emptyList()
        audioLanguages.value = emptyList()
        audioLanguage.value = null
        caption.value = null
        qualities.value = emptyList()
        loop.value = false
        p.repeatMode = repeatModeFor(live = false)
        setCurrent(p, keepPrevious = true, startAtMs, leavingInfo, item = localMediaItem(url))
        applyVideoSizeLimit(p, live = false)
        applySpeed(p, speed.value)
        p.prepare()
        if (autoPlay) p.play() else p.pause()
        watcher?.cancel()
        nowPlaying.value = localNowPlaying(url)
    }

    private fun localTrack(url: String) = queue.value.firstOrNull { it.url == url } ?: LocalMusic.tracks.value?.firstOrNull { it.url == url }

    private fun localTitle(url: String) = localTrack(url)?.title ?: LocalMusic.fileOf(url)?.nameWithoutExtension.orEmpty()

    private fun localMediaItem(url: String): MediaItem {
        val item = localTrack(url)
        return MediaItem.Builder()
            .setUri(url)
            .setMediaId(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(localTitle(url))
                    .setArtist(item?.channel)
                    .setArtworkUri(item?.thumbnail?.toUri())
                    .build(),
            )
            .build()
    }

    private fun localNowPlaying(url: String): NowPlaying {
        val item = localTrack(url)
        return NowPlaying(
            url = url,
            videoId = "",
            title = localTitle(url),
            channel = item?.channel.orEmpty(),
            thumbnail = item?.thumbnail,
            audioOnly = true,
            live = false,
            views = -1,
            likes = -1,
        )
    }

    /** Suivant (bouton) : au bout de la file, le mix se prolonge, sinon on repart au début. */
    suspend fun next(context: Context) {
        if (following && !app.mikeneko.data.Together.guest) return app.mikeneko.data.NearbyPlay.next()
        if (!app.mikeneko.data.Together.may()) return
        // (au bout de la file, c'est celui qui mène qui la prolonge)
        if (queueIndex.value >= queue.value.size - 1 && app.mikeneko.data.Together.asked("suivant") {}) return
        if (autoMix.value && queueIndex.value >= queue.value.size - 1) extendMix()
        withSwitchFade { playAt(context, queueIndex.value + 1) }
    }

    /** Un morceau de la file touché (3.8.0) : comme [playAt], avec le fondu de changement. */
    suspend fun chooseInQueue(context: Context, position: Int, quick: Boolean = false) = withSwitchFade(quick) { playAt(context, position) }

    /** Un morceau de la file de l'appareil qui a le son. Faux : c'est ici que ça se passe. */
    private fun chooseThere(item: VideoItem): Boolean {
        if (!following || app.mikeneko.data.NearbyPlay.elsewhere.value?.cold == true) return false
        app.mikeneko.data.NearbyPlay.choose(item)
        return true
    }

    private const val PREVIOUS_AGAIN_MS = 4_000L
    private var previousAt = -PREVIOUS_AGAIN_MS

    /**
     * Précédent : le premier appui remet le morceau au début, le suivant (dans les 4 s) passe à celui d'avant, et ainsi
     * de suite (4.11.0 ; avant, un appui dans les 3 premières secondes passait tout de suite à celui d'avant).
     * [restartFirst] = false (le glissé sur la capsule, 3.2.2) : toujours le morceau d'avant.
     */
    suspend fun previous(context: Context, restartFirst: Boolean = true) {
        if (following && !app.mikeneko.data.Together.guest) return app.mikeneko.data.NearbyPlay.previous(restartFirst)
        if (!app.mikeneko.data.Together.may()) return
        val p = player
        val now = nowPlaying.value
        val at = android.os.SystemClock.elapsedRealtime()
        val again = at - previousAt < PREVIOUS_AGAIN_MS
        previousAt = at
        // (déjà au début, en pause : rien à remettre)
        if (restartFirst && !again && p != null && now != null && !now.live && progress().first > 500) {
            seekTo(0)
            return
        }
        // Au début d'un mix, rien avant le morceau de départ : il repart du début (avant, la file bouclait et
        // lançait le dernier morceau du mix à la place du morceau cherché)
        if (autoMix.value && queueIndex.value <= 0) {
            seekTo(0)
            return
        }
        withSwitchFade { playAt(context, queueIndex.value - 1) }
    }

    /** Un morceau de la file vient de finir : le suivant, ou fin de la file (sauf répéter tout / mix). */
    private fun onTrackEnded() {
        val now = nowPlaying.value ?: return
        if (!now.audioOnly) {
            onVideoEnded(now)
            return
        }
        if (now.live) return
        val items = queue.value
        val index = queueIndex.value
        if (!sameTrack(items.getOrNull(index)?.url, now.url)) return
        val context = appContext ?: return
        val mine = ticket
        scope.launch(FromRoom) {
            // Entre-temps, autre chose a été lancé (une vidéo…) : ce n'est plus à la file de continuer
            if (mine != ticket || nowPlaying.value?.url != now.url) return@launch
            runCatching {
                when {
                    index + 1 < queue.value.size -> playAt(context, index + 1)
                    autoMix.value -> {
                        extendMix()
                        if (index + 1 < queue.value.size) playAt(context, index + 1)
                    }
                    repeat.value == Repeat.All && items.isNotEmpty() -> playAt(context, 0)
                }
            }
        }
    }

    /** Commandes venues du système (notification, écouteurs, montre) : file en radio, suggestions en vidéo. */
    fun skipFromSystem(forward: Boolean) {
        val context = appContext ?: return
        val now = nowPlaying.value ?: return
        scope.launch {
            runCatching {
                when {
                    now.audioOnly && (queue.value.isNotEmpty()) -> if (forward) next(context) else previous(context)
                    forward -> nextVideo(context)
                    progress().first > 3_000 -> seekTo(0)
                    else -> previousVideo(context)
                }
            }
        }
    }

    /** Proche de la fin de la file en mix auto : on charge la suite en avance (sans attendre la fin). */
    private fun prefetchMix() {
        if (following || app.mikeneko.data.Together.guest) return
        if (!autoMix.value || queueIndex.value < queue.value.size - 3) return
        if (mixJob?.isActive == true) return
        mixJob = scope.launch { runCatching { extendMix() } }
    }

    /**
     * Prolonge la file : la suite du mix de YouTube, ou un nouveau mix à partir du morceau en cours,
     * et en dernier recours les suggestions déjà reçues avec le morceau (sans nouvelle requête).
     */
    private suspend fun extendMix() {
        if (app.mikeneko.data.Together.guest) return // (la file vient de celui qui mène)
        mixJob?.takeIf { it.isActive && it != kotlinx.coroutines.currentCoroutineContext()[Job] }?.let {
            it.join()
            if (queueIndex.value < queue.value.size - 1) return
        }
        val items = queue.value
        // On continue le mix commencé, sinon on en part un nouveau du dernier morceau de la file
        val seed = mixSeed ?: items.lastOrNull()?.url?.let(::videoIdOf)
        val page = seed?.let { id -> runCatching { Music.mix(id, mixNext.takeIf { mixSeed == id }) }.getOrNull() }
        if (page != null && page.next != null) {
            mixSeed = seed
            mixNext = page.next
        } else {
            mixSeed = null
            mixNext = null
        }
        val fresh = (page?.tracks.orEmpty().ifEmpty { nowPlaying.value?.related.orEmpty() })
            .filter { !it.isLive && it.durationSec <= 15 * 60 } // pas de directs ni de compilations de 2 h
            .filter { track -> queue.value.none { sameTrack(it.url, track.url) } }
        if (fresh.isEmpty()) {
            // Le mix est épuisé : le prochain repartira du morceau en cours
            mixSeed = null
            mixNext = null
            return
        }
        // MikeTune : sans ce que tu zappes ou viens d'entendre (4.16.0)
        val tuned = appContext?.let { app.mikeneko.Flavor.tuneMix(it, fresh, queue.value) } ?: fresh
        mixAdded += tuned.map { it.url }
        queue.value = queue.value + tuned
        unshuffled = unshuffled?.let { it + tuned }
    }

    /**
     * Un morceau vient d'être zappé (4.16.0) : ce que le mix automatique avait prévu et que tu ne veux visiblement pas
     * (un artiste zappé deux fois de suite…) quitte la suite de la file. Ni le prochain morceau, déjà préparé, ni ceux
     * que tu as ajoutés.
     */
    private suspend fun retuneMix(context: Context) {
        if (following || app.mikeneko.data.Together.guest || !autoMix.value || mixAdded.isEmpty()) return
        val waiting = queue.value.drop(queueIndex.value + 2).filter { it.url in mixAdded }
        if (waiting.isEmpty()) return
        val refused = app.mikeneko.Flavor.unwanted(context, waiting)
        if (refused.isEmpty() || following || !autoMix.value) return
        val from = queueIndex.value + 2
        queue.value = queue.value.filterIndexed { i, item -> i < from || item.url !in refused }
        unshuffled = unshuffled?.filter { item -> item.url !in refused || queue.value.any { it.url == item.url } }
        prefetchMix()
    }

    /** Vidéo suivante : la première suggestion de YouTube (comme « À suivre »). */
    suspend fun nextVideo(context: Context) {
        val now = nowPlaying.value ?: return
        // Ouverte depuis une playlist : la suivante de la playlist, sinon la première suggestion
        val list = videoPlaylist.value
        val index = list.indexOfFirst { sameTrack(it.url, now.url) }
        val next = list.getOrNull(index + 1)?.takeIf { index >= 0 } ?: now.related.firstOrNull() ?: return
        play(context, next.url, audioOnly = false)
    }

    /** La playlist d'où vient la vidéo en cours (vide sinon) : « suivante » en suit l'ordre. */
    val videoPlaylist = MutableStateFlow<List<VideoItem>>(emptyList())
    /** Son nom (pour le tiroir de la playlist dans le lecteur). */
    val videoPlaylistTitle = MutableStateFlow<String?>(null)

    /**
     * Une vidéo vient de finir : la suivante de sa playlist, sinon (lecture automatique activée) la
     * première suggestion, comme « À suivre ». Pas pour un direct.
     */
    private fun onVideoEnded(now: NowPlaying) {
        if (now.live) return
        val list = videoPlaylist.value
        val index = list.indexOfFirst { sameTrack(it.url, now.url) }
        val next = list.getOrNull(index + 1)?.takeIf { index >= 0 }
            ?: now.related.firstOrNull()?.takeIf { autoplay.value && index < 0 }
        if (endPage?.invoke(next != null) == true) return
        if (next == null) return
        val context = appContext ?: return
        val mine = ticket
        scope.launch {
            if (mine != ticket || nowPlaying.value?.url != now.url) return@launch
            runCatching { play(context, next.url, audioOnly = false) }
        }
    }

    /**
     * La page de fin de vidéo du lecteur TV (MikeTube 4.6.0) ; vrai : elle s'occupe de la suite. Elle reçoit si une
     * suivante devait démarrer toute seule.
     */
    var endPage: ((auto: Boolean) -> Boolean)? = null

    /** Lecture automatique : à la fin d'une vidéo (hors playlist), la première suggestion démarre. */
    val autoplay = MutableStateFlow(true)

    fun setAutoplay(on: Boolean) {
        autoplay.value = on
        prefs?.edit()?.putBoolean("lecture_auto", on)?.apply()
    }

    /** Vidéo précédente : celle regardée juste avant (sans la remettre dans l'historique). */
    suspend fun previousVideo(context: Context) {
        val before = videoHistory.value
        val previous = before.lastOrNull() ?: return
        videoHistory.value = before.dropLast(1)
        try {
            play(context, previous.url, audioOnly = false, rememberPrevious = false)
        } catch (e: Throwable) {
            videoHistory.value = before // pas jouée : elle reste disponible
            throw e
        }
    }

    /** Joue l'élément [position] de la file (en boucle aux deux bouts). */
    suspend fun playAt(context: Context, position: Int) {
        val items = queue.value
        if (items.isEmpty()) return
        val target = ((position % items.size) + items.size) % items.size
        if (app.mikeneko.data.Together.guest && !fromRoom()) {
            if (!app.mikeneko.data.Together.tellTrack("choisir", items[target])) return
            return kotlinx.coroutines.withContext(FromRoom) {
                queueIndex.value = target
                play(context, items[target].url, audioOnly = true, autoPlay = false)
            }
        }
        if (chooseThere(items[target])) return
        val p = player
        val now = nowPlaying.value
        if (p != null && now != null && now.audioOnly) {
            // Déjà chargé juste après (suivant préparé) ou juste avant (morceau gardé) : on y saute
            val pre = preloaded
            if (pre != null && pre.index == target && sameTrack(items[target].url, pre.url) && p.mediaItemCount > p.currentMediaItemIndex + 1) {
                endCrossfade() // 3.8.0 : le morceau qui finissait en fondu se tait
                jumping = Jump.Forward
                p.seekToNextMediaItem()
                p.play()
                return
            }
            val back = kept
            if (back != null && sameTrack(items[target].url, back.url) && p.currentMediaItemIndex > 0) {
                endCrossfade()
                jumping = Jump.Back
                p.seekTo(p.currentMediaItemIndex - 1, 0L)
                p.play()
                return
            }
        }
        queueIndex.value = target
        play(context, items[target].url, nowPlaying.value?.audioOnly ?: true)
        prefetchMix()
    }

    /** Les relances automatiques après une erreur de lecture. */
    private val autoRetries = AutoRetries()

    /**
     * La lecture a échoué (« Source error » : flux expiré, réseau coupé, fichier gardé qui ne
     * correspond plus…) : le lecteur s'est arrêté, image noire, et « lecture » n'y faisait plus
     * rien. On redemande des flux tout neufs à YouTube (sans ce qui en a été gardé) et on repart
     * au même endroit.
     */
    private fun retry(automatic: Boolean) {
        val p = player ?: return
        val context = appContext ?: return
        val now = nowPlaying.value ?: return
        if (LocalMusic.isLocal(now.url)) {
            p.prepare()
            p.play()
            return
        }
        // La position d'un lecteur en erreur n'est pas fiable : elle ne doit pas écraser la reprise
        positionOwner = null
        val resumeVideo = if (now.audioOnly || now.live || playingShort) null else WatchPositions.get(context, now.videoId)
        val position = if (now.live) 0L else p.currentPosition.takeIf { it > 0L } ?: resumeVideo ?: 0L
        val autoPlay = !automatic || p.playWhenReady
        val short = playingShort
        // Joué depuis la sauvegarde de lecture (info gardée) : on l'oublie, elle a pu causer l'erreur
        if (info != null) runCatching { OfflineCache.forgetPlayed(context, now.audioOnly, now.videoId) }
        launchForRoom {
            play(context, now.url, now.audioOnly, rememberPrevious = false, startAtMs = position, autoPlay = autoPlay, short = short)
        }
    }

    /** Pause si la lecture est demandée (même pendant un chargement), sinon lecture ; vidéo finie : on la relance. */
    fun togglePlay() {
        if (!app.mikeneko.data.Together.toggled()) return
        if (following) {
            app.mikeneko.data.NearbyPlay.toggle()
            return
        }
        if (app.mikeneko.cast.Cast.active) {
            app.mikeneko.cast.Cast.togglePlay()
            return
        }
        if (parked != null) {
            appContext?.let(::resumeParked)
            return
        }
        val p = player ?: return
        when {
            // En erreur, le lecteur est arrêté : « lecture » recharge la vidéo
            p.playbackState == Player.STATE_IDLE && p.playerError != null -> retry(automatic = false)
            p.playbackState == Player.STATE_ENDED -> { p.seekTo(0); p.play() }
            p.playWhenReady -> p.pause()
            else -> p.play()
        }
    }

    private fun updatePlayRequested(p: Player) {
        if (silent.value) return
        playRequested.value = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
    }

    fun pause() {
        if (following) return app.mikeneko.data.NearbyPlay.pause()
        if (app.mikeneko.cast.Cast.active) app.mikeneko.cast.Cast.pause()
        player?.pause()
    }

    /** On quitte l'appli : seulement ce qui joue ici, jamais l'appareil qu'on copie. */
    fun pauseHere() {
        if (!following) pause()
    }

    /**
     * L'appli n'est plus visible (quittée, fenêtre PiP fermée, autre appli ou page par-dessus,
     * écran éteint) : une vidéo se met en pause. La radio (audio seul), elle, continue.
     */
    fun pauseVideoInBackground() {
        if (nowPlaying.value?.audioOnly == false) player?.pause()
    }

    fun seekTo(positionMs: Long) {
        if (!app.mikeneko.data.Together.tell("va") { put("p", positionMs) }) return
        app.mikeneko.data.Together.moved()
        if (following) return app.mikeneko.data.NearbyPlay.seek(positionMs)
        app.mikeneko.data.NearbyPlay.moved()
        if (app.mikeneko.cast.Cast.active) {
            app.mikeneko.cast.Cast.seek(positionMs)
            return
        }
        parked?.let {
            parked = positionMs to it.second
            return
        }
        player?.seekTo(positionMs)
    }

    /** Avancer (positif) ou reculer (négatif), sans sortir de la vidéo. */
    fun seekBy(deltaMs: Long) {
        if (app.mikeneko.cast.Cast.active || silent.value) {
            val (position, duration) = progress()
            seekTo((position + deltaMs).coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE))
            return
        }
        val p = player ?: return
        val end = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0L, end))
    }

    /** Position et durée en ms (durée 0 si inconnue, par exemple en direct). */
    fun progress(): Pair<Long, Long> =
        if (following) progressThere()
        else if (app.mikeneko.cast.Cast.active) app.mikeneko.cast.Cast.progress()
        else parked ?: player?.let { it.currentPosition to it.duration.coerceAtLeast(0) } ?: (0L to 0L)

    private fun progressThere(): Pair<Long, Long> {
        val device = app.mikeneko.data.NearbyPlay.elsewhere.value ?: return 0L to 0L
        val known = device.durationMs.takeIf { it > 0 || device.live } ?: (queue.value.getOrNull(queueIndex.value)?.durationSec ?: 0L).coerceAtLeast(0L) * 1000
        return device.positionNow() to known
    }

    /** Jusqu'où la vidéo / le morceau en cours est déjà chargé (ms). */
    fun bufferedPosition(): Long = if (app.mikeneko.cast.Cast.active || silent.value) progress().first else player?.bufferedPosition ?: 0L

    /** Le lecteur fermé. Une seule lecture pour tous : l'appareil qui a le son s'arrête aussi. */
    fun stop() {
        app.mikeneko.data.Together.closed()
        if (following) return app.mikeneko.data.NearbyPlay.stop()
        parked = null
        endCrossfade()
        endSwitchFade()
        app.mikeneko.cast.Cast.disconnect(resumeLocally = false) // le lecteur fermé : l'appareil s'arrête aussi
        playingShort = false
        saveVideoPosition()
        positionOwner = null
        ticket++ // une vidéo encore en chargement ne doit pas démarrer après la fermeture
        dropPreload()
        kept = null
        VideoFrames.forgetPausedFrame()
        loading.value = false
        info = null
        qualities.value = emptyList()
        captionTracks.value = emptyList()
        audioLanguages.value = emptyList()
        audioLanguage.value = null
        caption.value = null
        settingsPage.value = null
        watcher?.cancel()
        // D'abord : le son se coupe et le mini-lecteur disparaît. L'arrêt complet (qui remplace
        // l'image par du noir) attend que plus rien ne soit affiché, sinon on voit un flash noir.
        player?.pause()
        nowPlaying.value = null
        val mine = ticket
        scope.launch {
            delay(150)
            if (mine == ticket) {
                player?.stop()
                player?.clearMediaItems()
            }
        }
    }

    /**
     * Une playlist de musique supprimée (3.2.2) : si c'est elle qui joue (tous ses morceaux sont dans la
     * file, et le morceau en cours, ou mis de côté par une vidéo, en fait partie), la musique s'arrête
     * et la file se vide. Avant, elle continuait comme si de rien n'était.
     */
    fun playlistDeleted(items: List<VideoItem>) {
        if (items.isEmpty()) return
        scope.launch { stopPlaylist(items) } // (la synchro appelle depuis un autre fil, 4.7.0)
    }

    private fun stopPlaylist(items: List<VideoItem>) {
        fun keyOf(url: String) = videoIdOf(url) ?: url
        val ids = items.mapTo(HashSet()) { keyOf(it.url) }
        if (!queue.value.mapTo(HashSet()) { keyOf(it.url) }.containsAll(ids)) return
        val now = nowPlaying.value
        val playingIt = now != null && now.audioOnly && keyOf(now.url) in ids
        if (!playingIt || following) return
        stop()
        mixJob?.cancel()
        mixJob = null
        mixSeed = null
        mixNext = null
        autoMix.value = false
        queue.value = emptyList()
        queueIndex.value = -1
        unshuffled = null
    }

    /** Une playlist de vidéos supprimée (3.2.2) : si c'est celle du tiroir « À suivre », elle en part (la vidéo continue). */
    fun videoPlaylistDeleted(items: List<VideoItem>) {
        if (items.isEmpty()) return
        fun keyOf(url: String) = videoIdOf(url) ?: url
        val ids = items.mapTo(HashSet()) { keyOf(it.url) }
        if (videoPlaylist.value.isNotEmpty() && videoPlaylist.value.all { keyOf(it.url) in ids }) {
            videoPlaylist.value = emptyList()
            videoPlaylistTitle.value = null
        }
    }

    /**
     * L'appli retirée des applis récentes : tout s'arrête (son, file, mix, minuteur) et la
     * prochaine ouverture repart de zéro, comme après un vrai redémarrage.
     */
    fun reset() {
        app.mikeneko.data.Together.leave()
        app.mikeneko.data.NearbyPlay.leave()
        if (!following) stop() // (quitter ici n'arrête pas l'autre appareil)
        resetAudioPreset() // 4.2.8 : sortie de l'appli : les effets repartent sur « Normal »
        player?.stop()
        player?.clearMediaItems()
        mixJob?.cancel()
        mixJob = null
        mixSeed = null
        mixNext = null
        autoMix.value = false
        queue.value = emptyList()
        queueIndex.value = -1
        unshuffled = null
        videoHistory.value = emptyList()
        videoPlaylist.value = emptyList()
        videoPlaylistTitle.value = null
        setSleepTimer(null)
    }

    /** La taille de la vidéo en cours (pour [VideoFrames], qui recadre ses photos). */
    internal fun videoSize(): VideoSize? = player?.videoSize

    // ---- Réglages ----

    /** Qualité voulue (null = Auto), gardée pour les vidéos suivantes et entre les lancements. */
    fun setQuality(height: Int?) {
        quality.value = height
        prefs?.edit()?.putInt("qualite", height ?: 0)?.apply()
        val p = player ?: return
        if (nowPlaying.value?.live == true) applyVideoSizeLimit(p, live = true) else rebuild()
    }

    /** Un doublage pour la vidéo en cours ; l'original revient à la suivante. */
    fun setAudioLanguage(language: AudioLanguage) {
        val wanted = language.takeIf { !it.original }
        if (audioLanguage.value == wanted) return
        audioLanguage.value = wanted
        wantedDub = wanted?.let { w -> nowPlaying.value?.let { videoIdOf(it.url) to w.id } }
        rebuild()
    }

    fun setCaption(track: CaptionTrack?) {
        caption.value = track
        captionLanguage = track?.language
        rebuild()
    }

    /**
     * Bouton CC : coupe les sous-titres, ou les active dans la langue la plus probable
     * (celle choisie avant, puis celle du téléphone, puis français, puis anglais).
     * Renvoie false s'il n'y a aucun sous-titre pour cette vidéo.
     */
    fun toggleCaptions(): Boolean {
        if (caption.value != null) {
            setCaption(null)
            return true
        }
        val tracks = captionTracks.value
        if (tracks.isEmpty()) return false
        val wanted = listOfNotNull(captionLanguage, Locale.getDefault().language, "fr", "en")
        setCaption(pickCaption(tracks, wanted) ?: tracks.first())
        return true
    }

    /** Un passage qu'on vient d'envoyer à SponsorBlock : pris en compte tout de suite. */
    fun addSegment(segment: Segment) {
        nowPlaying.value = nowPlaying.value?.let { it.copy(segments = it.segments + segment) }
    }

    fun setAutoSkip(on: Boolean) {
        autoSkip.value = on
        prefs?.edit()?.putBoolean("sponsorblock_auto", on)?.apply()
    }

    // ---- Les effets audio de la musique (3.3.0, voir AudioEffects) ----

    /** Le préréglage choisi (gardé entre les lancements). */
    val audioPreset = MutableStateFlow(AudioPreset.Normal)

    /** Pendant le passage d'un préréglage à l'autre (4.2.7) : la vitesse du préréglage, en train de glisser. */
    private var fxSpeed: Float? = null
    private var fxRamp: Job? = null

    /**
     * L'effet gardé (4.2.8) : celui de tous les morceaux, choisi en gardant le doigt 3 s dessus, jusqu'à la
     * sortie de l'appli ou la fermeture du lecteur (puis « Normal »). Un simple appui ([setAudioPreset]) ne vaut que pour le morceau en cours : au suivant,
     * l'effet gardé revient (avec la même transition de 2 s).
     */
    val keptPreset = MutableStateFlow(AudioPreset.Normal)
    /** Le morceau pour lequel un effet a été choisi d'un appui (null : l'effet gardé joue). */
    private var presetTrack: String? = null

    /** Plus d'effet, ni gardé ni pour le morceau (l'appli quittée). */
    private fun resetAudioPreset() {
        fxRamp?.cancel()
        fxSpeed = null
        AudioEffects.gliding = false
        presetTrack = null
        keptPreset.value = AudioPreset.Normal
        audioPreset.value = AudioPreset.Normal
        AudioEffects.preset = AudioPreset.Normal
    }

    /** Un appui : l'effet pour le morceau en cours seulement. */
    fun setAudioPreset(preset: AudioPreset) {
        if (app.mikeneko.data.Together.asked("effet") { put("v", preset.id).put("j", false) }) return
        if (following) return app.mikeneko.data.NearbyPlay.effect(preset, keep = false)
        presetTrack = nowPlaying.value?.url?.let { u -> app.mikeneko.data.trackKey(u) }
        if (preset == keptPreset.value) presetTrack = null
        applyPreset(preset)
    }

    /** Le doigt maintenu 3 s : l'effet pour tous les morceaux. */
    fun keepAudioPreset(preset: AudioPreset) {
        if (app.mikeneko.data.Together.asked("effet") { put("v", preset.id).put("j", true) }) return
        if (following) return app.mikeneko.data.NearbyPlay.effect(preset, keep = true)
        keptPreset.value = preset
        presetTrack = null
        applyPreset(preset)
    }

    /** Un autre morceau : l'effet choisi d'un appui pour le précédent laisse la place à l'effet gardé. */
    private fun watchPresetTrack() {
        scope.launch {
            nowPlaying.map { now -> now?.takeIf { it.audioOnly }?.url?.let { u -> app.mikeneko.data.trackKey(u) } }.distinctUntilChanged().collect { key ->
                if (following) return@collect // (l'appareil copié le fait, et le dit)
                val chosenFor = presetTrack ?: return@collect
                if (key == null || key == chosenFor) return@collect
                presetTrack = null
                if (audioPreset.value != keptPreset.value) applyPreset(keptPreset.value)
            }
        }
    }

    private fun applyPreset(preset: AudioPreset) {
        if (preset == audioPreset.value && fxSpeed == null) return
        val from = fxSpeed ?: audioPreset.value.speed
        audioPreset.value = preset
        AudioEffects.preset = preset
        fxRamp?.cancel()
        fxSpeed = null
        val p = player ?: return
        val to = preset.speed
        // La vitesse (et la hauteur) glisse en 2 s, comme un vinyle qui ralentit ou accélère, en même temps
        // que le son de l'effet se fond dans le nouveau (PresetAudioProcessor)
        if (from == to || !p.isPlaying) {
            AudioEffects.gliding = false
            applySpeed(p, if (boosted.value) HOLD_SPEED else speed.value)
            return
        }
        AudioEffects.gliding = true
        fxRamp = scope.launch {
            try {
                val start = SystemClock.uptimeMillis()
                while (true) {
                    val t = ((SystemClock.uptimeMillis() - start) / PRESET_FADE_MS.toFloat()).coerceAtMost(1f)
                    fxSpeed = from + (to - from) * t * t * (3f - 2f * t)
                    player?.let { applySpeed(it, if (boosted.value) HOLD_SPEED else speed.value) }
                    if (t >= 1f) break
                    delay(PRESET_GLIDE_STEP_MS)
                }
                fxSpeed = null
                player?.let { applySpeed(it, if (boosted.value) HOLD_SPEED else speed.value) }
                delay(600) // le dernier changement de vitesse passe dans la chaîne audio un peu après
            } finally {
                // Remplacé par un autre effet choisi vite : c'est lui qui glisse maintenant (4.17.0)
                if (fxRamp === coroutineContext[Job]) AudioEffects.gliding = false
            }
        }
    }

    /**
     * La vitesse [base] (réglage, ou ×2 au doigt), avec celle du préréglage pour la musique : un
     * « slowed » ralentit ET baisse la hauteur, comme un vinyle (pas de correction de hauteur).
     */
    private fun applySpeed(p: ExoPlayer, base: Float) {
        val now = nowPlaying.value
        val fx = if (now != null && now.audioOnly && !now.live) fxSpeed ?: audioPreset.value.speed else 1f
        val pace = roomPace?.takeIf { now?.audioOnly == true } ?: base
        val wanted = androidx.media3.common.PlaybackParameters(pace * fx, fx)
        if (p.playbackParameters != wanted) p.playbackParameters = wanted
    }

    /** La vitesse à laquelle le son sort vraiment (réglage × préréglage, ×2 au doigt) ; 1 sans lecteur. */
    fun playbackSpeed(): Float = player?.playbackParameters?.speed ?: 1f

    fun setSpeed(value: Float) {
        speed.value = value
        app.mikeneko.cast.Cast.setSpeed(value)
        if (nowPlaying.value?.live != true) player?.let { applySpeed(it, value) }
    }

    /** Le doigt maintenu sur la vidéo ou le short (2.21.0) : ×2 tant qu'il reste posé. */
    val boosted = MutableStateFlow(false)

    /** [on] : passe en ×2 ; relâché : la vitesse choisie revient. Pas pendant un direct. */
    fun holdSpeed(on: Boolean) {
        val now = nowPlaying.value
        val can = on && now != null && !now.live && !now.audioOnly
        if (boosted.value == can) return
        boosted.value = can
        player?.let { applySpeed(it, if (can) HOLD_SPEED else if (now?.live == true) 1f else speed.value) }
    }

    const val HOLD_SPEED = 2f
    /** La durée du passage d'un préréglage audio à l'autre (4.2.7, comme le fondu de PresetAudioProcessor). */
    const val PRESET_FADE_MS = 2_000L
    /** Un pas de vitesse tous les 80 ms (chaque pas fait repartir la chaîne audio d'ExoPlayer). */
    const val PRESET_GLIDE_STEP_MS = 80L

    fun setLoop(on: Boolean) {
        loop.value = on
        player?.repeatMode = if (on) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun setAmbient(on: Boolean) {
        ambient.value = on
        prefs?.edit()?.putBoolean("ambiant", on)?.apply()
    }

    /** Renvoie false si l'appareil refuse l'effet audio. */
    fun setStableVolume(on: Boolean): Boolean {
        stableVolume.value = on
        val ok = applyStableVolume()
        stableVolume.value = on && ok
        prefs?.edit()?.putBoolean("volume_stable", stableVolume.value)?.apply()
        return ok
    }

    /** null = arrêter le minuteur. */
    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null) {
            sleepTimer.value = SleepTimer.Off
            return
        }
        sleepTimer.value = SleepTimer.At(SystemClock.elapsedRealtime() + minutes * 60_000L, minutes)
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            player?.pause()
            sleepTimer.value = SleepTimer.Off
        }
    }

    fun setSleepAtEndOfVideo() {
        sleepJob?.cancel()
        sleepTimer.value = SleepTimer.EndOfVideo
    }

    /** Reconstruit la source de la vidéo en cours (autre qualité / sous-titres) en restant au même endroit. */
    private fun rebuild() {
        val p = player ?: return
        val current = info ?: return
        val now = nowPlaying.value ?: return
        if (now.live) return
        val cache = appContext?.let { OfflineCache.cache(it, now.audioOnly) }
        val built = runCatching {
            MediaSources.build(
                current, now.audioOnly, quality.value, caption.value, cache,
                audioQuality = appContext?.let { AppSettings.musicQuality(it) } ?: AudioQuality.High,
                track = if (now.audioOnly && !now.live) canonicalTrack(now.url) else null,
                audioTrack = audioLanguage.value?.id,
            )
        }.getOrNull() ?: return
        val position = p.currentPosition
        val wasPlaying = p.playWhenReady
        playingQuality.value = built.height
        videoFps.value = built.fps
        p.setMediaSource(built.source, position)
        p.prepare()
        p.playWhenReady = wasPlaying
    }

    /** En direct (HLS), la qualité se choisit en limitant la taille des pistes vidéo. */
    private fun applyVideoSizeLimit(p: ExoPlayer, live: Boolean) {
        val limit = quality.value
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().apply {
            if (live && limit != null) setMaxVideoSize(Int.MAX_VALUE, limit) else clearVideoSizeConstraints()
        }.build()
    }

    private fun liveQualities(tracks: Tracks): List<Int> =
        tracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group -> (0 until group.length).map { group.getTrackFormat(it) } }
            .mapNotNull { f -> MediaSources.qualityTier(f.width, f.height).takeIf { it > 0 } }
            .distinct()
            .sortedDescending()

    private fun pickCaption(tracks: List<CaptionTrack>, languages: List<String>): CaptionTrack? =
        languages.firstNotNullOfOrNull { lang ->
            tracks.firstOrNull { it.language == lang && !it.auto } ?: tracks.firstOrNull { it.language == lang }
        }

    fun shouldEnterPip(): Boolean = isPlaying.value && nowPlaying.value?.audioOnly == false

    private fun startWatcher() {
        watcher?.cancel()
        watcher = scope.launch {
            while (isActive) {
                val p = player
                val segments = nowPlaying.value?.segments.orEmpty()
                // (MikeTube sur la TV passe lui-même les segments, selon ses réglages)
                if (p != null && autoSkip.value && !app.mikeneko.data.Together.guest && isPlaying.value && !app.mikeneko.cast.Cast.onTv && segments.isNotEmpty()) {
                    val position = progress().first
                    segments.firstOrNull { it.category in AppSettings.skipCategories.value && position >= it.startMs && position < it.endMs - 500 }
                        ?.let { segment ->
                            seekTo(segment.endMs)
                            skipped.tryEmit(segment.category)
                        }
                }
                delay(400)
            }
        }
    }
}
