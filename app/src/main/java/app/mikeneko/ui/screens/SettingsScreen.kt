package app.mikeneko.ui.screens

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.platform.LocalConfiguration
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.mikeneko.ui.components.AnimatedAlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mikeneko.R
import app.mikeneko.data.Comments
import app.mikeneko.data.PlaylistImport
import app.mikeneko.ui.components.TasteChips
import app.mikeneko.data.Impressions
import app.mikeneko.data.Tastes
import app.mikeneko.data.Feedback
import app.mikeneko.data.ForYou
import app.mikeneko.data.MikenekoBackup
import app.mikeneko.data.SubscriptionImport
import app.mikeneko.data.SubscriptionStore
import app.mikeneko.data.WatchHistory
import app.mikeneko.data.WatchPositions
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.player.OfflineCache
import app.mikeneko.player.PlayerHolder
import app.mikeneko.player.StableVolume
import app.mikeneko.settings.AppLocale
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.components.ambientSupported
import app.mikeneko.ui.components.sponsorLabel
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import app.mikeneko.ui.theme.Appearance
import app.mikeneko.ui.theme.Accent
import app.mikeneko.ui.components.ColorWheelDialog
import app.mikeneko.ui.components.Capsule
import app.mikeneko.ui.theme.statusBarSpacePadding
import app.mikeneko.update.AppUpdates
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val Secondary = Color(0xFFCFC6BD)
private val QUALITIES = listOf(2160, 1440, 1080, 720, 480, 360, 240, 144)
private val SLEEP_DELAYS = listOf(30, 45, 60, 90, 120)

/** Les réglages de l'appli : langue, lecture, SponsorBlock, historique, bien-être, compte, à propos. */
@Composable
fun SettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(SettingsTab.General) }
    // L'onglet demandé d'ailleurs (le tuto → les imports), même si les réglages sont déjà ouverts
    val requested by SettingsStart.tab.collectAsState()
    LaunchedEffect(requested) {
        requested?.let {
            tab = it
            SettingsStart.tab.value = null
        }
    }
    val list = rememberLazyListState()
    // Un autre onglet : son contenu repart du haut
    LaunchedEffect(tab) { list.scrollToItem(0) }
    // Paysage (2.26.3) : le titre et les onglets en colonne à gauche, le contenu à droite (en haut, ils
    // mangeaient la moitié de la hauteur)
    if (LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            Column(
                Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                    .statusBarSpacePadding().padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.back), onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(MkIcons.ChevronLeft, stringResource(R.string.back), tint = Pelage.Texte, modifier = Modifier.size(26.dp))
                    }
                    Text(
                        stringResource(R.string.settings),
                        Modifier.padding(start = 4.dp).semantics { heading() },
                        color = Pelage.Texte,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                }
                SettingsTab.shown.forEach { SettingsTabChip(stringResource(it.label), tab == it, Modifier.fillMaxWidth()) { tab = it } }
            }
            Column(Modifier.weight(1f).fillMaxHeight().statusBarSpacePadding().padding(top = 8.dp)) {
                SettingsTabContent(tab, list, context)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        // Le titre et les onglets (2.20.0 : la page entière était trop longue) restent en haut
        Row(Modifier.padding(horizontal = 20.dp).statusBarSpacePadding().padding(top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.back), onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MkIcons.ChevronLeft, stringResource(R.string.back), tint = Pelage.Texte, modifier = Modifier.size(26.dp))
            }
            Text(
                stringResource(R.string.settings),
                Modifier.padding(start = 6.dp).semantics { heading() },
                color = Pelage.Texte,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 2.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SettingsTab.shown.forEach { SettingsTabChip(stringResource(it.label), tab == it) { tab = it } }
        }
        SettingsTabContent(tab, list, context)
    }
}

