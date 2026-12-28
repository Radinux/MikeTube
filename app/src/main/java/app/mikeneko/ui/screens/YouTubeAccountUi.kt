package app.mikeneko.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.mikeneko.BuildConfig
import app.mikeneko.R
import app.mikeneko.data.AccountSync
import app.mikeneko.data.LocalSync
import app.mikeneko.data.YouTubeAccount
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.components.AnimatedDialog
import app.mikeneko.ui.components.Capsule
import app.mikeneko.ui.components.Loading
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch

/**
 * Le compte YouTube dans les réglages (4.3.0) : se connecter (après l'avertissement), puis le compte, l'état de
 * la synchro, « Synchroniser » et « Se déconnecter ».
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YouTubeAccountSection() {
    val context = LocalContext.current
    val state by YouTubeAccount.state.collectAsState()
    val status by AccountSync.status.collectAsState()
    var warning by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    /** La TV dont on a lu le QR code (adresse, porte, PIN) : la connexion qui suit est pour elle. */
    var tv by remember { mutableStateOf<Triple<String, Int, String>?>(null) }
    if (warning) AccountWarningDialog(onAccept = { signingIn = true }) { warning = false }
    if (signingIn) YouTubeSignInDialog(forTv = tv) {
        signingIn = false
        tv = null
    }
    Section(stringResource(R.string.yt_account_section)) {
        // Sur la TV elle-même, c'est elle qui affiche le QR code (onglet Compte)
        if (!context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)) {
            ConnectTvRow { scanned ->
                tv = scanned
                warning = true
            }
            Divider()
        }
        when (val s = state) {
            is YouTubeAccount.State.In -> {
                var confirm by remember { mutableStateOf(false) }
                LaunchedEffect(confirm) {
                    if (confirm) {
                        kotlinx.coroutines.delay(3_000)
                        confirm = false
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.account.avatar != null) {
                        AsyncImage(s.account.avatar, null, Modifier.size(40.dp).clip(CircleShape))
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.yt_signed_in, s.account.name), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        s.account.handle?.let { Text(it, color = Pelage.Gris, fontSize = 13.sp) }
                        val last = AccountSync.lastSync(context)
                        Text(
                            when (val st = status) {
                                AccountSync.Status.Running -> stringResource(R.string.sync_running)
                                is AccountSync.Status.Failed -> stringResource(R.string.yt_sync_failed, st.message)
                                is AccountSync.Status.Done -> stringResource(R.string.sync_last, app.mikeneko.data.formatAgo(java.time.Instant.ofEpochMilli(st.at)))
                                AccountSync.Status.Idle ->
                                    if (last > 0) stringResource(R.string.sync_last, app.mikeneko.data.formatAgo(java.time.Instant.ofEpochMilli(last))) else stringResource(R.string.sync_never)
                            },
                            color = if (status is AccountSync.Status.Failed) Pelage.Rose else Pelage.Gris,
                            fontSize = 13.sp,
                        )
                    }
                }
                FlowRow(
                    Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Capsule(stringResource(R.string.sync_now), icon = MkIcons.Repeat) { AccountSync.syncNow(context) }
                    Capsule(stringResource(if (confirm) R.string.sync_unlink_confirm else R.string.yt_sign_out), selected = confirm, icon = MkIcons.Close) {
                        if (confirm) YouTubeAccount.signOut(context) else confirm = true
                    }
                }
                if (BuildConfig.MUSIC) {
                    val paused by AppSettings.historyPaused.collectAsState()
                    SwitchRow(MkIcons.Clock, stringResource(R.string.yt_listens), stringResource(R.string.yt_listens_text), !paused) { AppSettings.setHistoryPaused(!it) }
                }
                Text(stringResource(R.string.yt_account_note), Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), color = Pelage.Gris, fontSize = 12.sp)
            }
            YouTubeAccount.State.Out -> {
                ActionRow(
                    MkIcons.Person,
                    stringResource(R.string.yt_sign_in),
                    stringResource(if (BuildConfig.MUSIC) R.string.yt_sign_in_text_tune else R.string.yt_sign_in_text_tube),
                    Pelage.Texte,
                ) { warning = true }
            }
        }
    }
}

/**
 * « Connecter une TV » (4.2.0) : le lecteur de codes de Google Play lit le QR code de MikeTube sur la TV, puis on
 * se connecte ici, au clavier du téléphone ; la TV reçoit sa propre session (pas celle du téléphone : deux appareils
 * sur les mêmes cookies finiraient par se déconnecter l'un l'autre).
 */
