package app.mikeneko.data

import app.mikeneko.data.ListeningJournal.Entry
import app.mikeneko.data.ListeningJournal.Event
import app.mikeneko.data.ListeningJournal.Outcome
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/*
 * Le moteur des suggestions (4.16.0), sans réseau ni Android (testé dans `TasteEngineTest`).
 *
 * Les idées viennent du moteur d'InterTune (https://github.com/ItzSkyeYT/InterTune, GPL-3.0 comme MikeTune) : la
 * mémoire qui s'efface en loi de puissance, l'habitude de zapper, les graines tirées de plusieurs moments, les
 * rangées à quotas. Réécrit ici pour le journal d'écoute de MikeTune, sans son apprentissage des poids.
 */

private const val HOUR = 3_600_000.0
private const val DAY = 86_400_000.0

/** Ce qu'on sait d'un morceau. */
class SongTaste(
    /** Sa présence en mémoire : chaque écoute vaut 1/√(heures passées + 1). Une loi de puissance garde un vieux favori, une demi-vie l'efface. */
    val activation: Double,
    /** La même, pour ce moment de la semaine seulement (matin, soir, week-end…). */
    val atThisTime: Double,
    /** Bien écouté : combien de fois en tout, dans les 14 derniers jours, et quand pour la dernière fois. */
    val good: Int,
    val lately: Int,
    val lastGood: Long,
)

class ArtistTaste(val strength: Double, val good: Int, /** Plus écouté cette semaine que d'habitude (0 à 1). */ val overplayed: Double, val timeLift: Double)

