package app.mikeneko.data

import android.content.Context
import app.mikeneko.R
import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** Une playlist fabriquée par l'appli d'après ton écoute (« Mix Daft Punk », « Redécouvertes »…). */
data class GeneratedMix(val id: String, val title: String, val subtitle: String, val tracks: List<VideoItem>)

/** Ce que la Musique te propose : des morceaux à découvrir et des mix thématiques. */
class MusicSuggestions(val tracks: List<VideoItem>, val mixes: List<GeneratedMix>)

/**
 * La Musique « Pour toi » (2.6.0 ; 4.2.0 : tirée du journal d'écoute, [ListeningJournal], triée par [Recommender]) :
 * - les graines : tes morceaux les mieux notés (écoutés jusqu'au bout, dans tes playlists, pas zappés) et les
 *   2 derniers écoutés en entier, 6 au plus ; chacune donne sa radio YouTube Music ;
 * - « Pour toi » : les morceaux de ces radios, notés (proposés par plusieurs radios, artistes aimés…), sans
 *   ce qui est dans tes playlists ou écouté ces 3 dernières semaines, 2 par artiste au plus, un peu de découverte ;
 * - un « Mix artiste » pour chacun de tes 3 artistes préférés qui a une graine ;
 * - un mix par genre pour tes 3 genres préférés ([Genres]) : tes préférés de ce genre et des nouveaux de ses radios ;
 * - « Redécouvertes » : tes morceaux aimés (playlists, écoutés souvent) pas écoutés depuis 3 semaines.
 * Gardé 6 h en mémoire, et recalculé quand tes artistes préférés changent.
 */
object MusicForYou {
    private const val MAX_ARTISTS = 3
    private const val MAX_TRACKS = 30
    private const val RECENT_MS = 21 * 86_400_000L
    private val cache = TimedCache<MusicSuggestions>(6 * 60 * 60 * 1000L)

    /** La clé du dernier calcul : [cached] ne relit pas le journal (appelé pendant l'affichage). */
    @Volatile private var lastKey: String? = null

    private class Taste(
        val entries: List<ListeningJournal.Entry>,
        val scores: Map<String, Double>,
        val tastes: Map<String, Recommender.Taste>,
        val seeds: List<ListeningJournal.Entry>,
        val favorites: List<String>,
        /** Tes genres préférés (4.2.0) : quand ils arrivent ou changent, les mix par genre sont refaits. */
        val families: List<GenreFamily>,
    ) {
        val key: String get() = favorites.joinToString("|") + "#" + families.joinToString(",") { it.id } + "#" + YouTubeAccount.signedIn + "#" + NotForMe.version.value
    }

    private fun taste(context: Context): Taste {
        val now = System.currentTimeMillis()
        // 4.3.2 : les morceaux écartés (« Pas pour moi ») ne sont ni graines, ni redécouvertes, ni dans les mix
        val entries = with(NotForMe) { ListeningJournal.get(context).snapshot().withoutHidden { it.url } }
        val inPlaylists = Playlists.get(context).items.value.flatMap { it.items }.mapTo(HashSet()) { trackKey(it.url) }
        val scores = entries.associate { it.key to Recommender.score(it, now, it.key in inPlaylists) }
        val tastes = Recommender.tastes(entries, scores)
        val seeds = Recommender.seeds(entries, scores)
        // Tes artistes préférés, parmi ceux qui ont une graine (leur mix vient de sa radio)
        val seeded = seeds.map { it.artist }.filter { it.isNotBlank() }.distinct()
        val favorites = seeded.sortedByDescending { tastes[it.lowercase()]?.score ?: 0.0 }.take(MAX_ARTISTS)
        val byFamily = HashMap<GenreFamily, Double>()
        tastes.forEach { (artist, t) -> Genres.families(artist).forEach { byFamily[it] = (byFamily[it] ?: 0.0) + t.score } }
        val families = byFamily.entries.filter { it.value > 0.0 }.sortedByDescending { it.value }.take(MAX_ARTISTS).map { it.key }
        return Taste(entries, scores, tastes, seeds, favorites, families)
    }

    /** Ce qui est déjà prêt (sans rien demander à YouTube). */
    fun cached(@Suppress("UNUSED_PARAMETER") context: Context): MusicSuggestions? = lastKey?.let(cache::peek)

    suspend fun load(context: Context, fresh: Boolean = false): MusicSuggestions = withContext(Dispatchers.IO) {
        val taste = taste(context)
        lastKey = taste.key
        cache.get(taste.key, fresh) { build(context, taste) }
    }

