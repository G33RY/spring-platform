plugins {
    `java-platform`
    id("platform.publishing-conventions")
}

description = "Bill of materials for spring-platform: import it once and declare every " +
    "spring-platform module without a version."

dependencies {
    constraints {
        api(project(":platform-core"))
        api(project(":platform-web"))
        api(project(":platform-security"))
        api(project(":platform-observability"))
    }
}
