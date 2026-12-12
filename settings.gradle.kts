pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor est publié sur JitPack
        maven("https://jitpack.io")
    }
}

rootProject.name = "Mikeneko"
include(":app")
// La version Linux de MikeTune (prototype) : Compose Desktop, mêmes fichiers YouTube que l'appli
include(":desktop")
