package app.mikeneko.data

import androidx.annotation.StringRes
import androidx.core.text.HtmlCompat
import app.mikeneko.R
import app.mikeneko.data.YouTubeRepository.localized
import kotlinx.coroutines.async
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Un album ou une playlist trouvé sur YouTube Music. */
data class MusicCollection(
    val url: String,
    val title: String,
    val artist: String,
    val thumbnail: String?,
    val count: Long = -1,
    /** L'album sur YouTube Music (`MPREb_…`, 4.0.0) : sa page, sans confusion de titre. */
    val albumId: String? = null,
    /** L'artiste sur YouTube Music (`UC…`). */
    val artistId: String? = null,
)

/** Une ambiance de la Musique : une capsule, et la recherche de lives qui va avec. */
data class Ambiance(val id: String, @StringRes val label: Int, val query: String)

/** Ce qu'on cherche dans la recherche musique (un onglet chacun). */
enum class MusicKind(val filter: String) {
    Songs(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
    Albums(YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS),
    Artists(YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS),
    Playlists(YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS),
}

/** Une page de morceaux (album, playlist, mix) et de quoi charger la suite. */
class TrackPage(val tracks: List<VideoItem>, val next: Page?)

/**
 * La musique : recherche YouTube Music, albums, mix et lives par ambiance. Depuis 4.0.0, la recherche,
 * les albums et les artistes viennent de YouTube Music lui-même ([YTMusic], client `WEB_REMIX`) : vrai
 * artiste, vrai album et leurs identifiants. NewPipeExtractor reste le secours (YouTube Music qui ne
 * répond pas) et sert au mix et aux lives.
 */
object Music {
    private val yt get() = ServiceList.YouTube

    val AMBIANCES = listOf(
        Ambiance("lofi", R.string.ambiance_lofi, "lofi hip hop radio live"),
        Ambiance("chill", R.string.ambiance_chill, "chill music radio live"),
        Ambiance("jazz", R.string.ambiance_jazz, "jazz radio live"),
        Ambiance("classique", R.string.ambiance_classical, "classical music radio live"),
        Ambiance("piano", R.string.ambiance_piano, "relaxing piano radio live"),
        Ambiance("ambient", R.string.ambiance_ambient, "ambient music radio live"),
        Ambiance("synthwave", R.string.ambiance_synthwave, "synthwave radio live"),
        Ambiance("electro", R.string.ambiance_electro, "electronic music radio live"),
        Ambiance("rap_fr", R.string.ambiance_rap_fr, "rap français radio live"),
        Ambiance("rock", R.string.ambiance_rock, "rock music radio live"),
        Ambiance("jeux", R.string.ambiance_games, "video game music radio live"),
        Ambiance("kpop", R.string.ambiance_kpop, "kpop radio live"),
    )

    fun ambiance(id: String): Ambiance = AMBIANCES.firstOrNull { it.id == id } ?: AMBIANCES.first()

    private val lives = TimedCache<List<VideoItem>>(10 * 60_000L)
    private val songs = TimedCache<List<VideoItem>>(10 * 60_000L)
    private val collections = TimedCache<List<MusicCollection>>(10 * 60_000L)
    private val artists = TimedCache<List<ChannelItem>>(10 * 60_000L)
    private val albums = TimedCache<TrackPage>(10 * 60_000L)

    fun cachedLives(ambiance: Ambiance): List<VideoItem>? = lives.peek(ambiance.id)

    /** Les lives d'une ambiance, ceux vraiment en direct d'abord (une seule recherche). */
    suspend fun lives(ambiance: Ambiance): List<VideoItem> = lives.get(ambiance.id) {
        val all = YouTubeRepository.search(ambiance.query)
        val live = all.filter { it.isLive }
        live.ifEmpty { all }
    }

    fun cachedSongs(query: String): List<VideoItem>? = songs.peek(query)
    fun cachedSearch(query: String): List<VideoItem>? = searches.peek(query)

    private val searches = TimedCache<List<VideoItem>>(10 * 60_000L)

