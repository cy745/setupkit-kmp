package dev.nativedesktop.gradle;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Bounded PE32+ import-name reader for build inputs. Does not load the image or any DLL. */
final class PeImports {
    private static final int MAX_DESCRIPTORS = 4096;
    private static final int MAX_NAME = PayloadNames.MAX_SEGMENT_LENGTH;

    @FunctionalInterface
    private interface Read {
        ByteBuffer at(long offset, int bytes) throws IOException;
    }

    private record Section(long address, long bytes, long offset) {}
    private final List<Section> sections = new ArrayList<>();
    private final Set<String> names = new LinkedHashSet<>();
    private final Read source;

    private Set<String> direct = Set.of();
    record Dependencies(Set<String> direct, Set<String> all) {}

    static Set<String> read(Path file, boolean dll) throws IOException {
        return dependencies(file, dll).all();
    }

    static Dependencies dependencies(Path file, boolean dll) throws IOException {
        try (var channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            var parsed = new PeImports((offset, size) -> {
                var data = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
                while (data.hasRemaining()) {
                    if (channel.read(data, offset + data.position()) <= 0) throw invalid("truncated input");
                }
                return data.flip();
            }, channel.size(), dll);
            return new Dependencies(parsed.direct, parsed.names);
        }
    }

    static Set<String> read(byte[] image, boolean dll) throws IOException {
        return new PeImports((offset, size) -> ByteBuffer.wrap(image, (int) offset, size)
                .slice().order(ByteOrder.LITTLE_ENDIAN), image.length, dll).names;
    }

    private PeImports(Read source, long length, boolean dll) throws IOException {
        this.source = source;
        if (length == 0) throw new IllegalArgumentException("entry file is empty");
        var header = source.at(0, (int) Math.min(length, 4096));
        byte[] prefix = new byte[header.remaining()];
        header.get(0, prefix);
        if (dll) ExecutableHeader.requireWindowsDll(prefix);
        else if (!ExecutableHeader.inspect(prefix).matches(NativeTarget.WINDOWS)) {
            throw new IllegalArgumentException("executable architecture does not match target mingwX64");
        }
        int pe = header.getInt(0x3c);
        int count = Short.toUnsignedInt(header.getShort(pe + 6));
        int optional = pe + 24;
        int size = Short.toUnsignedInt(header.getShort(pe + 20));
        long directories = u32(header, optional + 108);
        if (directories > (size - 112) / 8 || count > 96) throw invalid("directory or section count");
        if (directories < 2) return;
        if ((long) optional + size + count * 40L > length) throw invalid("truncated section table");
        var table = source.at(optional + size, count * 40);
        for (int i = 0; i < count; i++) {
            int base = i * 40;
            long address = u32(table, base + 12);
            long raw = u32(table, base + 16), offset = u32(table, base + 20);
            if (raw == 0) continue;
            long virtual = u32(table, base + 8);
            long bytes = virtual == 0 ? raw : Math.min(virtual, raw);
            if (offset + raw > length || address + bytes > 0x100000000L) throw invalid("section extent");
            for (var section : sections) {
                if (address < section.address + section.bytes && section.address < address + bytes)
                    throw invalid("overlapping sections");
            }
            sections.add(new Section(address, bytes, offset));
        }
        imports(header, optional + 112 + 8, false);
        direct = Set.copyOf(names);
        if (directories > 13) imports(header, optional + 112 + 13 * 8, true);
    }

    private void imports(ByteBuffer header, int slot, boolean delay) throws IOException {
        long address = u32(header, slot), size = u32(header, slot + 4);
        if (address == 0 && size == 0) return;
        int stride = delay ? 32 : 20;
        if (address == 0 || size < stride) throw invalid("import directory");
        var owner = locate(address);
        if (size > owner.bytes - (address - owner.address)) throw invalid("truncated import directory");
        int limit = (int) Math.min(size / stride, MAX_DESCRIPTORS + 1);
        var records = source.at(owner.offset + (address - owner.address), limit * stride);
        for (int i = 0; i < limit; i++) {
            int start = i * stride;
            boolean empty = true;
            for (int j = 0; j < stride; j += 4) empty &= records.getInt(start + j) == 0;
            if (empty) return;
            if (delay && records.getInt(start) != 1) throw invalid("unsupported delay import attributes");
            names.add(name(u32(records, start + (delay ? 4 : 12))));
        }
        throw invalid("unterminated or excessive imports");
    }

    private String name(long address) throws IOException {
        var section = locate(address);
        long relative = address - section.address;
        var bytes = source.at(section.offset + relative, (int) Math.min(section.bytes - relative, MAX_NAME + 1));
        var value = new StringBuilder();
        while (bytes.hasRemaining()) {
            int b = bytes.get() & 255;
            if (b == 0) {
                String result = value.toString();
                if (result.length() <= 4 || !result.toLowerCase(Locale.ROOT).endsWith(".dll"))
                    throw invalid("expected DLL name");
                PayloadNames.validate(List.of(result));
                return result;
            }
            if (b < 32 || b >= 127 || b == '/' || b == '\\') throw invalid("expected bare DLL name");
            value.append((char) b);
        }
        throw invalid("unterminated or excessive DLL name");
    }

    private Section locate(long address) throws IOException {
        for (var section : sections) {
            if (address != 0 && address >= section.address && address - section.address < section.bytes)
                return section;
        }
        throw invalid("unmapped import address");
    }

    private static long u32(ByteBuffer data, int offset) {
        return Integer.toUnsignedLong(data.getInt(offset));
    }

    private static IOException invalid(String reason) {
        return new IOException("Invalid PE import metadata: " + reason);
    }
}