/** Tes goûts, tirés du journal d'écoute, à l'instant [now]. [liked] : favoris et playlists (clés [trackKey]). */
class TasteProfile(
    entries: List<Entry>,
    events: List<Event>,
    val liked: Set<String>,
    val now: Long,
    private val tzOffsetMs: Long = 0,
) {
    val entries: Map<String, Entry> = entries.associateBy { it.key }
    val songs: Map<String, SongTaste>
    val artists: Map<String, ArtistTaste>

    /** Bien écoutés pendant la dernière séance (30 min sans rien = une autre séance), et plus tôt aujourd'hui : l'heure de chacun. */
    val session: Map<String, Long>
    val today: Map<String, Long>

    /** Les artistes zappés au moins 2 fois dans la séance en cours, sans aucune écoute gardée. */
    val turnedDownNow: Set<String>

    private val artistHabit = HashMap<String, Double>()
    private val songHabit = HashMap<String, Double>()

    private val artistKeys = this.entries.mapValues { artistKey(it.value.artist) }

    private class Listen(val at: Long, val key: String, val value: Double, val good: Boolean, val session: Int)

    init {
        // Les morceaux d'avant le journal détaillé (ou repris de « Récemment écoutés ») : une écoute, à leur dernière date
        val logged = events.mapTo(HashSet()) { it.key }
        val old = entries.filter { it.key !in logged && it.plays + it.partials > 0 }
            .map { Event(it.last, it.key, it.durationSec.coerceAtLeast(0) * 1000, if (it.plays > 0) Outcome.Complete else Outcome.Partial) }
        val all = (events + old).filter { it.at <= now && it.outcome != Outcome.Ignored }.sortedBy { it.at }
        var number = 0
        var before = 0L
        val listens = all.map { e ->
            if (e.at - before > SESSION_GAP + e.playedMs) number++
            before = e.at
            val duration = (this.entries[e.key]?.durationSec ?: -1) * 1000
            val heard = engagement(e, duration)
            Listen(e.at, e.key, (heard - 0.5 * leftEarly(e, duration)) * if (e.auto) 0.5 else 1.0, heard >= 0.5, number)
        }
        val moment = moment(now)
        songs = listens.groupBy { it.key }.mapValues { (_, list) ->
            // Au plus 3 écoutes par séance : un morceau en boucle n'est pas mille votes
            val counted = list.groupBy { it.session }.values.flatMap { s -> s.sortedByDescending { it.value }.take(3) }
            fun sum(which: List<Listen>) = which.sumOf { it.value * fade(it.at) }.coerceAtLeast(0.0)
            val good = list.filter { it.good }
            SongTaste(sum(counted), sum(counted.filter { moment(it.at) == moment }), good.size, good.count { now - it.at < 14 * DAY }, good.maxOfOrNull { it.at } ?: 0L)
        }

        val good = listens.filter { it.good }
        fun artist(key: String) = artistKeys[key].orEmpty()
        val byArtist = good.groupBy { artist(it.key) }.filterKeys { it.isNotEmpty() }
        val week = good.filter { now - it.at < 7 * DAY }
        val months = good.filter { now - it.at < 90 * DAY }
        val here = good.count { moment(it.at) == moment }
        val share = if (good.isEmpty()) 0.0 else here.toDouble() / good.size
        val strengths = HashMap<String, Double>()
        songs.forEach { (key, song) -> strengths.merge(artist(key), song.activation, Double::plus) }
        artists = byArtist.mapValues { (name, list) ->
            val strength = strengths[name] ?: 0.0
            val over = if (week.size < 8 || months.isEmpty()) 0.0 else
                list.count { now - it.at < 7 * DAY }.toDouble() / week.size - list.count { now - it.at < 90 * DAY }.toDouble() / months.size
            // Écouté à ce moment de la semaine plus que le reste (> 0) ou moins (< 0)
            val lift = if (here < 20) 0.0 else log2(((list.count { moment(it.at) == moment } + 4 * share) / (list.size + 4)) / share).coerceIn(-1.0, 1.0)
            ArtistTaste(strength, list.size, over.coerceIn(0.0, 1.0), lift)
        }

        val last = listens.lastOrNull()?.session
        session = good.filter { it.session == last }.associate { it.key to it.at }
        val midnight = Math.floorDiv(now + tzOffsetMs, DAY.toLong()) * DAY.toLong() - tzOffsetMs
        today = good.filter { it.session != last && it.at >= midnight }.associate { it.key to it.at }
        val running = all.filterIndexed { i, _ -> listens[i].session == last && now - listens[i].at < 90 * 60_000L }
        turnedDownNow = running.groupBy { artist(it.key) }
            .filter { (name, list) -> name.isNotEmpty() && list.count { it.outcome == Outcome.Skip } >= 2 && list.none { it.outcome == Outcome.Complete } }.keys

        habits(all, listens.map { it.session }, ::artist)
    }

    /**
     * L'habitude de zapper : un artiste (ou un morceau) gardé moins souvent que ce que tu gardes d'habitude, sur 90 jours.
     * Appuyer cinq fois de suite sur suivant, c'est chercher, pas juger cinq artistes : la rafale compte pour un seul zap.
     */
    private fun habits(all: List<Event>, sessions: List<Int>, artist: (String) -> String) {
        class Tally(var all: Double = 0.0, var kept: Double = 0.0)
        val share = DoubleArray(all.size) { 1.0 }
        var i = 0
        while (i < all.size) {
            if (all[i].outcome != Outcome.Skip) { i++; continue }
            var j = i
            while (j + 1 < all.size && all[j + 1].outcome == Outcome.Skip && sessions[j + 1] == sessions[i]) j++
            for (k in i..j) share[k] = 1.0 / (j - i + 1)
            i = j + 1
        }
        val total = Tally()
        val byArtist = HashMap<String, Tally>()
        val bySong = HashMap<String, Tally>()
        all.forEachIndexed { n, e ->
            if (now - e.at > 90 * DAY) return@forEachIndexed
            val weight = ((now - e.at) / DAY + 1).pow(-0.5) * share[n]
            val name = artist(e.key)
            for (t in listOfNotNull(total, if (name.isEmpty()) null else byArtist.getOrPut(name) { Tally() }, bySong.getOrPut(e.key) { Tally() })) {
                t.all += weight
                if (e.outcome != Outcome.Skip) t.kept += weight
            }
        }
        val usual = (total.kept + 1) / (total.all + 2)
        fun penalty(t: Tally) = log2(usual / ((t.kept + 4 * usual) / (t.all + 4))).coerceIn(0.0, 1.0)
        byArtist.forEach { (name, t) -> penalty(t).takeIf { it > 0 }?.let { artistHabit[name] = it } }
        bySong.forEach { (key, t) -> penalty(t).takeIf { it > 0 }?.let { songHabit[key] = it } }
    }

    /** L'habitude de zapper ce morceau ou son artiste (0 : aucune ; 1 : tu ne le gardes presque jamais). Rien contre un morceau aimé. */
    fun habit(key: String, artist: String): Double =
        if (key in liked) 0.0 else maxOf(songHabit[key] ?: 0.0, artistHabit[artistKey(artist)] ?: 0.0)

    /** À ne plus proposer : zappé plus souvent qu'écouté, ou un artiste que tu ne gardes presque jamais. */
    fun refused(key: String, artist: String): Boolean = key !in liked && (Recommender.disliked(entries[key]) || habit(key, artist) >= REFUSED)

    fun artist(name: String): ArtistTaste? = artists[artistKey(name)]

    fun fade(at: Long): Double = ((now - at).coerceAtLeast(0) / HOUR + 1).pow(-0.5)

    /** Nuit, matin, après-midi, soir ; en semaine ou le week-end. */
    private fun moment(at: Long): Int {
        val local = at + tzOffsetMs
        val weekday = Math.floorMod(Math.floorDiv(local, DAY.toLong()) + 3, 7L) // le 1er janvier 1970 était un jeudi
        return (if (weekday >= 5) 4 else 0) + (Math.floorMod(local, DAY.toLong()) / (6 * HOUR)).toInt()
    }

    companion object {
        private const val SESSION_GAP = 30 * 60_000L
        private const val REFUSED = 0.9

        /** Le premier artiste (« Gorillaz et De La Soul » : Gorillaz ; YouTube Music écrit « et » dans la langue de l'appli). */
        fun artistKey(name: String): String = cleanArtist(name).split(TOGETHER, limit = 2).first().trim().lowercase()

        private val TOGETHER = Regex(", ?| & | et | and | y | и ")

        /** Quelle part a été écoutée : 0 sous 30 s, 1 à partir de 80 % du morceau. */
        fun engagement(e: Event, durationMs: Long): Double = when {
            e.outcome == Outcome.Complete -> 1.0
            e.playedMs < 30_000 -> 0.0
            durationMs <= 0 -> ((e.playedMs - 30_000) / 180_000.0).coerceIn(0.0, 0.7)
            else -> ((e.playedMs.toDouble() / durationMs - 0.1) / 0.7).coerceIn(0.0, 1.0)
        }

        /** Coupé en route : surtout vers le milieu ; ni dans les premières secondes (pas entendu), ni à la fin. */
        private fun leftEarly(e: Event, durationMs: Long): Double {
            if (e.outcome == Outcome.Complete || e.playedMs < 30_000 || durationMs <= 0) return 0.0
            val part = (e.playedMs.toDouble() / durationMs).coerceAtMost(1.0)
            val floor = (30_000.0 / durationMs).coerceAtMost(0.5)
            return (1 - part) * ((part - floor) / maxOf(0.5 - floor, 0.1)).coerceIn(0.0, 1.0)
        }

        private fun log2(x: Double) = ln(x) / ln(2.0)
    }
}

