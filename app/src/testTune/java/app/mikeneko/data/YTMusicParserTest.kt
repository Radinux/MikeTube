package app.mikeneko.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La lecture des réponses de YouTube Music (4.0.0), sur des lignes de la même forme que les vraies
 * (`musicResponsiveListItemRenderer`), et le nettoyage des noms d'artiste.
 */
class YTMusicParserTest {
    private fun run(text: String, browseId: String? = null) = JSONObject().put("text", text).apply {
        if (browseId != null) put("navigationEndpoint", JSONObject().put("browseEndpoint", JSONObject().put("browseId", browseId)))
    }

    private fun column(vararg runs: JSONObject) = JSONObject().put(
        "musicResponsiveListItemFlexColumnRenderer",
        JSONObject().put("text", JSONObject().put("runs", org.json.JSONArray(runs.toList()))),
    )

    private fun songRow(videoId: String, title: String, type: String, vararg details: JSONObject) = JSONObject()
        .put(
            "flexColumns",
            org.json.JSONArray(
                listOf(
                    column(
                        JSONObject().put("text", title).put(
                            "navigationEndpoint",
                            JSONObject().put(
                                "watchEndpoint",
                                JSONObject().put("videoId", videoId).put(
                                    "watchEndpointMusicSupportedConfigs",
                                    JSONObject().put("watchEndpointMusicConfig", JSONObject().put("musicVideoType", type)),
                                ),
                            ),
                        ),
                    ),
                    column(*details),
                ),
            ),
        )
        .put(
            "thumbnail",
            JSONObject().put(
                "musicThumbnailRenderer",
                JSONObject().put("thumbnail", JSONObject().put("thumbnails", org.json.JSONArray(listOf(JSONObject().put("url", "https://lh3.example/a=w60-h60-l90-rj"))))),
            ),
        )

    @Test fun songKeepsArtistAlbumAndIds() {
        val row = songRow(
            "4D7u5KF7SP8", "Get Lucky", YTMusic.ATV,
            run("Daft Punk", "UCRr1xG_2WIDs18a6cIiCxeA"), run(", "), run("Pharrell Williams", "UCJw8VyO6e3v6S0327AsgwcQ"),
            run(" • "), run("Random Access Memories", "MPREb_K8qWMWVqXGi"), run(" • "), run("6:10"),
        )
        val song = YTMusicParser.song(row)!!
        assertEquals("https://www.youtube.com/watch?v=4D7u5KF7SP8", song.url)
        assertEquals("Get Lucky", song.title)
        assertEquals("Daft Punk, Pharrell Williams", song.channel)
        assertEquals("Random Access Memories", song.album)
        assertEquals("UCRr1xG_2WIDs18a6cIiCxeA", song.artistId)
        assertEquals("MPREb_K8qWMWVqXGi", song.albumId)
        assertEquals(YTMusic.ATV, song.musicType)
        assertEquals(370L, song.durationSec)
        assertEquals("https://lh3.example/a=w544-h544-l90-rj", song.thumbnail)
    }

    @Test fun topicAndVevoNeverReachTheTitleOfAnArtist() {
        val row = songRow("aaaaaaaaaaa", "Song", "MUSIC_VIDEO_TYPE_OMV", run("Some Artist - Topic", "UCaaaaaaaaaaaaaaaaaaaaaa"), run(" • "), run("3:01"))
        assertEquals("Some Artist", YTMusicParser.song(row)!!.channel)
        assertEquals("Some Artist", cleanArtist("Some Artist - Topic"))
        assertEquals("Some Artist", cleanArtist("Some Artist – Topic"))
        assertEquals("Taylor Swift", cleanArtist("TaylorSwiftVEVO"))
        assertEquals("Muse", cleanArtist("Muse VEVO"))
        assertEquals("VEVO", cleanArtist("VEVO"))
    }

    @Test fun durations() {
        assertEquals(225L, YTMusicParser.seconds("3:45"))
        assertEquals(3723L, YTMusicParser.seconds("1:02:03"))
    }

