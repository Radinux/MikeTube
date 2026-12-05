package app.mikeneko.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 3.11.6 : avec MikeTune et MikeTube publiées au même endroit, chaque appli ne prend que ses releases. */
class AppUpdatesTest {
    private fun release(tag: String, vararg apks: String, draft: Boolean = false, pre: Boolean = false) = JSONObject()
        .put("tag_name", tag)
        .put("draft", draft)
        .put("prerelease", pre)
        .put("body", "notes")
        .put("html_url", "https://example.invalid/$tag")
        .put("assets", JSONArray().apply { apks.forEach { put(JSONObject().put("name", it).put("browser_download_url", "https://example.invalid/$it")) } })

    @Test fun oldReleaseIsTaken() {
        val r = AppUpdates.releaseFrom(release("v3.11.5", "Mikeneko-3.11.5.apk"))!!
        assertEquals("3.11.5", r.version)
        assertEquals("https://example.invalid/Mikeneko-3.11.5.apk", r.apkUrl)
    }

    @Test fun tuneReleaseIsTaken() {
        assertEquals("4.0.1", AppUpdates.releaseFrom(release("tune-v4.0.1", "MikeTune-4.0.1.apk"))!!.version)
    }

    @Test fun tubeReleaseIsIgnored() {
        assertNull(AppUpdates.releaseFrom(release("tube-v4.0.3", "MikeTube-4.0.3.apk")))
    }

    @Test fun foreignApkInOwnTagIsIgnored() {
        assertNull(AppUpdates.releaseFrom(release("v4.0.0", "MikeTube-4.0.0.apk")))
    }

    @Test fun ownApkIsPickedAmongOthers() {
        val r = AppUpdates.releaseFrom(release("tune-v4.0.0", "MikeTube-4.0.0.apk", "MikeTune-4.0.0.apk"))!!
        assertEquals("https://example.invalid/MikeTune-4.0.0.apk", r.apkUrl)
    }

    @Test fun draftsAndPrereleasesAreIgnored() {
        assertNull(AppUpdates.releaseFrom(release("tune-v4.1.0", "MikeTune-4.1.0.apk", draft = true)))
        assertNull(AppUpdates.releaseFrom(release("tune-v4.1.0", "MikeTune-4.1.0.apk", pre = true)))
    }
}