@Composable
private fun ColumnScope.SettingsTabContent(tab: SettingsTab, list: LazyListState, context: Context) {
    LazyColumn(
        Modifier.fillMaxWidth().weight(1f),
        state = list,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 150.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (tab) {
            SettingsTab.General -> {
                // Le profil (2.18.0) s'ouvre depuis la capsule Mikeneko de l'accueil (2.26.3), plus d'ici
                item { AppearanceSection() }
                item { LanguageSection(context) }
                item { WellbeingSection() }
            }
            SettingsTab.Playback -> {
                item { PlaybackSection() }
                item { SponsorBlockSection() }
                item { OfflineSection(context) }
            }
            SettingsTab.Music -> {
                item { MusicSection() }
                // MikeTune (4.0.0) : pas d'onglet Lecture (ses réglages sont ceux des vidéos), le cache hors ligne vient ici
                if (!app.mikeneko.BuildConfig.VIDEO) item { OfflineSection(context) }
            }
            SettingsTab.ForYou -> item { HistorySection(context) }
            SettingsTab.Sync -> {
                item { SyncSection() }
                item { GitHubSection() }
                item { BackupSection() }
            }
            SettingsTab.About -> item { AboutSection(context) }
        }
    }
}

/** L'onglet où ouvrir les réglages la prochaine fois (lu une fois). */
internal object SettingsStart {
    val tab = kotlinx.coroutines.flow.MutableStateFlow<SettingsTab?>(null)
}

/** Les onglets des réglages, dans l'ordre. */
internal enum class SettingsTab(val label: Int) {
    General(R.string.settings_tab_general),
    Playback(R.string.settings_tab_playback),
    Music(R.string.settings_tab_music), // 3.2.1 : son onglet à part (avant, dans Lecture)
    ForYou(R.string.settings_tab_foryou),
    Sync(R.string.settings_tab_sync),
    About(R.string.settings_tab_about);

    companion object {
        /** Les onglets de cette appli (4.0.0) : MikeTune n'a pas ceux des vidéos, MikeTube pas celui de la musique. */
        val shown = entries.filter {
            when (it) {
                Playback, ForYou -> app.mikeneko.BuildConfig.VIDEO
                Music -> app.mikeneko.BuildConfig.MUSIC
                else -> true
            }
        }
    }
}

@Composable
private fun SettingsTabChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Pelage.Roux else Pelage.Coussin)
            .border(1.5.dp, if (selected) Pelage.Roux else Pelage.Bord, RoundedCornerShape(18.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        color = if (selected) Pelage.Encre else Pelage.Texte,
        fontSize = 14.sp,
        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
        maxLines = 1,
    )
}

// ---------------------------------------------------------------- sections

/** La synchro entre deux appareils sur le même Wi-Fi (2.17.0) : un PIN, et les deux ont tout. */
@Composable
private fun SyncSection() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val links by app.mikeneko.data.LocalSync.links.collectAsState()
    val peers by app.mikeneko.data.LocalSync.peers.collectAsState()
    if (open) SyncDialog { open = false }
    Section(stringResource(R.string.settings_section_sync)) {
        ActionRow(MkIcons.Repeat, stringResource(R.string.sync_title), stringResource(R.string.sync_text), Pelage.Texte) { open = true }
        // Les appareils liés (2.17.0) : ils se resynchronisent tout seuls sur le même réseau privé
        links.forEach { link ->
            Divider()
            val here = peers.any { it.id == link.id }
            var confirm by remember(link.id) { mutableStateOf(false) }
            LaunchedEffect(confirm) {
                if (confirm) {
                    kotlinx.coroutines.delay(3_000)
                    confirm = false
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(link.name, color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    (if (link.lastSync > 0) stringResource(R.string.sync_last, app.mikeneko.data.formatAgo(java.time.Instant.ofEpochMilli(link.lastSync))) else stringResource(R.string.sync_never)) +
                        " · " + stringResource(if (here) R.string.sync_here else R.string.sync_away),
                    color = Pelage.Gris,
                    fontSize = 13.sp,
                )
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Capsule(stringResource(R.string.sync_now), icon = MkIcons.Repeat) {
                        val started = app.mikeneko.data.LocalSync.syncNow(context, link.id)
                        Toast.makeText(context, context.getString(if (started) R.string.sync_now_started else R.string.sync_not_here, link.name), Toast.LENGTH_SHORT).show()
                    }
                    Capsule(stringResource(if (confirm) R.string.sync_unlink_confirm else R.string.sync_unlink), selected = confirm, icon = MkIcons.Close) {
                        if (confirm) app.mikeneko.data.LocalSync.unlink(context, link.id) else confirm = true
                    }
                }
            }
        }
        if (links.isNotEmpty()) {
            Text(stringResource(R.string.sync_auto_text), Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), color = Pelage.Gris, fontSize = 12.sp)
        }
    }
}

