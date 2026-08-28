import io.gitlab.arturbosch.detekt.Detekt
import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    id("io.gitlab.arturbosch.detekt")
    id("com.diffplug.spotless")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val ktlintVersion = libs.findVersion("ktlint").get().requiredVersion

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.layout.projectDirectory.file("config/detekt/detekt.yml"))
}

tasks.withType<Detekt>().configureEach {
    // detekt 1.23's own parser doesn't recognise JVM target 24/25 yet, even though
    // the project itself builds and runs on them via the Gradle toolchain — this
    // only affects which JDK stdlib API level detekt resolves references against.
    jvmTarget = "21"
    reports {
        html.required.set(true)
        xml.required.set(true)
        sarif.required.set(false)
        txt.required.set(false)
    }
}

// The plain `detekt` aggregate task (both source sets, no type resolution) is
// already wired into `check` by the plugin. detektMain additionally gets type
// resolution, which ForbiddenMethodCall (the clock-discipline rule) needs — so
// wire that in too. Scoped to main only, matching the clock rule itself: main
// code may never reach around the injected Clock, but test code legitimately
// polls real time while waiting on background threads.
tasks.matching { it.name == "check" }.configureEach {
    dependsOn(tasks.matching { it.name == "detektMain" })
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(ktlintVersion)
        trimTrailingWhitespace()
        endWithNewline()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint(ktlintVersion)
    }
}

dependencyLocking {
    lockAllConfigurations()
}
