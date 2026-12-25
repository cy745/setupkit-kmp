package dev.nativedesktop.gradle;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static dev.nativedesktop.gradle.ImportFixture.*;
import static org.junit.Assert.*;

public class WindowsPluginHostTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final WindowsPluginHost HOST =
            new WindowsPluginHost("lib/plugins", "lib/host.dll", "lib/core.dll");

    private Path write(String name, byte[] data) throws IOException {
        return Files.write(temp.getRoot().toPath().resolve(name), data);
    }

    private Map<String, Path> payload() throws IOException {
        var files = new TreeMap<String, Path>();
        files.put("app.exe", write("app.exe", image(false, "kernel32.dll")));
        files.put("lib/host.dll", write("host.dll", image(true, "CoRE.dll")));
        files.put("lib/core.dll", write("core.dll", image(true, "kernel32.dll")));
        files.put("lib/plugins/audio/player.dll", write("player.dll", image(true, "CORE.DLL")));
        return files;
    }

    private void rejects(Map<String, Path> files, WindowsPluginHost... hosts) {
        assertThrows(IOException.class, () -> WindowsDependencies.verify(files, "app.exe", List.of(hosts)));
    }

    @Test public void onlyExplicitDllConsumersWithinSubtreeQualify() throws Exception {
        var files = payload();
        rejects(files);
        WindowsDependencies.verify(files, "app.exe", List.of(HOST));
        files.put("lib/plugins-other/player.dll", files.get("lib/plugins/audio/player.dll"));
        rejects(files, HOST);
        files.remove("lib/plugins-other/player.dll");
        files.put("lib/plugins/audio/tool.exe", write("tool.exe", image(false, "core.dll")));
        rejects(files, HOST);
    }

    @Test public void hostAndLibraryMustBeUniquePresentAndAdjacent() throws Exception {
        for (String name : List.of("host.dll", "core.dll")) {
            var files = payload();
            files.put("another/" + name.toUpperCase(java.util.Locale.ROOT), files.get("lib/" + name));
            rejects(files, HOST);
            files = payload();
            Path missing = files.remove("lib/" + name);
            rejects(files, HOST);
            files.put("other/" + name, missing);
            rejects(files, HOST);
        }
        rejects(payload(), new WindowsPluginHost("lib/plugins", "lib/host.dll", "other/core.dll"));
    }

    @Test public void indirectOrDelayedHostImportDoesNotGuaranteePreload() throws Exception {
        var files = payload();
        files.put("lib/host.dll", write("delay.dll", table(true, true, "core.dll")));
        rejects(files, HOST);
        files.put("lib/host.dll", write("indirect.dll", image(true, "middle.dll")));
        files.put("lib/middle.dll", write("middle.dll", image(true, "core.dll")));
        rejects(files, HOST);
    }

    @Test public void validatesPathsRejectsUnusedAndDuplicateDeclarations() throws Exception {
        var files = payload();
        var invalid = new WindowsPluginHost("lib/../plugins", "lib/host.dll", "lib/core.dll");
        assertThrows(IllegalArgumentException.class, () -> WindowsDependencies.verify(files, "app.exe", List.of(invalid)));
        rejects(files, HOST, HOST);
        rejects(files, new WindowsPluginHost("lib/plugin", "lib/host.dll", "lib/core.dll"));
        files.remove("lib/plugins/audio/player.dll");
        rejects(files, HOST);
    }

    @Test public void mustResolveRemainingImportsOfPluginsAndPrerequisites() throws Exception {
        var files = payload();
        files.put("lib/plugins/video.dll", write("video.dll", image(true, "core.dll", "missing.dll")));
        rejects(files, HOST);
        files.remove("lib/plugins/video.dll");
        files.put("lib/core.dll", write("core.dll", image(true, "missing.dll")));
        rejects(files, HOST);
    }

    @Test public void nestedHostCannotItselfRelyOnSharedImport() throws Exception {
        var files = payload();
        files.put("lib/plugins/nested.dll", write("nested.dll", image(true, "core.dll", "helper.dll")));
        files.put("lib/plugins/helper.dll", write("helper.dll", image(true, "kernel32.dll")));
        files.put("lib/plugins/audio/sub.dll", write("sub.dll", image(true, "helper.dll")));
        rejects(files, HOST, new WindowsPluginHost("lib/plugins/audio", "lib/plugins/nested.dll",
                "lib/plugins/helper.dll"));
    }
}
