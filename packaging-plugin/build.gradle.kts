import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    `java-gradle-plugin`
    id("com.vanniktech.maven.publish")
}

mavenPublishing {
    pom {
        name.set("SetupKit Gradle Plugin")
        description.set("Build native Windows installers and update archives for Kotlin Multiplatform.")
    }
}
tasks.withType<Javadoc>().configureEach { options.encoding = "UTF-8" }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// 插件与测试均为 Java，构建脚本使用 Kotlin DSL（由 Gradle 自带的 Kotlin 运行）。
gradlePlugin {
    plugins {
        create("nativeDesktop") {
            id = "io.github.cy745.setupkit"
            implementationClass = "dev.nativedesktop.gradle.NativeDesktopPlugin"
            displayName = "SetupKit"
            description = "Native payload verification, Windows installer and update archive."
        }
    }
}

repositories { mavenCentral() }

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // 配置缓存默认关闭；配置缓存用例在 GradleRunner 中通过 --configuration-cache on 显式开启。
    systemProperty("org.gradle.configuration-cache", "false")
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }

tasks.processResources {
    from("../windows/installer") {
        include("package.py", "compile.cmd", "launcher.cpp", "health_test.cpp", "session.h", "app.manifest",
                "Artwork.cs", "Branding.cs", "Shared.cs", "Store.cs", "Setup.cs", "Install.cs", "Maintenance.cs", "UninstallDialog.cs")
        into("native-desktop/windows-engine/windows/installer")
    }
}
