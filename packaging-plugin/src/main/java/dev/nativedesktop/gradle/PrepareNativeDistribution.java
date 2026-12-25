package dev.nativedesktop.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.*;
import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/** Syncs declared files into the build-owned stage. Static path checks precede Sync;
 * the installer must separately provide race-resistant native filesystem operations.
 */
@CacheableTask
public abstract class PrepareNativeDistribution extends PayloadTask {
    @OutputDirectory public abstract DirectoryProperty getStage();
    @Inject protected abstract FileSystemOperations getFiles();

    @TaskAction
    public void prepare() {
        var sources = sources();
        Path stage = getStage().get().getAsFile().toPath().toAbsolutePath().normalize();
        try {
            checkPath(stage, true);
            for (Path input : sources.values()) {
                Path source = input.toAbsolutePath().normalize();
                checkPath(source, false);
                if (source.startsWith(stage) || stage.startsWith(source)) {
                    throw new IOException("input overlaps stage: " + source);
                }
            }
            if (Files.exists(stage, LinkOption.NOFOLLOW_LINKS)) checkStage(stage);
        } catch (IOException e) {
            throw new GradleException("Refusing to sync into staging directory " + stage + ": "
                    + e.getMessage(), e);
        }
        getFiles().sync(spec -> {
            spec.into(getStage());
            sources.forEach((name, path) -> spec.from(path, copy ->
                    copy.eachFile(file -> file.setPath(name))));
        });
    }

    static void checkPath(Path path, boolean directory) throws IOException {
        Path current = path.getRoot();
        for (Path part : path) {
            current = current.resolve(part);
            BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException e) {
                if (directory) return; // The build may create the remaining stage directories.
                throw e;
            }
            boolean expectDirectory = directory || !current.equals(path);
            if (attrs.isSymbolicLink() || (expectDirectory ? !attrs.isDirectory() : !attrs.isRegularFile())
                    || !current.toRealPath().equals(current)) {
                throw new IOException("link, redirect or unexpected file type: " + current);
            }
        }
    }

    static void checkStage(Path stage) throws IOException {
        Files.walkFileTree(stage, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (attrs.isSymbolicLink() || !dir.toRealPath().equals(dir)) {
                    throw new IOException("staging contains redirect: " + dir);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile() || attrs.isSymbolicLink()) {
                    throw new IOException("staging contains link or non-ordinary object: " + file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
