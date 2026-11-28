package dev.teton.somniel.extract;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Run with assertions and the host build of the engage_zstd JNI library on java.library.path. */
public class GameContainerTest {
    static final int HEADER = 0x4000;
    static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    static byte[] archive(boolean hashed, String[] names, byte[]... files) {
        int record = hashed ? 64 : 24;
        byte[] strings = ascii(String.join("\0", names) + "\0");
        int bytes = Arrays.stream(files).mapToInt(a -> a.length).sum();
        ByteBuffer b = buffer(16 + names.length * record + strings.length + bytes);
        b.put(ascii(hashed ? "HFS0" : "PFS0")).putInt(files.length).putInt(strings.length).putInt(0);
        int offset = 0, string = 0;
        for (int i = 0; i < files.length; i++) {
            b.putLong(offset).putLong(files[i].length).putInt(string);
            b.position(b.position() + record - 20);
            offset += files[i].length;
            string += names[i].length() + 1;
        }
        b.put(strings);
        for (byte[] f : files) b.put(f);
        return b.array();
    }
    static byte[] xci(boolean extra, String name, byte[] file) {
        byte[] secure = archive(true, new String[]{name}, file);
        byte[] root = extra ? archive(true, new String[]{"update","secure","normal"}, new byte[19], secure, new byte[70])
                            : archive(true, new String[]{"secure"}, secure);
        ByteBuffer b = buffer(0xF000 + root.length);
        b.position(0x100); b.put(ascii("HEAD"));
        b.putLong(0x130, 0xF000);
        b.position(0xF000); b.put(root);
        return b.array();
    }
    // A standard single-segment Zstandard frame containing one run-length block.
    static byte[] rleFrame(int size, byte value) {
        ByteBuffer b = buffer(11);
        b.putInt(0xFD2FB528).put((byte)0x60).putShort((short)(size - 256));
        int block = size << 3 | 3;
        b.put((byte)block).put((byte)(block >> 8)).put((byte)(block >> 16)).put(value);
        return b.array();
    }
    static byte[] ncz(boolean blocked) {
        int plain = HEADER + 47;
        byte[] frame = rleFrame(blocked ? HEADER : plain, (byte)67);
        ByteBuffer b = buffer(HEADER + 80 + frame.length + (blocked ? 32 + 47 : 0));
        b.position(HEADER); b.put(ascii("NCZSECTN")).putLong(1);
        b.putLong(HEADER).putLong(plain).putLong(3);
        b.position(HEADER + 80);
        if (blocked) {
            b.put(ascii("NCZBLOCK")).put((byte)2).put((byte)1).put((byte)0).put((byte)14)
             .putInt(2).putLong(plain).putInt(frame.length).putInt(47);
        }
        b.put(frame);
        while (b.hasRemaining()) b.put((byte)67);
        return b.array();
    }
    static byte[] original() throws Exception {
        byte[] result = new byte[HEADER * 2 + 47], iv = new byte[16];
        ByteBuffer.wrap(iv).putLong(8, HEADER / 16);
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(new byte[16], "AES"), new IvParameterSpec(iv));
        byte[] plain = new byte[result.length - HEADER];
        Arrays.fill(plain, (byte)67);
        byte[] encrypted = cipher.doFinal(plain);
        System.arraycopy(encrypted, 0, result, HEADER, encrypted.length);
        return result;
    }
    static Source bytes(byte[] data) {
        return new Source() {
            public long size() { return data.length; }
            public void readFully(long pos, byte[] b, int start, int len) throws IOException {
                if (pos < 0 || pos > data.length - len) throw new EOFException();
                System.arraycopy(data, (int)pos, b, start, len);
            }
        };
    }
    static byte[] read(byte[] archive, File scratch, String name, BooleanSupplier cancelled) throws Exception {
        try (GameContainer c = GameContainer.open(bytes(archive), scratch, cancelled)) {
            assert c.entries().size() == 1;
            GameContainer.Entry e = c.entries().get(0);
            assert e.name.equals(name);
            Source s = c.open(e);
            byte[] value = new byte[(int)e.size];
            s.readFully(0, value, 0, HEADER);
            assert Objects.requireNonNull(scratch.list()).length == 0;
            s.readFully(HEADER, value, HEADER, value.length - HEADER);
            return value;
        }
    }
    interface Attempt { void run() throws Exception; }
    static void bad(Attempt action) throws Exception {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("accepted invalid input");
    }

    public static void main(String[] args) throws Exception {
        File scratch = Files.createTempDirectory("ncz-test").toFile();
        try {
            byte[] data = original();
            String id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data), 0, 16);
            String plain = id + ".nca";
            String[] compressed = {id + ".ncz"};
            for (byte[] input : List.of(archive(false, new String[]{plain}, data), xci(true, plain, data),
                    xci(false, plain, data), archive(false, compressed, ncz(false)), archive(false, compressed, ncz(true)))) {
                assert Arrays.equals(data, read(input, scratch, plain, () -> false));
                assert scratch.list().length == 0;
            }
            for (boolean blocked : new boolean[]{false,true}) {
                byte[] expected = MessageDigest.getInstance("SHA-256").digest(data);
                byte[] source = ncz(blocked);
                try (NczSource archive = new NczSource(bytes(source),plain,scratch,()->false)) {
                    assert archive.remainingScratchBytes() == data.length;
                    long[] progress = {0};
                    byte[] actual = archive.digest(()->false,done -> progress[0] = done);
                    assert Arrays.equals(expected,actual);
                    assert progress[0] == data.length;
                    assert archive.remainingScratchBytes() == 0;
                    source[0x210] ^= 1;
                    byte[] restored = new byte[1];
                    archive.readFully(0x210,restored,0,1);
                    assert restored[0] == data[0x210];
                    assert Arrays.equals(expected,archive.digest(()->false,done -> { throw new AssertionError("redecoded"); }));
                }
            }
            byte[] bounds = xci(true, plain, data);
            ByteBuffer.wrap(bounds).order(ByteOrder.LITTLE_ENDIAN).putLong(0xF000 + 16 + 64, Long.MAX_VALUE);
            bad(() -> read(bounds, scratch, plain, () -> false));
            for (boolean blocked : new boolean[]{false,true}) {
                byte[] input = ncz(blocked);
                ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN).putLong(HEADER + 24, HEADER + 49);
                bad(() -> read(archive(false, compressed, input), scratch, plain, () -> false));
                byte[] cut = Arrays.copyOf(ncz(blocked), ncz(blocked).length - 1);
                bad(() -> read(archive(false, compressed, cut), scratch, plain, () -> false));
            }
            byte[] corrupt = ncz(false);
            corrupt[corrupt.length - 1] ^= 47;
            bad(() -> read(archive(false, compressed, corrupt), scratch, plain, () -> false));
            byte[] corruptFrame = ncz(false);
            corruptFrame[HEADER + 80] ^= 1;
            bad(() -> read(archive(false, compressed, corruptFrame), scratch, plain, () -> false));
            byte[] invalidSection = ncz(false);
            ByteBuffer.wrap(invalidSection).order(ByteOrder.LITTLE_ENDIAN).putLong(HEADER + 16, Long.MAX_VALUE);
            bad(() -> read(archive(false, compressed, invalidSection), scratch, plain, () -> false));
            int[] polls = {0};
            bad(() -> read(archive(false, compressed, ncz(true)), scratch, plain, () -> ++polls[0] >= 6));
            File full = new File(scratch.toString()) { @Override public long getUsableSpace() { return 1; } };
            bad(() -> read(archive(false, compressed, ncz(false)), full, plain, () -> false));
            assert scratch.list().length == 0;
        } finally { Files.delete(scratch.toPath()); }
        System.out.println("GameContainerTest passed");
    }
}
