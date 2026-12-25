import java.util.Properties

plugins {
    kotlin("multiplatform") version "2.4.20"
    id("io.github.cy745.setupkit")
}

repositories {
    exclusiveContent {
        forRepository { maven { url = uri("../../../build/verification-repo") } }
        filter { includeGroup("io.github.cy745.setupkit") }
    }
    mavenCentral()
}
val kitVersion = Properties().apply {
    file("../../../gradle.properties").inputStream().use { load(it) }
}.getProperty("VERSION_NAME")

kotlin {
    mingwX64 { binaries.executable() }
    sourceSets.mingwX64Main.dependencies {
        implementation("io.github.cy745.setupkit:setupkit-runtime:$kitVersion")
    }
}
