package dev.nativedesktop.gradle;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import static dev.nativedesktop.gradle.ImportFixture.*;
import static dev.nativedesktop.gradle.SyntheticExecutables.put16;
import static dev.nativedesktop.gradle.SyntheticExecutables.put32;
import static org.junit.Assert.*;

public class PeImportsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void readsBothTablesAndDeduplicatesImports() throws Exception {
        byte[] data = image(false, "one.dll", "two.dll", "one.dll", "three.dll");
        put32(data, DIRECT + 4, 80);
        Arrays.fill(data, RAW + 60, RAW + 80, (byte) 0);
        put32(data, DELAY, RVA + 128);
        put32(data, DELAY + 4, 64);
        put32(data, RAW + 128, 1);
        put32(data, RAW + 132, RVA + 512 + 24);
        var names = Set.of("one.dll", "two.dll", "three.dll");
        assertEquals(names, PeImports.read(data, false));
        assertEquals(names, PeImports.read(write("both.exe", data), false));
    }

    @Test public void invalidExtentsCountsOrMappingsFail() {
        for (int[] edit : new int[][] {
                {OPTIONAL + 108, 17}, {SECTION + 20, -1}, {SECTION + 12, -2},
                {SECTION + 8, 32}, {SECTION + 16, 1025}, {DIRECT, 0}, {DIRECT + 4, -1},
                {DIRECT + 4, 20}, {RAW + 12, 0x123456}, {RAW + 12, RVA + 1023}
        }) {
            byte[] data = image(false, "one.dll");
            put32(data, edit[0], edit[1]);
            assertThrows(IOException.class, () -> PeImports.read(data, false));
        }
        byte[] data = image(false, "one.dll");
        put16(data, 0x86, 97);
        assertThrows(IOException.class, () -> PeImports.read(data, false));
        put16(data, 0x86, 2);
        System.arraycopy(data, SECTION, data, SECTION + 40, 40);
        assertThrows(IOException.class, () -> PeImports.read(data, false));
        assertThrows(IOException.class, () -> PeImports.read(Arrays.copyOf(data, SECTION + 40), false));
    }

    @Test public void rejectsUnsupportedDelayAttributesOrMissingTerminator() {
        byte[] data = table(true, true, "one.dll");
        put32(data, RAW, 0);
        assertThrows(IOException.class, () -> PeImports.read(data, true));
        put32(data, RAW, 1);
        put32(data, DELAY + 4, 32);
        assertThrows(IOException.class, () -> PeImports.read(data, true));
    }

    @Test public void requiresBoundedPlainDllNames() {
        for (String value : new String[] {"", ".dll", "one.exe", "../one.dll", "lib\\one.dll", "x".repeat(97) + ".dll"}) {
            assertThrows(IOException.class, () -> PeImports.read(image(false, value), false));
        }
        byte[] data = image(false, "one.dll");
        data[RAW + 512] = -1;
        assertThrows(IOException.class, () -> PeImports.read(data, false));
        assertThrows(IllegalArgumentException.class, () -> PeImports.read(image(false, "con.dll"), false));
        assertThrows(IllegalArgumentException.class, () -> PeImports.read(image(false, "c:one.dll"), false));
    }

    @Test public void checksEveryDllOnceEvenForCyclesAndUnreferencedMembers() throws Exception {
        Path entry = write("app.exe", image(false, "a.dll"));
        Path a = write("a.dll", image(true, "b.dll"));
        Path b = write("b.dll", table(true, true, "A.DLL"));
        WindowsDependencies.verify(Map.of("app.exe", entry, "a.dll", a, "b.dll", b), "app.exe");
        Path orphan = write("plugin.dll", image(true, "b.dll"));
        var error = assertThrows(IOException.class, () -> WindowsDependencies.verify(
                Map.of("app.exe", entry, "a.dll", a, "b.dll", b, "plugins/plugin.dll", orphan), "app.exe"));
        assertTrue(error.getMessage().contains("b.dll required by plugins/plugin.dll"));
    }

    @Test public void doesNotAssumeApiPrefixesOrDeveloperRuntimesAreProvided() throws Exception {
        for (String name : new String[] {"api-ms-win-unknown.dll", "vcruntime140.dll", "msvcp140.dll"}) {
            Path entry = write("app.exe", image(false, name));
            assertThrows(IOException.class, () -> WindowsDependencies.verify(Map.of("app.exe", entry), "app.exe"));
        }
    }

    @Test public void usesOnlyWindowsProvidedSqliteForRoom() throws Exception {
        Path app = write("app.exe", image(false, "WinSQLite3.dll"));
        WindowsDependencies.verify(Map.of("app.exe", app), "app.exe");
        Path dll = write("winsqlite3.dll", image(true, "kernel32.dll"));
        assertThrows(IOException.class, () -> WindowsDependencies.verify(
                Map.of("app.exe", app, "WinSQLite3.dll", dll), "app.exe"));
        Path external = write("external.exe", image(false, "sqlite3.dll"));
        assertThrows(IOException.class, () -> WindowsDependencies.verify(
                Map.of("external.exe", external), "external.exe"));
    }

    @Test public void refusesSystemCopiesAndDependentBootstrapEvenIfDllPresent() throws Exception {
        Path app = write("app.exe", image(false, "kernel32.dll"));
        Path dll = write("test.dll", image(true, "user32.dll"));
        var reserved = assertThrows(IOException.class, () -> WindowsDependencies.verify(
                Map.of("app.exe", app, "lib/KERNEL32.DLL", dll), "app.exe"));
        assertTrue(reserved.getMessage().contains("Reserved Windows system DLL"));
        Path startup = write("startup.exe", image(false, "test.dll"));
        var error = assertThrows(IOException.class, () -> WindowsDependencies.verify(
                Map.of("app.exe", app, "STARTUP.EXE", startup, "test.dll", dll), "app.exe"));
        assertTrue(error.getMessage().contains("test.dll required by STARTUP.EXE"));
        WindowsDependencies.verify(Map.of("startup.exe", startup, "test.dll", dll), "startup.exe");
    }

    @Test public void providesOnlyExactListedWindowsDllsRegardlessOfCase() throws Exception {
        String[] listed = {
                "d3d12.dll", "d3dcompiler_47.dll", "dsound.dll", "mpr.dll", "netapi32.dll",
                "api-ms-win-crt-heap-l1-1-0.dll", "api-ms-win-crt-runtime-l1-1-0.dll",
                "api-ms-win-crt-string-l1-1-0.dll", "api-ms-win-crt-locale-l1-1-0.dll",
                "api-ms-win-crt-stdio-l1-1-0.dll", "api-ms-win-crt-filesystem-l1-1-0.dll",
                "api-ms-win-crt-time-l1-1-0.dll", "api-ms-win-crt-environment-l1-1-0.dll",
                "api-ms-win-crt-math-l1-1-0.dll", "api-ms-win-crt-convert-l1-1-0.dll",
                "api-ms-win-crt-utility-l1-1-0.dll"
        };
        Path app = write("app.exe", image(false, "kernel32.dll"));
        for (String name : listed) {
            String upper = name.toUpperCase(java.util.Locale.ROOT);
            assertThrows(IOException.class, () -> WindowsDependencies.requireStandalone("helper.exe", Set.of(upper)));
            Path dll = write("plugin.dll", image(true, upper));
            WindowsDependencies.verify(Map.of("app.exe", app, "lib/plugin.dll", dll), "app.exe");
            var error = assertThrows(IOException.class, () -> WindowsDependencies.verify(
                    Map.of("app.exe", app, "lib/" + upper, dll), "app.exe"));
            assertTrue(error.getMessage().contains("Reserved Windows system DLL"));
        }
        for (String name : new String[] {
                "api-ms-win-crt-madeup-l1-1-0.dll", "api-ms-win-crt-heap-l1-1-1.dll",
                "vcruntime140_1.dll", "d3dcompiler_46.dll"
        }) {
            Path dll = write("plugin.dll", image(true, name));
            assertThrows(IOException.class, () -> WindowsDependencies.verify(
                    Map.of("app.exe", app, "plugin.dll", dll), "app.exe"));
        }
    }

    private Path write(String name, byte[] bytes) throws IOException {
        return Files.write(temp.getRoot().toPath().resolve(name), bytes);
    }
}
