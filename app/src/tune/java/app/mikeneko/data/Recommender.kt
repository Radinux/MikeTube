package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Entry
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow

/**
 * Le tri des suggestions (4.2.0), sans réseau ni Android (testé dans `RecommenderTest`) :
 * - chaque morceau du journal d'écoute a une note : écouté jusqu'au bout +1, à moitié +0,4, zappé −0,7,
 *   qui s'efface de moitié en [HALF_LIFE_DAYS] jours ; +1,5 s'il est dans une de tes playlists ;
 * - les graines : tes morceaux les mieux notés (2 par artiste au plus), plus les 2 derniers aimés ;
 * - les candidats (les radios YouTube Music des graines) sont notés : plus haut dans une radio, mieux ;
 *   proposé par plusieurs radios, beaucoup mieux ; artiste aimé, un peu mieux ; artiste souvent zappé,
 *   moins bien ; un morceau que tu zappes plus que tu ne l'écoutes n'est jamais proposé ;
 * - au plus [PER_ARTIST] morceaux par artiste, et ~10 % d'artistes que tu n'as jamais écoutés.
 */
internal object Recommender {
    const val HALF_LIFE_DAYS = 45.0
    const val PER_ARTIST = 2
    private const val DAY = 86_400_000.0
    private const val PLAYLIST_BONUS = 1.5

    /** Ce qu'on sait d'un artiste : la somme des notes de ses morceaux, et ses écoutes / zappés. */
    class Taste(val score: Double, val plays: Int, val skips: Int) {
        val skipRate: Double get() = if (plays + skips == 0) 0.0 else skips.toDouble() / (plays + skips)
    }

    fun score(e: Entry, now: Long, inPlaylist: Boolean): Double {
        val decay = 0.5.pow(((now - e.last).coerceAtLeast(0) / DAY) / HALF_LIFE_DAYS)
        return (e.plays + 0.4 * e.partials - 0.7 * e.skips) * decay + if (inPlaylist) PLAYLIST_BONUS else 0.0
    }

    /** Zappé plus souvent qu'écouté : on ne le propose plus. */
    fun disliked(e: Entry?): Boolean = e != null && e.skips >= 2 && e.skips > e.plays + e.partials

    fun tastes(entries: List<Entry>, scores: Map<String, Double>): Map<String, Taste> =
        entries.filter { it.artist.isNotBlank() }.groupBy { it.artist.lowercase() }.mapValues { (_, list) ->
            Taste(list.sumOf { (scores[it.key] ?: 0.0).coerceAtLeast(0.0) }, list.sumOf { it.plays + it.partials }, list.sumOf { it.skips })
        }

    /**
     * Les graines des radios : les [max] morceaux les mieux notés (YouTube seulement, [PER_ARTIST] par artiste
     * au plus), en gardant toujours une place pour les 2 derniers morceaux écoutés en entier (l'humeur du moment).
     */
    fun seeds(entries: List<Entry>, scores: Map<String, Double>, max: Int = 6): List<Entry> {
        val usable = entries.filter { videoIdOf(it.url) != null && !disliked(it) }
        val recent = usable.filter { it.plays > 0 }.sortedByDescending { it.last }.take(2)
        val best = usable.sortedByDescending { scores[it.key] ?: 0.0 }.filter { (scores[it.key] ?: 0.0) > 0.0 }
        val picked = LinkedHashMap<String, Entry>()
        val perArtist = HashMap<String, Int>()
        fun take(e: Entry) {
            val artist = e.artist.lowercase()
            if (e.key in picked || (perArtist[artist] ?: 0) >= PER_ARTIST) return
            picked[e.key] = e
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
        }
        recent.forEach(::take)
        for (e in best) {
            if (picked.size >= max) break
            take(e)
        }
        return picked.values.toList()
    }

    /**
     * Les suggestions : [radios] = (poids de la graine, ses morceaux dans l'ordre de la radio). [known] : les
     * clés ([trackKey]) à ne pas proposer (déjà dans tes playlists, écoutées récemment).
     */
    fun rank(
        radios: List<Pair<Double, List<VideoItem>>>,
        known: Set<String>,
        journal: Map<String, Entry>,
        tastes: Map<String, Taste>,
        max: Int,
    ): List<VideoItem> {
        class Candidate(val item: VideoItem, var weight: Double = 0.0, var radios: Int = 0)
        val candidates = LinkedHashMap<String, Candidate>()
        radios.forEach { (seedWeight, tracks) ->
            val seen = HashSet<String>()
            tracks.take(RADIO_DEPTH).forEachIndexed { i, track ->
                if (track.isLive) return@forEachIndexed
                val key = trackKey(track.url)
                if (key in known || !seen.add(key) || disliked(journal[key])) return@forEachIndexed
                val c = candidates.getOrPut(key) { Candidate(track) }
                c.weight += seedWeight * (1.0 - i.toDouble() / (RADIO_DEPTH + 5))
                c.radios++
            }
        }
        val scored = candidates.values.map { c ->
            val taste = tastes[cleanArtist(c.item.channel).lowercase()]
            val artist = if (taste == null) 1.0 else (1.0 + 0.3 * (ln(1.0 + taste.score) / ln(6.0)).coerceAtMost(1.0)) * (1.0 - 0.6 * taste.skipRate)
            Triple(c.item, c.weight * (1.0 + 0.5 * (c.radios - 1)) * artist, taste == null)
        }.sortedByDescending { it.second }

        val picked = mutableListOf<Triple<VideoItem, Double, Boolean>>()
        val perArtist = HashMap<String, Int>()
        for (s in scored) {
            if (picked.size >= max) break
            val artist = cleanArtist(s.first.channel).lowercase()
            if ((perArtist[artist] ?: 0) >= PER_ARTIST) continue
            picked += s
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
        }
        // Un peu de découverte : des artistes jamais écoutés, s'il en manque, à la place des derniers
        val wanted = ceil(max * DISCOVERY).toInt()
        val fresh = picked.count { it.third }
        if (fresh < wanted) {
            val extra = scored.filter { s -> s.third && picked.none { it.first.url == s.first.url } }
                .distinctBy { cleanArtist(it.first.channel).lowercase() }
                .take(wanted - fresh)
            extra.forEach { e ->
                val last = picked.indexOfLast { !it.third }
                if (last >= 0 && picked.size >= max) picked.removeAt(last)
                picked += e
            }
            picked.sortByDescending { it.second }
        }
        return picked.map { it.first }
    }

    /**
     * « Redécouvertes » : ce que tu aimes mais n'as pas écouté depuis un moment, tiré au hasard (le même toute
     * la journée, [seed]) en favorisant les mieux notés.
     */
    fun rediscover(candidates: List<Pair<VideoItem, Double>>, seed: Long, max: Int): List<VideoItem> {
        val random = kotlin.random.Random(seed)
        return candidates.distinctBy { trackKey(it.first.url) }
            .map { (item, weight) -> item to random.nextDouble().pow(1.0 / weight.coerceAtLeast(0.2)) }
            .sortedByDescending { it.second }
            .take(max)
            .map { it.first }
    }

    /** Combien de morceaux de chaque radio on regarde. */
    private const val RADIO_DEPTH = 25

    /** La part d'artistes jamais écoutés dans « Pour toi ». */
    private const val DISCOVERY = 0.1
}
