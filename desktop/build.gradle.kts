import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// MikeTune pour Linux (prototype) : Compose Desktop. Les fichiers YouTube / YouTube Music de l'appli Android
// sont compilés tels quels (liste ci-dessous) ; ce qui dépend d'Android (AppLocale, R) a sa version ici.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_21) } }
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

// Les textes de l'appli Android (4 langues) : copiés dans l'appli, et un R desktop qui donne un numéro à chaque nom
val stringFiles = listOf("main", "tune").flatMap { set ->
    listOf("values", "values-fr", "values-es", "values-ja").map { dir -> Triple(set, dir, rootProject.file("app/src/$set/res/$dir/strings.xml")) }
}
val generatedR = layout.buildDirectory.dir("generated/desktopR/kotlin")
val generatedStrings = layout.buildDirectory.dir("generated/desktopR/resources")

val desktopR by tasks.registering {
    inputs.files(stringFiles.map { it.third }.filter { it.exists() })
    inputs.dir(rootProject.file("app/src/main/res/font"))
    outputs.dirs(generatedR, generatedStrings)
    doLast {
        val names = sortedMapOf<String, String>() // nom → "string" / "plurals"
        stringFiles.filter { it.second == "values" && it.third.exists() }.forEach { (_, _, file) ->
            Regex("<(string|plurals) name=\"([A-Za-z0-9_]+)\"").findAll(file.readText()).forEach { names[it.groupValues[2]] = it.groupValues[1] }
        }
        val ids = names.keys.withIndex().associate { (i, name) -> name to i }
        val code = buildString {
            appendLine("package app.mikeneko")
            appendLine("// Généré par desktop/build.gradle.kts (desktopR) : les noms des textes de l'appli Android")
            appendLine("object R {")
            for (kind in listOf("string", "plurals")) {
                appendLine("    object $kind {")
                names.filterValues { it == kind }.keys.forEach { appendLine("        const val `$it` = ${ids.getValue(it)}") }
                appendLine("    }")
            }
            appendLine("    val names: Array<String> = arrayOf(" + names.keys.joinToString(", ") { "\"$it\"" } + ")")
            appendLine("}")
        }
        generatedR.get().asFile.resolve("app/mikeneko").apply { mkdirs() }.resolve("R.kt").writeText(code)
        val out = generatedStrings.get().asFile.resolve("strings").apply { mkdirs() }
        stringFiles.filter { it.third.exists() }.forEach { (set, dir, file) -> file.copyTo(out.resolve("$set-$dir.xml"), overwrite = true) }
        // La police de l'appli (M+ Rounded)
        val fonts = generatedStrings.get().asFile.resolve("fonts").apply { mkdirs() }
        rootProject.file("app/src/main/res/font").listFiles { f -> f.extension == "ttf" }?.forEach { it.copyTo(fonts.resolve(it.name), overwrite = true) }
    }
}

/** Les fichiers de l'appli Android repris tels quels : rien d'Android dedans. */
val shared = listOf(
    "app/mikeneko/data/Cache.kt",
    "app/mikeneko/data/Models.kt",
    "app/mikeneko/data/MusicIds.kt",
    "app/mikeneko/data/NewPipeDownloader.kt",
    "app/mikeneko/data/YouTubeFrench.kt",
    "app/mikeneko/data/YouTubeRepository.kt",
    "app/mikeneko/data/YTMusic.kt",
    "app/mikeneko/ui/icons/MkIcons.kt",
)

sourceSets.main {
    kotlin.srcDir("../app/src/main/java")
    kotlin.include(shared)
    kotlin.include("app/mikeneko/desktop/**", "app/mikeneko/R.kt") // ici : desktop/src (AppLocale et le reste)
    kotlin.srcDir(generatedR)
    resources.srcDir(generatedStrings)
}
tasks.named("compileKotlin") { dependsOn(desktopR) }
tasks.named("processResources") { dependsOn(desktopR) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.newpipe.extractor)
    implementation(libs.nanojson)
    implementation(libs.okhttp)
    implementation(libs.org.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.gstreamer.java)
    implementation(libs.dbus.java.core)
    implementation(libs.dbus.java.unixsocket)
    testImplementation(libs.junit)
}

compose.desktop {
    application {
        mainClass = "app.mikeneko.desktop.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED") // JNA (GStreamer) sans avertissement
        nativeDistributions {
            // (suggestRuntimeModules) + java.xml pour les textes, jdk.crypto.ec pour le HTTPS
            modules("java.instrument", "java.net.http", "jdk.dynalink", "jdk.security.auth", "jdk.unsupported", "java.xml", "jdk.crypto.ec", "java.naming")
            targetFormats(TargetFormat.AppImage, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "MikeTune"
            packageVersion = "0.1.0"
            description = "MikeTune for Linux"
            linux { iconFile.set(project.file("src/main/resources/miketune.png")) }
        }
    }
}

/**
 * `./gradlew :desktop:installLinux` : l'appli dans ~/.local/share/MikeTune/app, son icône et son raccourci dans le
 * menu des applications (miketune.desktop : le même nom que celui annoncé par MPRIS).
 */
tasks.register("installLinux") {
    dependsOn("createDistributable")
    doLast {
        val home = File(System.getProperty("user.home"))
        val data = File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share")
        val target = File(data, "MikeTune/app")
        target.deleteRecursively()
        layout.buildDirectory.dir("compose/binaries/main/app/MikeTune").get().asFile.copyRecursively(target)
        File(target, "bin/MikeTune").setExecutable(true)
        val icon = File(data, "icons/hicolor/512x512/apps/miketune.png")
        icon.parentFile.mkdirs()
        file("src/main/resources/miketune.png").copyTo(icon, overwrite = true)
        File(data, "applications").mkdirs()
        File(data, "applications/miketune.desktop").writeText(
            """
            [Desktop Entry]
            Type=Application
            Name=MikeTune
            Comment=Music from YouTube Music
            Exec=${File(target, "bin/MikeTune").absolutePath}
            Icon=miketune
            Categories=Audio;Music;Player;AudioVideo;
            StartupWMClass=app-mikeneko-desktop-MainKt
            Terminal=false
            """.trimIndent() + "\n",
        )
        println("MikeTune installé : ${target.absolutePath}")
    }
}
