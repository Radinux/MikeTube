package app.mikeneko.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.NearbyPlay
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Tes autres appareils (4.12.0, [NearbyPlay]), dans « Écouter sur » : ce qu'ils jouent, reprendre ici, ou y envoyer la musique. */
@Composable
fun NearbyDevices() {
    val devices by NearbyPlay.devices.collectAsState()
    if (devices.isEmpty()) return
    val here by PlayerHolder.nowPlaying.collectAsState()
    Text(stringResource(R.string.nearby_title), Modifier.padding(top = 10.dp, start = 6.dp), color = Pelage.Gris, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    devices.forEach { device ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(kindIcon(device), null, tint = if (device.playing) Pelage.RouxClair else Pelage.Texte, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(device.name, color = if (device.playing) Pelage.RouxClair else Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (device.hasSong) listOf(device.title, device.artist).filter { it.isNotBlank() }.joinToString(" · ") else stringResource(R.string.nearby_idle),
                        color = Pelage.Gris, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (device.hasSong) NearbyToggle(device)
            }
            Row(Modifier.padding(start = 26.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                NearbyTake(device)
                if (here?.audioOnly == true) NearbyAction(device, stringResource(R.string.nearby_send)) { NearbyPlay.give(device) }
            }
        }
    }
}

/**
 * Où en est le morceau de l'autre appareil (0..1), en direct (4.12.1). [everyMs] à 0 : à chaque image. À lire au dessin.
 */
@Composable
fun rememberNearbyFraction(device: NearbyPlay.Device, everyMs: Long = 0L, visible: () -> Boolean = { true }): FloatState {
    val fraction = remember(device.id) { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(device)
    fun read() {
        fraction.floatValue = if (latest.durationMs > 0) (latest.positionNow().toFloat() / latest.durationMs).coerceIn(0f, 1f) else 0f
    }
    LaunchedEffect(device.id, device.playing, device.track, if (device.playing) 0L else device.positionMs) {
        snapshotFlow { visible() }.collectLatest { shown ->
            read()
            while (shown && device.playing) {
                if (everyMs > 0) delay(everyMs) else withFrameNanos { }
                read()
            }
        }
    }
    return fraction
}

fun kindIcon(device: NearbyPlay.Device) = when (device.kind) {
    "phone" -> MkIcons.Phone
    "tv" -> MkIcons.Cast
    else -> MkIcons.Devices
}

@Composable
private fun NearbyToggle(device: NearbyPlay.Device) = NeuButton(
    if (device.playing) MkIcons.Pause else MkIcons.Play,
    stringResource(if (device.playing) R.string.pause else R.string.play),
    size = 44.dp, content = Pelage.Texte, bare = true,
) { if (device.playing) NearbyPlay.pause(device) else NearbyPlay.play(device) }

@Composable
fun NearbyTake(device: NearbyPlay.Device) {
    if (device.track != null) NearbyAction(device, stringResource(R.string.nearby_take)) { NearbyPlay.take(device) }
}

@Composable
private fun NearbyAction(device: NearbyPlay.Device, label: String, onClick: () -> Unit) {
    val passing by NearbyPlay.passing.collectAsState()
    TextButton(onClick = onClick, enabled = passing == null) {
        if (passing == device.id) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Pelage.Roux)
        else Text(label, color = Pelage.RouxClair, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    }
}
