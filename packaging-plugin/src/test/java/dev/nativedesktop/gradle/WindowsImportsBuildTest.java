package dev.nativedesktop.gradle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * TestKit coverage for Windows PE direct-import packaging with {@code verifyNativeDistribution}.
 *
 * <p>Uses the shared {@link ImportFixture#image(boolean, String...)} helper to synthesize
 * minimal PE images so no real compiler is required.
 */
public class WindowsImportsBuildTest {

    private static final String TASK = ":verifyNativeDistribution";
    private static final String SYSTEM_DLL = "KERNEL32.dll";
    private static final String PACKAGE_DIR = "build/native-desktop/dev.nd.test/mingwX64/7";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Path projectDir;
    private Path sampleExe;
    private Path helperDll;
    private Path manifest;

    @Before
    public void setUp() throws IOException {
        projectDir = folder.newFolder("sample-project").toPath().toRealPath();
        sampleExe = projectDir.resolve("sample.exe");
        helperDll = projectDir.resolve("helper.dll");
        manifest = projectDir.resolve(PACKAGE_DIR).resolve("manifest.txt");
    }

    @Test
    public void undeclaredStaticImportFailsAndLeavesNoManifest() throws IOException {
        writeProject(script());
        Files.write(sampleExe, ImportFixture.image(false, "PRIVATE.dll", SYSTEM_DLL));
        Files.write(projectDir.resolve("PRIVATE.dll"), ImportFixture.image(true, SYSTEM_DLL));

        BuildResult result = runner().buildAndFail();
        assertFailure(result, "PRIVATE.dll");
        assertNoManifest();
    }

    @Test
    public void declaredInWrongLibSubdirectoryFails() throws IOException {
        writeProject(script(
                "payload('helper.dll', layout.projectDirectory.file('helper.dll'))",
                "payload('lib/win/private.dll', layout.projectDirectory.file('private.dll'))"));
        Files.write(sampleExe, ImportFixture.image(false, "private.dll", SYSTEM_DLL));
        Files.write(helperDll, ImportFixture.image(true, SYSTEM_DLL));
        Files.write(projectDir.resolve("private.dll"), ImportFixture.image(true, SYSTEM_DLL));

        BuildResult result = runner().buildAndFail();
        assertFailure(result, "private.dll");
        assertNoManifest();
    }

    @Test
    public void nestedDllImportMissingPrivateDllFails() throws IOException {
        writeProject(script(
                "payload('helper.dll', layout.projectDirectory.file('helper.dll'))"));
        Files.write(sampleExe, ImportFixture.image(false, "helper.DLL", SYSTEM_DLL));
        Files.write(helperDll, ImportFixture.image(true, "NESTEDMISSING.dll", SYSTEM_DLL));

        BuildResult result = runner().buildAndFail();
        assertFailure(result, "NESTEDMISSING.dll");
        assertNoManifest();
    }

    @Test
    public void privateDllAtRootResolvesCaseInsensitivelyWithoutBundlingSystemDlls() throws IOException {
        writeProject(script(
                "payload('helper.dll', layout.projectDirectory.file('helper.dll'))"));
        Files.write(sampleExe, ImportFixture.image(false, "HELPER.dll", SYSTEM_DLL));
        Files.write(helperDll, ImportFixture.image(true, "kernel32.DLL"));

        BuildResult result = runner().build();
        Assert.assertEquals(TaskOutcome.SUCCESS, result.task(TASK).getOutcome());
        String lowerManifest = Files.readString(manifest).toLowerCase(Locale.ROOT);
        Assert.assertTrue("manifest should list the executable", lowerManifest.contains("sample.exe"));
        Assert.assertTrue("manifest should list the declared DLL",
                lowerManifest.contains("helper.dll"));
        Assert.assertFalse("system DLL KERNEL32.dll must not be packaged",
                lowerManifest.contains("kernel32"));
    }

    @Test
    public void repeatedBuildsReuseCacheAndChangedDllWithMissingDependencyFails() throws IOException {
        writeProject(script(
                "payload('helper.dll', layout.projectDirectory.file('helper.dll'))"));
        Files.write(sampleExe, ImportFixture.image(false, "helper.dll", SYSTEM_DLL));
        Files.write(helperDll, ImportFixture.image(true, "KERNEL32.dll"));

        BuildResult first = runner().build();
        Assert.assertEquals(TaskOutcome.SUCCESS, first.task(TASK).getOutcome());

        byte[] original = Files.readAllBytes(manifest);
        BuildResult second = runner().build();
        Assert.assertEquals("second unchanged build must reuse the cached manifest",
                TaskOutcome.UP_TO_DATE, second.task(TASK).getOutcome());

        Assert.assertTrue(second.getOutput().contains("Reusing configuration cache"));

        // Changing the declared DLL to import a missing private DLL must invalidate the cache
        // before a new manifest is written.
        Files.write(helperDll, ImportFixture.image(true, "NEWMISSING.dll", SYSTEM_DLL));

        BuildResult failed = runner().buildAndFail();
        assertFailure(failed, "NEWMISSING.dll");
        Assert.assertFalse(Files.exists(manifest));

        Files.write(helperDll, ImportFixture.image(true, SYSTEM_DLL));
        runner().build();
        Assert.assertArrayEquals(original, Files.readAllBytes(manifest));
    }

    private String script(String... extraLines) {
        return """
                plugins { id 'com.lalilu.native.desktop' }
                nativeDesktop {
                    application { id.set('dev.nd.test'); buildNumber.set(7L) }
                    windows { target.set('mingwX64'); executable.set('sample.exe') }
                    entryFile.set(layout.projectDirectory.file('sample.exe'))
                """ + String.join("\n", extraLines) + "\n}\n";
    }

    private void writeProject(String buildScript) throws IOException {
        Files.writeString(projectDir.resolve("settings.gradle"), "rootProject.name = 'windows-imports'\n");
        Files.writeString(projectDir.resolve("build.gradle"), buildScript);
    }

    private GradleRunner runner() {
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments("verifyNativeDistribution", "--offline", "--configuration-cache");
    }

    private void assertFailure(BuildResult result, String missingDll) {
        Assert.assertEquals(TaskOutcome.FAILED, result.task(TASK).getOutcome());
        String output = result.getOutput();
        Assert.assertTrue(
                "build output should mention missing DLL '" + missingDll + "' but was:\n" + output,
                output.contains("Missing Windows DLL " + missingDll));
    }

    private void assertNoManifest() {
        Assert.assertFalse("manifest must not be produced on failure", Files.exists(manifest));
    }
}
