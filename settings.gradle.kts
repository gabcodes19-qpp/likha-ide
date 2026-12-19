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

rootProject.name = "Likha"
include(":core-lua")
include(":core-editor")
include(":core-terminal")
include(":core-workspace")
include(":core-builder")
include(":core-mcp")
include(":app")
include(":runner")