/**
 * Le compte GitHub (2.19.0), facultatif : la synchro partout (chiffrée, dans un Gist secret du compte),
 * en plus de celle par PIN sur le même réseau. Voir [app.mikeneko.data.GitHubSync].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GitHubSection() {
    val context = LocalContext.current
    val github = app.mikeneko.data.GitHubSync
    LaunchedEffect(Unit) { github.load(context) }
    val login by github.login.collectAsState()
    val status by github.status.collectAsState()
    val lastSync by github.lastSync.collectAsState()
    var signingIn by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var enterKey by remember { mutableStateOf(false) }
    if (signingIn) GitHubSignInDialog { signingIn = false }
    if (showKey) SyncKeyDialog { showKey = false }
    if (enterKey) EnterSyncKeyDialog { enterKey = false }
    Section(stringResource(R.string.settings_section_github)) {
        when (val state = login) {
            is app.mikeneko.data.GitHubSync.Login.In -> {
                var confirm by remember { mutableStateOf(false) }
                LaunchedEffect(confirm) {
                    if (confirm) {
                        kotlinx.coroutines.delay(3_000)
                        confirm = false
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.github_signed_in, state.account.login), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when (val s = status) {
                            app.mikeneko.data.GitHubSync.Status.Running -> stringResource(R.string.sync_running)
                            is app.mikeneko.data.GitHubSync.Status.NeedKey -> stringResource(R.string.github_need_key)
                            is app.mikeneko.data.GitHubSync.Status.Failed -> stringResource(githubFailure(s.reason))
                            is app.mikeneko.data.GitHubSync.Status.Done ->
                                if (s.added.total == 0) stringResource(R.string.sync_last, app.mikeneko.data.formatAgo(java.time.Instant.ofEpochMilli(s.at)))
                                else addedSummary(context, s.added)
                            app.mikeneko.data.GitHubSync.Status.Idle ->
                                if (lastSync > 0) stringResource(R.string.sync_last, app.mikeneko.data.formatAgo(java.time.Instant.ofEpochMilli(lastSync))) else stringResource(R.string.sync_never)
                        },
                        color = if (status is app.mikeneko.data.GitHubSync.Status.Failed || status is app.mikeneko.data.GitHubSync.Status.NeedKey) Pelage.Rose else Pelage.Gris,
                        fontSize = 13.sp,
                    )
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (status is app.mikeneko.data.GitHubSync.Status.NeedKey) {
                            Capsule(stringResource(R.string.github_key_enter), selected = true, icon = MkIcons.Pencil) { enterKey = true }
                        } else {
                            Capsule(stringResource(R.string.sync_now), icon = MkIcons.Repeat) { github.syncNow(context) }
                            Capsule(stringResource(R.string.github_key), icon = MkIcons.Info) { showKey = true }
                        }
                        Capsule(stringResource(if (confirm) R.string.sync_unlink_confirm else R.string.github_sign_out), selected = confirm, icon = MkIcons.Close) {
                            if (confirm) github.signOut(context) else confirm = true
                        }
                    }
                }
                Text(stringResource(R.string.github_private_text), Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), color = Pelage.Gris, fontSize = 12.sp)
            }
            else -> {
                ActionRow(MkIcons.Globe, stringResource(R.string.github_sign_in), stringResource(R.string.github_sign_in_text), Pelage.Texte) {
                    github.signIn(context)
                    signingIn = true
                }
                (status as? app.mikeneko.data.GitHubSync.Status.Failed)?.let { failed ->
                    Text(stringResource(githubFailure(failed.reason)), Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), color = Pelage.Rose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun githubFailure(reason: app.mikeneko.data.GitHubSync.Reason) = when (reason) {
    app.mikeneko.data.GitHubSync.Reason.Network -> R.string.github_failed_network
    app.mikeneko.data.GitHubSync.Reason.Expired -> R.string.github_failed_expired
    app.mikeneko.data.GitHubSync.Reason.Denied -> R.string.github_failed_denied
    app.mikeneko.data.GitHubSync.Reason.TimedOut -> R.string.github_failed_timeout
}

/**
 * Importer et sauvegarder (3.7.0) : un seul bouton d'import, qui reconnaît le fichier (sauvegarde Mikeneko,
 * abonnements d'une autre appli, playlists d'une appli de musique) et montre ce qu'il a trouvé avant ;
 * l'export écrit un fichier `.mikeneko`.
 */
