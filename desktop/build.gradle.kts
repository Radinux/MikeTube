import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// MikeTune pour Linux : Compose Desktop. L'interface et les données de l'appli Android sont compilées telles quelles
// (voir sharedSources) ; ce qui ne peut pas tourner sur Linux a son jumeau ici.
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

// ---- Les fichiers de l'appli, compilés tels quels ----
// Tout data/, settings/, ui/, update/ (et leur part MikeTune), sauf ce qui a un « jumeau » ici : un fichier de même
// chemin dans desktop/src/twins (même package, même API, fait pour Linux). Les classes d'Android que ces fichiers
// utilisent (Context, SharedPreferences, Toast, stringResource…) ont leur version dans desktop/src/android.
val appDirs = listOf("main", "tune").map { rootProject.file("app/src/$it/java") }
val sharedRoots = listOf("app/mikeneko/data/**", "app/mikeneko/settings/**", "app/mikeneko/ui/**", "app/mikeneko/update/**", "app/mikeneko/Flavor.kt", "app/mikeneko/Platform.kt",
    "app/mikeneko/player/PlayerTypes.kt", "app/mikeneko/player/WaveHead.kt")
val twinsDir = file("src/twins/kotlin")
val sharedDir = layout.buildDirectory.dir("generated/shared/kotlin")

val sharedSources by tasks.registering(Sync::class) {
    // Un fichier qui a son jumeau n'est pas copié
    val twins = twinsDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(twinsDir).invariantSeparatorsPath }.toSet()
    inputs.dir(twinsDir)
    appDirs.forEach { dir -> from(dir) { include(sharedRoots); exclude("app/mikeneko/ui/tv/**"); exclude { it.relativePath.pathString in twins } } }
    into(sharedDir)
}

// ---- Les ressources de l'appli : textes (4 langues), tableaux, images, polices ; et un R desktop ----
val resDirs = listOf("main", "tune").map { rootProject.file("app/src/$it/res") }
val generatedR = layout.buildDirectory.dir("generated/desktopR/kotlin")
val generatedRes = layout.buildDirectory.dir("generated/desktopR/resources")

val desktopR by tasks.registering {
    inputs.files(resDirs.map { fileTree(it) })
    inputs.file(rootProject.file("app/version-tune.properties"))
    outputs.dirs(generatedR, generatedRes)
    doLast {
        val names = sortedMapOf<String, java.util.SortedSet<String>>() // genre → noms
        fun add(kind: String, name: String) = names.getOrPut(kind) { sortedSetOf() }.add(name)
        val out = generatedRes.get().asFile.apply { deleteRecursively(); mkdirs() }
        resDirs.forEach { res ->
            val set = res.parentFile.name // main / tune
            res.listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
                when {
                    dir.name.startsWith("values") -> dir.listFiles { f -> f.extension == "xml" }.orEmpty().forEach { xml ->
                        val text = xml.readText()
                        if (dir.name == "values") Regex("<(string|plurals|string-array) name=\"([A-Za-z0-9_]+)\"").findAll(text).forEach {
                            add(it.groupValues[1].replace("string-array", "array"), it.groupValues[2])
                        }
                        if ("<string" in text || "<plurals" in text) xml.copyTo(out.resolve("strings/$set-${dir.name}-${xml.name}"), overwrite = true)
                    }
                    dir.name.startsWith("drawable") || dir.name.startsWith("mipmap") -> dir.listFiles().orEmpty().forEach { f ->
                        add("drawable", f.nameWithoutExtension)
                        // La plus grande densité l'emporte (xxxhdpi après xxhdpi : ordre alphabétique)
                        out.resolve("drawable").mkdirs()
                        out.resolve("drawable").listFiles { o -> o.nameWithoutExtension == f.nameWithoutExtension }.orEmpty().forEach { it.delete() }
                        f.copyTo(out.resolve("drawable/${f.name}"), overwrite = true)
                    }
                    dir.name == "font" -> dir.listFiles().orEmpty().forEach { f ->
                        add("font", f.nameWithoutExtension)
                        f.copyTo(out.resolve("font/${f.name}"), overwrite = true)
                    }
                }
            }
        }
        out.resolve("strings").mkdirs()
        // Le nom de l'appli vient de build.gradle (resValue) sur Android
        add("string", "app_name")
        out.resolve("strings/tune-values-app.xml").writeText("<resources>\n    <string name=\"app_name\">MikeTune</string>\n</resources>\n")
        out.resolve("strings/index.txt").writeText(out.resolve("strings").list().orEmpty().filter { it.endsWith(".xml") }.sorted().joinToString("\n"))
        // Un numéro par nom, unique pour tous les genres : R.names[id] le retrouve
        val all = names.flatMap { (kind, set) -> set.map { kind to it } }
        val code = buildString {
            appendLine("package app.mikeneko")
            appendLine("// Généré par desktop/build.gradle.kts (desktopR) : les ressources de l'appli Android")
            appendLine("object R {")
            names.forEach { (kind, set) ->
                appendLine("    object $kind {")
                set.forEach { name -> appendLine("        const val `$name` = ${all.indexOf(kind to name)}") }
                appendLine("    }")
            }
            appendLine("    object id { const val content = -1 }")
            appendLine("    val names: Array<String> = arrayOf(" + all.joinToString(", ") { "\"${it.second}\"" } + ")")
            appendLine("    val kinds: Array<String> = arrayOf(" + all.joinToString(", ") { "\"${it.first}\"" } + ")")
            appendLine("}")
        }
        generatedR.get().asFile.resolve("app/mikeneko").apply { mkdirs() }.resolve("R.kt").writeText(code)
        // BuildConfig : la version de MikeTune (celle de l'appli), et c'est l'appli musique
        val version = rootProject.file("app/version-tune.properties").readLines()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val name = "${version["major"]}.${version["minor"]}.${version["patch"]}"
        generatedR.get().asFile.resolve("app/mikeneko/BuildConfig.kt").writeText(
            "package app.mikeneko\n\nobject BuildConfig {\n    const val VERSION_NAME = \"$name\"\n    const val MUSIC = true\n    const val VIDEO = false\n    const val DEBUG = false\n    const val APPLICATION_ID = \"app.mikeneko\"\n}\n",
        )
    }
}

