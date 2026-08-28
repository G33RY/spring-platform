allprojects {
    group = "com.g33ry.platform"
    version = providers.gradleProperty("releaseVersion").orNull ?: "0.0.0-SNAPSHOT"
}
