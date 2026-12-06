package app.mikeneko.data

import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * YouTube Music lui-même (4.0.0) : l'API InnerTube du client `WEB_REMIX`
 * (`music.youtube.com/youtubei/v1/search` et `/browse`), à la place des résultats de YouTube classique
 * (`videoRenderer`) lus par NewPipeExtractor. Avant, un morceau avait pour « artiste » la chaîne qui
 * l'a mis en ligne (« Artiste - Topic », « ArtisteVEVO », un label…), pas d'album, et l'album se
 * devinait à son nom (deux albums du même titre se mélangeaient).
 *
 * Chaque morceau trouvé ici porte ses identifiants YouTube Music : l'artiste (`UC…`, sa vraie page et
 * sa photo), l'album (`MPREb_…`, sans confusion de titre), et le type de vidéo
 * ([ATV] = le morceau officiel de l'album, pas un clip ni une vidéo de fan).
 *
 * Les réponses sont lues par [YTMusicParser] (testé sur de vraies réponses, ImportMatchTest / YTMusicParserTest).
 */
object YTMusic {
    private const val BASE = "https://music.youtube.com/youtubei/v1/"
    private const val CLIENT_VERSION = "1.20241127.01.00"
    private const val ANDROID_VERSION = "7.27.52"
    private val JSON = "application/json".toMediaType()

    /** Le morceau officiel (celui de l'album, image carrée de la pochette). */
    const val ATV = "MUSIC_VIDEO_TYPE_ATV"

    /** Les filtres de la recherche (les « params » de YouTube Music, un par onglet). */
    enum class Filter(val params: String) {
        Songs("EgWKAQIIAWoMEA4QChADEAQQCRAF"),
        Videos("EgWKAQIQAWoMEA4QChADEAQQCRAF"),
        Albums("EgWKAQIYAWoMEA4QChADEAQQCRAF"),
        Artists("EgWKAQIgAWoMEA4QChADEAQQCRAF"),
        Playlists("EgeKAQQoAEABagwQDhAKEAMQBBAJEAU%3D"),
    }

    /** La page d'un album : l'album et ses morceaux (avec l'artiste et l'album de chacun). */
    class AlbumPage(val collection: MusicCollection, val tracks: List<VideoItem>)

    /**
     * La page d'un artiste : son nom, sa photo, ses morceaux, ses albums et singles. [mainAlbumIds] : ses
     * albums (le premier carrousel), pas les singles ; [songsBrowseId] : la liste complète de ses morceaux
     * (le lien de ses morceaux phares, une playlist VL…).
     */
    data class ArtistPage(
        val id: String,
        val name: String,
        val avatar: String?,
        val songs: List<VideoItem>,
        val albums: List<MusicCollection>,
        val mainAlbumIds: Set<String> = emptySet(),
        val songsBrowseId: String? = null,
    )

    private val albumPages = TimedCache<AlbumPage>(30 * 60_000L)
    /** Les albums lus pour la page d'un artiste (chacun une requête, en parallèle). */
    private const val MAX_ARTIST_ALBUMS = 12
    private val artistPages = TimedCache<ArtistPage>(30 * 60_000L)

    suspend fun songs(query: String): List<VideoItem> =
        search(query, Filter.Songs).mapNotNull { YTMusicParser.song(it) }.distinctBy { it.url }.also(::learnCovers)

    suspend fun videos(query: String): List<VideoItem> = search(query, Filter.Videos).mapNotNull { YTMusicParser.song(it) }.distinctBy { it.url }

    suspend fun albums(query: String): List<MusicCollection> =
        search(query, Filter.Albums).mapNotNull { YTMusicParser.album(it) }.distinctBy { it.url }.onEach { AlbumArt.learn(it.albumId, it.thumbnail) }

    /** L'image d'un morceau officiel (ATV) est la pochette de son album : retenue s'il n'y en a pas encore. */
    private fun learnCovers(tracks: List<VideoItem>) {
        tracks.filter { it.musicType == ATV }.forEach { AlbumArt.learn(it.albumId, it.thumbnail, sure = false) }
    }

    suspend fun playlists(query: String): List<MusicCollection> = search(query, Filter.Playlists).mapNotNull { YTMusicParser.playlist(it) }.distinctBy { it.url }

    suspend fun artists(query: String): List<ChannelItem> = search(query, Filter.Artists).mapNotNull { YTMusicParser.artist(it) }.distinctBy { it.url }

    fun cachedAlbum(browseId: String): AlbumPage? = albumPages.peek(browseId)

    suspend fun album(browseId: String): AlbumPage = albumPages.get(browseId) {
        (YTMusicParser.albumPage(browseId, call("browse", JSONObject().put("browseId", browseId))) ?: error("YouTube Music : album $browseId illisible"))
            .also { AlbumArt.learn(browseId, it.collection.thumbnail) }
    }

    private val albumIds = TimedCache<String>(24 * 60 * 60_000L)

    /**
     * L'identifiant (MPREb_…) de l'album dont [playlistId] (OLAK5uy_…) est la playlist : les albums
     * sauvegardés avant 4.0.0 n'ont que cette adresse. YouTube Music donne l'album de chaque morceau.
     */
    suspend fun albumIdOf(playlistId: String): String? = runCatching {
        albumIds.get(playlistId) {
            YTMusicParser.playlistAlbumId(call("browse", JSONObject().put("browseId", "VL$playlistId"))) ?: error("pas d'album")
        }
    }.getOrNull()

    fun cachedArtist(browseId: String): ArtistPage? = artistPages.peek(browseId)

    /**
     * La page d'un artiste, avec tous ses morceaux (4.0.0) : ses morceaux phares, puis la liste complète
     * (une centaine de morceaux officiels), sans doublons, la version de ses albums d'abord
     * ([YTMusicParser.bestSongs]).
     */
    suspend fun artist(browseId: String): ArtistPage = artistPages.get(browseId) {
        val page = YTMusicParser.artistPage(browseId, call("browse", JSONObject().put("browseId", browseId)))
            ?: error("YouTube Music : artiste $browseId illisible")
        page.albums.forEach { AlbumArt.learn(it.albumId, it.thumbnail) }
        // La liste complète et ses albums, en même temps. Les albums comptent : la liste de YouTube Music
        // donne souvent un morceau dans une compilation ou un single, pas dans l'album où il est sorti
        // (« The Day We Die » : compilation et « Memento Project Version », pas « Mantras of War »)
        val (all, fromAlbums) = coroutineScope {
            val list = async {
                page.songsBrowseId?.let { id ->
                    runCatching { YTMusicParser.playlistTracks(call("browse", JSONObject().put("browseId", id))) }.getOrNull()
                }.orEmpty()
            }
            val albums = page.mainAlbumIds.take(MAX_ARTIST_ALBUMS).map { id -> async { runCatching { album(id).tracks }.getOrDefault(emptyList()) } }
            list.await() to albums.awaitAll().flatten()
        }
        val songs = page.songs + all + fromAlbums
        learnCovers(songs)
        page.copy(songs = YTMusicParser.bestSongs(songs, browseId, page.mainAlbumIds, page.albums.mapNotNull { it.albumId }.toSet()))
    }

    private suspend fun search(query: String, filter: Filter): List<JSONObject> =
        YTMusicParser.searchItems(call("search", JSONObject().put("query", query).put("params", filter.params)))

    /**
     * Les paroles du morceau [videoId] chez YouTube Music (4.0.0) : celles de ce morceau précis, pas d'un
     * homonyme. Synchronisées ligne par ligne quand YouTube Music les a (elles ne sont données qu'à son
     * appli Android), sinon le texte seul ; null s'il n'en a pas (vidéo, morceau sans paroles).
     */
    suspend fun lyrics(videoId: String): Lyrics? {
        val id = YTMusicParser.lyricsBrowseId(call("next", JSONObject().put("videoId", videoId))) ?: return null
        val body = { JSONObject().put("browseId", id) }
        val synced = runCatching { YTMusicParser.timedLyrics(call("browse", body(), android = true)) }.getOrNull().orEmpty()
        if (synced.isNotEmpty()) return Lyrics(synced, synced.joinToString("\n") { it.text }, instrumental = false)
        val plain = YTMusicParser.plainLyrics(call("browse", body())) ?: return null
        return Lyrics(emptyList(), plain, instrumental = false)
    }

    /** [android] : le client de l'appli Android de YouTube Music (seul à recevoir les paroles synchronisées). */
    private suspend fun call(endpoint: String, body: JSONObject, android: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        val client = JSONObject()
            .put("clientName", if (android) "ANDROID_MUSIC" else "WEB_REMIX")
            .put("clientVersion", if (android) ANDROID_VERSION else CLIENT_VERSION)
            .put("hl", AppLocale.language())
            .put("gl", AppLocale.region())
        if (android) client.put("androidSdkVersion", 34)
        body.put("context", JSONObject().put("client", client))
        val request = Request.Builder()
            .url("$BASE$endpoint?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON))
            .apply {
                if (android) {
                    header("User-Agent", "com.google.android.apps.youtube.music/$ANDROID_VERSION (Linux; U; Android 14) gzip")
                    header("X-YouTube-Client-Name", "21")
                    header("X-YouTube-Client-Version", ANDROID_VERSION)
                } else {
                    header("Origin", "https://music.youtube.com")
                    header("Referer", "https://music.youtube.com/")
                    header("User-Agent", NewPipeDownloader.USER_AGENT)
                    header("X-YouTube-Client-Name", "67")
                    header("X-YouTube-Client-Version", CLIENT_VERSION)
                }
            }
            .build()
        NewPipeDownloader.client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "YouTube Music : ${response.code}" }
            JSONObject(response.body!!.string())
        }
    }
}

