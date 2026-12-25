package dev.nativedesktop.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;
import java.util.SortedMap;
import java.util.TreeMap;

public abstract class StagedPayload extends PayloadTask {
    @InputDirectory @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getStage();

    @Input public abstract Property<String> getApplicationId();
    @Input public abstract Property<Long> getBuildNumber();
    @Input public abstract Property<NativeTarget> getNativeTarget();

    @Nested public abstract ListProperty<WindowsPluginHost> getPluginHosts();

    final String header() {
        return "native-desktop-payload 1\nentry=" + getEntryName().get()
                + "\nappId=" + getApplicationId().get() + "\nbuild=" + getBuildNumber().get()
                + "\ntarget=" + getNativeTarget().get().kotlinTarget() + "\n";
    }

    final SortedMap<String, Path> checkedStage() throws IOException {
        var expected = sources();
        var files = new TreeMap<String, Path>();
        var root = getStage().get().getAsFile().toPath().toAbsolutePath().normalize();
        PrepareNativeDistribution.checkPath(root, true);
        PrepareNativeDistribution.checkStage(root);
        try (var tree = Files.walk(root)) {
            for (Path path : (Iterable<Path>) tree::iterator) {
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = root.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                        || !expected.containsKey(name) || Files.mismatch(path, expected.get(name)) != -1) {
                    throw new IOException("Unexpected or modified staged file: " + name);
                }
                if (!getNativeTarget().get().isWindows()) checkMacBinary(name, path);
                files.put(name, path);
            }
        }
        if (!expected.keySet().equals(files.keySet())) throw new IOException("Missing staged files");
        if (getNativeTarget().get().isWindows()) WindowsDependencies.verify(files, getEntryName().get(), getPluginHosts().get());
        return files;
    }

    private void checkMacBinary(String name, Path file) throws IOException {
        if (!name.equals(getEntryName().get())) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".dll") || lower.endsWith(".exe"))
                throw new IllegalArgumentException("Windows binary on macOS");
            return;
        }
        byte[] prefix;
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            prefix = in.readNBytes(4096);
        }
        if (prefix.length == 0) throw new IllegalArgumentException("entry file is empty");
        if (!ExecutableHeader.inspect(prefix).matches(NativeTarget.MACOS)) {
            throw new IllegalArgumentException("executable architecture does not match target macosArm64");
        }
    }
}
