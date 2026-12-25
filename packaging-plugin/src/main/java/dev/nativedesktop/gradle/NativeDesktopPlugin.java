package dev.nativedesktop.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.provider.Provider;

/** Verifies declared release inputs and packages the Windows installer and update archive. */
public class NativeDesktopPlugin implements Plugin<Project> {
    public static final String EXTENSION_NAME = "nativeDesktop";
    public static final String VERIFY_TASK_NAME = "verifyNativeDistribution";

    @Override
    public void apply(Project project) {
        NativeDesktopExtension extension = project.getExtensions().create(EXTENSION_NAME, NativeDesktopExtension.class);

        // If both platforms are declared, pick the local link task's platform.
        Provider<NativeTarget> win = extension.getWindows().getTarget().map(value -> {
            if (!NativeTarget.WINDOWS.kotlinTarget().equals(value)) throw new IllegalArgumentException("Invalid windows.target");
            return NativeTarget.WINDOWS;
        });
        Provider<NativeTarget> mac = extension.getMacOS().getTarget().map(value -> {
            if (!NativeTarget.MACOS.kotlinTarget().equals(value)) throw new IllegalArgumentException("Invalid macOS.target");
            return NativeTarget.MACOS;
        });
        Provider<NativeTarget> target = System.getProperty("os.name").startsWith("Windows")
                ? win.orElse(mac) : mac.orElse(win);
        Provider<String> executable = extension.getWindows().getExecutable();
        Provider<String> linkedName = extension.getEntryFile().map(file -> file.getAsFile().getName());
        Provider<String> entryName = target.flatMap(it -> it.isWindows() ? executable : linkedName);
        Provider<String> bundleId = extension.getMacOS().getBundleId();
        Provider<String> appId = extension.getApplication().getId();
        Provider<String> identity = target.flatMap(it -> it.isWindows() ? appId : bundleId.zip(appId, (bundle, app) -> {
            if (!app.equals(bundle)) throw new IllegalArgumentException("macOS.bundleId must match application.id");
            return app;
        }));
        var build = extension.getApplication().getBuildNumber();
        var relativeRoot = identity.zip(target, (id, platform) -> {
            if (!VerifyNativeDistribution.isValidIdentifier(id)) {
                throw new IllegalArgumentException("Invalid application.id");
            }
            PayloadNames.validate(java.util.List.of(id));
            return "native-desktop/" + id + "/" + platform.kotlinTarget();
        }).zip(build, (root, number) -> {
            if (number <= 0) throw new IllegalArgumentException("Expected positive buildNumber");
            return root + "/" + number;
        });
        Provider<Directory> root = project.getLayout().getBuildDirectory().dir(relativeRoot);
        var tasks = project.getTasks();
        var windows = extension.getWindows();
        var app = extension.getApplication();
        windows.getPublisher().convention(app.getDisplayName());
        windows.getFolder().convention(app.getDisplayName());
        windows.getDatabase().convention("");
        windows.getInstallHint().convention("");
        windows.getUninstallHint().convention("");
        windows.getAccent().convention("#027063");
        tasks.register("packageWindowsInstaller", PackageWindowsInstaller.class, task -> {
            task.setGroup("distribution");
            task.getApplicationId().set(app.getId());
            task.getEntryFile().set(extension.getEntryFile());
            task.getBuildNumber().set(app.getBuildNumber());
            task.getVersionName().set(app.getVersionName().orElse(app.getBuildNumber().map(Object::toString)));
            task.getDisplayName().set(app.getDisplayName());
            task.getDownloadPage().set(app.getDownloadPage());
            task.getPublisher().set(windows.getPublisher());
            task.getFolder().set(windows.getFolder());
            task.getInstallHint().set(windows.getInstallHint());
            task.getUninstallHint().set(windows.getUninstallHint());
            task.getAccent().set(windows.getAccent());
            task.getDatabase().set(windows.getDatabase());
            task.getRuntimeSha256().set(windows.getRuntimeSha256());
            task.getIcon().set(windows.getIcon());
            task.getBanner().set(windows.getBanner());
            task.getExecutable().set(windows.getExecutable());
            task.getRuntimeDirectory().set(windows.getRuntimeDirectory());
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("native-desktop/windows"));
        });
        tasks.withType(PayloadTask.class).configureEach(task -> {
            task.getEntryName().set(entryName);
            task.getEntryFile().set(extension.getEntryFile());
            task.getPayloadFiles().set(extension.getPayloadFiles());
        });
        var prepare = tasks.register("prepareNativeDistribution", PrepareNativeDistribution.class, task -> {
            task.setGroup("distribution");
            task.getStage().set(root.map(it -> it.dir("stage")));
        });
        tasks.withType(StagedPayload.class).configureEach(task -> {
            task.getApplicationId().set(identity);
            task.getBuildNumber().set(build);
            task.getNativeTarget().set(target);
            task.getPluginHosts().set(extension.getWindows().getPluginHosts());
            task.getStage().set(prepare.flatMap(PrepareNativeDistribution::getStage));
        });
        tasks.register(VERIFY_TASK_NAME, VerifyNativeDistribution.class, task -> {
            task.setGroup("verification");
            task.getManifestFile().set(root.map(it -> it.file("manifest.txt")));
        });
    }
}
