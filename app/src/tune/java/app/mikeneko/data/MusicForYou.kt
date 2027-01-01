package app.mikeneko.data

import android.content.Context
import app.mikeneko.R
import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Une playlist fabriquée par l'appli d'après ton écoute (« Mix Daft Punk », « Redécouvertes »…). */
data class GeneratedMix(val id: String, val title: String, val subtitle: String, val tracks: List<VideoItem>)

/** Ce que la Musique te propose : des morceaux à découvrir et des mix thématiques. */
class MusicSuggestions(val tracks: List<VideoItem>, val mixes: List<GeneratedMix>)

/**
 * La Musique « Pour toi » (2.6.0 ; 4.16.0 : refaite avec [TasteEngine]) :
 * - les graines : 12 morceaux tirés de ce que tu écoutes maintenant, plus tôt aujourd'hui, de tes derniers coups de cœur
 *   et de tes plus écoutés ; leurs radios YouTube Music sont gardées ([TasteMemory]), on n'en demande que quelques-unes ;
 * - connecté, l'accueil du compte YouTube Music compte comme une radio de plus. Avant (4.3.0), il remplaçait tout : ni
 *   tes écoutes dans l'appli ni tes zaps ne changeaient « Pour toi » ;
 * - un « Mix artiste » pour tes 3 artistes préférés (tes morceaux d'eux, mêlés à la radio), un mix par genre pour tes 3
 *   genres ([Genres]), et « Redécouvertes » : tes morceaux aimés pas écoutés depuis 3 semaines.
 * Refaite toutes les 2 h, ou après 3 morceaux écoutés (pas plus d'une fois par demi-heure), ou à la demande ([refresh]).
 */
object MusicForYou {
    private const val MAX_ARTISTS = 3
    private const val MAX_TRACKS = 30
    private const val RECENT_MS = 21 * 86_400_000L
    private const val OLD_MS = 2 * 60 * 60_000L
    private const val SOON_MS = 30 * 60_000L
    /** Une radio plus vieille est redemandée (l'ancienne sert en attendant). */
    private const val RADIO_MS = 10 * 86_400_000L
    /** Les radios demandées d'un coup : quand il en manque pour commencer, et en fond pour la prochaine fois. */
    private const val ASK_NOW = 6
    private const val ASK_LATER = 3
    /** Quand on demande autre chose (4.17.0) : le temps laissé aux nouvelles radios, et les rangées à ne pas remontrer. */
    private const val FRESH_MS = 5_000L
    private const val FRESH_ROWS = 3

    private class Built(val suggestions: MusicSuggestions, val at: Long, val listens: Int, val signedIn: Boolean)

    @Volatile private var last: Built? = null
    private val building = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Les graines des dernières rangées : elles passent leur tour quelques heures. */
    private val usedSeeds = ArrayDeque<Pair<Long, List<String>>>()

    /** Les morceaux des dernières rangées : [refresh] en propose d'autres. */
    private val offered = ArrayDeque<List<String>>()

    /** Ce qui est déjà prêt (sans rien demander à YouTube), sans les morceaux écartés depuis. */
    fun cached(@Suppress("UNUSED_PARAMETER") context: Context): MusicSuggestions? = last?.suggestions?.withoutHidden()

    suspend fun load(context: Context): MusicSuggestions = withContext(Dispatchers.IO) {
        building.withLock {
            val now = System.currentTimeMillis()
            val listens = ListeningJournal.get(context).version
            last?.takeIf { it.signedIn == YouTubeAccount.signedIn && now - it.at < OLD_MS && (listens - it.listens < 3 || now - it.at < SOON_MS) }
                ?.let { return@withLock it.suggestions.withoutHidden() }
            val built = build(context, now)
            // Rien (pas de réseau) : on garde ce qu'on avait, et on réessaiera
            if (built.tracks.isEmpty() && built.mixes.isEmpty()) return@withLock (last?.suggestions ?: built).withoutHidden()
            keep(built, now, listens)
        }
    }

