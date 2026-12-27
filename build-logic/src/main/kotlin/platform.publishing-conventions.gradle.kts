import javax.xml.parsers.DocumentBuilderFactory

plugins {
    java
    `maven-publish`
}

java {
    withSourcesJar()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])

            // Write the version each dependency actually resolved to into the POM and the
            // Gradle module metadata. Without it, a dependency whose version comes from the
            // Spring Boot BOM (nimbus-jose-jwt, jackson-databind, ...) is published with no
            // version, and only a consumer that applies the same BOM import can resolve it.
            versionMapping {
                usage("java-api") { fromResolutionOf("runtimeClasspath") }
                usage("java-runtime") { fromResolutionResult() }
            }

            pom {
                url.set("https://github.com/G33RY/spring-platform")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("http://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
            }
        }
    }

    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/G33RY/spring-platform")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
}

// Fails the build if the published POM lists a dependency without a version: the
// regression check for versionMapping above. Part of `check`.
val verifyPomDependencyVersions by tasks.registering {
    group = "verification"
    description = "Checks that every dependency in the published POM has an explicit version."
    dependsOn("generatePomFileForMavenPublication")
    val pom = layout.buildDirectory.file("publications/maven/pom-default.xml")
    inputs.file(pom)
    doLast {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom.get().asFile)
        val dependencies = document.getElementsByTagName("dependencies")
        val unversioned =
            (0 until dependencies.length)
                .map { dependencies.item(it) }
                // Only <project><dependencies>; <dependencyManagement> imports are versioned BOMs.
                .filter { it.parentNode.nodeName == "project" }
                .flatMap { list -> (0 until list.childNodes.length).map { list.childNodes.item(it) } }
                .filter { it.nodeName == "dependency" }
                .map { dependency ->
                    val fields = (0 until dependency.childNodes.length).map { dependency.childNodes.item(it) }
                    fun field(name: String) = fields.firstOrNull { it.nodeName == name }?.textContent?.trim()
                    "${field("groupId")}:${field("artifactId")}" to field("version")
                }.filter { (_, version) -> version.isNullOrEmpty() }
                .map { (coordinates, _) -> coordinates }
        check(unversioned.isEmpty()) {
            "${pom.get().asFile} lists dependencies without a version: $unversioned"
        }
    }
}

tasks.named("check") { dependsOn(verifyPomDependencyVersions) }