sourceSets.main {
    kotlin.srcDir(sharedDir)
    kotlin.srcDir(twinsDir)
    kotlin.srcDir("src/android/kotlin")
    kotlin.srcDir(generatedR)
    resources.srcDir(generatedRes)
}
tasks.named("compileKotlin") { dependsOn(desktopR, sharedSources) }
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
    // Ce que l'appli Android utilise aussi : Genius (jsoup), lectures japonaises (kuromoji), romanisation (ICU,
    // android.icu sur Android), sauvegardes XML (XmlPullParser, fourni par Android)
    implementation("org.jsoup:jsoup:1.23.2")
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    implementation("com.ibm.icu:icu4j:79.1")
    implementation("net.sf.kxml:kxml2:2.3.0")
    // `--vulkan` : la fenêtre SDL3 (Wayland natif) dessinée par Skia en Vulkan, sans la fenêtre de Compose Desktop
    val lwjgl = "3.4.3"
    for (module in listOf("lwjgl", "lwjgl-sdl")) {
        implementation("org.lwjgl:$module:$lwjgl")
        runtimeOnly("org.lwjgl:$module:$lwjgl:natives-linux")
    }
    implementation("org.lwjgl:lwjgl-vulkan:$lwjgl")
    testImplementation(libs.junit)
}

compose.desktop {
    application {
        mainClass = "app.mikeneko.desktop.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED") // JNA (GStreamer) sans avertissement
        // WindowManager : la connexion X de Java et sa fenêtre X, pour _NET_WM_MOVERESIZE
        jvmArgs += listOf("--add-opens=java.desktop/java.awt=ALL-UNNAMED", "--add-opens=java.desktop/sun.awt=ALL-UNNAMED", "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED")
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
        val source = layout.buildDirectory.dir("compose/binaries/main/app/MikeTune").get().asFile
        source.copyRecursively(target)
        // copyRecursively perd les droits : sans eux, plus de bin/MikeTune, ni de jspawnhelper (Java ne pouvait plus
        // lancer aucun programme, dont xrdb pour l'échelle de l'écran)
        source.walkTopDown().filter { it.isFile && it.canExecute() }.forEach { File(target, it.relativeTo(source).path).setExecutable(true) }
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
        // Le mode Vulkan (fenêtre SDL, Wayland natif) à côté, le temps de l'essayer
        File(data, "applications/miketune-vulkan.desktop").writeText(
            """
            [Desktop Entry]
            Type=Application
            Name=MikeTune (Vulkan)
            Comment=Music from YouTube Music, drawn with Vulkan
            Exec=${File(target, "bin/MikeTune").absolutePath} --vulkan
            Icon=miketune
            Categories=Audio;Music;Player;AudioVideo;
            Terminal=false
            """.trimIndent() + "\n",
        )
        println("MikeTune installé : ${target.absolutePath}")
    }
}

// Les tests écrivent leurs réglages dans un dossier jetable, pas dans ~/.local/share/MikeTune
tasks.test {
    systemProperty("miketune.data", temporaryDir.resolve("donnees").absolutePath)
}