    /** La recherche sans filtre (4.4.4) : chaque résultat dans son `itemSectionRenderer`, la carte du haut laissée. */
    @Test fun unfilteredSearchReadsEachSectionAndDropsTheTypeLabel() {
        fun section(row: JSONObject) = JSONObject().put("itemSectionRenderer", JSONObject().put("contents", org.json.JSONArray(listOf(JSONObject().put("musicResponsiveListItemRenderer", row)))))
        val video = songRow("aaaaaaaaaaa", "Song (Nightcore)", "MUSIC_VIDEO_TYPE_UGC", run("Video"), run(" • "), run("Uploader", "UCup"), run(" • "), run("1.3M views"))
        val song = songRow("bbbbbbbbbbb", "Song", YTMusic.ATV, run("Song"), run(" • "), run("Artist", "UCart"))
        val sections = org.json.JSONArray(
            listOf(
                JSONObject().put("itemSectionRenderer", JSONObject().put("contents", org.json.JSONArray(listOf(JSONObject().put("messageRenderer", JSONObject()))))),
                JSONObject().put("musicCardShelfRenderer", JSONObject().put("contents", org.json.JSONArray(listOf(JSONObject().put("musicResponsiveListItemRenderer", video))))),
                section(video),
                section(song),
            ),
        )
        val root = JSONObject().put(
            "contents",
            JSONObject().put(
                "tabbedSearchResultsRenderer",
                JSONObject().put("tabs", org.json.JSONArray(listOf(JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject().put("sectionListRenderer", JSONObject().put("contents", sections))))))),
            ),
        )
        val tracks = YTMusicParser.searchItems(root).mapNotNull { YTMusicParser.song(it, typeLabel = true) }
        assertEquals(listOf("Uploader", "Artist"), tracks.map { it.channel })
        assertEquals(listOf("UCup", "UCart"), tracks.map { it.artistId })
        assertEquals(listOf("Song", "Song (Nightcore)"), YTMusicParser.officialFirst(tracks).map { it.title })
    }

    @Test fun rowWithoutVideoIsSkipped() = assertNull(YTMusicParser.song(JSONObject().put("flexColumns", org.json.JSONArray())))

    // ---- la validation stricte de l'import

    @Test fun artistSimilarityIgnoresTopicVevoOfficialAndThe() {
        assertEquals(1.0, PlaylistImport.artistSimilarity("Daft Punk", "Daft Punk, Pharrell Williams & Nile Rodgers"), 0.001)
        assertEquals(1.0, PlaylistImport.artistSimilarity("The Weeknd", "Weeknd - Topic"), 0.001)
        assertEquals(1.0, PlaylistImport.artistSimilarity("Muse", "MuseVEVO"), 0.001)
        assertEquals(1.0, PlaylistImport.artistSimilarity("Beyoncé", "Beyonce Official"), 0.001)
        assertTrue(PlaylistImport.artistSimilarity("Calvin Harris", "Calvin Haris") >= 0.8)
        assertTrue(PlaylistImport.artistSimilarity("Jaden Bojsen", "Calvin Harris") < 0.8)
    }

    @Test fun durationMustBeWithinFourSeconds() {
        val wanted = PlaylistImport.Item(PlaylistImport.Kind.Song, "Get Lucky", "Daft Punk", "p", durationSec = 369)
        val ok = VideoItem("u", "Get Lucky", "Daft Punk", null, durationSec = 370)
        val edit = ok.copy(durationSec = 249)
        assertTrue(PlaylistImport.accepts(wanted, ok))
        assertFalse(PlaylistImport.accepts(wanted, edit))
        assertFalse(PlaylistImport.accepts(wanted, ok.copy(channel = "Los del Fuego")))
    }

    // ---- les pochettes (4.0.0)

    @Test fun googleImagesBecomeSquare544() {
        assertEquals("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", AlbumArt.square("https://lh3.googleusercontent.com/abc=w60-h60-s-l90-rj"))
        assertEquals("https://yt3.googleusercontent.com/abc=w544-h544-l90-rj", AlbumArt.square("https://yt3.googleusercontent.com/abc"))
        assertEquals("https://i.ytimg.com/vi/x/hqdefault.jpg", AlbumArt.square("https://i.ytimg.com/vi/x/hqdefault.jpg"))
    }

    @Test fun artworkKeyIsTheAlbumWhenTheImageIsItsCover() {
        val cover = AlbumArt.of("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj", "MPREb_x", "vid")!!
        assertEquals("album:MPREb_x", cover.key)
        // Une image de clip (16:9) n'est pas la pochette : clé de la vidéo
        assertEquals("video:vid", AlbumArt.of("https://i.ytimg.com/vi/vid/hqdefault.jpg", "MPREb_y", "vid")!!.key)
        assertNull(AlbumArt.of(null, null, "vid"))
    }

    // ---- la page d'artiste sans doublons

    private fun t(id: String, title: String, type: String?, album: String?) =
        VideoItem("https://www.youtube.com/watch?v=$id", title, "A", null, musicType = type, albumId = album, artistId = "UCa")

    @Test fun officialAlbumTrackWinsOverClipAndSingle() {
        val songs = listOf(
            t("clip0000001", "Song (Official Video)", "MUSIC_VIDEO_TYPE_OMV", null),
            t("single00001", "Song (Radio Edit)", YTMusic.ATV, "MPREb_single"),
            t("album000001", "Song", YTMusic.ATV, "MPREb_album"),
            t("other000001", "Other Song", YTMusic.ATV, "MPREb_album"),
        )
        val best = YTMusicParser.bestSongs(songs, "UCa", mainAlbums = setOf("MPREb_album"), discography = setOf("MPREb_album", "MPREb_single"))
        assertEquals(listOf("album000001", "other000001"), best.map { videoIdOf(it.url) })
    }

    @Test fun titleKeyIgnoresFeatAndEdits() {
        assertEquals(YTMusicParser.titleKey("Get Lucky"), YTMusicParser.titleKey("Get Lucky (Radio Edit - feat. Pharrell Williams)"))
        assertEquals(YTMusicParser.titleKey("Get Lucky"), YTMusicParser.titleKey("Get Lucky feat. Pharrell"))
        assertFalse(YTMusicParser.titleKey("Derezzed") == YTMusicParser.titleKey("Derezzed (Remixed by The Glitch Mob)"))
    }

    @Test fun mainAlbumVersionWinsOverCompilationAndReRecordedSingle() {
        val songs = listOf(
            t("compil00001", "The Day We Die", YTMusic.ATV, "MPREb_compilation"),
            t("memento0001", "The Day We Die (The Memento Project Version)", YTMusic.ATV, "MPREb_single"),
            t("album000001", "The Day We Die", YTMusic.ATV, "MPREb_album").copy(durationSec = 287),
        )
        val best = YTMusicParser.bestSongs(songs, "UCa", mainAlbums = setOf("MPREb_album"), discography = setOf("MPREb_album", "MPREb_single"))
        assertEquals(listOf("album000001"), best.map { videoIdOf(it.url) })
    }

    @Test fun readsSyncedLyricsFromTheAndroidClientAndLyricsTabId() {
        val next = JSONObject("""{"tabs":[{"tabRenderer":{"endpoint":{"browseEndpoint":{"browseId":"MPTRt_x"}}}},
            {"tabRenderer":{"endpoint":{"browseEndpoint":{"browseId":"MPLYt_abc-5"}}}}]}""")
        assertEquals("MPLYt_abc-5", YTMusicLyrics.lyricsBrowseId(next))
        val timed = JSONObject("""{"contents":{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{"timedLyricsModel":{"lyricsData":{"timedLyricsData":[
            {"lyricLine":"Second line","cueRange":{"startTimeMilliseconds":"34220"}},
            {"lyricLine":"♪","cueRange":{"startTimeMilliseconds":"0"}},
            {"lyricLine":"Let go","cueRange":{"startTimeMilliseconds":"31700"}}]}}}}}}}}}""")
        assertEquals(listOf(LyricLine(0, ""), LyricLine(31_700, "Let go"), LyricLine(34_220, "Second line")), YTMusicLyrics.timedLyrics(timed))
        val plain = JSONObject("""{"contents":{"sectionListRenderer":{"contents":[{"musicDescriptionShelfRenderer":{"description":{"runs":[{"text":"Let go\nSecond line"}]}}}]}}}""")
        assertEquals("Let go\nSecond line", YTMusicLyrics.plainLyrics(plain))
        assertEquals(null, YTMusicLyrics.lyricsBrowseId(JSONObject("{}")))
    }

    /** 4.6.1 : une page d'album donne les clips ; les morceaux de sa playlist les remplacent. */
    @Test
    fun `album clips become the album's songs`() {
        fun item(id: String, title: String, type: String, sec: Long = 200) =
            VideoItem("https://www.youtube.com/watch?v=$id", title, "A", "pochette", durationSec = sec, album = "Album", albumId = "MPREb_x", musicType = type)
        val page = listOf(item("clip1", "Un", YTMusic.OMV, 240), item("son2", "Deux", YTMusic.ATV), item("clip3", "Trois", YTMusic.OMV), item("clip4", "Quatre", YTMusic.OMV))
        val list = listOf(item("son1", "Un", YTMusic.ATV), item("son2", "Deux", YTMusic.ATV), item("son5", "Cinq", YTMusic.ATV), item("son3", "Trois", YTMusic.ATV))
        val fixed = YTMusicParser.withOfficial(page, list)
        assertEquals(listOf("son1", "son2", "son3", "clip4"), fixed.map { it.url.substringAfter("v=") })
        assertEquals(YTMusic.OMV, fixed[3].musicType) // pas trouvé : le clip se dit clip
        assertEquals(200L, fixed[0].durationSec)
        assertEquals("pochette", fixed[0].thumbnail)
        assertEquals(page, YTMusicParser.withOfficial(page, emptyList()))
    }
}
