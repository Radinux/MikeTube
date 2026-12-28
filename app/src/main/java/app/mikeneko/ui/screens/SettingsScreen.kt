package app.mikeneko.ui.screens

import app.mikeneko.ui.components.focusShape
import app.mikeneko.ui.components.RowFocusInset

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mikeneko.R
import app.mikeneko.data.YouTubeRepository
import app.mikeneko.player.OfflineCache
import app.mikeneko.settings.AppLocale
import app.mikeneko.settings.AppSettings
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
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.semantics.onClick
import androidx.compose.material3.Button
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import app.mikeneko.data.SponsorBlock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

internal val Secondary = Color(0xFFCFC6BD)

/**
 * Les réglages affichés sur une TV (MikeTube, 4.2.0) : sans ce qui n'y sert à rien (couleurs perso au cercle
 * tactile, barre d'état, fichiers à importer/exporter, compte GitHub, téléchargements, tuto du téléphone…).
 */
val LocalTv = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Sur TV : un contour crème bien visible sur le bouton choisi, pour les boutons de Material (ils n'ont qu'un voile). */
@Composable
internal fun Modifier.tvFocusRing(): Modifier {
    if (!LocalTv.current) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.then(if (focused) Modifier.border(3.dp, Pelage.Creme, CircleShape) else Modifier)
}
internal val SLEEP_DELAYS = listOf(30, 45, 60, 90, 120)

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
            // Revenir aux onglets (télécommande) : sur celui qu'on a quitté, pas sur le plus proche
            val chipFocus = remember { SettingsTab.entries.associateWith { androidx.compose.ui.focus.FocusRequester() } }
            Column(
                Modifier.width(210.dp).fillMaxHeight()
                    .focusRestorer(chipFocus.getValue(tab)).focusGroup()
                    .verticalScroll(rememberScrollState())
                    .statusBarSpacePadding().padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Sur TV, la touche Retour de la télécommande suffit
                    if (!LocalTv.current) Box(
                        Modifier.size(44.dp).clip(CircleShape).focusShape(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.back), onClick = onBack),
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
                SettingsTab.shown.forEach {
                    SettingsTabChip(stringResource(it.label), tab == it, Modifier.fillMaxWidth().focusRequester(chipFocus.getValue(it))) { tab = it }
                }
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
                Modifier.size(44.dp).clip(CircleShape).focusShape(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.back), onClick = onBack),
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
    val tv = LocalTv.current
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
            SettingsTab.Sync -> {
                item { SyncSection() }
                // Sur TV : le compte YouTube est dans l'onglet Compte ; GitHub et les fichiers n'y servent pas
                if (!tv) {
                    item { YouTubeAccountSection() }
                    item { GitHubSection() }
                    item { BackupSection() }
                }
            }
            SettingsTab.About -> item { AboutSection(context) }
            else -> flavorSettingsItems(tab, context, tv)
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
    Stats(R.string.settings_tab_stats), // 4.2.0 : les statistiques d'écoute (MikeTune)
    Sync(R.string.settings_tab_sync),
    About(R.string.settings_tab_about);

    companion object {
        /** Les onglets de cette appli (4.0.0) : les communs, et les siens (voir `FLAVOR_SETTINGS_TABS`). */
        private val COMMON_TABS = setOf(General, Sync, About)

        val shown = entries.filter { it in COMMON_TABS || it in FLAVOR_SETTINGS_TABS }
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
            // Télécommande ou clavier (MikeTube sur TV, 4.2.0) : l'onglet s'affiche dès qu'il a le focus
            .onFocusChanged { if (it.isFocused && !selected) onClick() }
            .focusShape(RoundedCornerShape(18.dp)).clickable(role = Role.Tab, onClick = onClick)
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
internal fun BackupSection() {
    val importFile = rememberImportFile()
    val export = rememberExportBackup()
    Section(stringResource(R.string.settings_section_backup)) {
        ActionRow(MkIcons.Download, stringResource(R.string.import_file), stringResource(R.string.import_file_text), Pelage.Texte) { importFile() }
        FlavorImportProgress()
        Divider()
        ActionRow(MkIcons.Share, stringResource(R.string.backup_export), stringResource(R.string.backup_export_text), Pelage.Texte) { export() }
    }
}

/** La sauvegarde hors ligne : sa place, et de quoi la vider (rien n'y est listé, l'appli s'en sert seule). */
@Composable
internal fun OfflineSection(context: Context) {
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
                TextButton(modifier = Modifier.tvFocusRing(), onClick = {
                    close()
                    Thread { runCatching { OfflineCache.clear(context) } }.start()
                    size = size?.copy(first = 0L, second = 0L)
                }) { Text(stringResource(R.string.settings_offline_confirm), color = Color(0xFFFF8A80), fontWeight = FontWeight.ExtraBold) }
            },
            dismissButton = { close ->
                TextButton(modifier = Modifier.tvFocusRing(), onClick = { close() }) { Text(stringResource(R.string.cancel), color = Pelage.Texte) }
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
                            .focusShape(CircleShape).combinedClickable(role = Role.RadioButton, onClickLabel = label, onLongClick = onLongClick, onClick = onClick)
                            .semantics { contentDescription = label; this.selected = selected },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(MkIcons.Check, null, tint = Pelage.Encre, modifier = Modifier.size(22.dp))
                    }
                }
                // Les couleurs Material du téléphone (4.11.0), en premier, marquées d'un petit téléphone
                val colorContext = LocalContext.current
                val system = remember { app.mikeneko.ui.theme.systemAccent(colorContext) }
                if (system != null && !LocalTv.current) {
                    Box(contentAlignment = Alignment.Center) {
                        Bubble(system.base, stringResource(system.label), accent.id == Accent.SYSTEM) { AppSettings.setAccent(system) }
                        if (accent.id != Accent.SYSTEM) Icon(MkIcons.Phone, null, tint = Pelage.Encre, modifier = Modifier.size(22.dp))
                    }
                }
                Accent.presets.forEach { option ->
                    Bubble(option.base, stringResource(option.label), option.id == accent.id) { AppSettings.setAccent(option) }
                }
                // Tes couleurs (2.16.0 ; plusieurs depuis 2.26.1) : un tap la choisit ; touchée à nouveau (ou
                // appui long), elle rouvre le cercle pour la modifier ou la supprimer
                if (!LocalTv.current) Appearance.customs.forEach { custom ->
                    val selected = accent.id == Accent.CUSTOM && Appearance.custom == custom
                    fun edit() {
                        editing = custom
                        picking = true
                    }
                    Bubble(custom, stringResource(R.string.accent_custom), selected, onLongClick = ::edit) {
                        if (selected) edit() else AppSettings.setCustomAccent(custom)
                    }
                }
                // Le « + » : le cercle chromatique (tactile : pas sur TV)
                if (!LocalTv.current) Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Pelage.Bord)
                        .border(1.5.dp, Pelage.Gris.copy(alpha = 0.6f), CircleShape)
                        .focusShape(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.accent_add)) {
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
        // Masquer la barre d'état (3.7.0 : venu de Lecture, c'est l'affichage de toute l'appli ; pas sur TV)
        val hideStatusBar by AppSettings.hideStatusBar.collectAsState()
        if (!LocalTv.current) Divider()
        if (!LocalTv.current) SwitchRow(MkIcons.Fullscreen, stringResource(R.string.settings_hide_status_bar), stringResource(R.string.settings_hide_status_bar_text), hideStatusBar) {
            AppSettings.setHideStatusBar(it)
        }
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
        // Sur TV, l'en-tête prend le focus (sans rien faire) : la flèche du haut peut y remonter
        val header = if (LocalTv.current) Modifier.focusable() else Modifier
        Column(Modifier.fillMaxWidth().then(header).padding(top = 22.dp, bottom = 18.dp, start = 20.dp, end = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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
        if (!LocalTv.current) {
            AboutRow(MkIcons.Rewind, stringResource(R.string.tuto_replay), null) { app.mikeneko.update.Tutorial.replay() }
            Divider()
        }
        AboutRow(if (app.mikeneko.BuildConfig.MUSIC) MkIcons.Video else MkIcons.Music, stringResource(R.string.about_sister), stringResource(R.string.about_sister_text)) {
            runCatching { uri.openUri(SISTER_PAGE) }
        }
        Divider()
        // D'où viennent les paroles (4.11.0 ; avant, écrit sous les paroles)
        if (app.mikeneko.BuildConfig.MUSIC) {
            AboutRow(MkIcons.Lyrics, stringResource(R.string.lyrics_source), stringResource(R.string.lyrics_translation_genius)) { runCatching { uri.openUri("https://lrclib.net") } }
            Divider()
        }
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
                        .focusShape(RoundedCornerShape(50)).clickable(role = Role.Button) { runCatching { uri.openUri(url) } }.padding(horizontal = 12.dp, vertical = 7.dp),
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
        Modifier.fillMaxWidth().heightIn(min = 56.dp).focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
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

/** 4.0.0 : chaque appli a son dépôt (le code est le même dans les deux) ; l'appli sœur, la dernière release de l'autre. */
private val SOURCE_PAGE = "https://github.com/" + if (app.mikeneko.BuildConfig.MUSIC) "Radinux/MikeTune" else "Radinux/MikeTube"
private val SISTER_PAGE = "https://github.com/" + (if (app.mikeneko.BuildConfig.MUSIC) "Radinux/MikeTube" else "Radinux/MikeTune") + "/releases/latest"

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
    // Une vérification demandée : son résultat dit tout haut (« À jour » ne changeait rien à l'écran)
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(state, asked) {
        if (!asked) return@LaunchedEffect
        when (val s = state) {
            is AppUpdates.State.UpToDate -> context.getString(R.string.update_up_to_date)
            is AppUpdates.State.Failed -> context.getString(R.string.update_failed, s.message)
            is AppUpdates.State.Downloading -> context.getString(R.string.update_downloading, s.release.version, 0)
            else -> null
        }?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            asked = false
        }
    }
    val (label, action, onAction) = row
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.update_title), color = Pelage.Texte, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Secondary, fontSize = 13.sp)
        // Pas encore le droit d'installer : on le dit tout de suite (la mise à jour se fera sans appui ensuite)
        if (!allowed && state !is AppUpdates.State.Ready) {
            Text(
                stringResource(R.string.update_allow_hint),
                Modifier.clip(RoundedCornerShape(6.dp)).focusShape(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { allowInstalls() }.padding(vertical = 4.dp),
                color = Pelage.RouxClair,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        // Les boutons passent à la ligne s'ils ne tiennent pas côte à côte (le texte ne se coupe jamais)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Sur TV (4.8.0 / 4.5.0) : crème seulement quand il est choisi (toujours crème, on ne voyait pas s'il
            // l'était), et il reste là pendant la vérification : en disparaissant, il perdait la sélection
            val tv = LocalTv.current
            if (tv || (action != null && onAction != null)) {
                var focused by remember { mutableStateOf(false) }
                val light = !tv || focused
                Text(
                    action ?: stringResource(R.string.update_check),
                    Modifier.clip(CircleShape)
                        .then(if (light) Modifier.background(Pelage.Creme) else Modifier.border(1.5.dp, Pelage.RouxClair, CircleShape))
                        .onFocusChanged { focused = it.isFocused }
                        .focusShape(CircleShape).clickable(role = Role.Button) {
                            if (onAction != null) {
                                asked = true
                                onAction()
                            }
                        }.padding(horizontal = 14.dp, vertical = 9.dp),
                    color = if (light) Pelage.Encre else Pelage.RouxClair,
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
                    Modifier.clip(CircleShape).border(1.5.dp, Pelage.RouxClair, CircleShape).focusShape(CircleShape).clickable(role = Role.Button) { runCatching { uri.openUri(page) } }.padding(horizontal = 14.dp, vertical = 9.dp),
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

// ---------------------------------------------------------------- outils

/** Langue ou région changée : contenus, « Pour toi » et commentaires sont à recharger. */
private fun refreshContent() {
    AppLocale.refresh()
    YouTubeRepository.clearCache()
    app.mikeneko.Flavor.refreshContent()
}

private fun systemRegion(): String =
    Resources.getSystem().configuration.locales[0].country.ifEmpty { "FR" }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun durationLabel(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.duration_minutes, minutes)
    minutes % 60 == 0 -> stringResource(R.string.duration_hours, minutes / 60)
    else -> stringResource(R.string.duration_hours_minutes, minutes / 60, minutes % 60)
}

// ---------------------------------------------------------------- briques

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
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
internal fun Divider() = HorizontalDivider(Modifier.padding(start = 52.dp), thickness = 1.dp, color = Pelage.Bord)

@Composable
internal fun SwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.Switch) { onChange(!checked) }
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
internal fun CheckRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.Checkbox) { onChange(!checked) }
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
internal fun ActionRow(icon: ImageVector, title: String, subtitle: String?, color: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.Button, onClick = onClick)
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
internal fun <T> ChoiceRow(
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
                .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.DropdownList) { open = !open }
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
                            .focusShape(RoundedCornerShape(18.dp), RowFocusInset).clickable(role = Role.RadioButton) {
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

/** Nom lisible d'une catégorie SponsorBlock. */
@Composable
fun sponsorLabel(category: String): String = stringResource(
    when (category) {
        "sponsor" -> R.string.sb_sponsor
        "selfpromo" -> R.string.sb_selfpromo
        "interaction" -> R.string.sb_interaction
        "intro" -> R.string.sb_intro
        "outro" -> R.string.sb_outro
        "preview" -> R.string.sb_preview
        "music_offtopic" -> R.string.sb_music_offtopic
        else -> R.string.sb_filler
    },
)
