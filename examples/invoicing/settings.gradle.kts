// A stand-alone project, deliberately NOT included in the repository's main build: it
// consumes spring-platform exactly the way your own project does, from Maven Central.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "invoicing"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // CI only: resolves the artifacts the same commit just published to a local
        // folder (-PstagingRepo=...), so this example is proven before a release exists.
        providers.gradleProperty("stagingRepo").orNull?.let { staging ->
            maven {
                name = "staging"
                url = uri(staging)
            }
        }
    }
}
