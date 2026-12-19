pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // InnerTubeX (GPL-3.0) and its QuackJS cipher solver are published on JitPack; only those groups are served from it
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.MetrolistGroup.innertubex")
                includeGroup("com.github.MetrolistGroup.quackjs")
                // NewPipeExtractor (GPL-3.0) and its nanojson fork: video mode's second extractor (see NewPipeVideo.kt)
                includeGroup("com.github.TeamNewPipe")
            }
        }
    }
}

rootProject.name = "Nocturne"

include(":engine")
include(":app")
