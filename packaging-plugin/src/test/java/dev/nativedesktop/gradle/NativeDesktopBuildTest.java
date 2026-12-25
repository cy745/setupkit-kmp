package dev.nativedesktop.gradle;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static dev.nativedesktop.gradle.SyntheticExecutables.machoArm64;
import static dev.nativedesktop.gradle.SyntheticExecutables.pe;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** PKG-01：Gradle TestKit 以 withPluginClasspath() 消费本插件，验证合成宿主清单与配置缓存。 */
public class NativeDesktopBuildTest {
    private static final String APP_ID = "dev.nativedesktop.sample";
    private static final String ENTRY = "entry/sample.exe";
    private static final byte[] RUNTIME = "synthetic-runtime".getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void windowsBuildIsUpToDateAndReusesConfigurationCache() throws IOException {
        Path dir = project("", 1L);
        writeEntry(dir, pe(0x8664, 0x20B, 0x0022));
        BuildResult first = run(dir, true);
        assertEquals(TaskOutcome.SUCCESS, first.task(":verifyNativeDistribution").getOutcome());
        String manifest = manifest(dir, "mingwX64", 1L);
        assertEquals(expected("sample.exe", "mingwX64", pe(0x8664, 0x20B, 0x0022), 1L), manifest);
        assertFalse(manifest.contains(dir.toString()));

        BuildResult second = run(dir, true);
        assertTrue(second.getOutput(), second.getOutput().contains("Reusing configuration cache"));
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":verifyNativeDistribution").getOutcome());
        assertEquals(manifest, manifest(dir, "mingwX64", 1L));

        writeBuild(dir, "", 7L);
        BuildResult third = run(dir, true);
        assertFalse(third.getOutput().contains("Reusing configuration cache"));
        assertEquals(TaskOutcome.SUCCESS, third.task(":verifyNativeDistribution").getOutcome());
        assertTrue(manifest(dir, "mingwX64", 7L).contains("\nbuild=7\n"));
    }

    @Test
    public void macOsBundleIsUpToDateAndReusesConfigurationCache() throws IOException {
        Path dir = project("macOS { target.set(\"macosArm64\"); bundleId.set(\"" + APP_ID + "\") }", 1L);
        byte[] image = machoArm64(2);
        writeEntry(dir, image);
        BuildResult first = run(dir, true);
        assertEquals(TaskOutcome.SUCCESS, first.task(":verifyNativeDistribution").getOutcome());
        assertEquals(expected("sample.exe", "macosArm64", image, 1L),
                manifest(dir, "macosArm64", 1L));

        BuildResult second = run(dir, true);
        assertTrue(second.getOutput(), second.getOutput().contains("Reusing configuration cache"));
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":verifyNativeDistribution").getOutcome());
        assertFalse(manifest(dir, "macosArm64", 1L).contains(dir.toString()));
    }

    @Test
    public void wrongArchitectureFailsAndRemovesStaleManifest() throws IOException {
        Path dir = project("", 1L);
        writeEntry(dir, pe(0x8664, 0x20B, 0));
        run(dir, true);
        Path manifest = dir.resolve("build/native-desktop/" + APP_ID + "/mingwX64/1/manifest.txt");
        assertTrue(Files.exists(manifest));
        writeEntry(dir, machoArm64(2));
        BuildResult result = run(dir, false);
        assertTrue(result.getOutput(), result.getOutput().contains("does not match target mingwX64"));
        assertFalse(Files.exists(manifest));
    }

    @Test
    public void invalidApplicationIdFailsAndRemovesStaleManifest() throws IOException {
        Path dir = project("", 1L);
        writeBuild(dir, "", 1L, "not a valid id");
        writeEntry(dir, pe(0x8664, 0x20B, 0x0022));
        BuildResult result = run(dir, false);
        assertTrue(result.getOutput(), result.getOutput().contains("application.id"));
        assertFalse(Files.exists(dir.resolve("build/native-desktop/not a valid id/mingwX64/1/manifest.txt")));
        assertFalse(Files.exists(dir.resolve("build/native-desktop/manifest.txt")));
    }

    @Test
    public void rejectsBundleIdentityMismatchAndUnknownTarget() throws IOException {
        Path project = project("macOS { target.set('macosArm64'); bundleId.set('other.app') }", 1L);
        writeEntry(project, machoArm64(2));
        assertTrue(run(project, false).getOutput().contains("macOS.bundleId must match application.id"));
        writeBuild(project, "windows { target.set('unknown'); executable.set('sample.exe') }", 1L);
        assertTrue(run(project, false).getOutput().contains("Invalid windows.target"));
    }

    @Test
    public void missingFileFailsBeforeTaskAction() throws IOException {
        Path project = project("", 1L);
        BuildResult result = run(project, false);
        assertTrue(result.getOutput(), result.getOutput().contains("entryFile"));
        assertFalse(Files.exists(project.resolve("build/native-desktop/" + APP_ID + "/mingwX64/1/manifest.txt")));
        assertFalse(Files.exists(project.resolve("build/native-desktop/manifest.txt")));
    }

    @Test
    public void windowsInstallerHasOnePackagingEntryAndAllEngineResources() throws IOException {
        var result = GradleRunner.create().withProjectDir(project("", 1L).toFile()).withPluginClasspath()
                .withArguments("tasks", "--all", "--offline").build();
        assertTrue(result.getOutput().contains("packageWindowsInstaller"));
        for (String retired : List.of("packageWindowsExe", "packageWindowsZip", "generateWindowsLauncher",
                "generateUpdateManifest", "verifyUpdateManifest", "generateWindowsDownloadPage")) {
            assertFalse(retired, result.getOutput().contains(retired));
        }
        for (String source : PackageWindowsInstaller.INSTALLER_SOURCES) {
            String path = PackageWindowsInstaller.ENGINE_RESOURCE_ROOT + "windows/installer/" + source;
            try (var stream = PackageWindowsInstaller.class.getResourceAsStream(path)) {
                assertTrue(path, stream != null && stream.read() != -1);
            }
        }
    }

    private Path project(String targets, long build) throws IOException {
        Path dir = temp.newFolder("fixture-" + System.nanoTime()).toPath().toRealPath();
        Files.writeString(dir.resolve("settings.gradle"), "rootProject.name = 'consumer-fixture'\n", StandardCharsets.UTF_8);
        writeBuild(dir, targets, build);
        return dir;
    }

    private static void writeBuild(Path dir, String targets, long build) throws IOException {
        writeBuild(dir, targets, build, APP_ID);
    }

    private static void writeBuild(Path dir, String targets, long build, String id) throws IOException {
        String script = "plugins { id 'com.lalilu.native.desktop' }\n"
                + "nativeDesktop {\n"
                + "    application { id.set('" + id + "'); displayName.set('Sample'); versionName.set('1.0'); buildNumber.set(" + build + "L) }\n"
                + "    " + (targets.isEmpty() ? "windows { target.set('mingwX64'); executable.set('sample.exe') }" : targets) + "\n"
                + "    entryFile.set(provider { layout.projectDirectory.file('" + ENTRY + "') })\n"
                + "    payload('runtime/data.txt', layout.projectDirectory.file('runtime/data.txt'))\n"
                + "}\n";
        Files.writeString(dir.resolve("build.gradle"), script, StandardCharsets.UTF_8);
        writePayload(dir);
    }

    private static void writeEntry(Path dir, byte[] image) throws IOException {
        Path file = dir.resolve(ENTRY);
        Files.createDirectories(file.getParent());
        Files.write(file, image);
    }

    private static void writePayload(Path dir) throws IOException {
        Path file = dir.resolve("runtime/data.txt");
        Files.createDirectories(file.getParent());
        Files.write(file, RUNTIME);
    }

    private static String manifest(Path dir, String target, long build) throws IOException {
        return Files.readString(
                dir.resolve("build/native-desktop/" + APP_ID + "/" + target + "/" + build + "/manifest.txt"),
                StandardCharsets.UTF_8);
    }

    private static BuildResult run(Path dir, boolean expectSuccess) {
        GradleRunner runner = GradleRunner.create()
                .withProjectDir(dir.toFile())
                .withPluginClasspath()
                .withArguments("verifyNativeDistribution", "--configuration-cache", "--offline", "--stacktrace");
        return expectSuccess ? runner.build() : runner.buildAndFail();
    }

    private static String expected(String entry, String target, byte[] image, long build) {
        List<String> lines = new ArrayList<>();
        lines.add("file=" + entry + "\t" + image.length + "\t" + ManifestEntry.sha256(image) + "\n");
        lines.add("file=runtime/data.txt\t" + RUNTIME.length + "\t" + ManifestEntry.sha256(RUNTIME) + "\n");
        lines.sort(String::compareTo);
        StringBuilder manifest = new StringBuilder("native-desktop-payload 1\nentry=" + entry + "\nappId=" + APP_ID
                + "\nbuild=" + build + "\ntarget=" + target + "\n");
        for (String line : lines) manifest.append(line);
        return manifest.toString();
    }
}
