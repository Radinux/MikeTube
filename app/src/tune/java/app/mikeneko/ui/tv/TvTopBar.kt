package app.mikeneko.ui.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.ProfileFrame
import app.mikeneko.data.ProfileStore
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.ProfileAvatar
import app.mikeneko.ui.components.kindIcon
import app.mikeneko.ui.components.playerClock
import app.mikeneko.ui.components.rememberArtwork
import app.mikeneko.ui.screens.shownProfile
import app.mikeneko.ui.components.soundElsewhere
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.Cover
import app.mikeneko.ui.screens.musicNow
import app.mikeneko.ui.theme.Pelage
import kotlinx.coroutines.delay

/**
 * Le haut de MikeTune sur TV (4.13.0, à la place de la barre latérale) : à gauche ce qui joue, au milieu les rubriques, à droite
 * les réglages et le compte. S'arrêter sur une rubrique l'affiche ; y monter depuis l'écran mène à celle qui est affichée.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvTopBar(
    current: TvTab,
    focusFor: Map<TvTab, FocusRequester>,
    onFocusInside: (Boolean) -> Unit,
    onSelect: (TvTab) -> Unit,
    onPlayer: () -> Unit,
) {
    var focused by remember { mutableStateOf<TvTab?>(null) }
    // Un instant sur la rubrique : passer dessus pour aller plus loin ne la charge pas
    LaunchedEffect(focused) {
        val tab = focused ?: return@LaunchedEffect
        delay(180)
        onSelect(tab)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Tv.SAFE_H, end = Tv.SAFE_H, top = Tv.SAFE_V, bottom = 10.dp)
            .height(50.dp)
            .onFocusChanged { onFocusInside(it.hasFocus) }
            .focusProperties { onEnter = { focusFor.getValue(current).requestFocus() } }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { NowPlayingCapsule(onPlayer) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(TvTab.Home, TvTab.Search, TvTab.Library).forEach { tab ->
                BarTab(tab, selected = tab == current, Modifier.focusRequester(focusFor.getValue(tab)), onFocus = { on -> if (on) focused = tab else if (focused == tab) focused = null }) { onSelect(tab) }
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            BarTab(TvTab.Settings, selected = current == TvTab.Settings, Modifier.focusRequester(focusFor.getValue(TvTab.Settings)), named = false, onFocus = { on -> if (on) focused = TvTab.Settings else if (focused == TvTab.Settings) focused = null }) { onSelect(TvTab.Settings) }
            AccountTab(selected = current == TvTab.Account, Modifier.focusRequester(focusFor.getValue(TvTab.Account)), onFocus = { on -> if (on) focused = TvTab.Account else if (focused == TvTab.Account) focused = null }) { onSelect(TvTab.Account) }
        }
    }
}

@Composable
private fun BarTab(tab: TvTab, selected: Boolean, modifier: Modifier, named: Boolean = true, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tint = if (focused) Pelage.Encre else if (selected) Pelage.Creme else Pelage.Gris
    Row(
        modifier
            .height(42.dp)
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Color.Transparent, RoundedCornerShape(21.dp))
            .padding(horizontal = if (named) 16.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(tab.icon, if (named) null else stringResource(tab.label), tint = if (selected && !focused) Pelage.Roux else tint, modifier = Modifier.size(22.dp))
        if (named) Text(stringResource(tab.label), color = tint, fontSize = 15.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold, maxLines = 1)
    }
}

/** Le compte : la photo et le nom. */
@Composable
private fun AccountTab(selected: Boolean, modifier: Modifier, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    val context = LocalContext.current
    val stored by remember { ProfileStore.load(context) }.collectAsState()
    val profile = shownProfile(stored)
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxHeight()
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin.copy(alpha = 0.9f), shape)
            .padding(start = 8.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProfileAvatar(profile.avatar, profile.pseudo, ProfileFrame.of(null), 34.dp)
        Text(
            profile.pseudo.ifBlank { stringResource(R.string.tab_account) }, Modifier.widthIn(max = 120.dp),
            color = if (focused) Pelage.Encre else if (selected) Pelage.RouxClair else Pelage.Texte,
            fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Ce qui joue, ici ou sur un autre appareil : la pochette, le titre, l'artiste ou l'appareil, le temps. OK ouvre le lecteur. */
@Composable
private fun NowPlayingCapsule(onClick: () -> Unit) {
    val now = musicNow() ?: return
    val playing by PlayerHolder.isPlaying.collectAsState()
    val away = soundElsewhere()
    var focused by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(now.url) {
        while (true) {
            val (at, length) = PlayerHolder.progress()
            fraction = if (length > 0 && !now.live) (at.toFloat() / length).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    val shape = RoundedCornerShape(12.dp)
    val quiet = if (focused) Pelage.Encre.copy(alpha = 0.7f) else Pelage.Gris
    val accent = if (focused) Pelage.Encre else Pelage.RouxClair
    Box(
        Modifier
            .padding(end = 14.dp)
            .widthIn(max = 250.dp)
            .fillMaxWidth()
            .fillMaxHeight()
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .clip(shape)
            .background(if (focused) Pelage.Creme else Pelage.RouxNuit),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Cover(rememberArtwork(now), 50.dp, 0.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                Text(now.title, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (away != null) Icon(kindIcon(away), null, tint = accent, modifier = Modifier.padding(end = 4.dp).size(13.dp))
                    Text(
                        away?.name ?: now.channel, Modifier.weight(1f, fill = false),
                        color = if (away != null) accent else quiet, fontSize = 12.sp, fontWeight = if (away != null) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(playerClock(), Modifier.padding(start = 8.dp), color = quiet, fontSize = 11.sp, maxLines = 1, softWrap = false)
                }
            }
            Icon(if (playing) MkIcons.Pause else MkIcons.Play, null, tint = if (focused) Pelage.Encre else Pelage.Texte, modifier = Modifier.padding(end = 12.dp).size(22.dp))
        }
        Canvas(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 50.dp).height(3.dp)) {
            drawRect(if (focused) Pelage.Encre.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.12f))
            drawRect(Pelage.Roux, size = size.copy(width = size.width * fraction))
        }
        if (focused) Box(Modifier.fillMaxSize().border(2.dp, Pelage.Roux, shape))
    }
}
