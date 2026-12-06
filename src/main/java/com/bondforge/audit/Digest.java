package com.bondforge.audit;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Deterministic SHA-256 digest utilities for input verification and result files.
 */
public final class Digest {

    public static final List<String> RESULT_FILES = List.of(
            "priced_bonds.csv",
            "rejected_records.csv",
            "warnings.csv",
            "batch_summary.txt",
            "batch_summary.json"
    );

    private Digest() {
    }

    public static String sha256File(Path file) throws IOException {
        MessageDigest md = newSha256();
        byte[] buf = new byte[65536];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buf)) != -1) {
                md.update(buf, 0, read);
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    public static String sha256ResultDir(Path outDir) throws IOException {
        MessageDigest md = newSha256();
        byte[] buf = new byte[65536];
        for (String name : RESULT_FILES) {
            Path p = outDir.resolve(name);
            md.update((name + "\n").getBytes(StandardCharsets.UTF_8));
            try (InputStream in = Files.newInputStream(p)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    md.update(buf, 0, read);
                }
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