/** D'où vient un morceau de « Pour toi ». */
enum class Lane(val share: Int) {
    /** Jamais écouté, proche de ce que tu écoutes. */
    Related(12),
    /** D'un artiste que tu aimes, pas entendu depuis 2 semaines (ou jamais). */
    Artist(7),
    /** Bien écouté ces 14 derniers jours, mais pas depuis hier. */
    Again(4),
    /** Aimé, puis oublié depuis 45 jours. */
    Rediscover(4),
    /** Un artiste que tu n'as jamais écouté. */
    Explore(3),
}

object TasteEngine {
    /** Une radio : le morceau d'où elle part, et ses morceaux, les plus proches d'abord. */
    class Radio(val seed: String, val weight: Double, val tracks: List<VideoItem>)

    class Card(val item: VideoItem, val lane: Lane, val score: Double, val seed: String?) {
        internal val artist = TasteProfile.artistKey(item.channel)
    }

    /**
     * Les graines : [max] morceaux tirés au sort dans plusieurs moments, pour qu'aucun ne prenne toute la place : la
     * séance en cours, plus tôt aujourd'hui, tes derniers coups de cœur ([recentLikes]), et tes plus écoutés (la moitié à
     * cette heure-ci). [used] : les graines des dernières heures, qui passent leur tour. 2 par artiste au plus.
     */
    fun seeds(profile: TasteProfile, recentLikes: List<String>, artistOf: (String) -> String, used: Set<String>, random: Random, max: Int = 12): List<String> {
        val taken = LinkedHashSet<String>()
        val perArtist = HashMap<String, Int>()
        fun draw(pool: Map<String, Double>, count: Int): Int {
            val left = pool.filter { (key, weight) -> weight > 0 && isSong(key) && key !in taken && !profile.refused(key, artistOf(key)) }
                .mapValues { (key, weight) -> weight * (if (key in used) 0.3 else 1.0) * (1 - worn(profile.songs[key])) + 1e-9 }.toMutableMap()
            var got = 0
            while (got < count && left.isNotEmpty()) {
                var at = random.nextDouble() * left.values.sum()
                val key = left.entries.firstOrNull { at -= it.value; at <= 0 }?.key ?: left.keys.last()
                left.remove(key)
                val artist = TasteProfile.artistKey(artistOf(key))
                if (artist.isNotEmpty() && (perArtist[artist] ?: 0) >= 2) continue
                perArtist[artist] = (perArtist[artist] ?: 0) + 1
                taken += key
                got++
            }
            return got
        }
        draw(profile.session.mapValues { profile.fade(it.value) }, max / 4)
        draw(profile.today.mapValues { profile.fade(it.value) }, max / 6)
        draw(recentLikes.associateWith { 1.0 }, max / 6)
        fun best(of: (SongTaste) -> Double) = profile.songs.entries.map { it.key to of(it.value) }.sortedByDescending { it.second }.take(30).toMap()
        draw(best { it.atThisTime }, (max - taken.size) / 2)
        draw(best { it.activation }, max - taken.size)
        if (taken.size < max) draw(recentLikes.associateWith { 1.0 }, max - taken.size)
        return taken.toList()
    }