@Composable
private fun BackupSection() {
    val importFile = rememberImportFile()
    val export = rememberExportBackup()
    Section(stringResource(R.string.settings_section_backup)) {
        ActionRow(MkIcons.Download, stringResource(R.string.import_file), stringResource(R.string.import_file_text), Pelage.Texte) { importFile() }
        PlaylistImportProgress()
        Divider()
        ActionRow(MkIcons.Share, stringResource(R.string.backup_export), stringResource(R.string.backup_export_text), Pelage.Texte) { export() }
    }
}

/** La sauvegarde hors ligne : sa place, et de quoi la vider (rien n'y est listé, l'appli s'en sert seule). */
@Composable
private fun OfflineSection(context: Context) {
    var size by remember { mutableStateOf<Triple<Long, Long, Long>?>(null) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        size = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val cache = OfflineCache
            Triple(
                cache.size(context, OfflineCache.Store.Music),
                cache.size(context, OfflineCache.Store.Videos),
                cache.size(context, OfflineCache.Store.SavedMusic) + cache.size(context, OfflineCache.Store.SavedVideos),
            )
        }
    }
    Section(stringResource(R.string.settings_section_offline)) {
        val (music, videos, saved) = size ?: Triple(0L, 0L, 0L)
        ActionRow(
            icon = MkIcons.Trash,
            title = stringResource(R.string.settings_offline_clear),
            subtitle = stringResource(R.string.settings_offline_text) + "\n" + stringResource(
                R.string.settings_offline_size,
                Formatter.formatShortFileSize(context, music),
                Formatter.formatShortFileSize(context, videos),
            ) + "\n" + stringResource(R.string.settings_offline_saved, Formatter.formatShortFileSize(context, saved)),
            color = Color(0xFFFF8A80),
        ) { confirm = true }
    }
    if (confirm) {
        AnimatedAlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = Pelage.Coussin,
            titleContentColor = Pelage.Texte,
            textContentColor = Secondary,
            title = { Text(stringResource(R.string.settings_offline_confirm_title), fontWeight = FontWeight.ExtraBold) },
            text = { Text(stringResource(R.string.settings_offline_confirm_text)) },
            confirmButton = { close ->
                TextButton(onClick = {
                    close()
                    Thread { runCatching { OfflineCache.clear(context) } }.start()
                    size = size?.copy(first = 0L, second = 0L)
                }) { Text(stringResource(R.string.settings_offline_confirm), color = Color(0xFFFF8A80), fontWeight = FontWeight.ExtraBold) }
            },
            dismissButton = { close ->
                TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel), color = Pelage.Texte) }
            },
        )
    }
}

@Composable
private fun LanguageSection(context: Context) {
    val language by AppSettings.language.collectAsState()
    val region by AppSettings.region.collectAsState()
    val systemLabel = stringResource(R.string.settings_language_system)
    Section(stringResource(R.string.settings_section_language)) {
        ChoiceRow(
            icon = MkIcons.Globe,
            title = stringResource(R.string.settings_language),
            options = listOf(AppSettings.LANGUAGE_SYSTEM to systemLabel) + AppLocale.LANGUAGES.map { it.key to it.value },
            selected = language,
        ) { value ->
            if (value == language) return@ChoiceRow
            AppSettings.setLanguage(value)
            refreshContent()
            context.findActivity()?.recreate() // l'interface se redessine dans la nouvelle langue
        }
        Divider()
        val autoLabel = stringResource(R.string.settings_region_auto, AppLocale.regionName(AppLocale.region().takeIf { region == AppSettings.REGION_AUTO } ?: systemRegion()))
        ChoiceRow(
            icon = MkIcons.MapPin,
            title = stringResource(R.string.settings_region),
            subtitle = stringResource(R.string.settings_region_text),
            options = listOf(AppSettings.REGION_AUTO to autoLabel) +
                AppLocale.REGIONS.map { it to AppLocale.regionName(it) }.sortedBy { it.second },
            selected = region,
        ) { value ->
            if (value == region) return@ChoiceRow
            AppSettings.setRegion(value)
            refreshContent()
        }
    }
}

