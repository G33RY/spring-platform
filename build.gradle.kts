plugins {
    id("platform.api-docs-conventions")
}

allprojects {
    group = "hu.gergoimre.platform"
    version = providers.gradleProperty("releaseVersion").orNull ?: "0.0.0-SNAPSHOT"
}

// Documentation is part of the change (AGENTS.md) — see scripts/check-docs-current.py.
tasks.register<Exec>("checkDocsCurrent") {
    group = "verification"
    description = "Fails if docs/README/CHANGELOG drifted from public API, config, or version."
    commandLine("python3", "scripts/check-docs-current.py")
}

// `check` itself comes from the base plugin, applied by Dokka.
tasks.named("check") {
    dependsOn("checkDocsCurrent")
}

// One KDoc site for every published module - see platform.api-docs-conventions.
dependencies {
    dokka(project(":platform-core"))
    dokka(project(":platform-web"))
    dokka(project(":platform-security"))
    dokka(project(":platform-observability"))
}
