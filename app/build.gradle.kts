import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // Kotlin est intégré à AGP 9 : pas besoin du plugin org.jetbrains.kotlin.android
    alias(libs.plugins.kotlin.compose)
}

// 4.0.0 : deux applis tirées du même code (Gradle « product flavors ») : MikeTune (la musique, garde
// l'identifiant app.mikeneko et donc les données de Mikeneko) et MikeTube (la vidéo, app.mikeneko.tube).
// Chacune a sa version : version-tune.properties et version-tube.properties.
//
// Version automatique : le fichier garde la version de la prochaine compilation release de l'appli.
// Chaque assembleRelease / installRelease / bundleRelease (assembleTuneRelease : MikeTune seule) prend
// cette version puis prépare la suivante (patch +1, versionCode +1). Les compilations debug réutilisent
// la version sans la changer. Pour une nouvelle fonction : minor +1 et patch = 0 à la main.
class AppVersion(val flavor: String) {
    val file = file("version-$flavor.properties")
    private val props = Properties().apply { file.inputStream().use { load(it) } }
    private fun number(key: String) = props.getProperty(key).trim().toInt()
    val code = number("code")
    val name = "${number("major")}.${number("minor")}.${number("patch")}"
    fun bump() {
        file.writeText(
            file.readText()
                .replace(Regex("(?m)^patch=\\d+"), "patch=${number("patch") + 1}")
                .replace(Regex("(?m)^code=\\d+"), "code=${code + 1}"),
        )
    }
}
val tuneVersion = AppVersion("tune")
val tubeVersion = AppVersion("tube")
val releaseTasks = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }.filter { name ->
    name.endsWith("Release") && listOf("assemble", "install", "bundle").any { name.startsWith(it) }
}
for ((version, label) in listOf(tuneVersion to "MikeTune", tubeVersion to "MikeTube")) {
    val mine = version.flavor.replaceFirstChar { it.uppercase() }
    // assembleRelease : les deux ; assembleTuneRelease : MikeTune seule
    if (releaseTasks.any { it.contains(mine) || (!it.contains("Tune") && !it.contains("Tube")) }) {
        version.bump()
        println("$label ${version.name} (${version.code})")
    }
}

// Clé de publication : hors du projet (pour ne jamais la partager avec lui), dans
// ~/.config/mikeneko/signing.properties (ou le fichier indiqué par MIKENEKO_SIGNING).
// Sans elle, la release est signée avec la clé de debug, comme avant.
val releaseKeyFile = File(System.getenv("MIKENEKO_SIGNING") ?: "${System.getProperty("user.home")}/.config/mikeneko/signing.properties")
val releaseKey = Properties().apply { if (releaseKeyFile.exists()) releaseKeyFile.inputStream().use { load(it) } }
val hasReleaseKey = releaseKey.getProperty("storeFile")?.let { File(it).exists() } == true

android {
    namespace = "app.mikeneko"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        targetSdk = 36
    }

    // Les deux applis (4.0.0). BuildConfig.MUSIC / BuildConfig.VIDEO sont des constantes : le code de
    // l'autre appli, derrière un « if », est retiré de l'APK par R8.
    flavorDimensions += "app"
    productFlavors {
        create("tune") {
            dimension = "app"
            applicationId = "app.mikeneko" // celui de Mikeneko : MikeTune le remplace et garde ses données
            versionCode = tuneVersion.code
            versionName = tuneVersion.name
            buildConfigField("boolean", "MUSIC", "true")
            buildConfigField("boolean", "VIDEO", "false")
            resValue("string", "app_name", "MikeTune")
        }
        create("tube") {
            dimension = "app"
            applicationId = "app.mikeneko.tube"
            versionCode = tubeVersion.code
            versionName = tubeVersion.name
            buildConfigField("boolean", "MUSIC", "false")
            buildConfigField("boolean", "VIDEO", "true")
            resValue("string", "app_name", "MikeTube")
        }
    }

    // yt-dlp (MikeTube) embarque python et ffmpeg en natif (~50 Mo par processeur) : un APK par processeur
    // plutôt qu'un seul qui les contient tous. arm64 = les téléphones (64 bits, depuis 2019),
    // x86_64 = l'émulateur, armeabi-v7a = les TV (4.2.0 : le Google TV Streamer n'a que du 32 bits).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
        }
        if (hasReleaseKey) {
            create("release") {
                storeFile = File(releaseKey.getProperty("storeFile"))
                storePassword = releaseKey.getProperty("storePassword")
                keyAlias = releaseKey.getProperty("keyAlias")
                keyPassword = releaseKey.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
        }
        // Une seule fois, pour passer un téléphone de la clé de debug à la clé de publication sans
        // perdre ses données : une version debug (donc lisible par adb) signée avec la clé de publication.
        // ./gradlew assembleDebug -Pmikeneko.debugWithReleaseKey
        if (hasReleaseKey && project.hasProperty("mikeneko.debugWithReleaseKey")) {
            getByName("debug") { signingConfig = signingConfigs.getByName("release") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor a besoin de java.nio sous Android 13
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    packaging {
        // youtubedl-android doit pouvoir extraire ses binaires
        jniLibs { useLegacyPackaging = true }
        resources { excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/CONTRIBUTORS.md", "/META-INF/LICENSE.md", "/META-INF/NOTICE.md") }
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.coroutines.get()}")
    // La vraie bibliothèque JSON pour les tests JVM (celle d'Android n'y est qu'une coquille vide) : BackupFileTest
    testImplementation("org.json:json:20240303")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.work.runtime) // vérifications en fond : nouvelles vidéos, mises à jour (2.10.0)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)

    implementation(libs.newpipe.extractor)
    implementation(libs.nanojson)
    // yt-dlp (avec Python et ffmpeg, ~47 Mo) : MikeTube seulement depuis 4.1.0 ; MikeTune enregistre le son
    // de YouTube tel quel, sans conversion (data/Downloads.kt et AudioFiles.kt de src/tune)
    "tubeImplementation"(libs.youtubedl.library)
    "tubeImplementation"(libs.youtubedl.ffmpeg)
    // Sur TV (MikeTube 4.2.0, MikeTune 4.6.0) : le QR code de connexion affiché par la TV (ZXing, Apache 2.0)
    implementation(libs.zxing.core)
    // Le téléphone le lit avec le lecteur de codes de Google Play (sans permission caméra)
    implementation(libs.play.services.code.scanner)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)
    implementation(libs.okhttp)

    implementation(libs.kotlinx.coroutines.android)

    // Les paroles japonaises en romaji (4.0.0) : la lecture des kanji selon le contexte (dictionnaire IPADIC,
    // ~13 Mo), pour MikeTune seulement
    "tuneImplementation"("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    testImplementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // Lire les pages de paroles de Genius (traductions des paroles asiatiques, 4.2.3) : la version que
    // NewPipeExtractor embarque déjà (rien de plus dans l'appli), rendue visible au code de MikeTune
    "tuneImplementation"("org.jsoup:jsoup:1.23.2")
    "testTuneImplementation"("org.jsoup:jsoup:1.23.2")

    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
}