    /** Un morceau de YouTube (sa clé est son identifiant), pas un fichier du téléphone : lui n'a pas de radio. */
    private fun isSong(key: String) = key.length == 11 && '/' !in key

    /** Trop entendu ces deux dernières semaines (0 à 1). */
    private fun worn(song: SongTaste?): Double = if (song == null) 0.0 else ((song.lately - 5) / 10.0).coerceIn(0.0, 1.0)

    /** La place dans une radio : la première compte plein, la dixième moitié moins. */
    private fun closeness(place: Int) = 1.0 / (1.0 + place / 10.0)

    /**
     * « Pour toi » : [max] morceaux venus de plusieurs côtés ([Lane]), chacun avec sa part, mêlés les uns aux autres.
     * [radios] : celles des graines, plus celles déjà connues avec moins de poids. [library] : tes playlists et favoris.
     * [ignored] : combien de fois chaque morceau a été montré sans que tu l'écoutes. [owned] : déjà à toi, sous une
     * autre version. [sameSong] : la même chanson quelle que soit sa version. [skip] : ce qui vient d'être proposé, quand
     * on demande autre chose (4.17.0) ; il ne revient, à la fin, que s'il n'y a presque rien d'autre.
     */
    fun build(
        profile: TasteProfile,
        radios: List<Radio>,
        library: List<VideoItem>,
        ignored: Map<String, Int>,
        owned: (VideoItem) -> Boolean,
        sameSong: (VideoItem) -> String,
        random: Random,
        max: Int = 30,
        skip: Set<String> = emptySet(),
    ): List<Card> {
        class Found(val item: VideoItem) {
            var pull = 0.0
            var seed: String? = null
            var best = 0.0
        }
        val found = LinkedHashMap<String, Found>()
        radios.forEach { radio ->
            radio.tracks.distinctBy { trackKey(it.url) }.forEachIndexed { place, track ->
                val key = trackKey(track.url)
                if (key == radio.seed) return@forEachIndexed
                val pull = radio.weight * closeness(place)
                found.getOrPut(key) { Found(track) }.apply {
                    this.pull += pull
                    if (pull > best) { best = pull; seed = radio.seed }
                }
            }
        }
        val mine = library.associateBy { trackKey(it.url) }
        (mine.values + profile.entries.values.map { it.toItem() }).forEach { found.getOrPut(trackKey(it.url)) { Found(it) } }

        fun score(key: String, f: Found): Double {
            val song = profile.songs[key]
            val artist = profile.artist(f.item.channel)
            val quiet = song != null && song.good > 0 && profile.now - song.lastGood > 45 * DAY
            return 1.2 * f.pull / (1 + f.pull) +
                0.8 * (artist?.let { it.strength / (it.strength + 0.5) } ?: 0.0) +
                1.0 * (song?.let { it.activation / (it.activation + 0.3) } ?: 0.0) +
                0.5 * (if (quiet) 1.0 else 0.0) +
                0.3 * (if (key in profile.liked) 1.0 else 0.0) +
                0.3 * (artist?.timeLift ?: 0.0) -
                0.8 * worn(song) -
                1.0 * (artist?.overplayed ?: 0.0) -
                1.0 * (1 - exp(-(ignored[key] ?: 0) / 3.0)) -
                1.5 * profile.habit(key, f.item.channel)
        }

        val lanes = HashMap<Lane, MutableList<Card>>()
        found.forEach { (key, f) ->
            val item = f.item
            val song = profile.songs[key]
            if (item.isLive || videoIdOf(item.url) == null || item.durationSec in 1..44 || item.durationSec > 15 * 60) return@forEach
            if (profile.refused(key, item.channel) || (song != null && profile.now - song.lastGood < DAY)) return@forEach
            val artist = profile.artist(item.channel)
            val rested = song == null || profile.now - song.lastGood > 14 * DAY
            val mineAlready = key in mine
            val score = score(key, f)
            fun add(lane: Lane) = lanes.getOrPut(lane) { ArrayList() }.add(Card(item, lane, score, f.seed))
            if ((song?.good ?: 0) == 0 && !mineAlready && f.pull > 0) {
                add(Lane.Related)
                if (artist == null) add(Lane.Explore)
            }
            if (artist != null && artist.good >= 2 && rested && !mineAlready) add(Lane.Artist)
            if (song != null && song.good > 0 && !rested) add(Lane.Again)
            if ((song != null && song.good >= 2 && profile.now - song.lastGood > 45 * DAY) || (mineAlready && (song == null || song.good == 0 || profile.now - song.lastGood > 45 * DAY))) add(Lane.Rediscover)
        }
        val open = lanes.mapValues { (_, cards) -> cards.sortedByDescending { it.score } }
        if (skip.isEmpty()) return assemble(open, max, owned, sameSong, random)
        val shown = found.filterKeys { it in skip }.values.mapTo(HashSet()) { sameSong(it.item) }
        val row = assemble(open.mapValues { (_, cards) -> cards.filter { sameSong(it.item) !in shown } }, max, owned, sameSong, random)
        if (row.size >= max / 2) return row
        val placed = row.mapTo(HashSet()) { sameSong(it.item) }
        return (row + assemble(open, max, owned, sameSong, random).filter { placed.add(sameSong(it.item)) }).take(max)
    }

