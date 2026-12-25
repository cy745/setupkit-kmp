package dev.nativedesktop.gradle;

import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

public abstract class PayloadFile {
    @Input public abstract Property<String> getDestination();

    @InputFile @PathSensitive(PathSensitivity.NAME_ONLY)
    public abstract RegularFileProperty getSource();
}
