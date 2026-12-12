// Google's copy of Maven Central comes first: Maven Central itself often answers
// 429 Too Many Requests to GitHub's runners.
pluginManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "otoscope"
include("backend")
