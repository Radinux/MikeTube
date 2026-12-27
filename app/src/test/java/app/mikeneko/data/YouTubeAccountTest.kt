package app.mikeneko.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le compte YouTube (4.3.0) : la signature des appels, la lecture des pages et la synchro en trois. */
class YouTubeAccountTest {
    private fun resource(name: String) = JSONObject(javaClass.getResource("/youtube/$name")!!.readText())

    @Test fun theAuthorizationIsTheSapisidHashOfTheSite() {
        assertEquals(
            "SAPISIDHASH 1700000000_7ca2e35ad414a2523894c05d308ec3511ec799f1",
            YouTubeAccount.authorization("abcDEF/xyz", "https://www.youtube.com", 1_700_000_000),
        )
    }

    @Test fun cookiesAreReadFromTheHeader() {
        val jar = YouTubeAccount.parseCookies("YSC=a; SAPISID=abc/def; __Secure-3PAPISID=x; PREF=f6=40000000&tz=Europe.Paris")
        assertEquals("abc/def", YouTubeAccount.sapisid(jar))
        assertEquals("f6=40000000&tz=Europe.Paris", jar["PREF"])
        assertEquals("x", YouTubeAccount.sapisid(YouTubeAccount.parseCookies("__Secure-3PAPISID=x")))
        assertNull(YouTubeAccount.sapisid(YouTubeAccount.parseCookies("YSC=a; VISITOR_INFO1_LIVE=b")))
    }

    @Test fun aPlaylistPageInTheLockupFormatGivesItsVideosAndItsNextPage() {
        val root = resource("playlist_lockups.json")
        val videos = AccountParser.videos(root)
        assertEquals(listOf("fOT0BUpITw8", "NFvDHYMzj9U", "8c7KOGxeY3w"), videos.map { videoIdOf(it.url) })
        val first = videos.first()
        assertEquals("BELLAKEO (Video Oficial) - Peso Pluma, Anitta", first.title)
        assertEquals("Peso Pluma", first.channel)
        assertEquals("UCzrM_068Odho89mTRrrxqbA", first.channelId)
        assertEquals(235L, first.durationSec)
        // La suite de la liste (pas celle des étagères plus bas)
        assertTrue(AccountParser.continuation(root)!!.startsWith("4qmFsgKBARIkVkxQTEZncXVMbkw1OW"))
    }

    @Test fun theOldRenderersAreReadToo() {
        val root = JSONObject(
            """{"contents":[{"playlistVideoRenderer":{"videoId":"abcdefghijk","title":{"runs":[{"text":"Une vidéo"}]},
            "shortBylineText":{"runs":[{"text":"Une chaîne","navigationEndpoint":{"browseEndpoint":{"browseId":"UC1234567890123456789012"}}}]},
            "lengthSeconds":"125"}},
            {"channelRenderer":{"channelId":"UCabcdefghijabcdefghij12","title":{"simpleText":"Chaîne suivie"},"thumbnail":{"thumbnails":[{"url":"//yt3.ggpht.com/a=s88"}]}}},
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"SUITE"}}}}]}""",
        )
        val video = AccountParser.videos(root).single()
        assertEquals("Une vidéo", video.title)
        assertEquals("Une chaîne", video.channel)
        assertEquals(125L, video.durationSec)
        val channel = AccountParser.channels(root).single()
        assertEquals("UCabcdefghijabcdefghij12", channel.channelId)
        assertEquals("Chaîne suivie", channel.name)
        assertEquals("https://yt3.ggpht.com/a=s88", channel.avatar)
        assertEquals("SUITE", AccountParser.continuation(root))
    }

    @Test fun theAccountAndItsPlaylistsAreRead() {
        val menu = JSONObject(
            """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{
            "accountName":{"simpleText":"Mike Neko"},"channelHandle":{"simpleText":"@mikeneko"},
            "accountPhoto":{"thumbnails":[{"url":"https://yt3.ggpht.com/small"},{"url":"https://yt3.ggpht.com/big"}]}}}}}}}]}""",
        )
        assertEquals(YouTubeAccount.Account("Mike Neko", "@mikeneko", "https://yt3.ggpht.com/big"), AccountParser.account(menu))
        assertNull(AccountParser.account(JSONObject("""{"actions":[]}""")))
        val save = JSONObject(
            """{"contents":[{"addToPlaylistRenderer":{"playlists":[
            {"playlistAddToOptionRenderer":{"playlistId":"WL","title":{"simpleText":"À regarder plus tard"}}},
            {"playlistAddToOptionRenderer":{"playlistId":"PLaaa","title":{"simpleText":"Chill"}}},
            {"playlistAddToOptionRenderer":{"playlistId":"PLbbb","title":{"runs":[{"text":"Route"}]}}}]}}]}""",
        )
        assertEquals(mapOf("PLaaa" to "Chill", "PLbbb" to "Route"), AccountParser.ownPlaylists(save))
    }

