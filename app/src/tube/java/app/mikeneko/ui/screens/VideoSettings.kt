package app.mikeneko.ui.screens

import app.mikeneko.ui.components.focusShape
import app.mikeneko.ui.components.RowFocusInset

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.mikeneko.ui.components.AnimatedAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.ui.components.TasteChips
import app.mikeneko.data.Impressions
import app.mikeneko.data.Tastes
import app.mikeneko.data.Feedback
import app.mikeneko.data.ForYou
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.WatchHistory
import app.mikeneko.data.WatchPositions
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.StableVolume
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.components.ambientSupported
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.material3.Button
import app.mikeneko.data.SponsorBlock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Les onglets des réglages propres à MikeTube : la lecture des vidéos et le « Pour toi ». */
internal val FLAVOR_SETTINGS_TABS = setOf(SettingsTab.Playback, SettingsTab.ForYou)

/** Le contenu de ces onglets. */
internal fun androidx.compose.foundation.lazy.LazyListScope.flavorSettingsItems(tab: SettingsTab, context: android.content.Context, tv: Boolean = false) {
    when (tab) {
        SettingsTab.Playback -> {
            item { PlaybackSection() }
            item { SponsorBlockSection() }
            if (!tv) item { OfflineSection(context) } // pas de téléchargements sur TV
        }
        SettingsTab.ForYou -> item { HistorySection(context) }
        else -> Unit
    }
}

/** L'import de playlists d'autres applis de musique : MikeTune seule. */
@androidx.compose.runtime.Composable
internal fun FlavorImportProgress() = Unit

/** MikeTube ne reconnaît rien de plus dans un fichier à importer. */
@androidx.compose.runtime.Composable
internal fun FlavorImportFound(@Suppress("UNUSED_PARAMETER") found: app.mikeneko.data.Importer.Found, @Suppress("UNUSED_PARAMETER") onDone: () -> Unit) = Unit

/** Pas d'import de playlists dans MikeTube. */
@androidx.compose.runtime.Composable
internal fun FlavorImportSummary() = Unit

/** Merci à… (chaque appli remercie ce qu'elle utilise ; le code source a sa ligne à part). */
internal val CREDITS = listOf(
    "NewPipe Extractor" to "https://github.com/TeamNewPipe/NewPipeExtractor",
    "SponsorBlock" to "https://sponsor.ajay.app",
    "Return YouTube Dislike" to "https://returnyoutubedislike.com",
    "yt-dlp" to "https://github.com/yt-dlp/yt-dlp",
    "Media3" to "https://github.com/androidx/media",
    "M PLUS Rounded 1c" to "https://fonts.google.com/specimen/M+PLUS+Rounded+1c",
    "Lucide" to "https://lucide.dev",
)


private val QUALITIES = listOf(2160, 1440, 1080, 720, 480, 360, 240, 144)

