// Applied to the root project only: aggregates every published module's KDoc into one
// HTML site (`./gradlew :dokkaGenerate`, output in build/dokka/html), served under /api/
// on the documentation site. Each module's own Dokka setup lives in
// platform.publishing-conventions.
plugins {
    id("org.jetbrains.dokka")
}

dokka {
    moduleName.set("spring-platform")
}
