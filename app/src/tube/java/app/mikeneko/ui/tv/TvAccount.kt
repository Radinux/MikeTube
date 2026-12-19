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
import app.mikeneko.ui.screens.AccountContent
import app.mikeneko.ui.screens.SettingsTab
import app.mikeneko.ui.screens.YouTubeAccountSection
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import app.mikeneko.ui.theme.Pelage

/**
 * L'onglet Compte de la TV (4.2.0) : à gauche le compte YouTube (déconnecté : le QR code à scanner avec le
 * téléphone), à droite le profil et les réglages comme sur le téléphone.
 */
@Composable
internal fun TvAccount(onOpenSettings: (SettingsTab) -> Unit) {
    val state by YouTubeAccount.state.collectAsState()
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .width(340.dp)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V),
        ) {
            when (state) {
                YouTubeAccount.State.Out -> SignInWithPhone()
                is YouTubeAccount.State.In -> YouTubeAccountSection()
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) { AccountContent(onOpenSettings) }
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
private fun QrCode(text: String, modifier: Modifier) {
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
