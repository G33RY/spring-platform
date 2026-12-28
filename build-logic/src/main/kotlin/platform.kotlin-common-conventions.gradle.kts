import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
}

repositories {
    mavenCentral()
}

kotlin {
    // Compiled and tested on the JDK 25 toolchain, but published as Java 21 bytecode
    // against the Java 21 API (-Xjdk-release), so consumers can run on Java 21 or newer -
    // the oldest JDK spring-platform supports. examples/invoicing builds and runs on a
    // JDK 21 toolchain to prove it.
    jvmToolchain(25)
    compilerOptions {
        allWarningsAsErrors.set(true)
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xjdk-release=21")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Host is memory-constrained: one JVM fork at a time, not one per test class.
    maxParallelForks = 1
    maxHeapSize = "768m"
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val kotlinBom = "org.jetbrains.kotlin:kotlin-bom:${libs.findVersion("kotlin").get().requiredVersion}"

// Keeps kotlin-reflect (pulled in by jackson-module-kotlin and mockk) on the same version
// as kotlin-stdlib: spring-boot-dependencies manages kotlin-reflect at Boot's own Kotlin
// version, which is older than ours, so without this the two would drift apart.
dependencies {
    "implementation"(platform(kotlinBom))
    testImplementation(platform(libs.findLibrary("junit-bom").get()))
    testImplementation(libs.findLibrary("junit-jupiter").get())
    testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
    testImplementation(libs.findLibrary("assertj-core").get())
    testImplementation(libs.findLibrary("mockk").get())
}

plugins.withId("java-test-fixtures") {
    dependencies {
        "testFixturesImplementation"(platform(kotlinBom))
    }
}
