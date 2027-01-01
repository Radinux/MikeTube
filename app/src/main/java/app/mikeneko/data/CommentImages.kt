package app.mikeneko.data

import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/** L'image ou le GIF (un WebP animé) joint à un commentaire, et ses dimensions. */
data class CommentImage(val url: String, val width: Int, val height: Int) {
    /** Largeur / hauteur, sans les extrêmes (la place est réservée avant que l'image arrive). */
    val ratio: Float get() = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.4f, 2.5f) else 1f
}

/**
 * Les images jointes aux commentaires (MikeTube 4.10.0). NewPipe ne les lit pas : on les prend au passage dans la réponse
 * de YouTube, comme [LoudnessReader], sans rien demander de plus. Dans la page, l'image est dans l'affichage du
 * commentaire (`commentSurfaceEntityPayload`), relié à son identifiant par `commentSurfaceKey`.
 */
object CommentImages {
    private val images = ConcurrentHashMap<String, CommentImage>()

    fun of(commentId: String): CommentImage? = images[commentId]

    fun clear() = images.clear()

    fun read(url: String, answer: String?) {
        if (answer == null || "/youtubei/v1/next" !in url || ATTACHMENT !in answer) return
        runCatching { images += find(JSONObject(answer)) }
    }

    /** Identifiant du commentaire → son image. */
    internal fun find(root: JSONObject): Map<String, CommentImage> {
        val ids = HashMap<String, String>()
        val bySurface = HashMap<String, CommentImage>()
        walk(root) { name, o ->
            when (name) {
                "commentViewModel" -> {
                    val surface = o.optString("commentSurfaceKey")
                    val id = o.optString("commentId")
                    if (surface.isNotEmpty() && id.isNotEmpty()) ids[surface] = id
                }
                "commentSurfaceEntityPayload" -> image(o)?.let { bySurface[o.optString("key")] = it }
            }
        }
        return bySurface.mapNotNull { (surface, image) -> ids[surface]?.let { it to image } }.toMap()
    }

    private fun image(surface: JSONObject): CommentImage? {
        val attached = surface.optJSONObject("imageAttachmentViewModel")?.optJSONObject(ATTACHMENT) ?: return null
        val sources = attached.optJSONObject("image")?.optJSONArray("sources") ?: return null
        val best = (0 until sources.length()).mapNotNull { sources.optJSONObject(it) }.maxByOrNull { it.optInt("width") } ?: return null
        val url = best.optString("url").let { if (it.startsWith("//")) "https:$it" else it }
        if (!url.startsWith("https://")) return null
        return CommentImage(url, attached.optInt("width", best.optInt("width")), attached.optInt("height", best.optInt("height")))
    }

    private fun walk(value: Any?, found: (String, JSONObject) -> Unit) {
        when (value) {
            is JSONObject -> value.keys().forEach { name ->
                val child = value.opt(name)
                if (child is JSONObject) found(name, child)
                walk(child, found)
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), found)
        }
    }

    private const val ATTACHMENT = "commentImageAttachmentViewModel"
}
