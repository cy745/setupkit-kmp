package dev.nativedesktop.gradle;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Hash the exact bytes copied, even when packaging after a separate verification task. */
record ManifestEntry(String path, long size, String sha256) {
    static ManifestEntry copy(String name, Path source, OutputStream output) throws IOException {
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected regular staged file: " + name);
        }
        var digest = digest();
        try (var in = new DigestInputStream(Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS), digest)) {
            long count = in.transferTo(output);
            return new ManifestEntry(name, count, HexFormat.of().formatHex(digest.digest()));
        }
    }

    String line() {
        return "file=" + path + "\t" + size + "\t" + sha256 + "\n";
    }

    static String sha256(byte[] content) {
        return HexFormat.of().formatHex(digest().digest(content));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
