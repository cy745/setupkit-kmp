plugins { kotlin("multiplatform") }

group = "dev.nativedesktop"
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
