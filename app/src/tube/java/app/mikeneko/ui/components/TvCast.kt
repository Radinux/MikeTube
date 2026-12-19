package app.mikeneko.ui.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.LocalSync
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.glass.Backdrop
import app.mikeneko.ui.glass.LiquidGlass
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Envoyer les vidéos à MikeTube sur la TV (4.2.0), par la synchro locale ([LocalSync.castTo]) : une TV liée
 * choisie ([target]), chaque vidéo ouverte sur le téléphone part sur elle au lieu de se lire ici.
 */
object TvCast {
    /** La TV qui reçoit les vidéos (null : elles se lisent sur ce téléphone). */
    val target = MutableStateFlow<LocalSync.Peer?>(null)

    /** Envoie [url] à la TV choisie ; renvoie false s'il n'y en a pas (la vidéo se lit alors ici). */
    fun sendIfCasting(context: Context, scope: CoroutineScope, url: String, positionMs: Long = 0L): Boolean {
        val tv = target.value ?: return false
        scope.launch {
            val sent = LocalSync.castTo(context, tv, url, positionMs)
            Toast.makeText(
                context,
                if (sent) context.getString(R.string.tv_cast_sent, tv.name) else context.getString(R.string.tv_cast_failed, tv.name),
                Toast.LENGTH_SHORT,
            ).show()
        }
        return true
    }
}

/**
 * Le rond cast à côté de la loupe : visible quand une TV liée est sur le réseau, orange quand les vidéos partent
 * sur elle. Le toucher ouvre le choix : ce téléphone ou une des TV.
 */
@Composable
fun TvCastButton(backdrop: Backdrop, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val peers by LocalSync.peers.collectAsState()
    val links by LocalSync.links.collectAsState()
    val tvs = remember(peers, links) { LocalSync.linkedTvs(peers, links) }
    val target by TvCast.target.collectAsState()
    // La TV choisie suit ce que voit le réseau (nouvelle adresse) ; disparue, on revient sur le téléphone
    LaunchedEffect(tvs) {
        TvCast.target.value?.let { chosen -> TvCast.target.value = tvs.firstOrNull { it.id == chosen.id } }
    }
    if (tvs.isEmpty() && target == null) return
    var menu by remember { mutableStateOf(false) }
    LiquidGlass(
        backdrop,
        modifier.size(SEARCH_CIRCLE),
        cornerRadius = SEARCH_CIRCLE / 2,
        bezel = 16.dp,
        refraction = 16.dp,
        tint = if (target != null) Pelage.Roux.copy(alpha = 0.6f) else Color(0x40100D0B),
        onClick = { menu = true },
    ) {
        Icon(
            MkIcons.Cast,
            stringResource(R.string.tv_cast),
            tint = Color.White,
            modifier = Modifier.align(Alignment.Center).size(SEARCH_CIRCLE * 0.46f),
        )
    }
    if (menu) {
        AnimatedDialog(onDismissRequest = { menu = false }) { close ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Pelage.Coussin).padding(vertical = 14.dp)) {
                Text(
                    stringResource(R.string.tv_cast),
                    Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                    color = Pelage.Texte,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                CastChoice(MkIcons.Phone, stringResource(R.string.tv_cast_this_phone), selected = target == null) {
                    TvCast.target.value = null
                    close()
                }
                tvs.forEach { tv ->
                    CastChoice(MkIcons.Cast, tv.name, selected = target?.id == tv.id) {
                        val switching = target?.id != tv.id
                        TvCast.target.value = tv
                        // Une vidéo en cours ici : elle continue sur la TV, au même endroit
                        val now = PlayerHolder.nowPlaying.value
                        if (switching && now != null && !now.isShort) {
                            val position = PlayerHolder.progress().first
                            TvCast.sendIfCasting(context, scope, now.url, position)
                            PlayerHolder.pause()
                        }
                        close()
                    }
                }
            }
        }
    }
}

@Composable
private fun CastChoice(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) Pelage.Roux else Pelage.Texte, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            label,
            Modifier.weight(1f),
            color = if (selected) Pelage.RouxClair else Pelage.Texte,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            maxLines = 1,
        )
        if (selected) Icon(MkIcons.Check, null, tint = Pelage.Roux, modifier = Modifier.size(22.dp))
    }
}