/** Apparence (2.9.0) : la couleur d'accent (une pastille par couleur) et le fond noir pur. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSection() {
    val accent = Appearance.accent
    var picking by remember { mutableStateOf(false) }
    // La couleur perso ouverte au cercle (null : le « + », une nouvelle) : modifiable et supprimable
    var editing by remember { mutableStateOf<Color?>(null) }
    Section(stringResource(R.string.settings_section_appearance)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.settings_accent), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(accent.label), color = Pelage.RouxClair, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                @Composable
                fun Bubble(fill: Color, label: String, selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(fill)
                            .border(if (selected) 3.dp else 0.dp, Pelage.Texte, CircleShape)
                            .combinedClickable(role = Role.RadioButton, onClickLabel = label, onLongClick = onLongClick, onClick = onClick)
                            .semantics { contentDescription = label; this.selected = selected },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(MkIcons.Check, null, tint = Pelage.Encre, modifier = Modifier.size(22.dp))
                    }
                }
                Accent.presets.forEach { option ->
                    Bubble(option.base, stringResource(option.label), option.id == accent.id) { AppSettings.setAccent(option) }
                }
                // Tes couleurs (2.16.0 ; plusieurs depuis 2.26.1) : un tap la choisit ; touchée à nouveau (ou
                // appui long), elle rouvre le cercle pour la modifier ou la supprimer
                Appearance.customs.forEach { custom ->
                    val selected = accent.id == Accent.CUSTOM && Appearance.custom == custom
                    fun edit() {
                        editing = custom
                        picking = true
                    }
                    Bubble(custom, stringResource(R.string.accent_custom), selected, onLongClick = ::edit) {
                        if (selected) edit() else AppSettings.setCustomAccent(custom)
                    }
                }
                // Le « + » : le cercle chromatique
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Pelage.Bord)
                        .border(1.5.dp, Pelage.Gris.copy(alpha = 0.6f), CircleShape)
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.accent_add)) {
                            editing = null
                            picking = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MkIcons.Plus, stringResource(R.string.accent_add), tint = Pelage.Texte, modifier = Modifier.size(22.dp))
                }
            }
        }
        if (picking) {
            val target = editing
            ColorWheelDialog(
                initial = target ?: accent.base,
                onDismiss = { picking = false },
                onRemove = target?.let { color ->
                    {
                        AppSettings.removeCustomAccent(color)
                        picking = false
                    }
                },
            ) {
                // « Utiliser » : la nouvelle couleur (ou la couleur modifiée) devient l'accent
                if (target == null) {
                    AppSettings.addCustomAccent(it)
                } else {
                    AppSettings.replaceCustomAccent(target, it)
                    AppSettings.setCustomAccent(it)
                }
                picking = false
            }
        }
        Divider()
        SwitchRow(MkIcons.Moon, stringResource(R.string.settings_amoled), stringResource(R.string.settings_amoled_text), Appearance.amoled) {
            AppSettings.setAmoled(it)
        }
        // Masquer la barre d'état (3.7.0 : venu de Lecture, c'est l'affichage de toute l'appli)
        Divider()
        val hideStatusBar by AppSettings.hideStatusBar.collectAsState()
        SwitchRow(MkIcons.Fullscreen, stringResource(R.string.settings_hide_status_bar), stringResource(R.string.settings_hide_status_bar_text), hideStatusBar) {
            AppSettings.setHideStatusBar(it)
        }
    }
}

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
        if (ambientSupported) {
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

/** La musique (3.2.0) : le fondu entre deux morceaux, la qualité du son selon la connexion, celle des téléchargements. */
@Composable
private fun MusicSection() {
    val crossfade by AppSettings.crossfadeSeconds.collectAsState()
    val wifi by AppSettings.musicQualityWifi.collectAsState()
    val mobile by AppSettings.musicQualityMobile.collectAsState()
    val downloads by AppSettings.downloadQuality.collectAsState()
    val qualities = listOf(
        app.mikeneko.settings.AudioQuality.High to stringResource(R.string.audio_quality_high),
        app.mikeneko.settings.AudioQuality.Normal to stringResource(R.string.audio_quality_normal),
        app.mikeneko.settings.AudioQuality.Low to stringResource(R.string.audio_quality_low),
    )
    Section(stringResource(R.string.settings_section_music)) {
        ChoiceRow(
            icon = MkIcons.Waves,
            title = stringResource(R.string.settings_crossfade),
            options = CROSSFADES.map { it to if (it == 0) stringResource(R.string.crossfade_off) else stringResource(R.string.crossfade_seconds, it) },
            selected = crossfade,
            subtitle = stringResource(R.string.settings_crossfade_text),
        ) { AppSettings.setCrossfadeSeconds(it) }
        Divider()
        ChoiceRow(MkIcons.Quality, stringResource(R.string.settings_music_quality_wifi), qualities, wifi) { AppSettings.setMusicQualityWifi(it) }
        Divider()
        ChoiceRow(MkIcons.Globe, stringResource(R.string.settings_music_quality_mobile), qualities, mobile) { AppSettings.setMusicQualityMobile(it) }
        Divider()
        ChoiceRow(
            MkIcons.Download,
            stringResource(R.string.settings_download_quality),
            qualities,
            downloads,
            subtitle = stringResource(R.string.settings_download_quality_text),
        ) { AppSettings.setDownloadQuality(it) }
        // L'import de playlists (3.7.0 : venu de Synchronisation › Sauvegarde, c'est de la musique)
        Divider()
        MusicImportRow()
    }
}

