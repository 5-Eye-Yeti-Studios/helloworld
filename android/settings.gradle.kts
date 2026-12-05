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
rootProject.name = "FoxBox"
include(":app")
include(":shared")
include(":rig")
include(":builder")
include(":kit")
include(":game")
include(":pocket")
include(":board")
include(":kids")