/**
 * La lecture des réponses de YouTube Music (à part pour les tests JVM). Les lignes de résultat sont
 * des `musicResponsiveListItemRenderer` : le titre en première colonne (avec l'identifiant de la vidéo
 * et son type), puis des « runs » : les artistes (`browseId` UC…), l'album (MPREb_…), la durée,
 * séparés par « • ».
 */
internal object YTMusicParser {
    private val DURATION = Regex("^\\d{1,2}(:\\d{2}){1,2}$")
    private val SIZE = Regex("=w\\d+-h\\d+")
    private const val SEPARATOR = " • "

    /** Toutes les lignes de résultat d'une recherche (les étagères de l'onglet affiché). */
    fun searchItems(root: JSONObject): List<JSONObject> {
        val sections = root.path("contents", "tabbedSearchResultsRenderer")?.optJSONArray("tabs")?.optJSONObject(0)
            ?.path("tabRenderer", "content", "sectionListRenderer")?.optJSONArray("contents") ?: return emptyList()
        return sections.objects().flatMap { section ->
            section.path("musicShelfRenderer")?.optJSONArray("contents")?.objects()
                ?.mapNotNull { it.optJSONObject("musicResponsiveListItemRenderer") }.orEmpty()
        }
    }

    /**
     * Un morceau (recherche, album, artiste). Les `fallback…` : ce que la page dit quand la ligne ne le
     * répète pas (les morceaux d'un album n'ont ni pochette ni album, parfois pas d'artiste).
     */
    fun song(
        item: JSONObject,
        fallbackArtist: String? = null,
        fallbackArtistId: String? = null,
        fallbackAlbum: String? = null,
        fallbackAlbumId: String? = null,
        fallbackCover: String? = null,
    ): VideoItem? {
        val columns = item.optJSONArray("flexColumns")?.objects()?.map { it.path("musicResponsiveListItemFlexColumnRenderer", "text")?.optJSONArray("runs")?.objects().orEmpty() }
            ?: return null
        val titleRun = columns.firstOrNull()?.firstOrNull() ?: return null
        val watch = titleRun.path("navigationEndpoint", "watchEndpoint")
        val videoId = watch?.optString("videoId")?.ifEmpty { null }
            ?: item.path("playlistItemData")?.optString("videoId")?.ifEmpty { null }
            ?: return null
        val type = (watch ?: item.path("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint"))
            ?.path("watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig")?.optString("musicVideoType")?.ifEmpty { null }
        val details = columns.drop(1).flatten()
        // L'artiste affiché : la deuxième colonne jusqu'au premier « • » (« A, B & C »)
        val artistText = columns.getOrNull(1).orEmpty().takeWhile { it.optString("text") != SEPARATOR }.joinToString("") { it.optString("text") }
        val artistId = details.firstNotNullOfOrNull { run -> run.browseId()?.takeIf { it.startsWith("UC") } }
        val albumRun = details.firstOrNull { it.browseId()?.startsWith("MPREb_") == true }
        val fixed = item.optJSONArray("fixedColumns")?.objects()?.flatMap { it.path("musicResponsiveListItemFixedColumnRenderer", "text")?.optJSONArray("runs")?.objects().orEmpty() }.orEmpty()
        val duration = (fixed + details).map { it.optString("text").trim() }.lastOrNull { DURATION.matches(it) }
        return VideoItem(
            url = "https://www.youtube.com/watch?v=$videoId",
            title = titleRun.optString("text"),
            channel = cleanArtist(artistText).ifEmpty { fallbackArtist.orEmpty() },
            thumbnail = thumbnail(item) ?: fallbackCover,
            durationSec = duration?.let(::seconds) ?: -1,
            album = albumRun?.optString("text")?.ifEmpty { null } ?: fallbackAlbum,
            artistId = artistId ?: fallbackArtistId,
            albumId = albumRun?.browseId() ?: fallbackAlbumId,
            musicType = type,
        )
    }