    /**
     * D'autres propositions, tout de suite (4.17.0 : la page tirée vers le bas, ou le bouton sur TV) : d'autres graines,
     * quelques nouvelles radios, et rien de ce qui vient d'être montré. Null s'il n'y a rien à proposer.
     */
    suspend fun refresh(context: Context): MusicSuggestions? = withContext(Dispatchers.IO) {
        building.withLock {
            val now = System.currentTimeMillis()
            val listens = ListeningJournal.get(context).version
            val built = build(context, now, fresh = true)
            if (built.tracks.isEmpty()) null else keep(built, now, listens)
        }
    }

    private fun keep(built: MusicSuggestions, now: Long, listens: Int): MusicSuggestions {
        last = Built(built, now, listens, YouTubeAccount.signedIn)
        offered.addLast(built.tracks.map { trackKey(it.url) })
        while (offered.size > FRESH_ROWS) offered.removeFirst()
        return built.withoutHidden()
    }

    /** 4.3.2 : sans les morceaux écartés (« Pas pour moi »). */
    private fun MusicSuggestions.withoutHidden() = with(NotForMe) {
        MusicSuggestions(tracks.withoutHidden { it.url }, mixes.map { it.copy(tracks = it.tracks.withoutHidden { t -> t.url }) })
    }

    private fun profile(context: Context, now: Long): TasteProfile {
        val journal = ListeningJournal.get(context)
        val liked = HashSet<String>()
        Favorites.get(context).items.value.forEach { if (!it.isLive) liked += trackKey(it.url) }
        Playlists.get(context).items.value.forEach { p -> p.items.forEach { liked += trackKey(it.url) } }
        val entries = with(NotForMe) { journal.snapshot().withoutHidden { it.url } }
        val shown = entries.mapTo(HashSet()) { it.key }
        return TasteProfile(entries, journal.events(now - 400 * 86_400_000L).filter { it.key in shown }, liked, now, java.util.TimeZone.getDefault().getOffset(now).toLong())
    }

