package app.mikeneko.data

import app.mikeneko.settings.AppLocale
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper

/**
 * Les shorts d'une recherche (4.5.0). YouTube les range à part (`shortsLockupViewModel`), et NewPipe les saute : le fil
 * des Shorts n'avait plus que ceux des chaînes suivies. La chaîne n'est pas écrite : elle arrive avec la lecture.
 */
object ShortsSearch {
    suspend fun search(query: String): List<VideoItem> = YouTubeRepository.youtube {
        val localization = Localization(AppLocale.language())
        val body = JsonWriter.string(
            YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, ContentCountry(AppLocale.region())).value("query", query).done(),
        ).toByteArray(Charsets.UTF_8)
        read(YoutubeParsingHelper.getJsonPostResponse("search", body, localization))
    }

    internal fun read(root: Any?): List<VideoItem> {
        val found = ArrayList<VideoItem>()
        fun walk(node: Any?) {
            when (node) {
                is JsonObject -> for ((key, value) in node) {
                    if (key == "shortsLockupViewModel" && value is JsonObject) item(value)?.let(found::add) else walk(value)
                }
                is JsonArray -> node.forEach(::walk)
            }
        }
        walk(root)
        return found.distinctBy { it.url }
    }

    private fun item(short: JsonObject): VideoItem? {
        val watch = short.getObject("onTap").getObject("innertubeCommand").getObject("reelWatchEndpoint")
        val id = watch.getString("videoId") ?: return null
        val title = short.getObject("overlayMetadata").getObject("primaryText").getString("content") ?: return null
        // L'image en hauteur du short ; sinon la miniature ordinaire
        val image = watch.getObject("thumbnail").getArray("thumbnails").filterIsInstance<JsonObject>().firstOrNull()?.getString("url")
        return VideoItem("https://www.youtube.com/shorts/$id", title, "", image ?: thumbnailFor("https://www.youtube.com/watch?v=$id"), isShort = true)
    }
}
