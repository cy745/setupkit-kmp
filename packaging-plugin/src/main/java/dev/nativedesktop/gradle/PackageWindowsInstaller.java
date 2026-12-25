package dev.nativedesktop.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import org.gradle.process.ExecResult;

import javax.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Windows installer and update archive. The engine sources are embedded as plugin
 * resources and extracted into a temporary directory at execution time, then
 * {@code python -B windows/installer/package.py config.json <output>} builds the
 * installer into {@code build/native-desktop/windows}. All DSL values are
 * resolved only when the task runs, so the configuration cache can store the
 * task without touching user inputs during configuration.
 */
public abstract class PackageWindowsInstaller extends DefaultTask {
    static final String ENGINE_RESOURCE_ROOT = "/native-desktop/windows-engine/";
    static final List<String> INSTALLER_SOURCES = List.of("package.py", "compile.cmd", "launcher.cpp", "health_test.cpp",
            "session.h", "app.manifest", "Artwork.cs", "Branding.cs", "Shared.cs", "Store.cs", "Setup.cs",
            "Install.cs", "Maintenance.cs", "UninstallDialog.cs");

    @Input public abstract Property<String> getApplicationId();
    @Input public abstract Property<String> getDisplayName();
    @Input public abstract Property<Long> getBuildNumber();
    @Input public abstract Property<String> getVersionName();
    @Input @Optional public abstract Property<String> getDownloadPage();
    @Input public abstract Property<String> getExecutable();
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getEntryFile();
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getIcon();
    @InputFile @Optional @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getBanner();
    @Input public abstract Property<String> getPublisher();
    @Input public abstract Property<String> getFolder();
    @Input public abstract Property<String> getInstallHint();
    @Input public abstract Property<String> getUninstallHint();
    @Input public abstract Property<String> getAccent();
    @Input public abstract Property<String> getDatabase();
    @Input @Optional public abstract Property<String> getRuntimeSha256();
    @InputDirectory @PathSensitive(PathSensitivity.RELATIVE) public abstract DirectoryProperty getRuntimeDirectory();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract ExecOperations getExec();

    @TaskAction
    public void packageInstaller() throws IOException {
        var files = resolved();
        Path work = Files.createTempDirectory("native-desktop-windows-engine-");
        try {
            extract(work);
            Path config = work.resolve("config.json");
            Files.writeString(config, Json.write(files), StandardCharsets.UTF_8);
            Path output = getOutputDirectory().get().getAsFile().toPath().toAbsolutePath().normalize();
            Files.createDirectories(output);
            ExecResult result = getExec().exec(spec -> {
                spec.setWorkingDir(work.toFile());
                spec.commandLine("python", "-B", "windows/installer/package.py", "config.json", output.toString());
            });
            if (result.getExitValue() != 0) {
                throw new GradleException("packageWindowsInstaller failed with exit code " + result.getExitValue());
            }
        } finally {
            deleteTree(work);
        }
    }

    Map<String, Object> resolved() {
        String id = getApplicationId().get();
        if (!VerifyNativeDistribution.isValidIdentifier(id)) {
            throw new IllegalArgumentException("Invalid application.id");
        }
        Long build = getBuildNumber().get();
        if (build == null || build <= 0) {
            throw new IllegalArgumentException("Expected positive buildNumber");
        }
        String folder = getFolder().get();
        Path runtime = absoluteDirectory(getRuntimeDirectory().get().getAsFile().toPath(), "runtimeDirectory");
        Path entry = absoluteFile(getEntryFile().get().getAsFile().toPath(), "entryFile");
        Path icon = absoluteFile(getIcon().get().getAsFile().toPath(), "icon");
        Path banner = getBanner().isPresent()
                ? absoluteFile(getBanner().get().getAsFile().toPath(), "banner") : null;
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("id", id);
        config.put("displayName", text(getDisplayName(), "displayName"));
        config.put("buildNumber", build);
        config.put("versionName", getVersionName().get());
        config.put("downloadPage", optional(getDownloadPage()));
        config.put("executable", text(getExecutable(), "windows.executable"));
        config.put("entryFile", entry.toString());
        config.put("icon", icon.toString());
        config.put("banner", banner == null ? "" : banner.toString());
        config.put("publisher", text(getPublisher(), "publisher"));
        config.put("folder", folder);
        config.put("installHint", getInstallHint().getOrElse(""));
        config.put("uninstallHint", getUninstallHint().getOrElse(""));
        String accent = getAccent().getOrElse("");
        config.put("accent", accent.isEmpty() ? "#027063" : accent);
        config.put("database", getDatabase().getOrElse(""));
        config.put("runtimeSha256", getRuntimeSha256().getOrElse(""));
        config.put("runtimeDirectory", runtime.toString());
        return config;
    }

    private static String text(Property<String> property, String name) {
        String value = property.getOrNull();
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be empty");
        }
        return value;
    }

    private static String optional(Property<String> property) {
        return property.getOrElse("");
    }

    private static Path absoluteFile(Path path, String name) {
        Path absolute = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) {
            throw new IllegalArgumentException(name + " must be a regular file: " + absolute);
        }
        return absolute;
    }

    private static Path absoluteDirectory(Path path, String name) {
        Path absolute = path.toAbsolutePath().normalize();
        if (!Files.isDirectory(absolute)) {
            throw new IllegalArgumentException(name + " must be a directory: " + absolute);
        }
        return absolute;
    }

    static void extract(Path work) throws IOException {
        for (String name : INSTALLER_SOURCES) copySource(work, "windows/installer/" + name);
    }

    private static void copySource(Path work, String relative) throws IOException {
        String resource = ENGINE_RESOURCE_ROOT + relative;
        Path target = work.resolve(relative);
        Files.createDirectories(target.getParent());
        try (InputStream input = PackageWindowsInstaller.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("Missing embedded Windows installer resource " + relative);
            }
            Files.write(target, input.readAllBytes());
        }
    }

    private static void deleteTree(Path root) {
        try (var tree = Files.walk(root)) {
            tree.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
