import com.vanniktech.maven.publish.JavaPlatform
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar
import org.jetbrains.dokka.gradle.DokkaExtension
import javax.xml.parsers.DocumentBuilderFactory

// Publishes a module to Maven Central (Sonatype Central Portal) with everything Central
// requires: full POM metadata, a sources jar, a javadoc jar (Dokka) and a signature for
// every file. Credentials and the signing key come only from the environment (CI
// secrets), never from this repository:
//   ORG_GRADLE_PROJECT_mavenCentralUsername / ORG_GRADLE_PROJECT_mavenCentralPassword
//   ORG_GRADLE_PROJECT_signingInMemoryKey / ORG_GRADLE_PROJECT_signingInMemoryKeyPassword
// A SNAPSHOT version (the default, 0.0.0-SNAPSHOT) skips signing so local builds need no
// key; a release version without a key fails instead of publishing unsigned artifacts.
plugins {
    id("com.vanniktech.maven.publish")
}

val repositoryUrl = "https://github.com/G33RY/spring-platform"

plugins.withId("org.jetbrains.kotlin.jvm") {
    apply(plugin = "org.jetbrains.dokka")
    apply(plugin = "org.jetbrains.dokka-javadoc")

    extensions.configure<DokkaExtension> {
        moduleName.set(project.name)
        dokkaSourceSets.configureEach {
            sourceLink {
                localDirectory.set(projectDir.resolve("src"))
                remoteUrl("$repositoryUrl/tree/main/${project.name}/src")
            }
        }
    }

    // Write the version each dependency actually resolved to into the POM and the Gradle
    // module metadata. Without it, a dependency whose version comes from the Spring Boot
    // BOM (nimbus-jose-jwt, jackson-databind, ...) is published with no version, and only a
    // consumer that applies the same BOM import can resolve it.
    publishing.publications.withType<MavenPublication>().configureEach {
        versionMapping {
            usage("java-api") { fromResolutionOf("runtimeClasspath") }
            usage("java-runtime") { fromResolutionResult() }
        }
    }

    mavenPublishing {
        configure(
            KotlinJvm(
                javadocJar = JavadocJar.Dokka("dokkaGeneratePublicationJavadoc"),
                sourcesJar = SourcesJar.Sources(),
            ),
        )
    }
}

plugins.withId("java-platform") {
    mavenPublishing {
        configure(JavaPlatform())
    }
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    pom {
        name.set("spring-platform ${project.name}")
        description.set(provider { project.description })
        inceptionYear.set("2026")
        url.set(repositoryUrl)
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("G33RY")
                name.set("Gergő Imre")
                url.set("https://gergoimre.hu")
            }
        }
        scm {
            url.set(repositoryUrl)
            connection.set("scm:git:$repositoryUrl.git")
            developerConnection.set("scm:git:ssh://git@github.com/G33RY/spring-platform.git")
        }
    }
}

publishing {
    repositories {
        // A plain folder inside build/: `./gradlew publishAllPublicationsToStagingRepository`
        // writes exactly what Central would receive, so CI can inspect it and build
        // examples/getting-started against it before anything is released.
        maven {
            name = "staging"
            url = uri(rootProject.layout.buildDirectory.dir("staging-repo"))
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
