package dev.nativedesktop.gradle;

/** 测试夹具：只生成用于标头解析的合成字节，不是可运行的 PE / Mach-O 程序。 */
final class SyntheticExecutables {
    private SyntheticExecutables() {
    }

    /**
     * 固定 0x200 字节：e_lfanew = 0x80，PE 签名位于文件绝对 0x80，optional header 位于 PE + 24，
     * SizeOfOptionalHeader = 0xF0。third 参数是 COFF characteristics（PE 偏移 22）的附加位，
     * 与 IMAGE_FILE_EXECUTABLE_IMAGE(0x0002) 或运算，默认传 0 或 2 均成功。
     * magic 之后不填任何可运行内容，尾部 8 字节保留载荷。
     */
    static byte[] pe(int machine, int optionalMagic, int characteristics, byte[] tail) {
        int peOffset = 0x80;
        int optionalOffset = peOffset + 24;
        byte[] image = new byte[0x200];
        image[0] = 'M';
        image[1] = 'Z';
        put32(image, 0x3C, peOffset); // e_lfanew
        image[peOffset] = 'P';
        image[peOffset + 1] = 'E';
        put16(image, peOffset + 4, machine);
        put16(image, peOffset + 6, 1); // NumberOfSections
        put16(image, peOffset + 20, 0xF0); // SizeOfOptionalHeader
        put16(image, peOffset + 22, characteristics | 0x0002); // COFF Characteristics：附加位 | IMAGE_FILE_EXECUTABLE_IMAGE
        put16(image, optionalOffset, optionalMagic);
        // optionalOffset + 0xF0 == 0x1F8，留 8 字节尾部载荷。
        System.arraycopy(tail, 0, image, optionalOffset + 0xF0, Math.min(tail.length, 8));
        return image;
    }

    static byte[] pe(int machine, int optionalMagic, int characteristics) {
        return pe(machine, optionalMagic, characteristics, new byte[8]);
    }

    /** 64 位小端 Mach-O，cputype/cpusubtype 固定，filetype 由用例决定（2 = MH_EXECUTE）。 */
    static byte[] machoArm64(int fileType) {
        return macho(0x0100000C, fileType);
    }

    static byte[] macho(int cpuType, int fileType) {
        byte[] image = new byte[0x80];
        put32(image, 0, 0xFEEDFACF);
        put32(image, 4, cpuType);
        put32(image, 8, 0);
        put32(image, 12, fileType);
        put32(image, 16, 0);
        put32(image, 20, 0);
        put32(image, 24, 0x00200005); // MH_NOUNDEFS | MH_DYLDLINK | MH_PIE
        byte[] payload = {'N', 'D', 'P', '1'};
        System.arraycopy(payload, 0, image, 0x20, payload.length);
        return image;
    }

    static void put16(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
    }

    static void put32(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
        target[offset + 3] = (byte) (value >>> 24);
    }
}
