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
    }
}

rootProject.name = "OpenCircle"

include(":app")
include(":core")
include(":storage")
include(":authentication")
include(":network")
include(":life360-adapter")
include(":location")
include(":circles")
include(":members")
include(":maps")
include(":notifications")
include(":settings")
