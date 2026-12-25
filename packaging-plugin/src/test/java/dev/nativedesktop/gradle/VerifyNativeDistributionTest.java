package dev.nativedesktop.gradle;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.*;

public class VerifyNativeDistributionTest {
    private static final String ID = "dev.nativedesktop.sample";
    private static final String WIN = "mingwX64";
    private static final String MAC = "macosArm64";
    private static final String PAYLOAD = "runtime/data.txt";
    private static final byte[] RUNTIME = "synthetic-runtime".getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static byte[] pe() {
        return SyntheticExecutables.pe(0x8664, 0x20B, 0x0022);
    }

    private static Path manifestPath(Path projectPath, String id, String target, Long build) {
        return projectPath.resolve("build/native-desktop/" + id + "/" + target + "/" + build + "/manifest.txt");
    }

    private VerifyNativeDistribution task(String id, Long build, String target, String entryName, Path entry)
            throws IOException {
        Path projectPath = temp.newFolder().toPath().toRealPath();
        Project project = ProjectBuilder.builder().withProjectDir(projectPath.toFile()).build();
        if (entry != null && !entry.isAbsolute()) {
            entry = projectPath.resolve(entry);
        }
        final Path entryFile = entry;
        final Path stage = projectPath.resolve("stage");
        Files.createDirectories(stage);
        NativeTarget nativeTarget = target == null ? null : NativeTarget.fromKotlinTarget(target);
        return project.getTasks().register(NativeDesktopPlugin.VERIFY_TASK_NAME, VerifyNativeDistribution.class, t -> {
            t.getApplicationId().set(id);
            t.getBuildNumber().set(build);
            t.getNativeTarget().set(nativeTarget);
            t.getEntryName().set(entryName);
            t.getStage().set(stage.toFile());
            if (id != null && nativeTarget != null) {
                t.getManifestFile().set(manifestPath(projectPath, id, target, build).toFile());
            } else {
                t.getManifestFile().set(manifestPath(projectPath, "invalid", target == null ? "unknown" : target, build).toFile());
            }
            if (entryFile != null) {
                t.getEntryFile().set(entryFile.toFile());
            }
            PayloadFile payload = project.getObjects().newInstance(PayloadFile.class);
            payload.getDestination().set(PAYLOAD);
            Path payloadSource = projectPath.resolve("payload-source.txt");
            try {
                Files.write(payloadSource, RUNTIME);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            payload.getSource().set(payloadSource.toFile());
            t.getPayloadFiles().add(payload);
        }).get();
    }

    private VerifyNativeDistribution windows(Path entry) throws IOException {
        return task(ID, 1L, WIN, "sample.exe", entry);
    }

    private void seedStale(VerifyNativeDistribution task) throws IOException {
        Path p = task.getManifestFile().get().getAsFile().toPath();
        Files.createDirectories(p.getParent());
        Files.writeString(p, "stale-success\n");
    }

    private void failsAndRemoves(VerifyNativeDistribution task, String expected) throws IOException {
        seedStale(task);
        if (task.getEntryFile().isPresent() && task.getEntryFile().get().getAsFile().isFile()
                && VerifyNativeDistribution.isValidEntryName(task.getEntryName().get())) {
            writeAuthored(task, Files.readAllBytes(task.getEntryFile().get().getAsFile().toPath()));
        }
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, task::verify);
        assertTrue(error.getMessage(), error.getMessage().contains(expected));
        assertFalse(Files.exists(task.getManifestFile().get().getAsFile().toPath()));
    }

