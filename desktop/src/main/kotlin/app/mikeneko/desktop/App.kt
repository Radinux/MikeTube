package app.mikeneko.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.mikeneko.R
import app.mikeneko.data.NewPipeDownloader
import app.mikeneko.data.VideoItem
import app.mikeneko.data.YTMusic
import app.mikeneko.settings.AppLocale
import app.mikeneko.ui.icons.MkIcons
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun str(id: Int, vararg args: Any) = AppLocale.string(id, *args)

/** Ce que montre la partie centrale. */
private sealed interface Page {
    data object Search : Page
    data object Favorites : Page
    data class Playlist(val id: String) : Page
}

private val logo: BitmapPainter by lazy {
    val bytes = Pelage::class.java.getResourceAsStream("/miketune.png")!!.use { it.readBytes() }
    BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
}

fun runApp(sound: Boolean) {
    Library.load()
    application {
        val window = rememberWindowState(width = 1180.dp, height = 760.dp)
        var raise by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) { Mpris.start(onRaise = { raise++ }, onQuit = { javax.swing.SwingUtilities.invokeLater(::quit) }) }
        Window(
            onCloseRequest = ::quit,
            title = "MikeTune",
            icon = logo,
            state = window,
        ) {
            LaunchedEffect(raise) { if (raise > 0) { window.isMinimized = false; this@Window.window.toFront() } }
            setSingletonImageLoaderFactory { context ->
                ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { NewPipeDownloader.client })) }.build()
            }
            MikeTuneTheme { App(sound) }
        }
    }
}

/**
 * `--snapshot fichier.png [recherche]` : l'appli dessinée hors écran, avec une bibliothèque de démonstration (dossier
 * temporaire) : pour voir l'interface sans ouvrir de fenêtre.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun snapshot(out: File, query: String) {
    System.setProperty("miketune.data", kotlin.io.path.createTempDirectory("miketune").toString())
    val songs = kotlinx.coroutines.runBlocking { YTMusic.songs(query) }
    songs.take(12).reversed().forEach { Library.toggleFavorite(it) }
    Library.createPlaylist("Demo", songs.firstOrNull())
    val scene = androidx.compose.ui.ImageComposeScene(1280, 800, density = androidx.compose.ui.unit.Density(1f)) {
        setSingletonImageLoaderFactory { context ->
            ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { NewPipeDownloader.client })) }.build()
        }
        MikeTuneTheme { App(sound = true, start = Page.Favorites) }
    }
    var image = scene.render(0)
    for (frame in 1..30) { Thread.sleep(150); image = scene.render(frame * 150_000_000L) }
    out.writeBytes(image.encodeToData()!!.bytes)
    scene.close()
}

/** Fermer : le bus D-Bus et GStreamer gardent des fils ouverts, la JVM s'arrête donc explicitement. */
private fun quit() {
    Mpris.stop()
    runCatching { AudioEngine.stop() }
    kotlin.system.exitProcess(0)
}

@Composable
private fun App(sound: Boolean, start: Page = Page.Search) {
    var page by remember { mutableStateOf(start) }
    var queueOpen by remember { mutableStateOf(true) }
    var toast by remember { mutableStateOf<String?>(null) }
    val message by Playback.message.collectAsState()
    LaunchedEffect(message) { message?.let { toast = it; Playback.message.value = null } }
    LaunchedEffect(toast) { if (toast != null) { delay(2_800); toast = null } }
    val say: (String) -> Unit = { toast = it }

    Surface(color = Pelage.Nuit, modifier = Modifier.fillMaxSize()) {
        Box {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    Sidebar(page, onPage = { page = it }, say = say)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        when (val p = page) {
                            Page.Search -> SearchPage(say)
                            Page.Favorites -> FavoritesPage(say)
                            is Page.Playlist -> PlaylistPage(p.id, say, onDeleted = { page = Page.Favorites })
                        }
                    }
                    if (queueOpen) QueuePanel()
                }
                PlayerBar(queueOpen, onQueue = { queueOpen = !queueOpen }, say = say)
            }
            if (!sound) Banner("GStreamer is missing: install gstreamer, gst-plugins-good and gst-libav", Modifier.align(Alignment.TopCenter))
            toast?.let { Banner(it, Modifier.align(Alignment.BottomCenter).padding(bottom = 100.dp)) }
        }
    }
}