    /**
     * La rangée : à chaque place, la file la plus en retard sur sa part. La première moitié d'une file est ce qu'elle a
     * de mieux, le reste est tiré au sort parmi les suivants : la rangée change sans être au hasard. Jamais deux
     * versions d'une chanson, 2 morceaux par artiste au plus (pas à moins de 4 places), 3 par graine.
     */
    private fun assemble(lanes: Map<Lane, List<Card>>, max: Int, owned: (VideoItem) -> Boolean, sameSong: (VideoItem) -> String, random: Random): List<Card> {
        val total = Lane.entries.sumOf { it.share }
        val quotas = Lane.entries.associateWith { it.share.toDouble() * max / total }
        val open = lanes.mapValues { it.value.toMutableList() }
        val placed = ArrayList<Card>()
        val taken = HashSet<String>()
        val used = HashMap<Lane, Int>()
        fun allowed(c: Card): Boolean {
            return placed.count { it.artist == c.artist } < 2 && placed.takeLast(3).none { it.artist == c.artist } &&
                (c.seed == null || c.lane != Lane.Related || placed.count { it.lane == Lane.Related && it.seed == c.seed } < 3)
        }
        /** Le prochain de la file ; ce qui est déjà pris (ou déjà à toi, sous une autre version) en sort pour de bon. */
        fun pick(lane: Lane): Card? {
            val list = open[lane] ?: return null
            val quota = ceil(quotas.getValue(lane)).toInt()
            val wanted = if ((used[lane] ?: 0) < ceil(quota / 2.0)) 1 else quota * 3
            val choices = ArrayList<Card>()
            val each = list.iterator()
            while (each.hasNext() && choices.size < wanted) {
                val card = each.next()
                if (sameSong(card.item) in taken || (lane != Lane.Again && lane != Lane.Rediscover && owned(card.item))) each.remove()
                else if (allowed(card)) choices += card
            }
            if (choices.isEmpty()) return null
            val weights = choices.map { exp((it.score - choices.first().score) / 0.5) }
            var at = random.nextDouble() * weights.sum()
            val chosen = choices.filterIndexed { i, _ -> at -= weights[i]; at <= 0 }.firstOrNull() ?: choices.last()
            list.remove(chosen)
            return chosen
        }
        while (placed.size < max) {
            // La part manquante d'une file vide passe aux autres
            val card = Lane.entries.sortedBy { ((used[it] ?: 0) + 0.5) / quotas.getValue(it) }.firstNotNullOfOrNull(::pick) ?: break
            placed += card
            taken += sameSong(card.item)
            used[card.lane] = (used[card.lane] ?: 0) + 1
        }
        return placed
    }