    @Test
    public void writesDeterministicManifestWithSha256() throws IOException {
        byte[] image = pe();
        VerifyNativeDistribution task = windows(Path.of("sample.exe"));
        writeAuthored(task, image);

        task.verify();
        Path manifest = task.getManifestFile().get().getAsFile().toPath();
        String text = Files.readString(manifest, StandardCharsets.UTF_8);
        assertEquals("native-desktop-payload 1\nentry=sample.exe\nappId=" + ID + "\nbuild=1\ntarget=" + WIN + "\n"
                + "file=runtime/data.txt\t" + RUNTIME.length + "\t" + ManifestEntry.sha256(RUNTIME) + "\n"
                + "file=sample.exe\t" + image.length + "\t" + ManifestEntry.sha256(image) + "\n", text);
        assertEquals(64, ManifestEntry.sha256(image).length());
        assertFalse(text.contains(temp.getRoot().toPath().toString()));

        task.verify();
        assertEquals(text, Files.readString(manifest, StandardCharsets.UTF_8));

        byte[] changed = SyntheticExecutables.pe(0x8664, 0x20B, 0x0022, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        writeAuthored(task, changed);
        task.verify();
        String updated = Files.readString(manifest, StandardCharsets.UTF_8);
        assertNotEquals(text, updated);
        assertTrue(updated.contains("file=sample.exe\t" + changed.length + "\t" + ManifestEntry.sha256(changed) + "\n"));
    }

    @Test
    public void writesMachOEntryForMacOs() throws IOException {
        byte[] image = SyntheticExecutables.machoArm64(2);
        VerifyNativeDistribution task = task(ID, 7L, MAC, "Sample", Path.of("Sample"));
        writeAuthored(task, image);

        task.verify();
        String text = Files.readString(task.getManifestFile().get().getAsFile().toPath(), StandardCharsets.UTF_8);
        assertTrue(text.contains("entry=Sample\nappId=" + ID + "\nbuild=7\ntarget=" + MAC + "\n"));
        assertTrue(text.contains("file=Sample\t" + image.length + "\t" + ManifestEntry.sha256(image) + "\n"));
    }

    @Test
    public void rejectsInvalidApplicationIdAndBuild() throws IOException {
        for (String id : new String[]{"", "Sample", "com..x", "1.com", "a".repeat(129)}) {
            failsAndRemoves(task(id, 1L, WIN, "sample.exe", null), "application.id");
        }
        for (long build : new long[]{0L, -2L}) {
            failsAndRemoves(task(ID, build, WIN, "sample.exe", null), "positive Long");
        }
        VerifyNativeDistribution missingBuild = task(ID, null, WIN, "sample.exe", null);
        failsAndRemoves(missingBuild, "positive Long");
    }

    @Test
    public void rejectsMissingEmptyAndInvalidEntry() throws IOException {
        failsAndRemoves(task(ID, 1L, WIN, "sample.exe", null), "entryFile is not configured");
        failsAndRemoves(windows(Path.of("absent.exe")), "not a regular file");

        Path dir = temp.getRoot().toPath().resolve("dir.exe");
        Files.createDirectories(dir);
        failsAndRemoves(windows(dir), "not a regular file");

        failsAndRemoves(windows(Path.of("other.exe")), "name mismatch");
        VerifyNativeDistribution empty = windows(Path.of("sample.exe"));
        Files.write(empty.getEntryFile().get().getAsFile().toPath(), new byte[0]);
        failsAndRemoves(empty, "entry file is empty");

        VerifyNativeDistribution garbage = windows(Path.of("sample.exe"));
        Files.writeString(garbage.getEntryFile().get().getAsFile().toPath(), "not-an-executable");
        failsAndRemoves(garbage, "not a PE or Mach-O executable");
    }

    @Test
    public void rejectsInvalidEntryNames() throws IOException {
        for (String name : new String[]{"", "sub/sample.exe", "..", "a".repeat(256)}) {
            failsAndRemoves(task(ID, 1L, WIN, name, null), "entry file name must be a plain file name");
        }
        assertTrue(VerifyNativeDistribution.isValidEntryName("Sample.app"));
    }

    @Test
    public void rejectsUnsupportedTargetsAndArchitectureMismatch() throws IOException {
        failsAndRemoves(task(ID, 1L, "linuxX64", "sample.exe", null), "no supported native target");
        failsAndRemoves(task(ID, 1L, null, "sample.exe", null), "no supported native target");

        byte[] mac = SyntheticExecutables.machoArm64(2);
        byte[] win = pe();
        var wrongWin = windows(Path.of("sample.exe"));
        writeAuthored(wrongWin, mac);
        failsAndRemoves(wrongWin, "does not match target " + WIN);
        var wrongMac = task(ID, 1L, MAC, "Sample", Path.of("Sample"));
        writeAuthored(wrongMac, win);
        failsAndRemoves(wrongMac, "does not match target " + MAC);
        byte[] arm = SyntheticExecutables.pe(0xAA64, 0x20B, 0x0022);
        var wrongArm = windows(Path.of("sample.exe"));
        writeAuthored(wrongArm, arm);
        failsAndRemoves(wrongArm, "unsupported architecture");
        byte[] fat = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 0};
        var wrongFat = task(ID, 1L, MAC, "Fat", Path.of("Fat"));
        writeAuthored(wrongFat, fat);
        failsAndRemoves(wrongFat, "Mach-O universal");
    }

    private static void writeAuthored(VerifyNativeDistribution task, byte[] entryContent) throws IOException {
        Path expectedDir = task.getStage().get().getAsFile().toPath();
        Files.createDirectories(expectedDir);
        for (PayloadFile item : task.getPayloadFiles().get()) {
            Path dest = expectedDir.resolve(item.getDestination().get());
            Files.createDirectories(dest.getParent());
            Files.copy(item.getSource().get().getAsFile().toPath(), dest,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        Files.write(task.getEntryFile().get().getAsFile().toPath(), entryContent);
        Files.write(expectedDir.resolve(task.getEntryName().get()), entryContent);
    }
}
