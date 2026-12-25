package dev.nativedesktop.gradle;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static dev.nativedesktop.gradle.SyntheticExecutables.put32;

/** Non-executable descriptor fixtures. */
final class ImportFixture {
    static final int OPTIONAL = 0x98, SECTION = 0x188, RAW = 0x400, RVA = 0x2000;
    static final int DIRECT = OPTIONAL + 120, DELAY = OPTIONAL + 216;

    static byte[] image(boolean dll, String... names) {
        return table(dll, false, names);
    }

    static byte[] table(boolean dll, boolean delay, String... names) {
        var data = Arrays.copyOf(SyntheticExecutables.pe(0x8664, 0x20b, dll ? 0x2000 : 0), RAW + 1024);
        put32(data, OPTIONAL + 108, 16);
        put32(data, SECTION + 8, 1024);
        put32(data, SECTION + 12, RVA);
        put32(data, SECTION + 16, 1024);
        put32(data, SECTION + 20, RAW);
        int directory = delay ? DELAY : DIRECT, stride = delay ? 32 : 20;
        put32(data, directory, RVA);
        put32(data, directory + 4, stride * (1 + names.length));
        int offset = 512;
        for (int i = 0; i < names.length; i++) {
            int record = RAW + stride * i;
            if (delay) put32(data, record, 1);
            put32(data, record + (delay ? 4 : 12), RVA + offset);
            byte[] name = names[i].getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(name, 0, data, RAW + offset, name.length);
            offset += name.length + 1;
        }
        return data;
    }
}
