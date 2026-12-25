pluginManagement {
    val version = java.util.Properties().apply {
        file("../../../gradle.properties").inputStream().use { load(it) }
    }.getProperty("VERSION_NAME")
    plugins { id("io.github.cy745.setupkit") version version }
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri("../../../build/verification-repo") } }
            filter { includeGroup("io.github.cy745.setupkit") }
        }
        gradlePluginPortal()
        mavenCentral()
    }
}
rootProject.name = "consumer"
