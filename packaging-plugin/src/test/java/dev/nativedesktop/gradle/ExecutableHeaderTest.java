package dev.nativedesktop.gradle;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** PKG-01 的合成可执行标头向量（只解析字节，不运行或加载任何程序）。 */
public class ExecutableHeaderTest {

    private static final int OPTIONAL_HEADER_SIZE = 0xF0;
    private static final int MAX_E_LFANEW = 1024;
    private static final int PE_START = 0x80;

    @Test
    public void acceptsDefaultPe64X64Executable() {
        ExecutableHeader header = ExecutableHeader.inspect(SyntheticExecutables.pe(0x8664, 0x20B, 0));
        assertEquals("x64", header.architecture());
        assertEquals(true, header.matches(NativeTarget.WINDOWS));
        assertEquals(false, header.matches(NativeTarget.MACOS));
    }

    @Test
    public void acceptsMachOArm64Execute() {
        ExecutableHeader header = ExecutableHeader.inspect(SyntheticExecutables.machoArm64(2));
        assertEquals("arm64", header.architecture());
        assertEquals(true, header.matches(NativeTarget.MACOS));
        assertEquals(false, header.matches(NativeTarget.WINDOWS));
    }

    @Test
    public void acceptsPeAtUpperLfanewBoundAndRejectsOverflow() {
        byte[] pe = SyntheticExecutables.pe(0x8664, 0x20B, 0);
        byte[] large = new byte[MAX_E_LFANEW + 24 + OPTIONAL_HEADER_SIZE];
        System.arraycopy(pe, 0, large, 0, PE_START);
        System.arraycopy(pe, PE_START, large, MAX_E_LFANEW, 24 + OPTIONAL_HEADER_SIZE);
        SyntheticExecutables.put32(large, 0x3C, MAX_E_LFANEW);
        assertEquals(true, ExecutableHeader.inspect(large).matches(NativeTarget.WINDOWS));
        SyntheticExecutables.put32(large, 0x3C, MAX_E_LFANEW + 1);
        assertRejected(large);
    }

    @Test
    public void allowsDynamicBaseButNotDll() {
        byte[] image = pe();
        SyntheticExecutables.put16(image, PE_START + 24 + 70, 0x40);
        assertEquals(true, ExecutableHeader.inspect(image).matches(NativeTarget.WINDOWS));
        assertRejected(SyntheticExecutables.pe(0x8664, 0x20b, 0x2000));
    }

    @Test
    public void rejectsInvalidHeaders() {
        for (int offset : new int[]{0, PE_START, PE_START + 6, PE_START + 20, PE_START + 22}) {
            byte[] image = pe();
            SyntheticExecutables.put16(image, offset, 0);
            assertRejected(image);
        }
        assertRejected(SyntheticExecutables.pe(0x14c, 0x20b, 0));
        assertRejected(SyntheticExecutables.pe(0x8664, 0x10b, 0));
        assertRejected(SyntheticExecutables.machoArm64(6));
        assertRejected(SyntheticExecutables.macho(0x01000007, 2));
        assertRejected(new byte[]{0x7f, 'E', 'L', 'F'});
        assertRejected(null);
    }

    @Test
    public void rejectsTruncatedHeaders() {
        byte[] image = pe();
        for (int length = 0; length < PE_START + 24 + OPTIONAL_HEADER_SIZE; ++length)
            assertRejected(java.util.Arrays.copyOf(image, length));
        for (int length = 0; length < 32; ++length)
            assertRejected(java.util.Arrays.copyOf(SyntheticExecutables.machoArm64(2), length));
    }

    private static byte[] pe() {
        return SyntheticExecutables.pe(0x8664, 0x20b, 0);
    }

    private static void assertRejected(byte[] image) {
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> ExecutableHeader.inspect(image));
    }
}
