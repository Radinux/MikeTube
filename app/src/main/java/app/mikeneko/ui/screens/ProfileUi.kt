package app.mikeneko.ui.screens

import android.widget.Toast
import app.mikeneko.ui.theme.statusBarSpacePadding
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.ui.components.AnimatedDialog
import app.mikeneko.R
import app.mikeneko.data.Profile
import app.mikeneko.data.ProfileFrame
import app.mikeneko.data.ProfileStore
import app.mikeneko.ui.components.Capsule
import app.mikeneko.ui.components.FRAME_MARGIN
import app.mikeneko.ui.components.ProfileAvatar
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.Rounded
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** La bannière du profil, ou un dégradé de l'accent quand il n'y en a pas. */
@Composable
private fun Banner(profile: Profile, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(Pelage.RouxFonce, Pelage.RouxNuit)))) {
        profile.banner?.let { AsyncImage(if (it.startsWith("http")) it else File(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** Modifier le profil : la bannière, la photo, le pseudo et le cadre. Tout est gardé tout de suite. */
@Composable
fun ProfileEditor(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by remember { ProfileStore.load(context) }.collectAsState()
    var pseudo by remember { mutableStateOf(profile.pseudo) }
    fun failed() = Toast.makeText(context, context.getString(R.string.profile_image_failed), Toast.LENGTH_SHORT).show()
    // L'image choisie passe d'abord par le recadrage (3.0.1) : true = la photo, false = la bannière
    var cropping by remember { mutableStateOf<Pair<android.net.Uri, Boolean>?>(null) }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) cropping = uri to true
    }
    val pickBanner = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) cropping = uri to false
    }
    cropping?.let { (uri, avatar) ->
        app.mikeneko.ui.components.ImageCropper(
            uri = uri,
            aspect = if (avatar) 1f else 3f,
            round = avatar,
            maxSide = if (avatar) 512 else 1600,
            onDismiss = { cropping = null },
        ) { bitmap ->
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { if (avatar) ProfileStore.setAvatar(context, bitmap) else ProfileStore.setBanner(context, bitmap) }.isSuccess
                }
                if (!ok) failed()
            }
        }
    }
    val image = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    AnimatedDialog(onDismissRequest = onDismiss, margin = 0.dp) { close ->
        Column(
            Modifier.padding(16.dp).fillMaxWidth().heightIn(max = 720.dp).clip(RoundedCornerShape(28.dp)).background(Pelage.Coussin)
                .verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Text(stringResource(R.string.profile_title), Modifier.semantics { heading() }, color = Pelage.Texte, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.profile_local), color = Pelage.Gris, fontSize = 12.sp)
            Spacer(Modifier.height(14.dp))

            // La bannière (un tap la change) et la photo par-dessus
            val avatar = 96.dp
            Box(Modifier.fillMaxWidth()) {
                Banner(profile, Modifier.fillMaxWidth().aspectRatio(3f).clickable(role = Role.Button, onClickLabel = stringResource(R.string.profile_banner_change)) { pickBanner.launch(image) })
                ProfileAvatar(
                    profile.avatar,
                    pseudo,
                    ProfileFrame.of(profile.frame),
                    avatar,
                    Modifier.align(Alignment.BottomStart).offset(y = avatar * 0.75f)
                        .clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.profile_photo_change)) { pickAvatar.launch(image) },
                )
            }
            Spacer(Modifier.height(avatar * 0.75f + 8.dp))
            // Toutes les actions dans un bloc qui passe à la ligne (3.0.1) : sur un écran étroit ou avec le
            // texte agrandi, la rangée débordait et coupait « Retirer la bannière »
            val github by app.mikeneko.data.GitHubSync.login.collectAsState()
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Choisir une image ouvre d'abord le recadrage (3.0.1)
                Capsule(stringResource(R.string.profile_photo_change), icon = MkIcons.Image) { pickAvatar.launch(image) }
                Capsule(stringResource(R.string.profile_banner_change), icon = MkIcons.Image) { pickBanner.launch(image) }
                // Connecté à GitHub (2.19.0) : reprendre son nom et sa photo d'un tap
                if (github is app.mikeneko.data.GitHubSync.Login.In) {
                    Capsule(stringResource(R.string.github_profile_import), icon = MkIcons.Globe) {
                        scope.launch {
                            val ok = app.mikeneko.data.GitHubSync.importProfile(context)
                            ProfileStore.profile.value.pseudo.let { pseudo = it }
                            if (!ok) failed()
                        }
                    }
                }
                if (profile.avatar != null) Capsule(stringResource(R.string.profile_photo_remove), icon = MkIcons.Close) {
                    scope.launch(Dispatchers.IO) { ProfileStore.setAvatar(context, null) }
                }
                if (profile.banner != null) Capsule(stringResource(R.string.profile_banner_remove), icon = MkIcons.Close) {
                    scope.launch(Dispatchers.IO) { ProfileStore.setBanner(context, null) }
                }
            }

            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.profile_pseudo), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(Pelage.Nuit)
                    .border(1.5.dp, Pelage.Bord, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = pseudo,
                    onValueChange = {
                        pseudo = it.take(ProfileStore.MAX_PSEUDO)
                        ProfileStore.setPseudo(context, pseudo.trim())
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = Pelage.Texte, fontSize = 16.sp, fontFamily = Rounded, fontWeight = FontWeight.Bold),
                    cursorBrush = SolidColor(Pelage.RouxClair),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (pseudo.isEmpty()) Text(stringResource(R.string.profile_pseudo_hint), color = Pelage.Gris, fontSize = 15.sp)
                        inner()
                    },
                )
            }
            Text(stringResource(R.string.profile_pseudo_text), Modifier.padding(top = 4.dp), color = Pelage.Gris, fontSize = 12.sp)

            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.profile_frame), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            // Les cadres, sur ta photo : trois par ligne
            ProfileFrame.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { option ->
                        val selected = option.id == profile.frame
                        Column(
                            Modifier.clip(RoundedCornerShape(18.dp))
                                .background(if (selected) Pelage.RouxNuit else Pelage.Coussin)
                                .border(if (selected) 2.dp else 0.dp, if (selected) Pelage.RouxClair else Pelage.Coussin, RoundedCornerShape(18.dp))
                                .clickable(role = Role.RadioButton, onClickLabel = stringResource(frameLabel(option))) { ProfileStore.setFrame(context, option) }
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ProfileAvatar(profile.avatar, pseudo, option, 54.dp)
                            Text(
                                stringResource(frameLabel(option)),
                                Modifier.width(54.dp * (1 + 2 * FRAME_MARGIN)),
                                color = if (selected) Pelage.RouxClair else Pelage.Texte,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(8.dp))
            Button(onClick = { close() }, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.playlist_done), fontWeight = FontWeight.ExtraBold) }
        }
    }
}