@Composable
private fun Banner(text: String, modifier: Modifier) {
    Surface(modifier.padding(12.dp), shape = RoundedCornerShape(50), color = Pelage.Bord, shadowElevation = 6.dp) {
        Text(text, Modifier.padding(horizontal = 20.dp, vertical = 10.dp), color = Pelage.Texte, fontWeight = FontWeight.Medium)
    }
}

// ------------------------------------------------------------------------------------------------- barre latérale

@Composable
private fun Sidebar(page: Page, onPage: (Page) -> Unit, say: (String) -> Unit) {
    val playlists by Library.playlists.collectAsState()
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.width(240.dp).fillMaxHeight().background(Pelage.Coussin).padding(vertical = 16.dp)) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(logo, null, Modifier.size(38.dp))
            Spacer(Modifier.width(12.dp))
            Text("MikeTune", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Pelage.Texte)
        }
        Spacer(Modifier.height(18.dp))
        NavRow(MkIcons.Search, str(R.string.tab_search), page == Page.Search) { onPage(Page.Search) }
        NavRow(MkIcons.HeartFilled, str(R.string.favorites_title), page == Page.Favorites) { onPage(Page.Favorites) }
        Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 18.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(str(R.string.music_playlists), Modifier.weight(1f), color = Pelage.Gris, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            IconButton(onClick = { naming = true }) { Icon(MkIcons.Plus, str(R.string.playlist_new), tint = Pelage.Gris, modifier = Modifier.size(18.dp)) }
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(playlists, key = { _, p -> p.id }) { _, p ->
                NavRow(MkIcons.Music, p.name, page == Page.Playlist(p.id), subtitle = AppLocale.plural(R.plurals.track_count, p.items.size, p.items.size)) { onPage(Page.Playlist(p.id)) }
            }
        }
        NavRow(MkIcons.Download, str(R.string.import_file), false) {
            scope.launch {
                val file = pickBackup() ?: return@launch
                val added = withContext(Dispatchers.IO) { Library.import(file.readBytes()) }
                say(
                    when (added) {
                        null -> str(R.string.backup_import_nothing)
                        0 -> str(R.string.backup_import_nothing)
                        else -> "+ " + AppLocale.plural(R.plurals.track_count, added, added)
                    },
                )
            }
        }
    }
    if (naming) NameDialog(str(R.string.playlist_new), "") { name ->
        naming = false
        if (!name.isNullOrBlank()) onPage(Page.Playlist(Library.createPlaylist(name).id))
    }
}

/** Le sélecteur de fichiers du bureau, pour une sauvegarde `.mikeneko` du téléphone. */
private suspend fun pickBackup(): File? = withContext(Dispatchers.Main) {
    val dialog = FileDialog(null as Frame?, str(R.string.import_file), FileDialog.LOAD)
    dialog.setFilenameFilter { _, name -> name.endsWith(".mikeneko") }
    dialog.isVisible = true
    dialog.file?.let { File(dialog.directory, it) }
}

@Composable
private fun NavRow(icon: ImageVector, label: String, selected: Boolean, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) Pelage.RouxNuit else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) Pelage.RouxClair else Pelage.Texte, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = if (selected) Pelage.RouxClair else Pelage.Texte, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Pelage.Gris, fontSize = 11.sp)
        }
    }
}

// ------------------------------------------------------------------------------------------------- pages

@Composable
private fun SearchPage(say: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VideoItem>?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun search() {
        val q = query.trim().ifEmpty { return }
        loading = true
        scope.launch {
            results = runCatching { YTMusic.songs(q) }.getOrElse { emptyList<VideoItem>().also { _ -> say(str(R.string.music_play_failed)) } }
            loading = false
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
            placeholder = { Text(str(R.string.music_search_hint)) },
            leadingIcon = { Icon(MkIcons.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(50),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }, onDone = { search() }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Pelage.Roux, unfocusedBorderColor = Pelage.Bord, focusedContainerColor = Pelage.Coussin, unfocusedContainerColor = Pelage.Coussin),
        )
        // Entrée lance la recherche (le clavier d'un ordinateur n'a pas de touche « Rechercher »)
        LaunchedEffect(query) { if (query.endsWith("\n")) { query = query.trimEnd('\n'); search() } }
        Spacer(Modifier.height(12.dp))
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pelage.Roux) }
            results == null -> Hint(str(R.string.music_search_help))
            results!!.isEmpty() -> Hint(str(R.string.music_nothing))
            else -> TrackList(results!!, say, onPlay = { _, item -> Playback.playMix(item) })
        }
    }
}

