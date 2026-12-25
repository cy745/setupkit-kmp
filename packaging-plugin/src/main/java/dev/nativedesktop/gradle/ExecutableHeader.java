package dev.nativedesktop.gradle;

/**
 * 识别单文件可执行体：只接受 PE32+ x64（非 DLL）或 64 位小端 Mach-O 的 arm64 可执行体。
 * 其它 PE 机器、PE32、大端/32 位 Mach-O、其它 CPU、Mach-O 通用二进制（fat）、ELF 与损坏输入一律拒绝。
 */
public final class ExecutableHeader {
    private enum Kind { WINDOWS_PE64, MACOS_MACHO64 }

    private static final int MAX_PE_OFFSET = 1024; // 限制 e_lfanew，过大的偏移视为坏输入
    private static final int MAX_DLL_PREFIX = 4096; // DLL 校验最多读取前 4 KiB（头部 + 节区表）
    private static final int MACHO_HEADER_SIZE = 32;

    private final Kind kind;
    private final String architecture;

    private ExecutableHeader(Kind kind, String architecture) {
        this.kind = kind;
        this.architecture = architecture;
    }

    /** 读取宿主标头；不支持的架构、链接形态或损坏输入抛出 {@link IllegalArgumentException}。 */
    public static ExecutableHeader inspect(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException("executable header: no content");
        }
        if (startsWith(bytes, 0x4D, 0x5A)) {
            return inspectPe(bytes);
        }
        if (startsWith(bytes, 0xCF, 0xFA, 0xED, 0xFE)) {
            return inspectMachO(bytes);
        }
        if (startsWith(bytes, 0xCA, 0xFE, 0xBA, 0xBE)) {
            throw new IllegalArgumentException("unsupported architecture: Mach-O universal (fat) binary");
        }
        if (startsWith(bytes, 0xFE, 0xED, 0xFA, 0xCF)) {
            throw new IllegalArgumentException("unsupported architecture: big-endian Mach-O (only 64-bit little-endian Mach-O is accepted)");
        }
        if (startsWith(bytes, 0xFE, 0xED, 0xFA, 0xCE)) {
            throw new IllegalArgumentException("unsupported architecture: 32-bit Mach-O");
        }
        if (startsWith(bytes, 0xCE, 0xFA, 0xED, 0xFE)) {
            throw new IllegalArgumentException("unsupported architecture: 32-bit little-endian Mach-O");
        }
        if (startsWith(bytes, 0x7F, 0x45, 0x4C, 0x46)) {
            throw new IllegalArgumentException("unsupported architecture: ELF executable");
        }
        throw new IllegalArgumentException("executable header: not a PE or Mach-O executable");
    }

    private static ExecutableHeader inspectPe(byte[] bytes) {
        return inspectPe(bytes, false);
    }

    /**
     * 校验 Windows PE32+ x64 DLL 头部（只读取字节前缀，最多 4096 字节）。
     * 不是 DLL、是 EXE、架构/魔数不符或截断均抛出 {@link IllegalArgumentException}。
     */
    public static void requireWindowsDll(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException("DLL header: no content");
        }
        if (bytes.length > MAX_DLL_PREFIX) {
            bytes = java.util.Arrays.copyOf(bytes, MAX_DLL_PREFIX);
        }
        if (!startsWith(bytes, 0x4D, 0x5A)) {
            throw new IllegalArgumentException("DLL header: not a PE DLL (missing MZ)");
        }
        inspectPe(bytes, true);
    }

    private static ExecutableHeader inspectPe(byte[] bytes, boolean requireDll) {
        if (bytes.length < 0x40) {
            throw new IllegalArgumentException("PE header: truncated DOS header");
        }
        long lfanew = u32le(bytes, 0x3C);
        if (lfanew < 0x40 || lfanew > MAX_PE_OFFSET) {
            throw new IllegalArgumentException("PE header: e_lfanew out of range: " + lfanew);
        }
        int offset = (int) lfanew;
        if (bytes.length - offset < 24) {
            throw new IllegalArgumentException("PE header: truncated COFF header");
        }
        if (bytes[offset] != 'P' || bytes[offset + 1] != 'E' || bytes[offset + 2] != 0 || bytes[offset + 3] != 0) {
            throw new IllegalArgumentException("PE header: missing PE signature");
        }
        int machine = u16le(bytes, offset + 4);
        if (machine != 0x8664) {
            throw new IllegalArgumentException("unsupported architecture: PE machine 0x" + hex4(machine) + " (expected 0x8664)");
        }
        int flags = u16le(bytes, offset + 22);
        if (requireDll) {
            if (u16le(bytes, offset + 6) == 0 || (flags & 0x2000) == 0 || (flags & 0x2) == 0) {
                throw new IllegalArgumentException("PE header: expected a DLL with IMAGE_FILE_DLL");
            }
        } else if (u16le(bytes, offset + 6) == 0 || (flags & 0x2) == 0 || (flags & 0x2000) != 0) {
            throw new IllegalArgumentException("PE header: expected a non-DLL executable with sections");
        }
        int size = u16le(bytes, offset + 20);
        int optional = offset + 24;
        if (size < 112 || bytes.length - optional < size) {
            throw new IllegalArgumentException("PE header: truncated optional header");
        }
        if (u16le(bytes, optional) != 0x20B) {
            throw new IllegalArgumentException("unsupported architecture: expected PE32+");
        }
        return new ExecutableHeader(Kind.WINDOWS_PE64, "x64");
    }

    private static ExecutableHeader inspectMachO(byte[] bytes) {
        if (bytes.length < MACHO_HEADER_SIZE) {
            throw new IllegalArgumentException("Mach-O header: truncated");
        }
        int cpuType = i32le(bytes, 4);
        int fileType = i32le(bytes, 12);
        if (cpuType != 0x0100000C) {
            throw new IllegalArgumentException("unsupported architecture: Mach-O cputype 0x" + hex8(cpuType) + " (expected arm64 0x0100000c)");
        }
        if (fileType != 2) {
            throw new IllegalArgumentException("unsupported executable kind: Mach-O filetype " + fileType + " (expected MH_EXECUTE 2)");
        }
        return new ExecutableHeader(Kind.MACOS_MACHO64, "arm64");
    }

    public boolean matches(NativeTarget target) {
        return (target.isWindows() ? Kind.WINDOWS_PE64 : Kind.MACOS_MACHO64) == kind;
    }

    public String architecture() {
        return architecture;
    }

    private static boolean startsWith(byte[] bytes, int... magic) {
        if (bytes.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((bytes[i] & 0xFF) != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static int u16le(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | (bytes[offset + 1] & 0xFF) << 8;
    }

    private static int i32le(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | (bytes[offset + 1] & 0xFF) << 8
                | (bytes[offset + 2] & 0xFF) << 16 | (bytes[offset + 3] & 0xFF) << 24;
    }

    private static long u32le(byte[] bytes, int offset) {
        return i32le(bytes, offset) & 0xFFFFFFFFL;
    }

    private static String hex4(int value) {
        return String.format("%04x", value & 0xFFFF);
    }

    private static String hex8(int value) {
        return String.format("%08x", value);
    }
}