    /** Un album trouvé par la recherche (« Album • Artiste • 2013 »). */
    fun album(item: JSONObject): MusicCollection? {
        val browseId = item.path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPREb_") } ?: return null
        val columns = columns(item)
        val title = columns.firstOrNull()?.firstOrNull()?.optString("text")?.ifEmpty { null } ?: return null
        val subtitle = columns.getOrNull(1).orEmpty()
        val artists = subtitle.filter { it.browseId()?.startsWith("UC") == true }
        val artist = artists.joinToString(", ") { it.optString("text") }.ifEmpty { segments(subtitle).getOrNull(1).orEmpty() }
        val playlistId = item.path("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchPlaylistEndpoint")?.optString("playlistId")?.ifEmpty { null }
        return MusicCollection(
            url = collectionUrl(playlistId, browseId),
            title = title,
            artist = cleanArtist(artist),
            thumbnail = thumbnail(item),
            albumId = browseId,
            artistId = artists.firstOrNull()?.browseId(),
        )
    }

    /** Une playlist trouvée par la recherche (« Auteur • 110 k vues »). */
    fun playlist(item: JSONObject): MusicCollection? {
        val browseId = item.path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("VL") } ?: return null
        val columns = columns(item)
        val title = columns.firstOrNull()?.firstOrNull()?.optString("text")?.ifEmpty { null } ?: return null
        return MusicCollection(
            url = "https://www.youtube.com/playlist?list=" + browseId.removePrefix("VL"),
            title = title,
            artist = cleanArtist(segments(columns.getOrNull(1).orEmpty()).firstOrNull().orEmpty()),
            thumbnail = thumbnail(item),
        )
    }

    /** Un artiste trouvé par la recherche. */
    fun artist(item: JSONObject): ChannelItem? {
        val id = item.path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") } ?: return null
        val name = columns(item).firstOrNull()?.firstOrNull()?.optString("text")?.ifEmpty { null } ?: return null
        return ChannelItem(url = "https://www.youtube.com/channel/$id", name = cleanArtist(name), avatar = thumbnail(item), channelId = id)
    }

    /** La page d'un album (`/browse` MPREb_…) : l'en-tête (titre, artiste, pochette) et les morceaux. */
    fun albumPage(browseId: String, root: JSONObject): YTMusic.AlbumPage? {
        val two = root.path("contents", "twoColumnBrowseResultsRenderer")
        val header = two?.optJSONArray("tabs")?.optJSONObject(0)?.path("tabRenderer", "content", "sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)?.optJSONObject("musicResponsiveHeaderRenderer")
            ?: root.path("header", "musicDetailHeaderRenderer")
            ?: return null
        val title = header.path("title")?.optJSONArray("runs")?.objects()?.joinToString("") { it.optString("text") }?.ifEmpty { null } ?: return null
        val artistRuns = (header.path("straplineTextOne")?.optJSONArray("runs")?.objects().orEmpty() + header.path("subtitle")?.optJSONArray("runs")?.objects().orEmpty())
            .filter { it.browseId()?.startsWith("UC") == true }
        val artist = cleanArtist(artistRuns.distinctBy { it.browseId() }.joinToString(", ") { it.optString("text") })
        val artistId = artistRuns.firstOrNull()?.browseId()
        val cover = header.path("thumbnail", "musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")?.objects()?.lastOrNull()?.optString("url")?.let(::large)
            ?: header.path("thumbnail", "croppedSquareThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")?.objects()?.lastOrNull()?.optString("url")?.let(::large)
        val canonical = root.path("microformat", "microformatDataRenderer")?.optString("urlCanonical").orEmpty()
        val playlistId = Regex("list=([\\w-]+)").find(canonical)?.groupValues?.get(1)
        val shelf = two?.path("secondaryContents", "sectionListRenderer")?.optJSONArray("contents")?.objects()
            ?.firstNotNullOfOrNull { it.optJSONObject("musicShelfRenderer") }
            ?: root.path("contents", "singleColumnBrowseResultsRenderer")?.optJSONArray("tabs")?.optJSONObject(0)?.path("tabRenderer", "content", "sectionListRenderer")?.optJSONArray("contents")?.objects()
                ?.firstNotNullOfOrNull { it.optJSONObject("musicShelfRenderer") }
        val tracks = shelf?.optJSONArray("contents")?.objects()
            ?.mapNotNull { it.optJSONObject("musicResponsiveListItemRenderer") }
            ?.mapNotNull { song(it, fallbackArtist = artist, fallbackArtistId = artistId, fallbackAlbum = title, fallbackAlbumId = browseId, fallbackCover = cover) }
            // Une ligne sans album à elle (le cas des albums) : c'est celui-ci. Et c'est le morceau de
            // l'album lui-même (son type y dit parfois « clip » quand il en existe un)
            ?.map { it.copy(album = it.album ?: title, albumId = it.albumId ?: browseId, thumbnail = it.thumbnail ?: cover, musicType = YTMusic.ATV) }
            .orEmpty()
        val collection = MusicCollection(
            url = collectionUrl(playlistId, browseId),
            title = title,
            artist = artist,
            thumbnail = cover,
            count = tracks.size.toLong(),
            albumId = browseId,
            artistId = artistId,
        )
        return YTMusic.AlbumPage(collection, tracks)
    }

    /** L'album le plus fréquent parmi les morceaux d'une playlist d'album (`/browse` VLOLAK5uy_…). */
    fun playlistAlbumId(root: JSONObject): String? {
        val ids = playlistTracks(root).mapNotNull { it.albumId }
        return ids.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }

    /** Les morceaux d'une playlist de YouTube Music (`/browse` VL…). */
    fun playlistTracks(root: JSONObject): List<VideoItem> {
        val shelves = root.path("contents", "twoColumnBrowseResultsRenderer", "secondaryContents", "sectionListRenderer")?.optJSONArray("contents")?.objects().orEmpty()
        return shelves.flatMap { shelf ->
            (shelf.path("musicPlaylistShelfRenderer") ?: shelf.path("musicShelfRenderer"))?.optJSONArray("contents")?.objects().orEmpty()
        }.mapNotNull { it.optJSONObject("musicResponsiveListItemRenderer") }.mapNotNull { song(it) }
    }

    /**
     * Les morceaux d'un artiste sans doublons (4.0.0) : un même titre (sans « feat. », « Radio Edit »,
     * « Remastered »…) n'apparaît qu'une fois, dans sa meilleure version : le morceau officiel (ATV)
     * avant un clip ou une vidéo, puis celui d'un de ses albums ([mainAlbums]) avant un single ou une
     * compilation d'un autre, puis un morceau de sa discographie, puis un morceau crédité à lui.
     * L'ordre reste celui de YouTube Music (les plus écoutés d'abord).
     */
    fun bestSongs(songs: List<VideoItem>, artistId: String, mainAlbums: Set<String>, discography: Set<String>): List<VideoItem> {
        fun priority(t: VideoItem): Int =
            (if (t.musicType == YTMusic.ATV) 8 else 0) +
                (if (t.albumId != null && t.albumId in mainAlbums) 4 else if (t.albumId != null && t.albumId in discography) 2 else 0) +
                (if (t.artistId == artistId) 1 else 0)
        val groups = LinkedHashMap<String, VideoItem>()
        for (t in songs) {
            val key = titleKey(t.title)
            val best = groups[key]
            // À égalité, celle qui a sa durée (les morceaux phares n'en donnent pas)
            if (best == null || priority(t) > priority(best) || (priority(t) == priority(best) && best.durationSec <= 0 && t.durationSec > 0)) groups[key] = t
        }
        return groups.values.toList()
    }

    /** Le titre d'un morceau sans ce qui change d'une version à l'autre de la même chanson. */
    internal fun titleKey(title: String): String =
        folded(title.replace(VERSION_BRACKETS, "").replace(VERSION_DASH, "").replace(FEAT, "")).ifEmpty { folded(title) }

    private val VERSION_BRACKETS = Regex("""\s*[(\[][^)\]]*(feat|ft\.|with|edit|remaster|version|mono|stereo|explicit|clean|single|album|official|video|audio|lyric|visuali|clip)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val VERSION_DASH = Regex("""\s+-\s+.*(edit|remaster|version|mono|stereo|single|album).*$""", RegexOption.IGNORE_CASE)
    private val FEAT = Regex("""\s+(feat\.?|ft\.)\s.*$""", RegexOption.IGNORE_CASE)

    /** La page d'un artiste (`/browse` UC…) : nom, photo, morceaux phares, albums et singles. */
    fun artistPage(browseId: String, root: JSONObject): YTMusic.ArtistPage? {
        val header = root.path("header", "musicImmersiveHeaderRenderer")
            ?: root.path("header", "musicVisualHeaderRenderer")
            ?: root.path("header", "musicResponsiveHeaderRenderer")
            ?: return null
        val name = cleanArtist(header.path("title")?.optJSONArray("runs")?.objects()?.joinToString("") { it.optString("text") }.orEmpty())
        if (name.isEmpty()) return null
        val avatar = (header.path("foregroundThumbnail") ?: header.path("thumbnail"))
            ?.path("musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")?.objects()?.lastOrNull()?.optString("url")?.let(::large)
        val sections = root.path("contents", "singleColumnBrowseResultsRenderer")?.optJSONArray("tabs")?.optJSONObject(0)
            ?.path("tabRenderer", "content", "sectionListRenderer")?.optJSONArray("contents")?.objects().orEmpty()
        val shelf = sections.firstNotNullOfOrNull { it.optJSONObject("musicShelfRenderer") }
        val songs = shelf?.optJSONArray("contents")?.objects()
            ?.mapNotNull { it.optJSONObject("musicResponsiveListItemRenderer") }
            ?.mapNotNull { song(it, fallbackArtist = name, fallbackArtistId = browseId) }
            .orEmpty()
        // La liste complète de ses morceaux : le lien du titre « Morceaux phares » (ou « Tout afficher »)
        val songsBrowseId = (shelf?.path("bottomEndpoint", "browseEndpoint")
            ?: shelf?.path("title")?.optJSONArray("runs")?.optJSONObject(0)?.path("navigationEndpoint", "browseEndpoint"))
            ?.optString("browseId")?.takeIf { it.startsWith("VL") }
        // Les carrousels « Albums » et « Singles et EP » : tout ce qui mène à un MPREb_. Le premier, ce sont
        // ses albums (les noms des carrousels changent avec la langue, leur ordre non)
        val cards = sections.mapNotNull { it.optJSONObject("musicCarouselShelfRenderer") }.map { carousel ->
            carousel.optJSONArray("contents")?.objects()?.mapNotNull { it.optJSONObject("musicTwoRowItemRenderer") }.orEmpty()
        }
        fun albumIdOf(card: JSONObject) = card.path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPREb_") }
        val mainAlbumIds = cards.firstOrNull { row -> row.any { albumIdOf(it) != null } }.orEmpty().mapNotNull(::albumIdOf).toSet()
        val albums = cards.flatten().mapNotNull { card ->
            val id = card.path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPREb_") } ?: return@mapNotNull null
            val title = card.path("title")?.optJSONArray("runs")?.objects()?.joinToString("") { it.optString("text") }?.ifEmpty { null } ?: return@mapNotNull null
            val playlistId = card.path("thumbnailOverlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchPlaylistEndpoint")
                ?.optString("playlistId")?.ifEmpty { null }
            MusicCollection(
                url = collectionUrl(playlistId, id),
                title = title,
                artist = name,
                thumbnail = card.path("thumbnailRenderer", "musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")?.objects()?.lastOrNull()?.optString("url")?.let(::large),
                albumId = id,
                artistId = browseId,
            )
        }.distinctBy { it.albumId }
        return YTMusic.ArtistPage(browseId, name, avatar, songs, albums, mainAlbumIds, songsBrowseId)
    }

    // ---------------------------------------------------------------- outils

    /** L'adresse d'un album : sa playlist (OLAK5uy_…) si on l'a, sinon sa page YouTube Music. */
    private fun collectionUrl(playlistId: String?, browseId: String) =
        playlistId?.let { "https://www.youtube.com/playlist?list=$it" } ?: "https://music.youtube.com/browse/$browseId"

    private fun columns(item: JSONObject): List<List<JSONObject>> =
        item.optJSONArray("flexColumns")?.objects()?.map { it.path("musicResponsiveListItemFlexColumnRenderer", "text")?.optJSONArray("runs")?.objects().orEmpty() }.orEmpty()

    /** Les morceaux de texte entre les « • ». */
    private fun segments(runs: List<JSONObject>): List<String> =
        runs.joinToString("") { it.optString("text") }.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

    private fun thumbnail(item: JSONObject): String? =
        item.path("thumbnail", "musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")?.objects()?.lastOrNull()?.optString("url")?.ifEmpty { null }?.let(::large)

    /** Les images de YouTube Music arrivent en 60 px : la même en 544 px (carrée). */
    internal fun large(url: String): String = if (SIZE.containsMatchIn(url)) url.replace(SIZE, "=w544-h544") else url

    /** « 3:45 » → 225, « 1:02:03 » → 3723. */
    internal fun seconds(text: String): Long = text.split(':').fold(0L) { total, part -> total * 60 + (part.toLongOrNull() ?: 0L) }

    private fun JSONObject.browseId(): String? = path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.ifEmpty { null }

    /** L'onglet « Paroles » de la page de lecture (`next`) : son identifiant `MPLYt…`, s'il y en a. */
    fun lyricsBrowseId(next: JSONObject): String? = findString(next, "browseId") { it.startsWith("MPLYt") }

    /**
     * Les paroles synchronisées (réponse du client Android) : `timedLyricsData`, une ligne et son début
     * en ms. Les « ♪ » (passages sans voix) deviennent des lignes vides, comme dans les fichiers LRC.
     */
    fun timedLyrics(root: JSONObject): List<LyricLine> {
        val lines = findArray(root, "timedLyricsData") ?: return emptyList()
        return lines.objects().mapNotNull { o ->
            val start = o.optJSONObject("cueRange")?.optString("startTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null
            val text = o.optString("lyricLine").trim()
            LyricLine(start, if (text == "♪") "" else text)
        }.sortedBy { it.timeMs }
    }

    /** Le texte seul (réponse du client web) : la description du `musicDescriptionShelfRenderer`. */
    fun plainLyrics(root: JSONObject): String? {
        val shelf = findObject(root, "musicDescriptionShelfRenderer") ?: return null
        return shelf.optJSONObject("description")?.optJSONArray("runs")?.objects()
            ?.joinToString("") { it.optString("text") }?.trim()?.ifEmpty { null }
    }

    private fun findString(o: Any?, key: String, accept: (String) -> Boolean): String? = when (o) {
        is JSONObject -> o.optString(key).takeIf { o.opt(key) is String && accept(it) }
            ?: o.keys().asSequence().firstNotNullOfOrNull { findString(o.opt(it), key, accept) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findString(o.opt(it), key, accept) }
        else -> null
    }

    private fun findArray(o: Any?, key: String): JSONArray? = when (o) {
        is JSONObject -> o.optJSONArray(key) ?: o.keys().asSequence().firstNotNullOfOrNull { findArray(o.opt(it), key) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findArray(o.opt(it), key) }
        else -> null
    }

    private fun findObject(o: Any?, key: String): JSONObject? = when (o) {
        is JSONObject -> o.optJSONObject(key) ?: o.keys().asSequence().firstNotNullOfOrNull { findObject(o.opt(it), key) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findObject(o.opt(it), key) }
        else -> null
    }

    private fun JSONObject.path(vararg keys: String): JSONObject? {
        var o: JSONObject? = this
        for (k in keys) o = o?.optJSONObject(k)
        return o
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
}
