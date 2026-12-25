package dev.nativedesktop.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.SortedMap;
import java.util.TreeMap;

public abstract class PayloadTask extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NAME_ONLY)
    public abstract RegularFileProperty getEntryFile();

    @Input public abstract Property<String> getEntryName();
    @Nested public abstract ListProperty<PayloadFile> getPayloadFiles();

    final SortedMap<String, Path> sources() {
        var names = new ArrayList<String>();
        String entry = getEntryName().get();
        names.add(entry);
        var files = new TreeMap<String, Path>();
        files.put(entry, getEntryFile().get().getAsFile().toPath());
        for (PayloadFile item : getPayloadFiles().get()) {
            String name = item.getDestination().get();
            names.add(name);
            files.put(name, item.getSource().get().getAsFile().toPath());
        }
        PayloadNames.validate(names);
        files.forEach((name, path) -> {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("Expected regular input file for " + name);
            }
        });
        return files;
    }
}