@Composable
private fun PlaybackSection() {
    val quality by PlayerHolder.quality.collectAsState()
    val autoPip by AppSettings.autoPip.collectAsState()
    val ambient by PlayerHolder.ambient.collectAsState()
    val stable by PlayerHolder.stableVolume.collectAsState()
    val autoplay by PlayerHolder.autoplay.collectAsState()
    val context = LocalContext.current
    Section(stringResource(R.string.settings_section_playback)) {
        ChoiceRow(
            icon = MkIcons.Quality,
            title = stringResource(R.string.settings_default_quality),
            options = listOf<Pair<Int?, String>>(null to stringResource(R.string.quality_auto)) + QUALITIES.map { it to "${it}p" },
            selected = quality,
        ) { PlayerHolder.setQuality(it) }
        Divider()
        SwitchRow(MkIcons.Next, stringResource(R.string.autoplay), stringResource(R.string.autoplay_text), autoplay) { PlayerHolder.setAutoplay(it) }
        Divider()
        SwitchRow(MkIcons.Bubble, stringResource(R.string.settings_auto_pip), stringResource(R.string.settings_auto_pip_text), autoPip) { AppSettings.setAutoPip(it) }
        if (ambientSupported && !LocalTv.current) { // la lueur autour de la vidéo : lecteur du téléphone seulement
            Divider()
            SwitchRow(MkIcons.Ambient, stringResource(R.string.ambient_mode), stringResource(R.string.ambient_mode_text), ambient) { PlayerHolder.setAmbient(it) }
        }
        if (StableVolume.supported) {
            Divider()
            SwitchRow(MkIcons.Waves, stringResource(R.string.stable_volume), stringResource(R.string.stable_volume_text), stable) { on ->
                if (!PlayerHolder.setStableVolume(on)) {
                    Toast.makeText(context, context.getString(R.string.stable_volume_refused), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
private fun SponsorBlockSection() {
    val enabled by PlayerHolder.autoSkip.collectAsState()
    val skip by AppSettings.skipCategories.collectAsState()
    Section(stringResource(R.string.settings_section_sponsorblock)) {
        SwitchRow(MkIcons.Paw, stringResource(R.string.settings_sponsorblock), stringResource(R.string.settings_sponsorblock_text), enabled) {
            PlayerHolder.setAutoSkip(it)
        }
        AnimatedVisibility(enabled, enter = expandVertically(), exit = shrinkVertically()) {
            Column(Modifier.padding(bottom = 6.dp)) {
                AppSettings.SPONSOR_CATEGORIES.forEach { category ->
                    CheckRow(sponsorLabel(category), category in skip) { AppSettings.setSkipCategory(category, it) }
                }
            }
        }
    }
}

@Composable
private fun HistorySection(context: Context) {
    val paused by AppSettings.historyPaused.collectAsState()
    val history by remember { WatchHistory.get(context) }.entries.collectAsState()
    val feedback = remember { Feedback.get(context) }
    val hidden by feedback.hidden.collectAsState()
    val blocked by feedback.blocked.collectAsState()
    var blockedOpen by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val tastes = remember { Tastes.get(context) }
    val chosenTastes by tastes.chosen.collectAsState()
    var tastesOpen by remember { mutableStateOf(false) }
    Section(stringResource(R.string.settings_section_foryou)) {
        // Les goûts du « Pour toi » (2.7.0) : les thèmes d'où part le fil
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.Button) { tastesOpen = !tastesOpen }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MkIcons.Heart, null, tint = Color.White, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(stringResource(R.string.settings_tastes), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                val labels = Tastes.ALL.filter { it.id in chosenTastes }.map { stringResource(it.label) }
                Text(
                    labels.joinToString(", ").ifEmpty { stringResource(R.string.settings_tastes_none) },
                    color = if (labels.isEmpty()) Secondary else Pelage.RouxClair,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(if (tastesOpen) MkIcons.ChevronDown else MkIcons.ChevronRight, null, tint = Secondary, modifier = Modifier.size(18.dp))
        }
        AnimatedVisibility(tastesOpen, enter = expandVertically(), exit = shrinkVertically()) {
            TasteChips(chosenTastes, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) { id ->
                tastes.toggle(id)
                ForYou.clearCache()
            }
        }
        // Pas de Shorts (3.7.0 : venu de Lecture ; il décide de ce que montrent les fils et le dock)
        Divider()
        val hideShorts by AppSettings.hideShorts.collectAsState()
        SwitchRow(MkIcons.Shorts, stringResource(R.string.settings_hide_shorts), stringResource(R.string.settings_hide_shorts_text), hideShorts) { AppSettings.setHideShorts(it) }
        Divider()
        SwitchRow(MkIcons.Clock, stringResource(R.string.settings_history_pause), stringResource(R.string.settings_history_pause_text), paused) {
            AppSettings.setHistoryPaused(it)
        }
        Divider()
        ActionRow(
            icon = MkIcons.Trash,
            title = stringResource(R.string.settings_history_clear),
            subtitle = stringResource(R.string.settings_history_clear_text) + "\n" + stringResource(R.string.settings_history_count, history.size),
            color = Color(0xFFFF8A80),
        ) { confirm = true }
        Divider()
        // Chaînes bloquées avec « Ne pas recommander »
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(enabled = blocked.isNotEmpty(), role = Role.Button) { blockedOpen = !blockedOpen }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MkIcons.Ban, null, tint = Color.White, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(stringResource(R.string.settings_blocked_channels), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (blocked.isEmpty()) stringResource(R.string.settings_blocked_none) else blocked.joinToString(", ") { it.name },
                    color = if (blocked.isEmpty()) Secondary else Pelage.RouxClair,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (blocked.isNotEmpty()) Icon(if (blockedOpen) MkIcons.ChevronDown else MkIcons.ChevronRight, null, tint = Secondary, modifier = Modifier.size(18.dp))
        }
        AnimatedVisibility(blockedOpen && blocked.isNotEmpty(), enter = expandVertically(), exit = shrinkVertically()) {
            Column(Modifier.padding(bottom = 6.dp)) {
                blocked.forEach { channel ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 52.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(channel.name, Modifier.weight(1f), color = Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(R.string.unblock),
                            Modifier.clip(CircleShape).focusShape(CircleShape).clickable(role = Role.Button) { feedback.unblock(channel.key) }.padding(horizontal = 12.dp, vertical = 10.dp),
                            color = Pelage.RouxClair,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
            }
        }
        if (hidden.isNotEmpty()) {
            Divider()
            ActionRow(
                icon = MkIcons.EyeOff,
                title = stringResource(R.string.settings_hidden_videos),
                subtitle = stringResource(R.string.settings_hidden_count, hidden.size),
                color = Color.White,
            ) {
                feedback.clearHidden()
                Toast.makeText(context, context.getString(R.string.settings_hidden_cleared), Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (confirm) {
        AnimatedAlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = Pelage.Coussin,
            titleContentColor = Pelage.Texte,
            textContentColor = Secondary,
            title = { Text(stringResource(R.string.settings_history_confirm_title), fontWeight = FontWeight.ExtraBold) },
            text = { Text(stringResource(R.string.settings_history_confirm_text)) },
            confirmButton = { close ->
                TextButton(modifier = Modifier.tvFocusRing(), onClick = {
                    WatchHistory.get(context).clear()
                    WatchPositions.clear(context)
                    Impressions.get(context).clear()
                    SubscriptionStore.get(context).clearWatched()
                    ForYou.clearCache()
                    close()
                    Toast.makeText(context, context.getString(R.string.settings_history_cleared), Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.settings_history_confirm), color = Color(0xFFFF8A80), fontWeight = FontWeight.ExtraBold) }
            },
            dismissButton = { close ->
                TextButton(modifier = Modifier.tvFocusRing(), onClick = { close() }) { Text(stringResource(R.string.cancel), color = Pelage.Texte) }
            },
        )
    }
}