@Composable
private fun FavoritesPage(say: (String) -> Unit) {
    val favorites by Library.favorites.collectAsState()
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        ListHeader(str(R.string.favorites_title), favorites)
        if (favorites.isEmpty()) Hint(str(R.string.favorites_empty)) else TrackList(favorites, say, onPlay = { i, _ -> Playback.playQueue(favorites, i) })
    }
}

@Composable
private fun PlaylistPage(id: String, say: (String) -> Unit, onDeleted: () -> Unit) {
    val playlists by Library.playlists.collectAsState()
    val playlist = playlists.firstOrNull { it.id == id } ?: return
    var renaming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        ListHeader(playlist.name, playlist.items) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(MkIcons.More, null) }
                DropdownMenu(open, onDismissRequest = { open = false }) {
                    DropdownMenuItem(text = { Text(str(R.string.playlist_rename)) }, onClick = { open = false; renaming = true })
                    DropdownMenuItem(text = { Text(str(R.string.playlist_delete)) }, onClick = { open = false; Library.delete(id); onDeleted() })
                }
            }
        }
        if (playlist.items.isEmpty()) Hint(str(R.string.library_playlist_empty))
        else TrackList(playlist.items, say, playlistId = id, onPlay = { i, _ -> Playback.playQueue(playlist.items, i) })
    }
    if (renaming) NameDialog(str(R.string.playlist_rename), playlist.name) { name ->
        renaming = false
        if (!name.isNullOrBlank()) Library.rename(id, name)
    }
}