    private suspend fun build(context: Context, now: Long, fresh: Boolean = false): MusicSuggestions = coroutineScope {
        val profile = profile(context, now)
        val memory = TasteMemory.get(context)
        val favorites = Favorites.get(context).items.value.filter { !it.isLive }
        val playlists = Playlists.get(context).items.value
        val library = (favorites + playlists.flatMap { it.items }).distinctBy { trackKey(it.url) }
        val byKey = library.associateBy { trackKey(it.url) }
        fun artistOf(key: String) = profile.entries[key]?.artist ?: byKey[key]?.channel.orEmpty()

        // Tes derniers coups de cœur : les derniers favoris et le haut de chaque playlist (les ajouts y arrivent)
        val recentLikes = (favorites.take(20) + playlists.flatMap { it.items.take(5) }).map { trackKey(it.url) }.distinct()
        while (usedSeeds.isNotEmpty() && now - usedSeeds.first().first > 3 * 60 * 60_000L) usedSeeds.removeFirst()
        val seeds = TasteEngine.seeds(profile, recentLikes, ::artistOf, usedSeeds.flatMapTo(HashSet()) { it.second }, kotlin.random.Random(now))
        usedSeeds.addLast(now to seeds)

        // Tes artistes préférés, chacun par son morceau le plus présent : son mix en part
        val loved = profile.songs.entries.filter { videoIdOf(profile.entries[it.key]?.url.orEmpty()) != null && !profile.refused(it.key, artistOf(it.key)) }
            .sortedByDescending { it.value.activation }.map { it.key }
        val byArtist = loved.groupBy { TasteProfile.artistKey(artistOf(it)) }.filterKeys { it.isNotEmpty() }
        val stars = byArtist.keys.sortedByDescending { profile.artists[it]?.strength ?: 0.0 }.take(MAX_ARTISTS)

        // Les radios : celles qu'on a, et quelques nouvelles. Assez pour commencer : les nouvelles seront pour la prochaine
        // fois ; sauf si on demande autre chose, où on les attend un peu
        val wanted = (seeds + stars.map { byArtist.getValue(it).first() }).distinct()
        val missing = wanted.filter { key -> memory.radio(key).let { it == null || now - it.at > RADIO_MS } }
        suspend fun ask(keys: List<String>) = coroutineScope { keys.map { key -> async { runCatching { Music.mix(key) } } }.awaitAll() }
        val enough = seeds.count { memory.radio(it) != null } >= 6
        val asking = scope.launch { ask(missing.take(if (enough) ASK_LATER else ASK_NOW)) }
        val home = if (YouTubeAccount.signedIn) scope.async { runCatching { AccountHome.songs(fresh) }.getOrNull() ?: runCatching { AccountHome.songs() }.getOrNull() } else null
        if (!enough) asking.join() else if (fresh) withTimeoutOrNull(FRESH_MS) { asking.join() }
        val account = home?.let { withTimeoutOrNull(6_000) { it.await() } }.orEmpty()

        val kept = memory.radios()
        val radios = kept.map { (key, radio) ->
            TasteEngine.Radio(key, if (key in seeds) 1.0 else 0.25 * (profile.songs[key]?.activation ?: 0.0).coerceIn(0.2, 1.0), radio.tracks)
        } + TasteEngine.Radio("compte", 0.8, account)
        val versions = SongVersions(library + MusicHistory.get(context).items.value)
        val cards = TasteEngine.build(profile, radios, library, memory.ignored(profile), versions::otherVersion, SongVersions::key, kotlin.random.Random(now), MAX_TRACKS, skip = if (fresh) offered.flatMapTo(HashSet()) { it } else emptySet())
        memory.newRow()

        fun wantedTrack(track: VideoItem) = !track.isLive && !TasteEngine.unwanted(profile, track)
        fun items(keys: List<String>) = keys.mapNotNull { profile.entries[it]?.toItem() }
        val mixes = buildList {
            stars.forEach { star ->
                val songs = byArtist.getValue(star)
                val radio = songs.firstNotNullOfOrNull { kept[it] } ?: return@forEach
                val name = profile.entries[songs.first()]?.artist ?: return@forEach
                val tracks = interleave(items(songs.take(10)), radio.tracks.filter(::wantedTrack).let { if (fresh) it.shuffled() else it }, 2).distinctBy { SongVersions.key(it) }
                add(GeneratedMix("mix:$name", AppLocale.string(R.string.mix_of, name), AppLocale.string(R.string.mix_of_text, name), tracks.take(MAX_TRACKS)))
            }
            // Les mix par genre (4.2.0) : tes 3 genres les plus écoutés (genres des artistes, de MusicBrainz) : tes
            // morceaux préférés de ce genre, mêlés aux morceaux nouveaux des radios de ce genre
            val byFamily = HashMap<GenreFamily, Double>()
            profile.artists.forEach { (artist, taste) -> Genres.families(artist).forEach { byFamily.merge(it, taste.strength, Double::plus) } }
            byFamily.entries.filter { it.value > 0.0 }.sortedByDescending { it.value }.take(MAX_ARTISTS).forEach { (family, _) ->
                val own = items(loved.filter { family in Genres.families(artistOf(it)) }.take(MAX_TRACKS / 2))
                val near = kept.filter { family in Genres.families(artistOf(it.key)) }.values.map { it.tracks }
                val unheard = (0 until (near.maxOfOrNull { it.size } ?: 0)).flatMap { i -> near.mapNotNull { it.getOrNull(i) } }
                    .filter { t -> wantedTrack(t) && trackKey(t.url).let { it !in profile.liked && (profile.songs[it]?.good ?: 0) == 0 } }
                    .distinctBy { SongVersions.key(it) }.let { if (fresh) it.shuffled() else it }.take(MAX_TRACKS / 2)
                val mixed = interleave(own, unheard, 1).distinctBy { SongVersions.key(it) }
                if (mixed.size >= 8) {
                    val name = AppLocale.string(family.label)
                    add(GeneratedMix("genre:${family.id}", AppLocale.string(R.string.mix_of, name), AppLocale.string(R.string.mix_genre_text), mixed))
                }
            }
            // Redécouvertes : tes playlists et tes morceaux souvent écoutés, sans l'écoute récente
            val recentKeys = profile.entries.values.filter { now - it.last < RECENT_MS }.mapTo(HashSet()) { it.key }
            val fromLibrary = library.filter { !it.isLive && videoIdOf(it.url) != null && trackKey(it.url) !in recentKeys }
                .map { it to (profile.songs[trackKey(it.url)]?.activation ?: 0.0) * 10 + 0.5 }
            val played = profile.entries.values.filter { it.plays >= 2 && it.key !in recentKeys && videoIdOf(it.url) != null && !profile.refused(it.key, it.artist) }
                .map { it.toItem() to (profile.songs[it.key]?.activation ?: 0.0) * 10 }
            val forgotten = Recommender.rediscover(fromLibrary + played, seed = if (fresh) now else now / 86_400_000L, max = MAX_TRACKS)
            if (forgotten.size >= 4) {
                add(GeneratedMix("redecouvertes", AppLocale.string(R.string.mix_rediscover), AppLocale.string(R.string.mix_rediscover_text), forgotten))
            }
        }
        MusicSuggestions(cards.map { it.item }, mixes)
    }