    /** La recherche de l'onglet Morceaux (4.4.5) : les morceaux et, sous chacun, son clip officiel. */
    suspend fun search(query: String): List<VideoItem> = searches.get(query) {
        kotlinx.coroutines.coroutineScope {
            val clips = async { runCatching { YTMusic.videos(query) }.getOrDefault(emptyList()) }
            val found = songs(query)
            YTMusicParser.withClips(found, clips.await())
        }
    }
    fun cachedCollections(query: String, kind: MusicKind): List<MusicCollection>? = collections.peek("${kind.name}:$query")
    fun cachedArtists(query: String): List<ChannelItem>? = artists.peek(query)

    /** Les morceaux qui correspondent à [query] sur YouTube Music. */
    suspend fun songs(query: String): List<VideoItem> = songs.get(query) {
        fromYTMusic { YTMusic.songs(query) }
            ?: searchItems(query, MusicKind.Songs).filterIsInstance<StreamInfoItem>().map { it.toTrack() }.distinctBy { it.url }
    }

    /** Albums ([MusicKind.Albums]) ou playlists ([MusicKind.Playlists]) qui correspondent à [query]. */
    suspend fun collections(query: String, kind: MusicKind): List<MusicCollection> = collections.get("${kind.name}:$query") {
        fromYTMusic { if (kind == MusicKind.Albums) YTMusic.albums(query) else YTMusic.playlists(query) }
            ?: searchItems(query, kind).filterIsInstance<PlaylistInfoItem>().map { it.toCollection() }.distinctBy { it.url }
    }

    suspend fun artists(query: String): List<ChannelItem> = artists.get(query) {
        fromYTMusic { YTMusic.artists(query) }
            ?: searchItems(query, MusicKind.Artists).filterIsInstance<ChannelInfoItem>()
                .map { it.toChannel().let { c -> c.copy(url = normalizeChannel(c.url), name = cleanArtist(c.name)) } }
                .distinctBy { it.url }
    }

    /** YouTube Music d'abord ; null (on passe par NewPipe) s'il ne répond pas ou ne trouve rien. */
    private suspend fun <T> fromYTMusic(load: suspend () -> List<T>): List<T>? =
        runCatching { load() }.getOrNull()?.takeIf { it.isNotEmpty() }

    private suspend fun searchItems(query: String, kind: MusicKind) = YouTubeRepository.youtube {
        val handler = yt.searchQHFactory.fromQuery(query, listOf(kind.filter), "")
        val extractor = yt.getSearchExtractor(handler).localized()
        extractor.fetchPage()
        extractor.initialPage.items
    }

    /**
     * L'album d'un morceau : son nom vient de la description que YouTube écrit pour les morceaux de
     * YouTube Music (« Provided to YouTube by… »), puis une recherche d'albums le retrouve.
     * null pour un clip ou une vidéo qui n'a pas cette description.
     */
    suspend fun albumOf(artist: String, description: String, albumId: String? = null): MusicCollection? {
        // 4.0.0 : l'album connu par YouTube Music (le morceau vient d'une recherche, d'un album…)
        if (albumId != null) runCatching { YTMusic.album(albumId).collection }.getOrNull()?.let { return it }
        val name = albumNameFrom(description) ?: return null
        // 2.15.2 : seulement un album du même artiste. Avant, le premier album au même nom suffisait :
        // un single porte le nom du morceau, et la recherche ramenait parfois l'album homonyme d'un autre.
        val artists = (listOf(artist) + creditedArtistsFrom(description)).map(::folded).filter { it.isNotEmpty() }.distinct()
        fun sameArtist(c: MusicCollection): Boolean {
            val by = folded(c.artist)
            return by.isNotEmpty() && artists.any { it in by || by in it }
        }
        val found = collections("$name $artist", MusicKind.Albums).filter(::sameArtist)
        val wanted = folded(name)
        return found.firstOrNull { folded(it.title) == wanted }
            ?: found.firstOrNull { folded(it.title).let { t -> wanted in t || t in wanted } }
    }

    fun cachedAlbum(url: String): TrackPage? = albums.peek(url)