@Composable
private fun ListHeader(title: String, items: List<VideoItem>, extra: @Composable () -> Unit = {}) {
    Spacer(Modifier.height(24.dp))
    Text(title, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Pelage.Texte, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val total = items.sumOf { it.durationSec.coerceAtLeast(0) }
    Text(
        AppLocale.plural(R.plurals.track_count, items.size, items.size) + if (total > 0) " · " + longDuration(total) else "",
        color = Pelage.Gris, fontSize = 14.sp,
    )
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(onClick = { Playback.playQueue(items) }, enabled = items.isNotEmpty()) {
            Icon(MkIcons.Play, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(str(R.string.play_all), fontWeight = FontWeight.Bold)
        }
        FilledTonalButton(onClick = { Playback.playQueue(items, shuffle = true) }, enabled = items.size > 1) {
            Icon(MkIcons.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(str(R.string.shuffle), fontWeight = FontWeight.Bold)
        }
        extra()
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = Pelage.Gris, fontSize = 15.sp) }
}

// ------------------------------------------------------------------------------------------------- morceaux

@Composable
private fun TrackList(items: List<VideoItem>, say: (String) -> Unit, playlistId: String? = null, onPlay: (Int, VideoItem) -> Unit) {
    val queue by Playback.queue.collectAsState()
    val index by Playback.index.collectAsState()
    val now = queue.getOrNull(index)
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(items, key = { i, t -> "$i:${t.url}" }) { i, track ->
            TrackRow(track, current = now?.url == track.url, say = say, playlistId = playlistId) { onPlay(i, track) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackRow(track: VideoItem, current: Boolean, say: (String) -> Unit, playlistId: String? = null, onPlay: () -> Unit) {
    val favorites by Library.favorites.collectAsState()
    val favorite = remember(favorites, track.url) { Library.isFavorite(track) }
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (current) Pelage.RouxNuit else Color.Transparent)
            .combinedClickable(onClick = onPlay, onDoubleClick = onPlay).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track.thumbnail, 48)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, color = if (current) Pelage.RouxClair else Pelage.Texte, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val clip = if (track.musicType == YTMusic.OMV) str(R.string.music_clip) + " · " else ""
            Text(clip + track.channel, color = Pelage.Gris, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (track.durationSec > 0) Text(duration(track.durationSec * 1000), color = Pelage.Gris, fontSize = 13.sp)
        IconButton(onClick = { Library.toggleFavorite(track) }) {
            Icon(if (favorite) MkIcons.HeartFilled else MkIcons.Heart, null, tint = if (favorite) Pelage.Rose else Pelage.Gris, modifier = Modifier.size(20.dp))
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(MkIcons.More, null, tint = Pelage.Gris) }
            TrackMenu(track, menu, onClose = { menu = false }, say = say, playlistId = playlistId)
        }
    }
}

@Composable
private fun TrackMenu(track: VideoItem, open: Boolean, onClose: () -> Unit, say: (String) -> Unit, playlistId: String?) {
    val playlists by Library.playlists.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    DropdownMenu(open, onDismissRequest = onClose) {
        DropdownMenuItem(text = { Text(str(R.string.play_next)) }, leadingIcon = { Icon(MkIcons.Next, null) }, onClick = { onClose(); Playback.playNext(track) })
        DropdownMenuItem(text = { Text(str(R.string.queue_add)) }, leadingIcon = { Icon(MkIcons.Queue, null) }, onClick = { onClose(); Playback.addToQueue(track) })
        DropdownMenuItem(text = { Text(str(R.string.playlist_add)) }, leadingIcon = { Icon(MkIcons.PlaylistAdd, null) }, onClick = { onClose(); picking = true })
        if (playlistId != null) {
            DropdownMenuItem(text = { Text(str(R.string.library_remove)) }, leadingIcon = { Icon(MkIcons.Trash, null) }, onClick = { onClose(); Library.removeFrom(playlistId, track) })
        }
    }
    DropdownMenu(picking, onDismissRequest = { picking = false }) {
        DropdownMenuItem(text = { Text(str(R.string.playlist_new)) }, leadingIcon = { Icon(MkIcons.Plus, null) }, onClick = { picking = false; naming = true })
        HorizontalDivider()
        playlists.forEach { p ->
            DropdownMenuItem(text = { Text(p.name) }, onClick = {
                picking = false
                say(str(if (Library.addTo(p.id, track)) R.string.playlist_added_to else R.string.playlist_already_in, p.name))
            })
        }
    }
    if (naming) NameDialog(str(R.string.playlist_new), "") { name ->
        naming = false
        if (!name.isNullOrBlank()) {
            Library.createPlaylist(name, track)
            say(str(R.string.playlist_added_to, name.trim()))
        }
    }
}

@Composable
private fun Cover(url: String?, size: Int) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 6).dp)).background(Pelage.Bord)) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title, fontWeight = FontWeight.ExtraBold) },
        text = {
            OutlinedTextField(name, { name = it.replace("\n", "") }, singleLine = true, placeholder = { Text(str(R.string.playlist_name_hint)) },
                keyboardActions = KeyboardActions(onDone = { onDone(name) }))
        },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text(str(R.string.save)) } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(str(R.string.cancel)) } },
        containerColor = Pelage.Coussin,
    )
}

// ------------------------------------------------------------------------------------------------- file d'attente

@Composable
private fun QueuePanel() {
    val queue by Playback.queue.collectAsState()
    val index by Playback.index.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(index) { if (index > 0) list.animateScrollToItem((index - 1).coerceAtLeast(0)) }
    Column(Modifier.width(300.dp).fillMaxHeight().background(Pelage.Coussin).padding(top = 20.dp)) {
        Text(str(R.string.queue), Modifier.padding(horizontal = 18.dp), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Pelage.Texte)
        Spacer(Modifier.height(10.dp))
        if (queue.isEmpty()) {
            Text(str(R.string.queue_empty), Modifier.padding(18.dp), color = Pelage.Gris, fontSize = 13.sp)
            return@Column
        }
        LazyColumn(state = list, modifier = Modifier.weight(1f)) {
            itemsIndexed(queue, key = { i, t -> "$i:${t.url}" }) { i, track ->
                var menu by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (i == index) Pelage.RouxNuit else Color.Transparent).clickable { Playback.jump(i) }.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(track.thumbnail, 38)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.title, color = if (i == index) Pelage.RouxClair else if (i < index) Pelage.Gris else Pelage.Texte, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.channel, color = Pelage.Gris, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (i != index) Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(30.dp)) { Icon(MkIcons.More, null, tint = Pelage.Gris, modifier = Modifier.size(16.dp)) }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(str(R.string.queue_remove)) }, onClick = { menu = false; Playback.removeAt(i) })
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------- lecteur

