package app.mikeneko.data

import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

/** YouTube ne donne plus de flux à ce réseau pour un moment ; [message] est fait pour être affiché. */
class YouTubeBusy(message: String, cause: Throwable? = null) : ExtractionException(message, cause)

/**
 * Trop de morceaux demandés depuis ce réseau : YouTube répond « LOGIN_REQUIRED, Sign in to confirm you're not a bot »
 * pendant un moment (4.17.0, MikeTube 4.10.0). Ce n'est pas le compte : la lecture ne s'en sert pas. On ne contourne
 * pas, on se calme : pendant [REST_MS], plus rien n'est demandé d'avance ni en fond (le morceau suivant, les
 * téléchargements, les albums…), ce qui ferait durer le blocage. Ce que tu lances toi-même est toujours demandé, et
 * s'il passe, le repos est fini.
 */
object YouTubeRest {
    const val REST_MS = 30 * 60_000L

    /** La fin du repos (heure du téléphone). */
    @Volatile var until = 0L
        private set

    fun active(now: Long = System.currentTimeMillis()): Boolean = now < until

    fun begin(now: Long = System.currentTimeMillis()) { until = now + REST_MS }

    fun over() { until = 0L }

    /** Cette erreur est-elle ce refus-là (et pas une vidéo privée, supprimée, pas de réseau…) ? */
    fun refused(error: Throwable): Boolean =
        generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(8)
            .any { it is YouTubeBusy || it is SignInConfirmNotBotException || it is ReCaptchaException }
}
