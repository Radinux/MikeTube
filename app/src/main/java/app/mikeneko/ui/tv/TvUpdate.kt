package app.mikeneko.ui.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mikeneko.R
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.update.AppUpdates
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Sur TV, la mise à jour se fait dès l'ouverture (MikeTune 4.8.0, MikeTube 4.5.0) : une nouvelle version trouvée se
 * télécharge à l'écran puis s'installe tout de suite. Avant, il fallait quitter l'appli (ou passer par les réglages) :
 * sur une TV, on éteint sans la quitter. Retour ou « Plus tard » : comme avant, elle s'installera en quittant.
 */
object TvUpdate {
    /** L'appli vient de s'ouvrir : une mise à jour peut prendre l'écran. */
    private val opening = MutableStateFlow(false)
    private var openedAt = 0L
    private var laterAt = 0L

    /** L'appli arrive à l'écran ; [quiet] : pour une vidéo ou un morceau précis (un lien), qu'on ne fait pas attendre. */
    fun opened(context: Context, quiet: Boolean) {
        openedAt = SystemClock.elapsedRealtime()
        opening.value = !quiet && (laterAt == 0L || openedAt - laterAt > LATER_MS)
        if (opening.value) AppUpdates.checkAtOpening(context) else AppUpdates.checkIfDue(context)
    }

    @Composable
    fun Screen() {
        val open by opening.collectAsState()
        if (!open) return
        val context = LocalContext.current
        val state by AppUpdates.state.collectAsState()
        val playing by PlayerHolder.nowPlaying.collectAsState()
        /** La version montrée (l'état « Installation » ne la dit plus). */
        var version by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(state, playing) {
            val release = when (val s = state) {
                is AppUpdates.State.Downloading -> s.release
                is AppUpdates.State.Ready -> s.release
                is AppUpdates.State.Failed -> {
                    if (version != null) Toast.makeText(context, context.getString(R.string.update_failed, s.message), Toast.LENGTH_LONG).show()
                    opening.value = false
                    return@LaunchedEffect
                }
                is AppUpdates.State.UpToDate -> {
                    opening.value = false
                    return@LaunchedEffect
                }
                else -> null
            }
            when {
                state is AppUpdates.State.Installing -> Unit
                // Quelque chose joue (un téléphone vient d'envoyer une vidéo…) : on ne coupe pas
                playing != null -> opening.value = false
                release == null || version != null -> Unit
                // Trouvée trop tard (réseau lent) : on ne surgit pas au milieu de la navigation
                SystemClock.elapsedRealtime() - openedAt > FOUND_WITHIN_MS -> opening.value = false
                // Déjà essayée sans succès : pas à chaque ouverture
                AppUpdates.tries(context, release.version) >= MAX_TRIES -> opening.value = false
                else -> version = release.version
            }
        }
        version?.let { Page(it, state) }
    }

    @Composable
    private fun Page(version: String, state: AppUpdates.State) {
        val context = LocalContext.current
        val installing = state is AppUpdates.State.Installing
        // Relu au retour des réglages d'Android
        var allowed by remember { mutableStateOf(AppUpdates.canInstall(context)) }
        LifecycleResumeEffect(Unit) {
            allowed = AppUpdates.canInstall(context)
            onPauseOrDispose { }
        }
        LaunchedEffect(state, allowed) {
            if (allowed && state is AppUpdates.State.Ready) {
                AppUpdates.noteTry(context, version)
                AppUpdates.install(context, state.file)
            }
        }
        fun later() {
            laterAt = SystemClock.elapsedRealtime()
            opening.value = false
        }
        // Dans sa propre fenêtre : le focus de l'écran d'en dessous ne vient pas le lui prendre
        Dialog(onDismissRequest = ::later, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(allowed, installing) { runCatching { focus.requestFocus() } }
            Box(Modifier.fillMaxSize().background(Pelage.Nuit), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text(stringResource(R.string.tv_update_title, stringResource(R.string.app_name), version), color = Pelage.Texte, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                    Text(
                        when {
                            installing -> stringResource(R.string.tv_update_closing)
                            !allowed -> stringResource(R.string.tv_update_permission)
                            else -> stringResource(R.string.tv_update_downloading)
                        },
                        color = Pelage.Gris,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        textAlign = TextAlign.Center,
                    )
                    val progress = (state as? AppUpdates.State.Downloading)?.progress ?: 1f
                    Box(Modifier.width(400.dp).height(6.dp).background(Pelage.Coussin, CircleShape)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Pelage.Roux, CircleShape))
                    }
                    if (!installing) {
                        Row(Modifier.focusRequester(focus).focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (!allowed) TvPill(stringResource(R.string.update_allow), MkIcons.Settings) { allowInstalls(context) }
                            TvPill(stringResource(R.string.update_later), MkIcons.Clock, ::later)
                        }
                    }
                }
            }
        }
    }

    private fun allowInstalls(context: Context) {
        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
            .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } }
    }

    private const val FOUND_WITHIN_MS = 15_000L
    private const val LATER_MS = 60 * 60_000L
    private const val MAX_TRIES = 2
}