@Composable
private fun PlayerBar(queueOpen: Boolean, onQueue: () -> Unit, say: (String) -> Unit) {
    val queue by Playback.queue.collectAsState()
    val index by Playback.index.collectAsState()
    val playing by Playback.playing.collectAsState()
    val loading by Playback.loading.collectAsState()
    val position by Playback.positionMs.collectAsState()
    val duration by Playback.durationMs.collectAsState()
    val volume by Playback.volume.collectAsState()
    val favorites by Library.favorites.collectAsState()
    val track = queue.getOrNull(index)
    var dragging by remember { mutableStateOf<Float?>(null) }

    Row(
        Modifier.fillMaxWidth().height(92.dp).background(Pelage.Coussin).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Le morceau
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Cover(track?.thumbnail, 60)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(track?.title ?: "", color = Pelage.Texte, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track?.channel ?: "", color = Pelage.Gris, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (track != null) {
                val favorite = remember(favorites, track.url) { Library.isFavorite(track) }
                IconButton(onClick = { Library.toggleFavorite(track) }) {
                    Icon(if (favorite) MkIcons.HeartFilled else MkIcons.Heart, null, tint = if (favorite) Pelage.Rose else Pelage.Gris)
                }
            }
        }
        // Les commandes et la progression
        Column(Modifier.weight(1.3f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconButton(onClick = Playback::previous, enabled = track != null) { Icon(MkIcons.Previous, str(R.string.radio_previous), Modifier.size(22.dp)) }
                Box(
                    Modifier.size(46.dp).clip(CircleShape).background(Pelage.Roux).clickable(enabled = track != null) { Playback.toggle() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (loading) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.5.dp)
                    else Icon(if (playing) MkIcons.Pause else MkIcons.Play, str(if (playing) R.string.pause else R.string.play), tint = Color.White, modifier = Modifier.size(24.dp))
                }
                IconButton(onClick = { Playback.next() }, enabled = index + 1 < queue.size) { Icon(MkIcons.Next, str(R.string.radio_next), Modifier.size(22.dp)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = dragging?.toLong() ?: position
                Text(duration(shown), color = Pelage.Gris, fontSize = 11.sp, modifier = Modifier.width(44.dp))
                Slider(
                    value = (dragging ?: position.toFloat()).coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { Playback.seek(it.toLong()) }; dragging = null },
                    valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                    enabled = track != null,
                    modifier = Modifier.weight(1f).height(24.dp),
                    colors = SliderDefaults.colors(thumbColor = Pelage.RouxClair, activeTrackColor = Pelage.Roux, inactiveTrackColor = Pelage.Bord),
                )
                Text(if (duration > 0) duration(duration) else "", color = Pelage.Gris, fontSize = 11.sp, modifier = Modifier.width(44.dp).padding(start = 8.dp))
            }
        }
        // Volume et file d'attente
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Icon(MkIcons.Speaker, str(R.string.cast_volume), tint = Pelage.Gris, modifier = Modifier.size(20.dp))
            Slider(
                value = volume,
                onValueChange = Playback::setVolume,
                modifier = Modifier.width(130.dp).height(24.dp),
                colors = SliderDefaults.colors(thumbColor = Pelage.Texte, activeTrackColor = Pelage.Gris, inactiveTrackColor = Pelage.Bord),
            )
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onQueue) { Icon(MkIcons.Queue, str(R.string.queue), tint = if (queueOpen) Pelage.RouxClair else Pelage.Gris) }
        }
    }
}

private fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun longDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds / 60 % 60
    return if (h > 0) "$h h $m min" else "$m min"
}