    /**
     * Les morceaux d'un album ou d'une playlist (la pochette de l'album quand un morceau n'en a pas).
     * Un album (4.0.0) est lu sur YouTube Music : chaque morceau y garde l'artiste et l'album de la
     * page. Un album sauvegardé avant (seulement son adresse OLAK5uy_…) retrouve d'abord son identifiant.
     */
    suspend fun album(collection: MusicCollection): TrackPage = albums.get(collection.url) {
        val albumId = collection.albumId
            ?: playlistIdOf(collection.url)?.takeIf { it.startsWith("OLAK5uy_") }?.let { runCatching { YTMusic.albumIdOf(it) }.getOrNull() }
            ?: collection.url.substringAfter("/browse/", "").takeIf { it.startsWith("MPREb_") }
        if (albumId != null) {
            runCatching { YTMusic.album(albumId) }.getOrNull()?.takeIf { it.tracks.isNotEmpty() }?.let { return@get TrackPage(it.tracks, null) }
        }
        YouTubeRepository.youtube {
            val extractor = yt.getPlaylistExtractor(collection.url).localized()
            extractor.fetchPage()
            val info = PlaylistInfo.getInfo(extractor)
            TrackPage(
                info.relatedItems.map { it.toTrack(fallbackArtist = collection.artist, fallbackCover = collection.thumbnail) }.distinctBy { it.url },
                info.nextPage?.takeIf { Page.isValid(it) },
            )
        }
    }

    suspend fun albumMore(collection: MusicCollection, next: Page): TrackPage = YouTubeRepository.youtube {
        val more = PlaylistInfo.getMoreItems(yt, collection.url, next)
        TrackPage(
            more.items.map { it.toTrack(fallbackArtist = collection.artist, fallbackCover = collection.thumbnail) },
            more.nextPage?.takeIf { Page.isValid(it) },
        )
    }

    /**
     * Le mix de YouTube à partir d'un morceau (la playlist « RD » + identifiant) : une suite de titres
     * proches, sans fin. [next] : la page suivante, pour continuer.
     */
    suspend fun mix(videoId: String, next: Page? = null): TrackPage {
        // 4.3.2 : sans les morceaux écartés (« Pas pour moi »), pour les radios comme pour la lecture automatique
        val page = mixPage(videoId, next)
        return TrackPage(with(NotForMe) { page.tracks.withoutHidden { it.url } }, page.next)
    }

    private suspend fun mixPage(videoId: String, next: Page?): TrackPage {
        // MikeTune (4.2.5) : la radio de YouTube Music, en morceaux officiels (pas les clips du mix de YouTube :
        // la même chanson revenait avec une autre pochette). En cas d'échec, le mix de YouTube.
        if (app.mikeneko.Flavor.MUSIC_RADIO) {
            val radio = runCatching { YTMusic.radio(videoId, next?.takeIf { it.url == RADIO_PAGE }?.id) }.getOrNull()
            if (radio != null && radio.first.isNotEmpty()) return TrackPage(radio.first, radio.second?.let { Page(RADIO_PAGE, it) })
            if (next?.url == RADIO_PAGE) return TrackPage(emptyList(), null)
        }
        return youtubeMix(videoId, next)
    }

    private const val RADIO_PAGE = "ytmusic:radio"

    private suspend fun youtubeMix(videoId: String, next: Page?): TrackPage = YouTubeRepository.youtube {
        val url = mixUrl(videoId)
        if (next != null) {
            val more = PlaylistInfo.getMoreItems(yt, url, next)
            TrackPage(more.items.map { it.toTrack() }, more.nextPage?.takeIf { Page.isValid(it) })
        } else {
            val extractor = yt.getPlaylistExtractor(url).localized()
            extractor.fetchPage()
            val info = PlaylistInfo.getInfo(extractor)
            TrackPage(info.relatedItems.map { it.toTrack() }, info.nextPage?.takeIf { Page.isValid(it) })
        }
    }