    /** Un de [first], puis [each] de [second], et ainsi de suite. */
    private fun interleave(first: List<VideoItem>, second: List<VideoItem>, each: Int): List<VideoItem> = buildList {
        for (i in 0 until maxOf(first.size, (second.size + each - 1) / each)) {
            first.getOrNull(i)?.let(::add)
            addAll(second.drop(i * each).take(each))
        }
    }

    // ---- Le mix automatique ----

    suspend fun tuneMix(context: Context, tracks: List<VideoItem>, queue: List<VideoItem>): List<VideoItem> = withContext(Dispatchers.IO) {
        runCatching { TasteEngine.tuneMix(profile(context, System.currentTimeMillis()), tracks, SongVersions(queue)::otherVersion) }.getOrDefault(tracks)
    }

    suspend fun unwanted(context: Context, tracks: List<VideoItem>): Set<String> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = profile(context, System.currentTimeMillis())
            tracks.filter { TasteEngine.unwanted(profile, it) }.mapTo(HashSet()) { it.url }
        }.getOrDefault(emptySet())
    }
}

/**
 * Les chansons qu'on a déjà (4.2.5) : pour reconnaître une autre version de l'une d'elles (le clip d'un morceau
 * des favoris, un autre envoi…), à une autre adresse. Même artiste, et même titre (sans les mentions de version
 * ni « Artiste - » devant), ou même durée à 1 s près quand l'une des deux n'est pas le morceau officiel (le
 * titre du clip peut être écrit autrement : « Looping the Rooms » / « ループザルーム »).
 */
internal class SongVersions(items: List<VideoItem>) {
    private class Known(val id: String, val title: String, val artist: String, val duration: Long, val official: Boolean)

    private val known = items.map { Known(videoIdOf(it.url) ?: it.url, title(it), artist(it), it.durationSec, it.musicType == YTMusic.ATV) }

    /** Une chanson qu'on a déjà, mais à une autre adresse. */
    fun otherVersion(item: VideoItem): Boolean {
        val id = videoIdOf(item.url) ?: item.url
        val title = title(item)
        val artist = artist(item)
        val official = item.musicType == YTMusic.ATV
        return known.any { k ->
            k.id != id && sameArtist(k.artist, artist) && (
                k.title == title ||
                    (!(official && k.official) && k.duration > 0 && item.durationSec > 0 && kotlin.math.abs(k.duration - item.durationSec) <= 1)
                )
        }
    }

    companion object {
        /** La même chanson, quelle que soit sa version (titre sans mentions de version + artiste). */
        fun key(item: VideoItem): String = title(item) + "|" + artist(item).substringBefore(' ')

        private fun artist(item: VideoItem) = folded(cleanArtist(item.channel))

        private fun title(item: VideoItem) = YTMusicParser.titleKey(stripArtist(item.title, artist(item)))

        /** « rusino - Looping the Rooms » (titre d'un clip) : sans « rusino - ». */
        private fun stripArtist(title: String, artist: String): String {
            val dash = Regex("\\s+[-–—]\\s+").find(title) ?: return title
            val before = folded(title.substring(0, dash.range.first))
            val matches = before.isNotEmpty() && (artist.contains(before) || before.contains(artist.substringBefore(' ')))
            return if (matches) title.substring(dash.range.last + 1) else title
        }

        internal fun sameArtist(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            return a.contains(b) || b.contains(a) || a.substringBefore(' ') == b.substringBefore(' ')
        }
    }
}
