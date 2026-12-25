pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
}
rootProject.name = "setupkit-kmp"
include(":setupkit-gradle-plugin")
project(":setupkit-gradle-plugin").projectDir = file("packaging-plugin")
if (System.getProperty("os.name").startsWith("Windows")) {
    include(":setupkit-runtime")
    project(":setupkit-runtime").projectDir = file("windows/sdk")
}