private fun frameLabel(frame: ProfileFrame) = when (frame) {
    ProfileFrame.None -> R.string.frame_none
    ProfileFrame.Calico -> R.string.frame_calico
    ProfileFrame.Sakura -> R.string.frame_sakura
    ProfileFrame.Gold -> R.string.frame_gold
    ProfileFrame.Halo -> R.string.frame_halo
    ProfileFrame.Night -> R.string.frame_night
}

/**
 * Le profil tel qu'on le montre : dans MikeTube connecté à YouTube, la photo et la bannière de la chaîne du compte
 * remplacent celles du profil (et son nom, si le pseudo est vide). La bannière vient de la page de la chaîne.
 */
@Composable
internal fun shownProfile(profile: Profile): Profile {
    val state by app.mikeneko.data.YouTubeAccount.state.collectAsState()
    val account = (state as? app.mikeneko.data.YouTubeAccount.State.In)?.account
    if (app.mikeneko.BuildConfig.MUSIC || account == null) return profile
    val banner by androidx.compose.runtime.produceState(AccountBanner.cached(account.handle), account.handle) {
        value = AccountBanner.load(account.handle)
    }
    return profile.copy(
        pseudo = profile.pseudo.ifBlank { account.name },
        avatar = account.avatar ?: profile.avatar,
        banner = banner ?: profile.banner,
    )
}

