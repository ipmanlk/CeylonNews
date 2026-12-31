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
    }
}

rootProject.name = "CeylonNews"

includeBuild("build-logic")

include(":app")
include(":core:designsystem")
include(":core:data")
include(":core:ingest")
include(":tools:sources")
