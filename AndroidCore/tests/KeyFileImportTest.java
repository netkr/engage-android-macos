package dev.teton.somniel.extract;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Synthetic keys only. No player or device data needed. */
public final class KeyFileImportTest {
    private static final String VALUE = "11223344556677889900aabbccddeeff";
    private static final String HEADER = "HEADER_KEY = " + VALUE + VALUE;
    private static final String TITLE = "00000000000000000000000000000001 = " + VALUE;

    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static void save(Path dir, byte[] contents) throws IOException {
        KeyFileImport.save(new ByteArrayInputStream(contents), dir.toFile());
    }
    private static void assertFile(Path file, byte[] expected) throws IOException {
        if (!Arrays.equals(expected, Files.readAllBytes(file))) throw new AssertionError("file changed");
    }
    private static void reject(Path dir, InputStream stream, byte[] previous) throws IOException {
        try {
            KeyFileImport.save(stream, dir.toFile());
            throw new AssertionError("invalid input accepted");
        } catch (IOException expected) {
            assertFile(dir.resolve("prod.keys"), previous);
        }
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("engage-key-test-");
        try {
            Path prod = dir.resolve("prod.keys"), title = dir.resolve("title.keys");
            byte[] slim = bytes("\uFEFF" + HEADER + "\r\n KEY_AREA_KEY_APPLICATION_0A = " + VALUE + "\r\n");
            save(dir, slim);
            assertFile(prod, slim);
            Keys actual = new Keys();
            try (InputStream stored = Files.newInputStream(prod)) { actual.load(stored); }
            if (actual.need("header_key").length != 32 || actual.need("key_area_key_application_0a").length != 16)
                throw new AssertionError("extractor cannot read imported keys");
            byte[] ticketKeys = bytes(HEADER + "\nTiTleKek_0A = " + VALUE);
            save(dir, ticketKeys);
            assertFile(prod, ticketKeys);
            byte[] full = bytes("# comments\nmaster_key_00 = " + VALUE + "\n" + HEADER
                    + "\nkey_area_key_application_00 = " + VALUE + "\n" + TITLE);
            save(dir, full);
            assertFile(prod, full);
            byte[] titleOnly = bytes("\uFEFF" + TITLE + "\r\n");
            save(dir, titleOnly);
            assertFile(title, titleOnly);
            assertFile(prod, full);
            for (String invalid : new String[]{"# master_key_00 = " + VALUE, HEADER + "\nTITLEKEK_01=bad",
                    "header_key=11\ntitlekek_0A=" + VALUE, "master_key_00=oops", "random data"}) {
                reject(dir, new ByteArrayInputStream(bytes(invalid)), full);
            }
            reject(dir, new ByteArrayInputStream(new byte[(2 << 20) + 1]), full);
            reject(dir, new InputStream() {
                public int read() throws IOException { throw new IOException("synthetic read failure"); }
            }, full);
            assertFile(title, titleOnly);
            File[] files = dir.toFile().listFiles();
            if (files == null || files.length != 2) throw new AssertionError("unfinished temporary file");
        } finally {
            Files.deleteIfExists(dir.resolve("prod.keys"));
            Files.deleteIfExists(dir.resolve("title.keys"));
            Files.deleteIfExists(dir);
        }
        System.out.println("Key import classification, BOM readback and retry preservation passed");
    }
}
