import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    kotlin("plugin.spring")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val springBootVersion = libs.findVersion("springBoot").get().requiredVersion

// Gradle's native platform/BOM import, not the io.spring.dependency-management
// plugin: that plugin's version constraints leak into Gradle's own internal
// (detached) configurations — including the one the Kotlin Build Tools API uses
// for incremental-compilation classpath snapshots — and broke compilation with a
// NoClassDefFoundError for a Kotlin compiler class the constraint had silently
// pinned to an incompatible version.
dependencies {
    "implementation"(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))
}
