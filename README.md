# SetupKit

面向 Kotlin Multiplatform 桌面应用的原生安装器、更新与崩溃回退工具。当前支持 Kotlin/Native 的 Windows x64 目标（`mingwX64`）。宿主配置品牌、实现检查更新页面和发布渠道，框架负责打包、启动、校验、回退和卸载。

仓库名为 `setupkit-kmp`。为保持已有工程兼容，Gradle 插件 ID 仍为 `com.lalilu.native.desktop`，配置入口仍为 `nativeDesktop {}`。

## 仓库结构

| 目录 | 用途 |
| --- | --- |
| [packaging-plugin](packaging-plugin) | 独立 Gradle 插件，提供 `packageWindowsInstaller` |
| [windows/installer](windows/installer) | 安装与卸载向导、启动器、维护程序及打包工具 |
| [windows/sdk](windows/sdk) | Kotlin/Native 应用会话、数据库路径和更新 API |
| [windows/reader](windows/reader) | 构建阶段的资源归档共享读取适配 |
| [windows/tests](windows/tests) | 隔离宿主、安装包和生命周期回归 |

## Windows 本地验证

准备 JDK 17+、Python 3.11+、MSVC x64 和 .NET Framework 4.x。在仓库根目录执行下列命令，先构建 SDK 再编译测试播放器。

```powershell
.\gradlew.bat -p packaging-plugin test
.\gradlew.bat :windowsSdk:mingwX64Test
python -B windows/reader/check_player_reader.py
python -B windows/tests/verify.py
```

宿主接入和打包配置见[架构与对外 API](docs/ARCHITECTURE.md)。运行 `packageWindowsInstaller` 一次生成安装 EXE 与更新 ZIP。发布签名和渠道由宿主负责。

## 许可

SetupKit 采用 [Apache License 2.0](LICENSE)。Gradle Wrapper 的归属信息见 [NOTICE](NOTICE)。构建时获取的依赖保留各自的许可。宿主应用、图标、运行库和签名材料由接入项目自行提供。
