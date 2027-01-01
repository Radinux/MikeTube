package app.mikeneko.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** MikeTube 4.10.0 : l'image jointe à un commentaire (la forme d'une réponse de YouTube de janvier 2027). */
class CommentImagesTest {
    private val answer = """{"items":[
        {"commentThreadRenderer":{"commentViewModel":{"commentViewModel":{"commentId":"avec","commentSurfaceKey":"S1"}}}},
        {"commentThreadRenderer":{"commentViewModel":{"commentViewModel":{"commentId":"sans","commentSurfaceKey":"S2"}}}},
        {"commentViewModel":{"commentId":"reponse","commentSurfaceKey":"S3"}}],
        "mutations":[
        {"payload":{"commentSurfaceEntityPayload":{"key":"S1","imageAttachmentViewModel":{"commentImageAttachmentViewModel":{"width":282,"height":498,
            "image":{"sources":[{"url":"https://i.ytimg.com/c_exp/a.webp","width":282,"height":498}],"imageFormatHint":"IMAGE_FORMAT_ANIMATED_WEBP"}}}}}},
        {"payload":{"commentSurfaceEntityPayload":{"key":"S2"}}},
        {"payload":{"commentSurfaceEntityPayload":{"key":"S3","imageAttachmentViewModel":{"commentImageAttachmentViewModel":{
            "image":{"sources":[{"url":"//i.ytimg.com/petit.webp","width":100,"height":50},{"url":"//i.ytimg.com/grand.webp","width":400,"height":200}]}}}}}}]}"""

    @Test fun eachCommentGetsItsOwn() {
        val found = CommentImages.find(JSONObject(answer))
        assertEquals(CommentImage("https://i.ytimg.com/c_exp/a.webp", 282, 498), found["avec"])
        assertEquals(CommentImage("https://i.ytimg.com/grand.webp", 400, 200), found["reponse"]) // la plus grande, sans dimensions à part
        assertEquals(2, found.size)
    }

    @Test fun onlyCommentPagesAreRead() {
        CommentImages.clear()
        CommentImages.read("https://www.youtube.com/youtubei/v1/player", answer)
        assertNull(CommentImages.of("avec"))
        CommentImages.read("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", answer)
        assertEquals(2f, CommentImages.of("reponse")!!.ratio, 0.001f)
        CommentImages.clear()
    }
}
