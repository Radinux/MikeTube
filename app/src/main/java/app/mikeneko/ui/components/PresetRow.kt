package app.mikeneko.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.player.AudioPreset
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Le temps du doigt maintenu sur un effet pour le garder (4.2.8). */
private const val HOLD_MS = 3_000

/**
 * Un préréglage d'effets audio dans une liste (4.2.8). Un appui : l'effet pour le morceau en cours seulement
 * (au suivant, l'effet gardé revient). Le doigt maintenu 3 s (la ligne se remplit de roux, puis une petite
 * vibration) : l'effet est gardé pour tous les morceaux (l'épingle). [selected] : l'effet qui joue ;
 * [kept] : l'effet gardé.
 */
@Composable
fun PresetRow(preset: AudioPreset, selected: Boolean, kept: Boolean, vibeColor: Color) {
    val fill = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val keepLabel = stringResource(R.string.fx_keep_action)
    val fillColor = Pelage.Roux.copy(alpha = 0.28f)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .drawBehind { if (fill.value > 0f) drawRect(fillColor, size = Size(size.width * fill.value, size.height)) }
            .semantics {
                role = Role.RadioButton
                this.selected = selected
                onClick { PlayerHolder.setAudioPreset(preset); true }
                onLongClick(keepLabel) { PlayerHolder.keepAudioPreset(preset); true }
            }
            .pointerInput(preset) {
                detectTapGestures(onPress = {
                    var held = false
                    val job = scope.launch {
                        delay(150) // un défilement qui commence n'allume rien
                        fill.animateTo(1f, tween(HOLD_MS - 150, easing = LinearEasing))
                        held = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        PlayerHolder.keepAudioPreset(preset)
                    }
                    val released = tryAwaitRelease()
                    job.cancel()
                    // Relâché avant les 3 s : l'effet pour ce morceau (un défilement, lui, ne fait rien)
                    if (released && !held) PlayerHolder.setAudioPreset(preset)
                    scope.launch { fill.animateTo(0f, tween(220)) }
                })
            }
            .padding(horizontal = 22.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(MkIcons.Check, stringResource(R.string.selected), tint = Pelage.RouxClair, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                presetName(preset),
                color = if (selected) Pelage.RouxClair else Pelage.Texte,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            )
            Text(presetVibe(preset), color = vibeColor, fontSize = 12.sp)
        }
        if (kept) Icon(MkIcons.Pin, stringResource(R.string.fx_kept), tint = Pelage.RouxClair, modifier = Modifier.size(18.dp))
    }
}

/** La ligne d'aide au-dessus des effets (4.2.8). */
@Composable
fun PresetHint(modifier: Modifier = Modifier) {
    Text(stringResource(R.string.fx_hint), modifier.padding(horizontal = 22.dp, vertical = 4.dp), color = Color(0xFFCFC6BD), fontSize = 12.sp)
}
