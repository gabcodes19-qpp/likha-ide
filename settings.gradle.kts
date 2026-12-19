// Google's Maven Central mirror is listed first so shared GitHub Actions runners are not
// throttled by repo.maven.apache.org (HTTP 429); mavenCentral remains the fallback.
pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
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
