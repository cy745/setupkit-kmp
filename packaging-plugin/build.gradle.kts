import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    `java-gradle-plugin`
}

group = "dev.nativedesktop"
version = "0.2.0-SNAPSHOT" // 内部开发，不发布

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// 插件与测试均为 Java，构建脚本使用 Kotlin DSL（由 Gradle 自带的 Kotlin 运行）。
gradlePlugin {
    plugins {
        create("nativeDesktop") {
            id = "com.lalilu.native.desktop"
            implementationClass = "dev.nativedesktop.gradle.NativeDesktopPlugin"
            displayName = "Native Desktop packaging"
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
