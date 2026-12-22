package app.mikeneko.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mikeneko.R
import app.mikeneko.cast.Cast
import app.mikeneko.ui.glass.Backdrop
import app.mikeneko.ui.glass.LiquidGlass
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage

/**
 * Le rond cast à côté de la loupe : visible quand MikeTube est ouvert sur une TV du réseau (ou pendant un cast),
 * orange quand les vidéos partent ailleurs que sur ce téléphone. Il ouvre [CastPicker].
 */
@Composable
fun TvCastButton(backdrop: Backdrop, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        Cast.watchTvs(context, true)
        onDispose { Cast.watchTvs(context, false) }
    }
    val tvs by Cast.tvs.collectAsState()
    val session by Cast.session.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (tvs.isEmpty() && session == null && !open) return
    LiquidGlass(
        backdrop,
        modifier.size(SEARCH_CIRCLE),
        cornerRadius = SEARCH_CIRCLE / 2,
        bezel = 16.dp,
        refraction = 16.dp,
        tint = if (session?.phase == Cast.Phase.Connected) Pelage.Roux.copy(alpha = 0.6f) else Color(0x40100D0B),
        onClick = { open = true },
    ) {
        Icon(
            MkIcons.Cast,
            stringResource(R.string.cast),
            tint = Color.White,
            modifier = Modifier.align(Alignment.Center).size(SEARCH_CIRCLE * 0.46f),
        )
    }
    if (open) CastPicker { open = false }
}