    /**
     * Les morceaux d'une radio qui méritent la file du mix automatique : sans ceux que tu refuses, ni les artistes
     * zappés deux fois dans cette séance, ni ce que tu viens d'entendre, 4 par artiste au plus. L'ordre de YouTube reste.
     */
    fun tuneMix(profile: TasteProfile, tracks: List<VideoItem>, otherVersion: (VideoItem) -> Boolean): List<VideoItem> {
        val perArtist = HashMap<String, Int>()
        val kept = tracks.filter { t ->
            val key = trackKey(t.url)
            val artist = TasteProfile.artistKey(t.channel)
            val heard = profile.songs[key]?.lastGood ?: 0L
            !unwanted(profile, t) && profile.now - heard > 3 * HOUR && !otherVersion(t) &&
                (artist.isEmpty() || perArtist.merge(artist, 1, Int::plus)!! <= 4)
        }
        // Presque tout écarté (la radio d'un artiste souvent zappé) : mieux vaut la musique que le silence
        return kept.takeIf { it.size >= minOf(5, tracks.size) } ?: tracks.filterNot { Recommender.disliked(profile.entries[trackKey(it.url)]) }.ifEmpty { tracks }
    }

    fun unwanted(profile: TasteProfile, track: VideoItem): Boolean {
        val key = trackKey(track.url)
        return profile.refused(key, track.channel) || (key !in profile.liked && TasteProfile.artistKey(track.channel) in profile.turnedDownNow)
    }
}