@Composable
private fun ConnectTvRow(onScanned: (Triple<String, Int, String>) -> Unit) {
    val context = LocalContext.current
    ActionRow(MkIcons.Cast, stringResource(R.string.tv_connect), stringResource(R.string.tv_connect_text), Pelage.Texte) {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { code ->
                val target = LocalSync.parseQrCode(code.rawValue.orEmpty())
                if (target != null) onScanned(target)
                else Toast.makeText(context, context.getString(R.string.tv_qr_invalid), Toast.LENGTH_LONG).show()
            }
            .addOnFailureListener { Toast.makeText(context, context.getString(R.string.tv_scan_failed), Toast.LENGTH_LONG).show() }
    }
}

/** L'avertissement avant de se connecter : YouTube n'aime pas les applis non officielles. */
@Composable
private fun AccountWarningDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    AnimatedDialog(onDismissRequest = onDismiss) { close ->
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Pelage.Coussin).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.yt_warning_title), Modifier.semantics { heading() }, color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.yt_warning_text), color = Pelage.Rose, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.yt_warning_details), color = Pelage.Texte, fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
            Button(onClick = { close { onDismiss(); onAccept() } }, colors = ButtonDefaults.buttonColors(containerColor = Pelage.Roux, contentColor = Pelage.Encre)) {
                Text(stringResource(R.string.yt_warning_accept), fontWeight = FontWeight.ExtraBold)
            }
            TextButton(onClick = { close() }) {
                Text(stringResource(R.string.cancel), color = Pelage.Texte, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * La page de connexion de YouTube dans une WebView. Dès qu'elle revient sur YouTube avec un compte (cookie
 * `SAPISID`), ses cookies passent à [YouTubeAccount] puis sont effacés de la WebView. [forTv] : ils partent à la
 * TV de ce QR code (par la synchro locale, chiffrée) et le téléphone ne les garde pas.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeSignInDialog(forTv: Triple<String, Int, String>? = null, onDismiss: () -> Unit) {
    val signInUrl = YouTubeAccount.signInUrl(BuildConfig.MUSIC && forTv == null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    AnimatedDialog(onDismissRequest = onDismiss, fullScreen = true) { close ->
        Column(Modifier.fillMaxSize().background(Pelage.Nuit).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { close() }) { Icon(MkIcons.Close, stringResource(R.string.sync_close), tint = Pelage.Texte) }
                Text(stringResource(R.string.yt_sign_in), color = Pelage.Texte, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            }
            Box(Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val cookies = CookieManager.getInstance()
                        cookies.removeAllCookies(null)
                        cookies.setAcceptCookie(true)
                        WebView(ctx).apply {
                            cookies.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // Sans la marque « WebView » (« ; wv »), la page de connexion se comporte comme dans un navigateur
                            settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("Version/\\S+\\s"), "")
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (busy) return
                                    val host = android.net.Uri.parse(url).host.orEmpty()
                                    if (!host.endsWith("youtube.com")) return
                                    val header = cookies.getCookie("https://www.youtube.com").orEmpty()
                                    if (!header.contains("SAPISID=")) return
                                    busy = true
                                    scope.launch {
                                        if (forTv != null) {
                                            val (tvHost, tvPort, tvPin) = forTv
                                            val sent = LocalSync.joinForAccount(context, tvHost, tvPort, tvPin, header)
                                            cookies.removeAllCookies(null)
                                            WebStorage.getInstance().deleteAllData()
                                            Toast.makeText(context, context.getString(if (sent) R.string.tv_connected else R.string.tv_connect_failed), Toast.LENGTH_LONG).show()
                                            close()
                                            return@launch
                                        }
                                        val ok = YouTubeAccount.completeSignIn(context, header)
                                        cookies.removeAllCookies(null)
                                        WebStorage.getInstance().deleteAllData()
                                        if (ok) {
                                            AccountSync.syncNow(context)
                                            close()
                                        } else {
                                            busy = false
                                            Toast.makeText(context, context.getString(R.string.yt_sign_in_failed), Toast.LENGTH_LONG).show()
                                            view.loadUrl(signInUrl)
                                        }
                                    }
                                }
                            }
                            loadUrl(signInUrl)
                        }
                    },
                    onRelease = { it.destroy() },
                )
                if (busy) {
                    Box(Modifier.fillMaxSize().background(Pelage.Nuit.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Loading(Modifier.size(56.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.yt_signing_in), color = Pelage.Texte, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}
