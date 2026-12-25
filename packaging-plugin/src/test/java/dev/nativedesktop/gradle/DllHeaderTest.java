package dev.nativedesktop.gradle;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertThrows;

/** requireWindowsDll 的合成 PE 字节向量（只解析字节，不运行或加载任何程序）。 */
public class DllHeaderTest {
    private static final int PE_START = 0x80;
    private static final int OPTIONAL_HEADER_SIZE = 0xF0;
    private static final int MAX_DLL_PREFIX = 4096;
    private static final int IMAGE_FILE_EXECUTABLE_IMAGE = 0x0002;
    private static final int IMAGE_FILE_DLL = 0x2000;

    @Test
    public void acceptsPe32PlusX64Dll() {
        ExecutableHeader.requireWindowsDll(dll());
        ExecutableHeader.requireWindowsDll(SyntheticExecutables.pe(0x8664, 0x20B, IMAGE_FILE_DLL | 0x40));
    }

    @Test
    public void rejectsExeAndNonDllFlags() {
        assertDllRejected(SyntheticExecutables.pe(0x8664, 0x20B, 0)); // EXE
        assertDllRejected(SyntheticExecutables.pe(0x8664, 0x20B, 0x40)); // 非 DLL 标志
    }

    @Test
    public void stillRejectsDllAsExecutable() {
        assertThrows(IllegalArgumentException.class, () -> ExecutableHeader.inspect(dll()));
    }

    @Test
    public void rejectsOtherArchitecturesAndMagic() {
        assertDllRejected(SyntheticExecutables.pe(0x14C, 0x20B, IMAGE_FILE_DLL)); // x86
        assertDllRejected(SyntheticExecutables.pe(0xAA64, 0x20B, IMAGE_FILE_DLL)); // arm64 PE
        assertDllRejected(SyntheticExecutables.pe(0x8664, 0x10B, IMAGE_FILE_DLL)); // PE32
        assertDllRejected(SyntheticExecutables.machoArm64(2));
        assertDllRejected(new byte[]{0x7F, 'E', 'L', 'F'});
        assertDllRejected(new byte[0]);
        assertDllRejected(null);
    }

    @Test
    public void rejectsBadSignaturesAndOffsets() {
        byte[] image = dll();
        image[PE_START] = 'N'; // 坏 PE 签名
        assertDllRejected(image);
        byte[] low = dll();
        SyntheticExecutables.put32(low, 0x3C, 0x3F);
        assertDllRejected(low);
        byte[] high = dll();
        SyntheticExecutables.put32(high, 0x3C, 1025);
        assertDllRejected(high);
        byte[] huge = dll();
        SyntheticExecutables.put32(huge, 0x3C, 0x7FFFFFFF);
        assertDllRejected(huge);
    }

    @Test
    public void rejectsTruncatedPrefixes() {
        byte[] image = dll();
        for (int length = 0; length < PE_START + 24 + OPTIONAL_HEADER_SIZE; ++length) {
            assertDllRejected(Arrays.copyOf(image, length));
        }
    }

    @Test
    public void acceptsUpTo4096BytePrefixAndIgnoresTrailingContent() {
        byte[] prefix = new byte[MAX_DLL_PREFIX];
        placePe(prefix, 0x80, IMAGE_FILE_DLL);
        ExecutableHeader.requireWindowsDll(prefix);
        byte[] bigger = Arrays.copyOf(prefix, MAX_DLL_PREFIX + 100);
        bigger[MAX_DLL_PREFIX] = 0x7F;
        ExecutableHeader.requireWindowsDll(bigger);
        // offset 仍受 1024 限制：lfanew = 2048 的 DLL 即使在前缀内也拒绝。
        byte[] late = new byte[MAX_DLL_PREFIX];
        placePe(late, 2048, IMAGE_FILE_DLL);
        assertDllRejected(late);
        // 边界偏移可接受，声明的可选头超出前缀则拒绝。
        byte[] cut = new byte[MAX_DLL_PREFIX];
        placePe(cut, 1024, IMAGE_FILE_DLL);
        ExecutableHeader.requireWindowsDll(cut);
        SyntheticExecutables.put16(cut, 1024 + 20, 4096);
        assertDllRejected(cut);
        byte[] noSections = dll();
        SyntheticExecutables.put16(noSections, PE_START + 6, 0);
        assertDllRejected(noSections);
        byte[] missingImageFlag = dll();
        SyntheticExecutables.put16(missingImageFlag, PE_START + 22, IMAGE_FILE_DLL);
        assertDllRejected(missingImageFlag);
    }

    private static byte[] dll() {
        return SyntheticExecutables.pe(0x8664, 0x20B, IMAGE_FILE_DLL);
    }

    private static void placePe(byte[] target, int peOffset, int characteristics) {
        target[0] = 'M';
        target[1] = 'Z';
        SyntheticExecutables.put32(target, 0x3C, peOffset);
        target[peOffset] = 'P';
        target[peOffset + 1] = 'E';
        SyntheticExecutables.put16(target, peOffset + 4, 0x8664);
        SyntheticExecutables.put16(target, peOffset + 6, 1);
        SyntheticExecutables.put16(target, peOffset + 20, OPTIONAL_HEADER_SIZE);
        SyntheticExecutables.put16(target, peOffset + 22, characteristics | IMAGE_FILE_EXECUTABLE_IMAGE);
        SyntheticExecutables.put16(target, peOffset + 24, 0x20B);
    }

    private static void assertDllRejected(byte[] image) {
        assertThrows(IllegalArgumentException.class, () -> ExecutableHeader.requireWindowsDll(image));
    }
}
