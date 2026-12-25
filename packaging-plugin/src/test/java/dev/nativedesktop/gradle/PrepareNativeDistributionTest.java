package dev.nativedesktop.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeNoException;

public class PrepareNativeDistributionTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void createsStageAndSyncsStaleFiles() throws IOException {
        Fixture f = fixture();
        f.task.prepare();
        assertEquals("payload", Files.readString(f.stage.resolve("payload.bin")));
        Files.writeString(f.stage.resolve("stale.txt"), "old");
        f.task.prepare();
        assertFalse(Files.exists(f.stage.resolve("stale.txt")));
        assertEquals("payload", Files.readString(f.source));
    }

    @Test public void stageContainingSourceIsRejected() throws IOException {
        Fixture f = fixture();
        f.task.getStage().set(f.root.toFile());
        assertRefused(f, "overlap");
    }

    @Test public void overlapAfterNormalizationIsRejected() throws IOException {
        Fixture f = fixture();
        Files.createDirectory(f.root.resolve("other"));
        f.task.getStage().set(f.root.resolve("other/..").toFile());
        assertRefused(f, "overlap");
    }

    @Test public void existingFileCannotBeStage() throws IOException {
        Fixture f = fixture();
        f.task.getStage().set(f.source.toFile());
        assertRefused(f, "unexpected file type");
    }

    @Test public void linkedStageOrAncestorIsRejected() throws IOException {
        Fixture f = fixture();
        Path outside = Files.createDirectory(f.root.resolve("outside"));
        Path keep = Files.writeString(outside.resolve("keep.txt"), "keep");
        Files.createDirectories(f.stage.getParent());
        createLink(f.stage, outside);
        assertRefused(f, "link");
        f.task.getStage().set(f.stage.resolve("nested").toFile());
        assertRefused(f, "link");
        assertEquals("keep", Files.readString(keep));
        assertFalse(Files.exists(outside.resolve("nested")));
    }

    @Test public void linkedContentInsideStageIsRejected() throws IOException {
        Fixture f = fixture();
        Files.createDirectories(f.stage);
        Path outside = Files.createDirectory(f.root.resolve("outside"));
        Path keep = Files.writeString(outside.resolve("keep.txt"), "keep");
        Path link = f.stage.resolve("linked");
        createLink(link, outside);
        assertRefused(f, "link");
        assertEquals("keep", Files.readString(keep));
        Files.delete(link);
        createLink(link, keep);
        assertRefused(f, "link");
        assertEquals("keep", Files.readString(keep));
    }

    @Test public void sourceAncestorLinkIsRejected() throws IOException {
        Fixture f = fixture();
        Path link = f.root.resolve("alias");
        createLink(link, f.root);
        f.task.getEntryFile().set(link.resolve("payload.bin").toFile());
        assertRefused(f, "link");
    }

    private static void createLink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException e) {
            assumeNoException("Host cannot create test symbolic links", e);
        }
    }

    private static void assertRefused(Fixture f, String expected) throws IOException {
        try {
            f.task.prepare();
            fail("expected refusal containing " + expected);
        } catch (GradleException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(expected));
        }
        assertEquals("payload", Files.readString(f.source));
    }

    private Fixture fixture() throws IOException {
        Path root = temp.newFolder().toPath().toRealPath();
        Path stage = root.resolve("build/stage");
        Path source = Files.writeString(root.resolve("payload.bin"), "payload");
        Project project = ProjectBuilder.builder().withProjectDir(root.toFile()).build();
        PrepareNativeDistribution task = project.getTasks().create("prepare", PrepareNativeDistribution.class);
        task.getEntryName().set("payload.bin");
        task.getEntryFile().set(source.toFile());
        task.getStage().set(stage.toFile());
        return new Fixture(root, stage, source, task);
    }

    private record Fixture(Path root, Path stage, Path source, PrepareNativeDistribution task) {}
}