    fun mixUrl(videoId: String) = "https://www.youtube.com/watch?v=$videoId&list=RD$videoId"
}

private val VIDEO_ID = Regex("[?&]v=([\\w-]{11})|youtu\\.be/([\\w-]{11})|/shorts/([\\w-]{11})")
private val LIST_ID = Regex("[?&]list=([\\w-]+)")

/** L'identifiant (11 caractères) d'une vidéo YouTube, ou null (fichier local…). */
fun videoIdOf(url: String): String? = VIDEO_ID.find(url)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

/** Deux adresses désignent le même morceau (music.youtube.com, paramètres en plus…). */
fun sameTrack(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    if (a == b) return true
    val id = videoIdOf(a) ?: return false
    return id == videoIdOf(b)
}

/** L'identifiant d'une playlist (list=…), ou null. */
internal fun playlistIdOf(url: String): String? = LIST_ID.find(url)?.groupValues?.get(1)

/** Les adresses de YouTube Music deviennent des adresses YouTube classiques (une seule forme partout). */
private fun normalizeWatch(url: String): String = videoIdOf(url)?.let { "https://www.youtube.com/watch?v=$it" } ?: url

private fun normalizePlaylist(url: String): String = LIST_ID.find(url)?.groupValues?.get(1)?.let { "https://www.youtube.com/playlist?list=$it" } ?: url

private fun normalizeChannel(url: String): String = url.replace("://music.youtube.com/", "://www.youtube.com/")

/**
 * Le nom de l'album dans une description générée par YouTube :
 * « Provided to YouTube by … », « Titre · Artiste », puis le nom de l'album, puis « ℗ … ».
 */
internal fun albumNameFrom(description: String): String? {
    val text = HtmlCompat.fromHtml(description.replace("\n", "<br>"), HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
    if (!text.contains("Provided to YouTube", ignoreCase = true) && !text.contains("Auto-generated by YouTube", ignoreCase = true)) return null
    val blocks = text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
    val credits = blocks.indexOfFirst { " · " in it } // « Titre · Artiste »
    if (credits < 0) return null
    val album = blocks.getOrNull(credits + 1)?.lineSequence()?.first()?.trim() ?: return null
    if (album.startsWith("℗") || album.startsWith("©") || album.startsWith("Released on", ignoreCase = true) || album.startsWith("Auto-generated", ignoreCase = true)) return null
    return album.ifEmpty { null }
}

/** Les artistes crédités dans une description générée par YouTube (« Titre · Artiste · Artiste 2 »). */
internal fun creditedArtistsFrom(description: String): List<String> {
    val text = HtmlCompat.fromHtml(description.replace("\n", "<br>"), HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
    val line = text.lineSequence().map { it.trim() }.firstOrNull { " · " in it } ?: return emptyList()
    return line.split(" · ").drop(1).map { it.trim() }.filter { it.isNotEmpty() }
}

/** Pour comparer des noms sans tenir compte des majuscules, des accents ni de la ponctuation. */
internal fun folded(text: String): String =
    java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

/**
 * Le nom d'artiste tel qu'il doit s'afficher : sans « - Topic » (chaînes automatiques de YouTube) ni
 * « VEVO » (4.0.0, « ArtisteVEVO » → « Artiste » ; « TaylorSwiftVEVO » → « Taylor Swift »).
 */
fun cleanArtist(name: String): String {
    var n = name.trim().replace(TOPIC, "").trim()
    if (n.length > 4 && n.endsWith("VEVO")) {
        n = n.removeSuffix("VEVO").trim()
        // Un nom collé (« TaylorSwift ») : les mots reviennent à chaque majuscule après une minuscule
        if (' ' !in n) n = n.replace(CAMEL, "$1 $2")
    }
    return n.ifEmpty { name.trim() }
}

private val TOPIC = Regex("\\s+[-–—]\\s+(Topic|Thema|Tema|Sujet|Tópico|Argomento|Onderwerp|Temat)$", RegexOption.IGNORE_CASE)
private val CAMEL = Regex("(\\p{Ll})(\\p{Lu})")

private fun StreamInfoItem.toTrack(fallbackArtist: String? = null, fallbackCover: String? = null): VideoItem {
    val video = toVideo()
    return video.copy(
        url = normalizeWatch(video.url),
        channel = cleanArtist(video.channel).ifEmpty { fallbackArtist.orEmpty() },
        thumbnail = video.thumbnail ?: fallbackCover,
    )
}

private fun PlaylistInfoItem.toCollection() = MusicCollection(
    url = normalizePlaylist(url),
    title = name,
    artist = cleanArtist(uploaderName.orEmpty()),
    thumbnail = thumbnails.maxByOrNull { it.height }?.url,
    count = streamCount,
)
