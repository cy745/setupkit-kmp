# SetupKit

面向 Kotlin Multiplatform 桌面应用的原生安装器、更新与崩溃回退工具。当前支持 Kotlin/Native 的 Windows x64 目标（`mingwX64`）。宿主配置品牌、实现检查更新页面和发布渠道，框架负责打包、启动、校验、回退和卸载。

## 使用 Maven Central

在 `settings.gradle.kts` 的 `pluginManagement.repositories` 和项目依赖仓库中均加入 `mavenCentral()`。打包模块和应用模块分别使用同一版本的插件和运行库。

```kotlin
// 打包模块
plugins { id("io.github.cy745.setupkit") version "0.2.0" }

// 应用模块
kotlin {
    sourceSets.mingwX64Main.dependencies {
        implementation("io.github.cy745.setupkit:setupkit-runtime:0.2.0")
    }
}
```

## 仓库结构

| 目录 | 用途 |
| --- | --- |
| [packaging-plugin](packaging-plugin) | 独立 Gradle 插件，提供 `packageWindowsInstaller` |
| [windows/installer](windows/installer) | 安装与卸载向导、启动器、维护程序及打包工具 |
| [windows/sdk](windows/sdk) | Kotlin/Native 应用会话、数据库路径和更新 API |
| [windows/tests](windows/tests) | 隔离宿主、安装包和生命周期回归 |

## Windows 本地验证

准备 JDK 21、Python 3.11+、MSVC x64 和 .NET Framework 4.x。在仓库根目录执行下列命令。

```powershell
.\gradlew.bat :setupkit-gradle-plugin:test :setupkit-runtime:mingwX64Test publishAllPublicationsToVerificationRepository
.\gradlew.bat -p windows/tests/consumer linkDebugExecutableMingwX64
python -B windows/tests/verify.py
```

宿主接入和打包配置见[架构与对外 API](docs/ARCHITECTURE.md)。运行 `packageWindowsInstaller` 一次生成安装 EXE 与更新 ZIP。发布签名和渠道由宿主负责。

## 发布 SetupKit

更新 `gradle.properties` 中的 `VERSION_NAME` 和文档示例，确认 Windows 验证通过，再从该提交推送同名版本标签（如 `v0.2.0`）。[发布工作流](.github/workflows/release.yml) 校验标签、测试独立消费工程和安装流程，随后签名并自动发布到 Maven Central。

仓库 Actions Secrets 需要 Central User Token 的 `CENTRAL_USERNAME`、`CENTRAL_PASSWORD`，以及 ASCII 格式的 PGP 私钥 `SIGNING_KEY` 和口令 `SIGNING_PASSWORD`。仅发布步骤读取凭据。发布公钥指纹为 `1D6B 5E37 C5AF 3397 46A8 9109 70C8 657B CDE1 56A3`。

## 许可

SetupKit 采用 [Apache License 2.0](LICENSE)。Gradle Wrapper 的归属信息见 [NOTICE](NOTICE)。构建时获取的依赖保留各自的许可。宿主应用、图标、运行库和签名材料由接入项目自行提供。
