package app.mikeneko.data

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

/** 4.17.0 : YouTube bloque le réseau un moment (« Sign in to confirm you're not a bot »). */
class YouTubeRestTest {
    @Test fun onlyTheBlockCounts() {
        assertTrue(YouTubeRest.refused(SignInConfirmNotBotException("LOGIN_REQUIRED")))
        assertTrue(YouTubeRest.refused(IllegalStateException(ReCaptchaException("429", "https://www.youtube.com"))))
        assertTrue(YouTubeRest.refused(YouTubeBusy("bloqué")))
        assertFalse(YouTubeRest.refused(ContentNotAvailableException("privée")))
        assertFalse(YouTubeRest.refused(IOException("pas de réseau")))
    }

    @Test fun itRestsThenStartsAgain() {
        YouTubeRest.begin(now = 1_000)
        assertTrue(YouTubeRest.active(now = 1_000 + YouTubeRest.REST_MS - 1))
        assertFalse(YouTubeRest.active(now = 1_000 + YouTubeRest.REST_MS))
        YouTubeRest.begin(now = 1_000)
        YouTubeRest.over()
        assertFalse(YouTubeRest.active(now = 1_001))
    }
}
