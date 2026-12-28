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

tasks.register("check") {
    dependsOn("checkDocsCurrent")
}