    private suspend fun build(context: Context, taste: Taste): MusicSuggestions = coroutineScope {
        val now = System.currentTimeMillis()
        val best = taste.seeds.maxOfOrNull { taste.scores[it.key] ?: 0.0 }?.coerceAtLeast(0.01) ?: 1.0
        val radios = taste.seeds.map { seed ->
            async {
                val tracks = runCatching { Music.mix(videoIdOf(seed.url)!!).tracks }.getOrDefault(emptyList())
                    .filter { !it.isLive }
                    .distinctBy { trackKey(it.url) }
                    // La radio commence par la graine elle-même
                    .filterNot { trackKey(it.url) == seed.key }
                Triple(seed, 0.5 + (taste.scores[seed.key] ?: 0.0) / best, tracks)
            }
        }.awaitAll().filter { it.third.size >= 4 }

        // Ce que tu connais déjà : dans tes playlists, ou écouté ces 3 dernières semaines
        val playlists = Playlists.get(context).items.value
        val known = HashSet<String>()
        playlists.forEach { p -> p.items.forEach { known += trackKey(it.url) } }
        MusicHistory.get(context).items.value.forEach { known += trackKey(it.url) }
        taste.entries.forEach { if (now - it.last < RECENT_MS) known += it.key }
        val journal = taste.entries.associateBy { it.key }

        // 4.2.5 : pas une autre version (clip, vidéo de fan…) d'une chanson que tu as déjà, et chaque chanson
        // une seule fois (la même chanson revenait, avec une autre pochette)
        val songs = SongVersions(playlists.flatMap { it.items } + MusicHistory.get(context).items.value)
        val radioTracks = radios.map { (_, weight, tracks) -> weight to tracks.filterNot { songs.otherVersion(it) } }
        // 4.3.0 : connecté, « Pour toi » vient de l'accueil du compte YouTube Music (sans les morceaux zappés) ;
        // les mix restent ceux de l'appli
        val fromAccount = if (YouTubeAccount.signedIn) {
            runCatching { AccountHome.songs() }.getOrNull().orEmpty()
                .filter { !it.isLive && !Recommender.disliked(journal[trackKey(it.url)]) }
                .distinctBy { SongVersions.key(it) }
        } else emptyList()
        val suggestions = fromAccount.takeIf { it.size >= 8 }?.take(MAX_TRACKS)
            ?: Recommender.rank(radioTracks, known, journal, taste.tastes, MAX_TRACKS).distinctBy { SongVersions.key(it) }

        val generated = buildList {
            taste.favorites.forEach { artist ->
                val radio = radios.firstOrNull { it.first.artist == artist } ?: return@forEach
                val seed = radio.first
                val tracks = (listOf(seed.toItem()) + radio.third).filterNot { Recommender.disliked(journal[trackKey(it.url)]) }
                add(GeneratedMix("mix:$artist", AppLocale.string(R.string.mix_of, artist), AppLocale.string(R.string.mix_of_text, artist), tracks.take(MAX_TRACKS)))
            }
            // Les mix par genre (4.2.0) : tes 3 genres les plus écoutés (genres des artistes, de MusicBrainz) : tes
            // morceaux préférés de ce genre, mêlés aux morceaux nouveaux des radios de ce genre
            taste.families.forEach { family ->
                val loved = taste.entries
                    .filter { family in Genres.families(it.artist) && videoIdOf(it.url) != null && !Recommender.disliked(it) && (taste.scores[it.key] ?: 0.0) > 0.0 }
                    .sortedByDescending { taste.scores[it.key] ?: 0.0 }
                    .take(MAX_TRACKS / 2)
                    .map { it.toItem() }
                val similar = radios.filter { family in Genres.families(it.first.artist) }
                    .flatMap { it.third }
                    .filter { trackKey(it.url) !in known && !Recommender.disliked(journal[trackKey(it.url)]) }
                    .distinctBy { trackKey(it.url) }
                    .take(MAX_TRACKS / 2)
                val mixed = buildList {
                    for (i in 0 until maxOf(loved.size, similar.size)) {
                        loved.getOrNull(i)?.let(::add)
                        similar.getOrNull(i)?.let(::add)
                    }
                }.distinctBy { trackKey(it.url) }
                if (mixed.size >= 8) {
                    val name = AppLocale.string(family.label)
                    add(GeneratedMix("genre:${family.id}", AppLocale.string(R.string.mix_of, name), AppLocale.string(R.string.mix_genre_text), mixed))
                }
            }
            // Redécouvertes : tes playlists et tes morceaux souvent écoutés, sans l'écoute récente
            val recentKeys = taste.entries.filter { now - it.last < RECENT_MS }.mapTo(HashSet()) { it.key }
            val fromPlaylists = playlists.flatMap { it.items }
                .filter { !it.isLive && videoIdOf(it.url) != null && trackKey(it.url) !in recentKeys }
                .map { it to (taste.scores[trackKey(it.url)] ?: 0.5) }
            val loved = taste.entries.filter { it.plays >= 2 && it.key !in recentKeys && videoIdOf(it.url) != null && !Recommender.disliked(it) }
                .map { it.toItem() to (taste.scores[it.key] ?: 0.0) }
            val forgotten = Recommender.rediscover(fromPlaylists + loved, seed = now / 86_400_000L, max = MAX_TRACKS)
            if (forgotten.size >= 4) {
                add(GeneratedMix("redecouvertes", AppLocale.string(R.string.mix_rediscover), AppLocale.string(R.string.mix_rediscover_text), forgotten))
            }
        }
        with(NotForMe) {
            MusicSuggestions(suggestions.withoutHidden { it.url }, generated.map { it.copy(tracks = it.tracks.withoutHidden { t -> t.url }) })
        }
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
