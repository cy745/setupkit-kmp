pluginManagement {
    includeBuild("packaging-plugin")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
rootProject.name = "native-desktop"
val windows = System.getProperty("os.name").startsWith("Windows")
if (windows) {
    include(":windowsSdk")
    project(":windowsSdk").projectDir = file("windows/sdk")
}
