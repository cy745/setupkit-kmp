package dev.nativedesktop.gradle;

import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@CacheableTask
public abstract class VerifyNativeDistribution extends StagedPayload {
    @OutputFile
    public abstract RegularFileProperty getManifestFile();

    @TaskAction
    public void verify() throws IOException {
        Path output = getManifestFile().get().getAsFile().toPath();
        Files.deleteIfExists(output);

        List<String> problems = new ArrayList<>();
        String appId = getApplicationId().getOrNull();
        if (appId == null || !isValidIdentifier(appId)) {
            problems.add("application.id must be a reverse-domain identifier, e.g. dev.nativedesktop.sample");
        }
        Long build = getBuildNumber().getOrNull();
        if (build == null || build <= 0L) {
            problems.add("application.buildNumber must be a positive Long");
        }
        NativeTarget target = getNativeTarget().getOrNull();
        if (target == null) {
            problems.add("no supported native target: set windows.target=mingwX64 or macOS.target=macosArm64 (Linux is unsupported)");
        }
        String entryName = getEntryName().getOrNull();
        if (entryName == null || !isValidEntryName(entryName)) {
            problems.add("entry file name must be a plain file name without directories, length 1-255");
        }
        File entry = getEntryFile().isPresent() ? getEntryFile().get().getAsFile() : null;
        if (entry == null) {
            problems.add("entryFile is not configured");
        } else if (!Files.isRegularFile(entry.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            problems.add("entry file is missing, empty or not a regular file");
        }
        if (entry != null && !entry.getName().equals(entryName)) problems.add("entry file name mismatch");
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }

        var manifest = new StringBuilder(header());
        for (var file : checkedStage().entrySet()) {
            manifest.append(ManifestEntry.copy(file.getKey(), file.getValue(), OutputStream.nullOutputStream()).line());
        }
        Files.createDirectories(output.getParent());
        Files.writeString(output, manifest, StandardCharsets.UTF_8);
    }

    static boolean isValidIdentifier(String value) {
        if (!value.contains(".") || value.isEmpty() || value.length() > 128 || value.endsWith(".") || value.contains("..")) {
            return false;
        }
        boolean segmentStart = true;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            char lower = (char) (c | 0x20);
            boolean letter = lower >= 'a' && lower <= 'z';
            if (c == '.') {
                if (segmentStart) {
                    return false;
                }
                segmentStart = true;
            } else if (segmentStart) {
                if (!letter) {
                    return false;
                }
                segmentStart = false;
            } else if (!letter && !(c >= '0' && c <= '9') && c != '_') {
                return false;
            }
        }
        return !segmentStart;
    }

    static boolean isValidEntryName(String name) {
        if (name.isEmpty() || name.length() > 255 || name.equals(".") || name.equals("..")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '/' || c == '\\' || c == ':') {
                return false;
            }
        }
        return true;
    }
}
