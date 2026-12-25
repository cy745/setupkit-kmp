package dev.nativedesktop.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/** Windows native entry and installer inputs. Every value stays lazy until a task executes. */
public abstract class WindowsOptions {
    public abstract Property<String> getTarget();

    /** 相对可执行文件名（如 sample.exe），不是路径。 */
    public abstract Property<String> getExecutable();

    public abstract ListProperty<WindowsPluginHost> getPluginHosts();

    /** The application loads hostDll before plugin DLLs and keeps it loaded for their lifetime. */
    public void pluginHost(String pluginDirectory, String hostDll, String sharedDll) {
        getPluginHosts().add(new WindowsPluginHost(pluginDirectory, hostDll, sharedDll));
    }

    public abstract RegularFileProperty getIcon();
    /** Optional banner image. */
    public abstract RegularFileProperty getBanner();
    public abstract Property<String> getPublisher();
    public abstract Property<String> getFolder();
    public abstract Property<String> getInstallHint();
    public abstract Property<String> getUninstallHint();
    /** #RRGGBB color, defaults to #027063. */
    public abstract Property<String> getAccent();
    /** Relative database path below AppData; empty means the application has no database. */
    public abstract Property<String> getDatabase();
    /** Optional SHA-256 of the runtime archive; empty skips the check. */
    public abstract Property<String> getRuntimeSha256();
    /** Directory holding the entry executable and its runtime dependencies. */
    public abstract DirectoryProperty getRuntimeDirectory();
}
