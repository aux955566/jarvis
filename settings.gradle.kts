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

rootProject.name = "Bot"

include(":app")
include(":core:common")
include(":core:domain")
include(":core:security")
include(":core:ai")
include(":core:data")
include(":core:voice")
include(":platform:android")
include(":feature:hud")
include(":feature:assistant")
include(":feature:approvals")
include(":feature:settings")
include(":feature:history")
include(":thirdparty:sherpa-onnx")
