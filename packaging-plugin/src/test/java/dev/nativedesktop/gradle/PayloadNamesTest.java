package dev.nativedesktop.gradle;

import static org.junit.Assert.assertThrows;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class PayloadNamesTest {

    private static List<String> names(String... names) {
        return Arrays.asList(names);
    }

    private static void assertRejected(String... names) {
        IllegalArgumentException error = assertThrows(
                String.join(", ", names),
                IllegalArgumentException.class,
                () -> PayloadNames.validate(names(names)));
        if (error.getMessage() == null || error.getMessage().isBlank()) {
            throw new AssertionError("应给出诊断信息: " + String.join(", ", names));
        }
    }

    private static void assertRejected(String label, List<String> names) {
        assertThrows(label, IllegalArgumentException.class, () -> PayloadNames.validate(names));
    }

    @Test
    public void acceptsOrdinaryFilesWithoutManifest() {
        PayloadNames.validate(names("app.exe"));
        PayloadNames.validate(names(
                "app/My App.exe",
                "app/data/config-1_2.bin",
                "runtime/jre/bin/java",
                "runtime/jre/bin/java.dll"));
        PayloadNames.validate(names("README", "a", "b.txt"));
    }

    @Test
    public void rejectsNullAndEmptyCollections() {
        assertThrows(IllegalArgumentException.class, () -> PayloadNames.validate(null));
        assertThrows(IllegalArgumentException.class, () -> PayloadNames.validate(names()));
        assertRejected("null 名称", names("app.exe", null));
    }

    @Test
    public void rejectsRootManifestAndSameNameDirectory() {
        assertRejected("manifest.txt", "app.exe");
        assertRejected("Manifest.TXT", "app.exe");
        assertRejected("manifest.txt/app.exe");
        assertRejected("MANIFEST.TXT/app.exe");
        PayloadNames.validate(names("app/manifest.txt"));
    }

    @Test
    public void enforcesEntryCountBounds() {
        PayloadNames.validate(entryCount(PayloadNames.MAX_ENTRIES));
        assertRejected("超过 4096 项", entryCount(PayloadNames.MAX_ENTRIES + 1));
    }

    private static List<String> entryCount(int count) {
        String[] result = new String[count];
        for (int i = 0; i < count; i++) {
            result[i] = "file" + i + ".txt";
        }
        return names(result);
    }

    @Test
    public void rejectsCaseInsensitiveDuplicates() {
        assertRejected("app.exe", "app.exe");
        assertRejected("app/App.exe", "app/app.exe");
        assertRejected("README", "readme");
    }

    @Test
    public void rejectsDirectoryCaseConflicts() {
        assertRejected("Lib/a", "lib/b");
        assertRejected("x/App/a.txt", "x/app/a.txt");
        assertRejected("app", "App/a.txt");
        assertRejected("app", "app/x");
    }

    @Test
    public void rejectsAbsoluteBackslashAndColonPaths() {
        assertRejected("/app/a.txt");
        assertRejected("app\\a.txt");
        assertRejected("C:/app/a.txt");
        assertRejected("C:app/a.txt");
        assertRejected("app/a.txt:stream");
    }

    @Test
    public void rejectsTraversalAndDotSegments() {
        assertRejected("../outside.txt");
        assertRejected("app/../outside.txt");
        assertRejected("./app.txt");
        assertRejected("app/./a.txt");
        assertRejected("app/");
        assertRejected("app//a.txt");
    }

    @Test
    public void rejectsIllegalCharacters() {
        assertRejected("app/a\tb.txt");
        assertRejected("应用/a.txt");
        assertRejected("app/a?.txt");
        assertRejected("app/a*.txt");
        assertRejected("app/a|b.txt");
    }

    @Test
    public void rejectsSegmentWhitespaceAndTrailingDots() {
        assertRejected(" app/a.txt");
        assertRejected("app /a.txt");
        assertRejected("app./a.txt");
        assertRejected("app/a.exe.");
        assertRejected("app/.");
        assertRejected("app/..");
    }

    @Test
    public void rejectsWindowsDeviceNames() {
        for (String device : List.of("CON", "prn", "Aux", "nul", "COM1", "lpt9", "con.txt", "CON.exe", "nul.tar.gz", "con .txt", "COM1/tool.txt")) {
            assertRejected("app/" + device);
            assertRejected(device);
        }
        PayloadNames.validate(names("app/console.txt", "app/com10.txt", "app/my.con.txt"));
    }

    @Test
    public void enforcesPathAndSegmentLengthLimits() {
        PayloadNames.validate(names("s".repeat(PayloadNames.MAX_SEGMENT_LENGTH)));
        assertRejected("s".repeat(PayloadNames.MAX_SEGMENT_LENGTH + 1));

        String pathOk = "a".repeat(100) + "/" + "b".repeat(99);
        PayloadNames.validate(names(pathOk));
        assertRejected(pathOk + "c");
    }

    @Test
    public void rejectsEmptyString() {
        assertRejected("");
    }
}
