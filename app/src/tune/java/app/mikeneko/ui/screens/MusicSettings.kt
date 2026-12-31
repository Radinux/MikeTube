package app.mikeneko.ui.screens

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Les onglets des réglages propres à MikeTune : la musique, et les statistiques d'écoute (4.2.0). */
internal val FLAVOR_SETTINGS_TABS = setOf(SettingsTab.Music, SettingsTab.Stats)

/** Le contenu de cet onglet (le cache hors ligne y est : pas d'onglet Lecture dans MikeTune). */
internal fun androidx.compose.foundation.lazy.LazyListScope.flavorSettingsItems(tab: SettingsTab, context: android.content.Context, @Suppress("UNUSED_PARAMETER") tv: Boolean = false) {
    if (tab == SettingsTab.Stats) {
        item { ListeningStatsSection() }
        return
    }
    if (tab != SettingsTab.Music) return
    item { MusicSection() }
    item { OfflineSection(context) }
}

/** La progression de l'import de playlists d'autres applis de musique (dans Sauvegarde). */
@androidx.compose.runtime.Composable
internal fun FlavorImportProgress() = PlaylistImportProgress()

/** Ce que MikeTune a trouvé en plus dans un fichier à importer : des playlists, à choisir avant l'import. */
@androidx.compose.runtime.Composable
internal fun FlavorImportFound(found: app.mikeneko.data.Importer.Found, onDone: () -> Unit) {
    if (found is app.mikeneko.data.PlaylistsFound) PlaylistImportPicker(found.preview, onDone)
}

/** Le résumé de l'import de playlists, une fois fini. */
@androidx.compose.runtime.Composable
internal fun FlavorImportSummary() = PlaylistImportSummary()

/** Merci à… (chaque appli remercie ce qu'elle utilise ; le code source a sa ligne à part). */
internal val CREDITS = listOf(
    "NewPipe Extractor" to "https://github.com/TeamNewPipe/NewPipeExtractor",
    "LRCLIB" to "https://lrclib.net",
    "MusicBrainz" to "https://musicbrainz.org",
    "Kuromoji" to "https://github.com/atilika/kuromoji",
    "InterTune" to "https://github.com/ItzSkyeYT/InterTune",
    "Media3" to "https://github.com/androidx/media",
    "M PLUS Rounded 1c" to "https://fonts.google.com/specimen/M+PLUS+Rounded+1c",
    "Lucide" to "https://lucide.dev",
)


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