/** Importer sa musique d'une autre appli (TuneMyMusic) : le même import que dans Sauvegarde, qui reconnaît le fichier. */
@Composable
private fun MusicImportRow() {
    val importFile = rememberImportFile()
    ActionRow(MkIcons.Music, stringResource(R.string.import_playlists), stringResource(R.string.import_playlists_text), Pelage.Texte) { importFile() }
    PlaylistImportProgress()
}

/** Les durées de fondu proposées, en secondes (0 : aucun). */
private val CROSSFADES = listOf(0, 2, 4, 6, 8, 10, 12)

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
                .clickable(role = Role.Button) { tastesOpen = !tastesOpen }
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
                .clickable(enabled = blocked.isNotEmpty(), role = Role.Button) { blockedOpen = !blockedOpen }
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
                            Modifier.clip(CircleShape).clickable(role = Role.Button) { feedback.unblock(channel.key) }.padding(horizontal = 12.dp, vertical = 10.dp),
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
                TextButton(onClick = {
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
                TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel), color = Pelage.Texte) }
            },
        )
    }
}

@Composable
private fun WellbeingSection() {
    val enabled by AppSettings.sleepReminder.collectAsState()
    val minutes by AppSettings.sleepMinutes.collectAsState()
    Section(stringResource(R.string.settings_section_wellbeing)) {
        SwitchRow(MkIcons.Moon, stringResource(R.string.settings_sleep_reminder), stringResource(R.string.settings_sleep_reminder_text), enabled) {
            AppSettings.setSleepReminder(it)
        }
        AnimatedVisibility(enabled, enter = expandVertically(), exit = shrinkVertically()) {
            Column {
                Divider()
                ChoiceRow(
                    icon = MkIcons.Clock,
                    title = stringResource(R.string.settings_sleep_after),
                    options = SLEEP_DELAYS.map { it to durationLabel(it) },
                    selected = minutes,
                ) { AppSettings.setSleepMinutes(it) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutSection(context: Context) {
    val uri = LocalUriHandler.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    // 4.0.0 : refaite pour les deux applis : une carte avec le chat, le nom et la version, ce que fait
    // l'appli, puis les mises à jour, le tuto, l'appli sœur, le code source et les remerciements
    Section(stringResource(R.string.settings_section_about)) {
        Column(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 18.dp, start = 20.dp, end = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            app.mikeneko.ui.components.Mascot(size = 84.dp)
            Text(stringResource(R.string.app_name), Modifier.padding(top = 8.dp), color = Pelage.Texte, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.settings_version, version), color = Secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.about_tagline),
                Modifier.padding(top = 10.dp),
                color = Secondary,
                fontSize = 14.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        Divider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) { UpdateRow(context) }
        Divider()
        AboutRow(MkIcons.Rewind, stringResource(R.string.tuto_replay), null) { app.mikeneko.update.Tutorial.replay() }
        Divider()
        AboutRow(if (app.mikeneko.BuildConfig.MUSIC) MkIcons.Video else MkIcons.Music, stringResource(R.string.about_sister), stringResource(R.string.about_sister_text)) {
            runCatching { uri.openUri(RELEASES_PAGE) }
        }
        Divider()
        AboutRow(MkIcons.Globe, stringResource(R.string.about_source), stringResource(R.string.about_license)) { runCatching { uri.openUri(SOURCE_PAGE) } }
        Divider()
        Text(stringResource(R.string.settings_credits), Modifier.padding(start = 16.dp, top = 14.dp), color = Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CREDITS.forEach { (name, url) ->
                Text(
                    name,
                    Modifier.clip(RoundedCornerShape(50)).background(Pelage.Nuit).border(1.dp, Pelage.Bord, RoundedCornerShape(50))
                        .clickable(role = Role.Button) { runCatching { uri.openUri(url) } }.padding(horizontal = 12.dp, vertical = 7.dp),
                    color = Pelage.RouxClair,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** Une ligne de la page À propos : icône, titre, détail, et un chevron (elle ouvre quelque chose). */
@Composable
private fun AboutRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Pelage.RouxClair, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = Secondary, fontSize = 13.sp)
        }
        Icon(MkIcons.ChevronRight, null, tint = Pelage.Gris, modifier = Modifier.size(20.dp))
    }
}

private const val SOURCE_PAGE = "https://github.com/Radinux/Mikeneko"
private const val RELEASES_PAGE = "https://github.com/Radinux/Mikeneko/releases"

/**
 * Les mises à jour depuis GitHub (voir AppUpdates) : l'état et un bouton (vérifier, autoriser
 * l'installation, installer maintenant).
 */
@Composable
private fun UpdateRow(context: Context) {
    val updates = AppUpdates
    val state by updates.state.collectAsState()
    val uri = LocalUriHandler.current
    // Revenir des réglages Android (« installer des applis inconnues ») : on relit le droit
    var allowed by remember { mutableStateOf(updates.canInstall(context)) }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = updates.canInstall(context)
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    fun allowInstalls() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
            )
        }
    }

    val row: Triple<String, String?, (() -> Unit)?> = when (val s = state) {
        is AppUpdates.State.Checking -> Triple(stringResource(R.string.update_checking), null, null)
        is AppUpdates.State.Downloading ->
            Triple(stringResource(R.string.update_downloading, s.release.version, (s.progress * 100).toInt()), null, null)
        is AppUpdates.State.Ready ->
            if (allowed) {
                Triple(stringResource(R.string.update_ready_label, s.release.version), stringResource(R.string.update_install), { updates.install(context, s.file) })
            } else {
                Triple(stringResource(R.string.update_allow_label, s.release.version), stringResource(R.string.update_allow), ::allowInstalls)
            }
        is AppUpdates.State.Installing -> Triple(stringResource(R.string.update_installing), null, null)
        is AppUpdates.State.UpToDate -> Triple(stringResource(R.string.update_up_to_date), stringResource(R.string.update_check), { updates.check(context) })
        is AppUpdates.State.Failed -> Triple(stringResource(R.string.update_failed, s.message), stringResource(R.string.update_check), { updates.check(context) })
        AppUpdates.State.Idle -> Triple(stringResource(R.string.update_idle), stringResource(R.string.update_check), { updates.check(context) })
    }
    val (label, action, onAction) = row
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.update_title), color = Pelage.Texte, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Secondary, fontSize = 13.sp)
        // Pas encore le droit d'installer : on le dit tout de suite (la mise à jour se fera sans appui ensuite)
        if (!allowed && state !is AppUpdates.State.Ready) {
            Text(
                stringResource(R.string.update_allow_hint),
                Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { allowInstalls() }.padding(vertical = 4.dp),
                color = Pelage.RouxClair,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        // Les boutons passent à la ligne s'ils ne tiennent pas côte à côte (le texte ne se coupe jamais)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (action != null && onAction != null) {
                Text(
                    action,
                    Modifier.clip(CircleShape).background(Pelage.Creme).clickable(role = Role.Button) { onAction() }.padding(horizontal = 14.dp, vertical = 9.dp),
                    color = Pelage.Encre,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            val page = (state as? AppUpdates.State.Ready)?.release?.page
            if (page != null) {
                Text(
                    stringResource(R.string.update_notes),
                    Modifier.clip(CircleShape).border(1.5.dp, Pelage.RouxClair, CircleShape).clickable(role = Role.Button) { runCatching { uri.openUri(page) } }.padding(horizontal = 14.dp, vertical = 9.dp),
                    color = Pelage.RouxClair,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Merci à… (4.0.0 : chaque appli remercie ce qu'elle utilise ; le code source a sa ligne à part). */
private val CREDITS = if (app.mikeneko.BuildConfig.MUSIC) {
    listOf(
        "NewPipe Extractor" to "https://github.com/TeamNewPipe/NewPipeExtractor",
        "yt-dlp" to "https://github.com/yt-dlp/yt-dlp",
        "LRCLIB" to "https://lrclib.net",
        "Media3" to "https://github.com/androidx/media",
        "M PLUS Rounded 1c" to "https://fonts.google.com/specimen/M+PLUS+Rounded+1c",
        "Lucide" to "https://lucide.dev",
    )
} else {
    listOf(
        "NewPipe Extractor" to "https://github.com/TeamNewPipe/NewPipeExtractor",
        "SponsorBlock" to "https://sponsor.ajay.app",
        "Return YouTube Dislike" to "https://returnyoutubedislike.com",
        "yt-dlp" to "https://github.com/yt-dlp/yt-dlp",
        "Media3" to "https://github.com/androidx/media",
        "M PLUS Rounded 1c" to "https://fonts.google.com/specimen/M+PLUS+Rounded+1c",
        "Lucide" to "https://lucide.dev",
    )
}

// ---------------------------------------------------------------- outils

/** Langue ou région changée : contenus, « Pour toi » et commentaires sont à recharger. */
private fun refreshContent() {
    AppLocale.refresh()
    YouTubeRepository.clearCache()
    ForYou.clearCache()
    Comments.reset()
}

private fun systemRegion(): String =
    Resources.getSystem().configuration.locales[0].country.ifEmpty { "FR" }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun durationLabel(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.duration_minutes, minutes)
    minutes % 60 == 0 -> stringResource(R.string.duration_hours, minutes / 60)
    else -> stringResource(R.string.duration_hours_minutes, minutes / 60, minutes % 60)
}

// ---------------------------------------------------------------- briques

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 14.dp)) {
        Text(
            title.uppercase(),
            Modifier.padding(start = 6.dp, bottom = 8.dp).semantics { heading() },
            color = Pelage.Gris,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.sp,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Pelage.Coussin)
                .border(1.5.dp, Pelage.Bord, RoundedCornerShape(22.dp)),
            content = content,
        )
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 52.dp), thickness = 1.dp, color = Pelage.Bord)

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = Secondary, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Pelage.Roux,
                checkedThumbColor = Pelage.Creme,
                checkedBorderColor = Pelage.Roux,
                uncheckedTrackColor = Color.White.copy(alpha = 0.12f),
                uncheckedThumbColor = Color.White.copy(alpha = 0.75f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.3f),
            ),
        )
    }
}

