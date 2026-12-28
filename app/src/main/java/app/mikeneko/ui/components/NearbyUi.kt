package app.mikeneko.ui.components

import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.NearbyPlay
import app.mikeneko.data.formatClock
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/** L'appareil où sort le son quand ce n'est pas celui-ci (4.13.0) ; null : ici, ou nulle part. */
@Composable
fun soundElsewhere(): NearbyPlay.Device? = NearbyPlay.elsewhere.collectAsState().value?.takeIf { !it.cold }

/** L'appareil qui a le son, en tête de « Écouter sur » (4.13.0), avec son volume s'il se règle. */
@Composable
fun NearbyCurrent() {
    val device = soundElsewhere() ?: return
    Column(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).background(Pelage.Roux.copy(alpha = 0.16f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(device), null, tint = Pelage.RouxClair, modifier = Modifier.size(28.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.nearby_current), color = Pelage.Gris, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(device.name, color = Pelage.RouxClair, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        if (device.volume >= 0f) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(MkIcons.Speaker, stringResource(R.string.cast_volume), tint = Pelage.Texte, modifier = Modifier.size(20.dp))
            Slider(
                value = device.volume,
                onValueChange = NearbyPlay::setVolume,
                modifier = Modifier.padding(start = 8.dp),
                colors = SliderDefaults.colors(thumbColor = Pelage.Roux, activeTrackColor = Pelage.Roux),
            )
        }
    }
}

/** Les touches de volume règlent l'autre appareil (4.14.0) : son niveau, un instant, en haut de l'écran. */
@Composable
fun NearbyVolumePill(modifier: Modifier = Modifier) {
    val device = soundElsewhere()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        NearbyPlay.volumeTouched.collectLatest {
            shown = true
            delay(1_600)
            shown = false
        }
    }
    AnimatedVisibility(shown && device != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.width(250.dp).background(Pelage.Coussin, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MkIcons.Speaker, null, tint = Pelage.RouxClair, modifier = Modifier.size(20.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(device?.name.orEmpty(), color = Pelage.Creme, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                // (la télé ne dit pas son niveau : elle le montre elle-même)
                if (device?.notches != true) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(5.dp).background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth((device?.volume ?: 0f).coerceIn(0f, 1f)).height(5.dp).background(Pelage.Roux, RoundedCornerShape(3.dp)))
                }
            }
        }
    }
}

/** Tes autres appareils, dans « Écouter sur » : en toucher un y envoie le son. */
@Composable
fun NearbyDevices(onDone: () -> Unit) {
    val devices by NearbyPlay.devices.collectAsState()
    if (devices.isEmpty()) return
    val current = soundElsewhere()
    val passing by NearbyPlay.passing.collectAsState()
    val others = devices.filter { it.id != current?.id }
    if (others.isEmpty()) return
    Text(stringResource(R.string.nearby_title), Modifier.padding(top = 10.dp, start = 6.dp), color = Pelage.Gris, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    others.forEach { device ->
        DeviceRow(kindIcon(device), device.name, null, active = false, busy = passing == device.id) { if (passing == null && NearbyPlay.playOn(device)) onDone() }
    }
}

/** « 1:02 / 3:45 » du morceau affiché, en direct ; vide si sa durée est inconnue. */
@Composable
fun playerClock(visible: Boolean = true): String {
    val now by PlayerHolder.nowPlaying.collectAsState()
    var second by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(0L) }
    LaunchedEffect(now?.url, visible) {
        while (visible && now != null) {
            val (at, duration) = PlayerHolder.progress()
            second = at / 1000
            length = duration / 1000
            delay(250)
        }
    }
    return if (length <= 0 || now?.live != false) "" else formatClock(second * 1000) + " / " + formatClock(length * 1000)
}

fun kindIcon(device: NearbyPlay.Device) = when (device.kind) {
    "phone" -> MkIcons.Phone
    "tv" -> MkIcons.Cast
    else -> MkIcons.Devices
}
