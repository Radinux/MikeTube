package app.mikeneko.desktop

import app.mikeneko.data.NewPipeDownloader
import app.mikeneko.data.YTMusic
import app.mikeneko.settings.AppLocale
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

fun main(args: Array<String>) {
    // `--vulkan` (ou MIKETUNE_VULKAN=1) : la fenêtre SDL en Vulkan ; à choisir avant tout usage de Dispatchers.Main
    val vulkan = "--vulkan" in args || System.getenv("MIKETUNE_VULKAN") == "1"
    app.mikeneko.desktop.vulkan.UiLoop.active = vulkan
    if ("--snapshot" !in args) Scale.apply()
    // Langue seule (« fr ») pour YouTube, le pays à part : comme AppLocale.applyContentLocalization sur Android
    NewPipe.init(NewPipeDownloader.instance, Localization(AppLocale.language()), ContentCountry(AppLocale.region()))
    if ("--snapshot" in args) {
        val rest = args.dropWhile { it != "--snapshot" }.drop(1)
        snapshot(java.io.File(rest.first()), rest.drop(1).joinToString(" ").ifBlank { "rusino" })
        kotlin.system.exitProcess(0)
    }
    if ("--check" in args) return check(args.dropWhile { it != "--check" }.drop(1).joinToString(" ").ifBlank { "rusino looping the rooms" })
    val sound = AudioEngine.init()
    if (vulkan) app.mikeneko.desktop.vulkan.runVulkanApp() else runApp(sound)
}

/** `--check [recherche]` : la chaîne entière sans fenêtre ni son (recherche, flux, GStreamer), pour vérifier une installation. */
private fun check(query: String) = runBlocking {
    println("GStreamer : " + if (AudioEngine.init(silent = true)) "ok" else "ABSENT")
    val songs = YTMusic.songs(query)
    println("YouTube Music « $query » : ${songs.size} morceaux ; 1er : ${songs.firstOrNull()?.let { "${it.title} — ${it.channel} (${it.musicType})" }}")
    val song = songs.firstOrNull() ?: return@runBlocking
    val url = Streams.audioUrl(song)
    println("Flux : ${url.substringBefore("?").take(60)}…")
    AudioEngine.play(url)
    delay(6_000)
    println("Lecture : ${AudioEngine.positionMs} ms sur ${AudioEngine.durationMs} ms, en cours : ${AudioEngine.playing}")
    AudioEngine.stop()
    val (radio, _) = YTMusic.radio(app.mikeneko.data.videoIdOf(song.url)!!)
    println("Mix : ${radio.size} morceaux ; ${radio.take(3).joinToString(" / ") { it.title }}")
    kotlin.system.exitProcess(0)
}