@Composable
private fun CheckRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Checkbox) { onChange(!checked) }
            .padding(start = 48.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), color = if (checked) Pelage.Texte else Secondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = Pelage.Roux, checkmarkColor = Pelage.Encre, uncheckedColor = Secondary),
        )
    }
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String?, color: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = Secondary, fontSize = 12.sp)
        }
    }
}

/** Une ligne « titre — valeur » qui se déplie en liste de choix. */
@Composable
private fun <T> ChoiceRow(
    icon: ImageVector,
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    subtitle: String? = null,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second.orEmpty()
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clickable(role = Role.DropdownList) { open = !open }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            // Comme dans les réglages d'Android : la valeur choisie sous le titre, puis l'explication
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(current, color = Pelage.RouxClair, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (subtitle != null) Text(subtitle, color = Secondary, fontSize = 12.sp)
            }
            Icon(if (open) MkIcons.ChevronDown else MkIcons.ChevronRight, null, tint = Secondary, modifier = Modifier.padding(start = 4.dp).size(18.dp))
        }
        AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
            Column(Modifier.padding(bottom = 6.dp)) {
                options.forEach { (value, label) ->
                    val isSelected = value == selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .clickable(role = Role.RadioButton) {
                                open = false
                                onSelect(value)
                            }
                            .padding(start = 52.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            label,
                            Modifier.weight(1f),
                            color = if (isSelected) Pelage.RouxClair else Pelage.Texte,
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                        )
                        if (isSelected) Icon(MkIcons.Check, stringResource(R.string.selected), tint = Pelage.RouxClair, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
