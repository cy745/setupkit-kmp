package dev.nativedesktop.gradle;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** A deterministic packaging contract, independent of the build host's installed software. */
final class WindowsDependencies {
    private static final Set<String> SYSTEM = Set.of(
            "advapi32.dll", "bcrypt.dll", "cfgmgr32.dll", "comctl32.dll", "comdlg32.dll",
            "crypt32.dll", "d2d1.dll", "d3d11.dll", "dwmapi.dll", "dwrite.dll", "dxgi.dll",
            "gdi32.dll", "imm32.dll", "iphlpapi.dll", "kernel32.dll", "kernelbase.dll",
            "msvcrt.dll", "ntdll.dll", "ole32.dll", "oleaut32.dll", "opengl32.dll", "psapi.dll",
            "rpcrt4.dll", "secur32.dll", "setupapi.dll", "shell32.dll", "shlwapi.dll",
            "ucrtbase.dll", "user32.dll", "userenv.dll", "uxtheme.dll", "version.dll",
            "winhttp.dll", "wininet.dll", "winmm.dll", "winsqlite3.dll", "ws2_32.dll");

    // Windows desktop payload only. Keep the standalone helper and launcher contract unchanged.
    private static final Set<String> DESKTOP = Set.of(
            "d3d12.dll", "d3dcompiler_47.dll", "dsound.dll", "mpr.dll", "netapi32.dll",
            "api-ms-win-crt-heap-l1-1-0.dll", "api-ms-win-crt-runtime-l1-1-0.dll",
            "api-ms-win-crt-string-l1-1-0.dll", "api-ms-win-crt-locale-l1-1-0.dll",
            "api-ms-win-crt-stdio-l1-1-0.dll", "api-ms-win-crt-filesystem-l1-1-0.dll",
            "api-ms-win-crt-time-l1-1-0.dll", "api-ms-win-crt-environment-l1-1-0.dll",
            "api-ms-win-crt-math-l1-1-0.dll", "api-ms-win-crt-convert-l1-1-0.dll",
            "api-ms-win-crt-utility-l1-1-0.dll");

    private WindowsDependencies() {}

    static void verify(Map<String, Path> files, String entry) throws IOException {
        verify(files, entry, List.of());
    }

    static void verify(Map<String, Path> files, String entry, List<WindowsPluginHost> hosts) throws IOException {
        if (!entry.toLowerCase(Locale.ROOT).endsWith(".exe"))
            throw new IllegalArgumentException("Expected .exe entry");
        var members = new HashSet<String>();
        var dllCounts = new HashMap<String, Integer>();
        for (String path : files.keySet()) {
            String lower = path.toLowerCase(Locale.ROOT);
            String leaf = basename(lower);
            if (SYSTEM.contains(leaf) || DESKTOP.contains(leaf))
                throw new IOException("Reserved Windows system DLL in payload: " + path);
            members.add(lower);
            if (leaf.endsWith(".dll")) dllCounts.merge(leaf, 1, Integer::sum);
        }
        var loaders = new HashMap<String, Set<String>>();
        var shared = new LinkedHashMap<String, String>();
        var prerequisites = new HashSet<String>();
        for (var host : hosts) {
            String folder = host.pluginDirectory();
            String loader = host.hostDll();
            String core = host.sharedDll();
            PayloadNames.validate(List.of(folder, loader, core));
            prerequisites.add(loader);
            prerequisites.add(core);
            String parent = loader.substring(0, loader.lastIndexOf('/') + 1);
            String name = basename(core).toLowerCase(Locale.ROOT);
            if (!folder.startsWith(parent) || !core.equals(parent + basename(core))
                    || !files.containsKey(loader) || !files.containsKey(core)
                    || dllCounts.getOrDefault(basename(loader).toLowerCase(Locale.ROOT), 0) != 1
                    || dllCounts.getOrDefault(name, 0) != 1
                    || shared.putIfAbsent(name, folder + "/") != null) {
                throw new IOException("Invalid Windows plugin host: " + host);
            }
            loaders.computeIfAbsent(loader, ignored -> new HashSet<>()).add(name);
        }
        var unused = new HashSet<>(shared.keySet());
        // Only retain one image's imports at a time, even with a large plugin tree.
        for (var binary : files.entrySet()) {
            String path = binary.getKey();
            String lower = path.toLowerCase(Locale.ROOT);
            boolean dll = lower.endsWith(".dll");
            if (!dll && !lower.endsWith(".exe")) continue;
            var deps = PeImports.dependencies(binary.getValue(), dll);
            var required = loaders.get(path);
            if (required != null) {
                for (String name : deps.direct()) required.remove(name.toLowerCase(Locale.ROOT));
                if (!required.isEmpty()) throw new IOException("Missing direct imports in " + path + ": " + required);
            }
            var imports = deps.all();
            // The sample copies this member out of the version directory as entry.exe.
            if (!path.equals(entry) && path.equalsIgnoreCase("startup.exe")) requireStandalone(path, imports);
            else check(path, imports, members, prerequisites.contains(path) ? Map.of() : shared, unused);
        }
        if (!unused.isEmpty()) throw new IOException("Unused Windows plugin imports: " + unused);
    }

    private static String basename(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    static void requireStandalone(String name, Set<String> imports) throws IOException {
        for (String dll : imports) {
            if (!SYSTEM.contains(dll.toLowerCase(Locale.ROOT))) {
                throw new IOException("Missing Windows DLL " + dll + " required by " + name + " (must run standalone)");
            }
        }
    }

    private static void check(String path, Set<String> imports, Set<String> members,
                              Map<String, String> shared, Set<String> unused) throws IOException {
        String directory = path.substring(0, path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        boolean dll = path.toLowerCase(Locale.ROOT).endsWith(".dll");
        for (String name : imports) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (SYSTEM.contains(lower) || DESKTOP.contains(lower) || members.contains(directory + lower)) continue;
            String prefix = shared.get(lower);
            if (dll && prefix != null && path.startsWith(prefix)) {
                unused.remove(lower);
                continue;
            }
            throw new IOException("Missing Windows DLL " + name + " required by " + path
                    + " (expected beside this file)");
        }
    }
}
