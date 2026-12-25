import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    kotlin("multiplatform") version "2.4.20" apply false
    id("com.vanniktech.maven.publish") version "0.36.0" apply false
}

subprojects {
    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            publishToMavenCentral()
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
        }
        tasks.withType<Jar>().configureEach {
            from(rootProject.files("LICENSE", "NOTICE")) { into("META-INF") }
        }
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "verification"
                url = rootProject.layout.buildDirectory.dir("verification-repo").get().asFile.toURI()
            }
        }
    }
}
