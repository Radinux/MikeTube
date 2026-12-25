package app.mikeneko.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 4.0.0 : chaque appli lit les releases de son propre dépôt, et n'y prend que son APK. */
class AppUpdatesTest {
    private fun release(tag: String, vararg apks: String, draft: Boolean = false, pre: Boolean = false) = JSONObject()
        .put("tag_name", tag)
        .put("draft", draft)
        .put("prerelease", pre)
        .put("body", "notes")
        .put("html_url", "https://example.invalid/$tag")
        .put("assets", JSONArray().apply { apks.forEach { put(JSONObject().put("name", it).put("browser_download_url", "https://example.invalid/$it")) } })

    @Test fun eachAppHasItsRepository() {
        assertEquals("Radinux/MikeTune", AppUpdates.TUNE.repo)
        assertEquals("Radinux/MikeTube", AppUpdates.TUBE.repo)
    }

    @Test fun tuneReleaseIsTaken() {
        val r = AppUpdates.releaseFrom(release("v4.0.1", "MikeTune-4.0.1.apk"), AppUpdates.TUNE)!!
        assertEquals("4.0.1", r.version)
        assertEquals("https://example.invalid/MikeTune-4.0.1.apk", r.apkUrl)
    }

    @Test fun tubeReleaseIsTaken() {
        assertEquals("4.0.3", AppUpdates.releaseFrom(release("v4.0.3", "MikeTube-4.0.3.apk"), AppUpdates.TUBE)!!.version)
    }

    @Test fun theOtherAppsApkIsNeverTaken() {
        assertNull(AppUpdates.releaseFrom(release("v4.0.0", "MikeTube-4.0.0.apk"), AppUpdates.TUNE))
        assertNull(AppUpdates.releaseFrom(release("v4.0.0", "MikeTune-4.0.0.apk"), AppUpdates.TUBE))
        assertNull(AppUpdates.releaseFrom(release("v3.11.5", "Mikeneko-3.11.5.apk"), AppUpdates.TUNE))
    }

    @Test fun itsOwnApkAmongOthers() {
        val r = AppUpdates.releaseFrom(release("v4.0.0", "MikeTube-4.0.0.apk", "MikeTune-4.0.0.apk"), AppUpdates.TUNE)!!
        assertEquals("https://example.invalid/MikeTune-4.0.0.apk", r.apkUrl)
    }

    @Test fun draftsAndPreReleasesAreSkipped() {
        assertNull(AppUpdates.releaseFrom(release("v4.1.0", "MikeTune-4.1.0.apk", draft = true), AppUpdates.TUNE))
        assertNull(AppUpdates.releaseFrom(release("v4.1.0", "MikeTune-4.1.0.apk", pre = true), AppUpdates.TUNE))
    }

    @Test
    fun picksTheApkForTheProcessor() {
        val json = release("v4.2.0", "MikeTube-4.2.0-armeabi-v7a.apk", "MikeTube-4.2.0.apk")
        assertEquals("https://example.invalid/MikeTube-4.2.0.apk", AppUpdates.releaseFrom(json, AppUpdates.TUBE, only32 = false)!!.apkUrl)
        assertEquals("https://example.invalid/MikeTube-4.2.0-armeabi-v7a.apk", AppUpdates.releaseFrom(json, AppUpdates.TUBE, only32 = true)!!.apkUrl)
        assertNull(AppUpdates.releaseFrom(release("v4.1.1", "MikeTube-4.1.1.apk"), AppUpdates.TUBE, only32 = true))
    }

    /** Le profil de compilation : celui de l'APK pris, et seulement s'il est publié. */
    @Test
    fun takesTheProfileOfItsApk() {
        val json = release("v4.8.0", "MikeTune-4.8.0.apk", "MikeTune-4.8.0.dm", "MikeTune-4.8.0_armeabi-v7a.apk", "MikeTune-4.8.0_armeabi-v7a.dm")
        assertEquals("https://example.invalid/MikeTune-4.8.0.dm", AppUpdates.releaseFrom(json, AppUpdates.TUNE, only32 = false)!!.profileUrl)
        assertEquals("https://example.invalid/MikeTune-4.8.0_armeabi-v7a.dm", AppUpdates.releaseFrom(json, AppUpdates.TUNE, only32 = true)!!.profileUrl)
        assertNull(AppUpdates.releaseFrom(release("v4.7.0", "MikeTune-4.7.0.apk"), AppUpdates.TUNE, only32 = false)!!.profileUrl)
    }
}