/** La bannière de la chaîne du compte YouTube, gardée pour la session. */
private object AccountBanner {
    private val known = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun cached(handle: String?): String? = handle?.let { known[it] }
    suspend fun load(handle: String?): String? {
        val at = handle?.trim()?.ifEmpty { null } ?: return null
        known[at]?.let { return it }
        val url = "https://www.youtube.com/" + (if (at.startsWith("@")) at else "@$at")
        return runCatching { app.mikeneko.data.YouTubeRepository.channel(url).banner }.getOrNull()?.also { known[at] = it }
    }
}

/**
 * L'onglet Compte de MikeTune (4.0.0) : ton profil (un tap pour le modifier), puis les réglages, rangés
 * comme leurs onglets (le compte GitHub sous « Synchro » quand il est connecté).
 */
@Composable
internal fun AccountContent(onOpenSettings: (SettingsTab) -> Unit) {
    val context = LocalContext.current
    val stored by remember { ProfileStore.load(context) }.collectAsState()
    val profile = shownProfile(stored)
    val github by app.mikeneko.data.GitHubSync.login.collectAsState()
    var editing by remember { mutableStateOf(false) }
    if (editing) ProfileEditor { editing = false }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarSpacePadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 200.dp), // sous le dock (et la pilule musique de MikeTune)
    ) {
        Text(stringResource(R.string.tab_account), Modifier.semantics { heading() }, color = Pelage.Texte, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(14.dp))
        // Le profil : la bannière, la photo et le pseudo
        val avatar = 84.dp
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Pelage.Coussin)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.profile_edit)) { editing = true }
                .padding(12.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                Banner(profile, Modifier.fillMaxWidth().aspectRatio(3f))
                ProfileAvatar(
                    profile.avatar,
                    profile.pseudo,
                    ProfileFrame.of(profile.frame),
                    avatar,
                    Modifier.align(Alignment.BottomStart).offset(x = 8.dp, y = avatar * 0.7f),
                )
            }
            Row(Modifier.fillMaxWidth().padding(start = avatar * 1.3f + 16.dp, top = 8.dp, end = 4.dp).heightIn(min = avatar * 0.6f), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profile.pseudo.ifBlank { stringResource(R.string.app_name) }, color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    Text(stringResource(R.string.profile_edit), color = Pelage.Gris, fontSize = 13.sp, maxLines = 1)
                }
                Icon(MkIcons.Pencil, null, tint = Pelage.RouxClair, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        // Les réglages, un onglet par ligne
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Pelage.Coussin)) {
            SettingsTab.shown.forEach { tab ->
                val icon = when (tab) {
                    SettingsTab.Music -> MkIcons.Equalizer
                    SettingsTab.Playback -> MkIcons.Video
                    SettingsTab.ForYou -> MkIcons.Heart
                    SettingsTab.Sync -> MkIcons.Globe
                    SettingsTab.About -> MkIcons.Info
                    else -> MkIcons.Settings
                }
                val detail = if (tab == SettingsTab.Sync) (github as? app.mikeneko.data.GitHubSync.Login.In)?.account?.let { "GitHub · @" + it.login } else null
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenSettings(tab) }.padding(horizontal = 18.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = Pelage.RouxClair, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(tab.label), color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        if (detail != null) Text(detail, color = Pelage.Gris, fontSize = 13.sp, maxLines = 1)
                    }
                    Icon(MkIcons.ChevronRight, null, tint = Pelage.Gris, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
