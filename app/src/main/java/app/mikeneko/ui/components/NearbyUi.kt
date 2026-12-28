package app.mikeneko.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.NearbyPlay
import app.mikeneko.data.formatClock
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Tes autres appareils (4.12.0, [NearbyPlay]), dans « Écouter sur » : en toucher un y fait jouer la musique (4.12.2). */
@Composable
fun NearbyDevices(onDone: () -> Unit) {
    val devices by NearbyPlay.devices.collectAsState()
    if (devices.isEmpty()) return
    val current by NearbyPlay.elsewhere.collectAsState()
    val passing by NearbyPlay.passing.collectAsState()
    Text(stringResource(R.string.nearby_title), Modifier.padding(top = 10.dp, start = 6.dp), color = Pelage.Gris, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    devices.forEach { device ->
        DeviceRow(
            kindIcon(device), device.name,
            if (device.hasSong) listOf(device.title, device.artist).filter { it.isNotBlank() }.joinToString(" · ") else stringResource(R.string.nearby_idle),
            active = current?.id == device.id, busy = passing == device.id && current?.id != device.id,
        ) { if (passing == null && NearbyPlay.playOn(device)) onDone() }
    }
}

/** « 1:02 / 3:45 », en direct ; vide si la durée est inconnue. */
@Composable
fun nearbyClock(device: NearbyPlay.Device): String {
    if (device.durationMs <= 0) return ""
    val fraction = rememberNearbyFraction(device, everyMs = 250)
    val seconds by remember(device.id, device.durationMs) { derivedStateOf { (fraction.floatValue * device.durationMs / 1000).toLong() } }
    return formatClock(seconds * 1000) + " / " + formatClock(device.durationMs)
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
