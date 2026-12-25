plugins {
    kotlin("multiplatform")
    id("com.vanniktech.maven.publish")
}

mavenPublishing {
    pom {
        name.set("SetupKit Runtime")
        description.set("Kotlin/Native Windows runtime for desktop application updates and crash rollback.")
    }
}

kotlin {
    mingwX64 {
        compilations.getByName("main").cinterops.create("session") {
            definitionFile.set(file("session.def"))
            includeDirs("../installer")
        }
    }
    sourceSets.mingwX64Test.dependencies {
        implementation(kotlin("test"))
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    }
    sourceSets.mingwX64Main.dependencies {
        implementation("com.squareup.okio:okio:3.18.2")
    }
}

tasks.withType<Jar>().configureEach {
    if (name == "mingwX64SourcesJar") from("session.def", "../installer/session.h")
    if (name.endsWith("EmptyJavadocJar")) from(rootProject.file("docs/ARCHITECTURE.md"))
}