    @Test fun aSavedAlbumCardGivesTheAlbumAndItsPlaylist() {
        val card = resource("music_two_row.json").getJSONArray("items").getJSONObject(0).getJSONObject("musicTwoRowItemRenderer")
        val album = MusicAccountParser.album(card)!!
        assertEquals("MPREb_19dUCLnLzTN", album.albumId)
        assertEquals("Digital Heartbeat", album.title)
        assertEquals("https://www.youtube.com/playlist?list=OLAK5uy_n3WnVXi8djI0kjE89p8bRwTNy2kEdKa70", album.url)
    }

    @Test fun theAccountPhotoIsLarge() {
        assertEquals("https://yt3.ggpht.com/ytc/abc=s512-c-k-c0x00ffffff-no-rj", AccountParser.largePhoto("https://yt3.ggpht.com/ytc/abc=s88-c-k-c0x00ffffff-no-rj"))
        assertEquals("https://yt3.ggpht.com/abc=s512", AccountParser.largePhoto("https://yt3.ggpht.com/abc=s108"))
        assertEquals("https://example.com/a.jpg", AccountParser.largePhoto("https://example.com/a.jpg"))
    }

    // ---- la synchro en trois

    @Test fun theFirstSyncJoinsBothSidesWithoutRemovingAnything() {
        val plan = SyncMerge.plan(local = setOf("a", "b"), remote = setOf("b", "c"), base = null)
        assertEquals(setOf("c"), plan.addLocal)
        assertEquals(setOf("a"), plan.addRemote)
        assertTrue(plan.removeLocal.isEmpty() && plan.removeRemote.isEmpty())
    }

    @Test fun whatChangedOnOneSideGoesToTheOther() {
        // Base : a b c d. Ici : c retiré, e ajouté. Sur le compte : d retiré, f ajouté.
        val base = setOf("a", "b", "c", "d", "x1", "x2", "x3", "x4")
        val plan = SyncMerge.plan(local = base - "c" + "e", remote = base - "d" + "f", base = base)
        assertEquals(setOf("f"), plan.addLocal)
        assertEquals(setOf("d"), plan.removeLocal)
        assertEquals(setOf("e"), plan.addRemote)
        assertEquals(setOf("c"), plan.removeRemote)
        val next = SyncMerge.nextBase(base - "c" + "e", base - "d" + "f", base, plan, added = setOf("e"), removed = setOf("c"))
        assertEquals(base - "c" - "d" + "e" + "f", next)
    }

    @Test fun aFailedRemovalIsTriedAgain() {
        val base = setOf("a", "b", "c", "d", "e", "f")
        val local = base - "a"
        val plan = SyncMerge.plan(local, remote = base, base = base)
        assertEquals(setOf("a"), plan.removeRemote)
        val next = SyncMerge.nextBase(local, base, base, plan, added = emptySet(), removed = emptySet())
        assertTrue("a" in next) // toujours dans la base : la prochaine fois, encore à retirer
        assertEquals(setOf("a"), SyncMerge.plan(local, base, next).removeRemote)
    }

    @Test fun anEmptyPageNeverWipesTheLibrary() {
        val base = (1..40).map { "v$it" }.toSet()
        val plan = SyncMerge.plan(local = base, remote = emptySet(), base = base)
        assertTrue(plan.removeLocal.isEmpty())
        assertEquals(base, plan.held)
        assertEquals(base, SyncMerge.nextBase(base, emptySet(), base, plan, emptySet(), emptySet()))
    }

    @Test fun aPushSendsOnlyWhatChangedSinceTheBase() {
        val base = setOf("a", "b", "c", "d")
        val plan = SyncMerge.plan(local = setOf("a", "b", "c", "e"), remote = null, base = base)
        assertEquals(setOf("e"), plan.addRemote)
        assertEquals(setOf("d"), plan.removeRemote)
        assertTrue(plan.addLocal.isEmpty() && plan.removeLocal.isEmpty())
        assertEquals(setOf("a", "b", "c", "e"), SyncMerge.nextBase(setOf("a", "b", "c", "e"), null, base, plan, setOf("e"), setOf("d")))
        // Jamais synchronisée : rien ne part avant la première synchro complète
        assertTrue(SyncMerge.plan(setOf("a"), null, null).addRemote.isEmpty())
    }
}
