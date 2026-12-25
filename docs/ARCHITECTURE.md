# 架构与对外 API

## Windows x64 接入

开发时从 `settings.gradle.kts` 在 pluginManagement 中 includeBuild 指向 `packaging-plugin`。将框架 `windows/sdk` 作为 `:windowsSdk` 子项目接入宿主 Kotlin Multiplatform 构建，mingwX64Main 依赖该项目。SDK 使用同仓库 `windows/installer/session.h`。安装器构建源码随插件资源提供，运行时不需要 Python、JDK、Gradle。

```kotlin
plugins { id("com.lalilu.native.desktop") }
nativeDesktop {
    application {
        id.set("com.example.demo")
        displayName.set("示例")
        versionName.set("1.1.0-beta.1")
        buildNumber.set(101L)
        downloadPage.set("https://example.com/releases")
    }
    windows {
        executable.set("Example.exe")
        icon.set(file("app.png"))
        banner.set(file("banner.png"))
        accent.set("#027063")
        folder.set("Example")
        publisher.set("Example")
        installHint.set("为当前用户安装")
        uninstallHint.set("卸载将保留个人数据")
        database.set("Example/library.db")
        runtimeDirectory.set(file("runtime"))
    }
    entryFile.set(file("runtime/Example.exe"))
}
```

使用 `packageWindowsInstaller`，让它显式依赖生成入口及运行文件的任务。运行目录只放待分发文件，除 EXE 外连同子目录打包，入口单独指定。可用 `runtimeSha256` 固定排序后的 DLL 清单摘要。图标必填，安装窗口为 648 × 450，左侧配图建议按 222 × 442 等比提供，距左、上、下边缘各 4 个逻辑像素。未提供 banner 时用图标、应用名与版本；数据库可留空，配置时为漫游 AppData 下的相对路径。当前仅支持一个 SQLite 主库。内置构建工具为 Windows x64、Python 3.11+、MSVC x64 和 .NET Framework 4.x。

安装器与已安装的维护程序共享窗口和卸载页。重新打开安装包时，以当前用户的登记目录为入口，只读取原维护程序的元数据，核对应用标识、入口名、数据库配置和启动器摘要。首次安装的构建号决定哪个版本使用原数据库路径。新包仅更新应用，复用原启动器和维护程序，保留原有数据库映射。独立升级包与应用内更新共用候选验证流程。窗口等待用户决定时不占用播放器运行锁，确认操作后再取锁并复核安装状态。

由宿主在启动时构造 `WindowsRuntime(build, args)`，打开数据库前使用 `databasePath(original)`。当 `validating` 为真，确认数据库可用且已提交验证画面后，在工作线程执行 `confirmCandidate()`。正式首帧成功时调用 `markReady()`。正常退出或已捕获的崩溃分别调用 `finish(false)` 和 `finish(true)`。

查询渠道由应用选择。宿主先比较构建号，调用 `isBlocked(target)` 排除坏版。下载时调用 `prepare(target, size, sha256, progress) { write -> … }` 并串行交付字节块。仅在校验成功且用户确认后调用 `install()` 并正常关闭应用。维护器等待原进程退出后切换。

使用 `selectedAtMillis()` 获取当前版本成功更新的 UTC 毫秒时间。首次安装、回退和无法判断时返回 `null`，宿主隐藏时间。构建接入时应允许未配置 SDK 的宿主同步工程，并在请求 Windows 编译或打包时明确提示所需模块。
