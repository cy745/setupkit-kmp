package dev.nativedesktop.gradle;

import org.gradle.api.Action;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.file.RegularFile;

import javax.inject.Inject;

/**
 * 目标 DSL 子集：
 * <pre>
 * nativeDesktop {
 *     application { id.set("..."); displayName.set("..."); versionName.set("..."); buildNumber.set(1L) }
 *     windows { target.set("mingwX64"); executable.set("app.exe") }
 *     macOS { target.set("macosArm64"); bundleId.set("...") }
 *     entryFile.set(provider) // 由消费端绑定 KMP release 输出
 * }
 * </pre>
 * 全部值以惰性 Provider 保存，只在任务执行期解析，配置缓存阶段不读取。
 */
public abstract class NativeDesktopExtension {
    private final ObjectFactory objects;
    public abstract ListProperty<PayloadFile> getPayloadFiles();

    public void payload(String relativePath, RegularFile source) {
        PayloadFile file = objects.newInstance(PayloadFile.class);
        file.getDestination().set(relativePath);
        file.getSource().set(source);
        getPayloadFiles().add(file);
    }

    public void payload(String relativePath, Provider<RegularFile> source) {
        PayloadFile file = objects.newInstance(PayloadFile.class);
        file.getDestination().set(relativePath);
        file.getSource().set(source);
        getPayloadFiles().add(file);
    }

    private final NativeApplication application;
    private final WindowsOptions windows;
    private final MacOsOptions macOs;
    private final RegularFileProperty entryFile;

    @Inject
    public NativeDesktopExtension(ObjectFactory objects) {
        this.objects = objects;
        this.application = objects.newInstance(NativeApplication.class);
        this.windows = objects.newInstance(WindowsOptions.class);
        this.macOs = objects.newInstance(MacOsOptions.class);
        this.entryFile = objects.fileProperty();
    }

    public NativeApplication getApplication() {
        return application;
    }

    public WindowsOptions getWindows() {
        return windows;
    }

    public MacOsOptions getMacOS() {
        return macOs;
    }

    public RegularFileProperty getEntryFile() {
        return entryFile;
    }

    public void application(Action<? super NativeApplication> action) {
        action.execute(application);
    }

    public void windows(Action<? super WindowsOptions> action) {
        action.execute(windows);
    }

    public void macOS(Action<? super MacOsOptions> action) {
        action.execute(macOs);
    }
}
