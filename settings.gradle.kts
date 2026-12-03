import java.io.File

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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Clock"
val familyUiDir = providers.gradleProperty("familyUiDir").orNull?.let(::file)
    ?: providers.environmentVariable("FAMILY_UI_DIR").orNull?.let(::file)
    ?: generateSequence(rootDir.parentFile) { it.parentFile }
        .map { File(it, "family-ui") }
        .firstOrNull { it.isDirectory }
    ?: generateSequence(rootDir.parentFile) { it.parentFile }
        .map { File(it, "family/ui") }
        .firstOrNull { it.isDirectory }
    ?: throw GradleException(
        "Missing sibling family-ui repo. Clone https://github.com/crowleysimon/family-ui.git " +
            "next to this repo (../family-ui) or pass -PfamilyUiDir=/path/to/family-ui."
    )

includeBuild(familyUiDir) {
    dependencySubstitution {
        substitute(module("com.crowleysimon.family:family-ui")).using(project(":family-ui"))
    }
}
include(":app")
include(":benchmark")
