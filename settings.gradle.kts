plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "spring-platform"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

includeBuild("build-logic")

include("platform-core")
include("platform-web")
include("platform-observability")
include("platform-security")
include("platform-bom")
include("examples:single-tenant")
include("examples:multi-tenant")
