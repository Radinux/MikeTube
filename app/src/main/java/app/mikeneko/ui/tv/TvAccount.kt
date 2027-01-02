package app.mikeneko.ui.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.LocalSync
import app.mikeneko.data.YouTubeAccount
import app.mikeneko.ui.components.Loading
import app.mikeneko.data.AccountSync
import app.mikeneko.data.Profile
import app.mikeneko.data.ProfileFrame
import app.mikeneko.data.ProfileStore
import app.mikeneko.data.formatAgo
import app.mikeneko.ui.components.ProfileAvatar
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.shownProfile
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import java.io.File
import java.time.Instant
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import app.mikeneko.ui.theme.Pelage

/**
 * L'onglet Compte de la TV (4.2.0, refait) : l'essentiel. Le profil (connecté, la photo, la bannière et le nom de
 * la chaîne YouTube), puis le compte : déconnecté, le QR code à scanner avec le téléphone ; connecté, la
 * dernière synchro, « Synchroniser » et « Se déconnecter ». Les réglages ont leur rubrique dans la barre.
 */
@Composable
internal fun TvAccount() {
    val context = LocalContext.current
    val state by YouTubeAccount.state.collectAsState()
    val stored by remember { ProfileStore.load(context) }.collectAsState()
    val profile = shownProfile(stored)
    val account = (state as? YouTubeAccount.State.In)?.account
    Row(
        Modifier.fillMaxSize().padding(start = 24.dp, end = Tv.SAFE_H, top = Tv.SAFE_V, bottom = Tv.SAFE_V),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            ProfileCard(profile, account?.handle)
            if (account != null) {
                Spacer(Modifier.height(20.dp))
                SyncActions()
            }
        }
        if (account == null) {
            Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                SignInWithPhone()
            }
        }
    }
}

/** La bannière, la photo dans son cadre, le nom et le pseudo YouTube. */
@Composable
private fun ProfileCard(profile: Profile, handle: String?) {
    val avatar = 92.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Pelage.Coussin).padding(12.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(3.6f).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Pelage.RouxFonce, Pelage.RouxNuit)))) {
                profile.banner?.let { AsyncImage(if (it.startsWith("http")) it else File(it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            ProfileAvatar(
                profile.avatar,
                profile.pseudo,
                ProfileFrame.of(profile.frame),
                avatar,
                Modifier.align(Alignment.BottomStart).offset(x = 10.dp, y = avatar * 0.7f),
            )
        }
        Column(Modifier.padding(start = avatar * 1.3f + 20.dp, top = 10.dp, bottom = 6.dp).heightIn(min = avatar * 0.6f), verticalArrangement = Arrangement.Center) {
            Text(profile.pseudo.ifBlank { stringResource(R.string.app_name) }, color = Pelage.Texte, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(handle ?: stringResource(R.string.tv_not_signed_in), color = Pelage.Gris, fontSize = 14.sp, maxLines = 2)
        }
    }
}

/** Connecté : la dernière synchro, et les deux boutons (« Se déconnecter » demande une confirmation). */
@Composable
private fun SyncActions() {
    val context = LocalContext.current
    val status by AccountSync.status.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val last = AccountSync.lastSync(context)
    Text(
        when (val st = status) {
            AccountSync.Status.Running -> stringResource(R.string.sync_running)
            is AccountSync.Status.Failed -> stringResource(R.string.yt_sync_failed, st.message)
            is AccountSync.Status.Done -> stringResource(R.string.sync_last, formatAgo(Instant.ofEpochMilli(st.at)))
            else -> if (last > 0) stringResource(R.string.sync_last, formatAgo(Instant.ofEpochMilli(last))) else stringResource(R.string.sync_never)
        },
        Modifier.padding(start = 6.dp),
        color = if (status is AccountSync.Status.Failed) Pelage.Rose else Pelage.Gris,
        fontSize = 14.sp,
    )
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TvPill(stringResource(R.string.sync_now), MkIcons.Repeat) { AccountSync.syncNow(context) }
        TvPill(stringResource(if (confirm) R.string.sync_unlink_confirm else R.string.yt_sign_out), MkIcons.Close) {
            if (confirm) YouTubeAccount.signOut(context) else confirm = true
        }
    }
}

/**
 * Le QR code de connexion : la TV attend un téléphone (synchro locale par PIN, en mode compte) tant que
 * l'écran est affiché. Le téléphone le scanne, on se connecte sur lui, et la TV reçoit sa session.
 */
@Composable
private fun SignInWithPhone() {
    val context = LocalContext.current
    val sync by LocalSync.state.collectAsState()
    DisposableEffect(Unit) {
        LocalSync.showPin(context, account = true)
        onDispose { LocalSync.screenClosed(context) }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Pelage.Coussin)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.tv_sign_in_title), color = Pelage.Texte, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
        when (val s = sync) {
            is LocalSync.State.Waiting -> {
                val code = LocalSync.qrCode(s)
                if (code == null) {
                    Text(stringResource(R.string.tv_sign_in_no_network), color = Pelage.Gris, fontSize = 14.sp)
                } else {
                    QrCode(code, Modifier.size(190.dp))
                    Text(stringResource(R.string.tv_sign_in_steps), color = Pelage.Texte, fontSize = 13.sp)
                    Text(stringResource(R.string.tv_sign_in_pin, s.pin), color = Pelage.Gris, fontSize = 12.sp)
                }
            }
            LocalSync.State.Syncing -> {
                Loading(Modifier.size(56.dp))
                Text(stringResource(R.string.yt_signing_in), color = Pelage.Texte, fontSize = 14.sp)
            }
            // Le téléphone est passé mais aucun compte n'est arrivé (ou il n'était pas bon) : un nouveau code
            is LocalSync.State.Done, is LocalSync.State.Failed -> {
                Text(stringResource(R.string.yt_sign_in_failed), color = Pelage.Rose, fontSize = 14.sp)
                TvTextAction(stringResource(R.string.tv_sign_in_retry)) { LocalSync.showPin(context, account = true) }
            }
            LocalSync.State.Idle -> Loading(Modifier.size(56.dp))
        }
    }
}

/** Un bouton-pilule de texte, avec l'effet de focus de la TV (LocalIndication). */
@Composable
private fun TvTextAction(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .clip(shape)
            .background(Pelage.Roux)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(text, color = Pelage.Encre, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

/** Un QR code (ZXing), modules sombres sur fond blanc, avec sa marge. */
@Composable
internal fun QrCode(text: String, modifier: Modifier) {
    val matrix: BitMatrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
    }
    Canvas(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White)) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}
