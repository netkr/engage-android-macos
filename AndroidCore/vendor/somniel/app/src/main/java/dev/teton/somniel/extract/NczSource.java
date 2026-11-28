package dev.teton.somniel.extract;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Reads the unchanged NCA header directly. Only selected archives acquire a verified scratch file. */
final class NczSource implements Source {
    private static final int HEADER = 0x4000;
    private static final int CHUNK = 128 * 1024;
    private static final long MAX_SIZE = 64L << 30;
    private final Source raw;
    private final File scratch;
    private final BooleanSupplier cancelled;
    private final List<Section> sections = new ArrayList<>();
    private final String id;
    private final long length, payload;
    private File temporary;
    private Source.Channel ready;
    private boolean closed;
    private byte[] digest;
    private BooleanSupplier installCancelled;
    private LongConsumer progress;

    private static final class Section {
        final long start, end;
        final byte[] key, counter;
        Section(long start, long end, byte[] key, byte[] counter) {
            this.start = start;
            this.end = end;
            this.key = key;
            this.counter = counter;
        }
    }
    private ByteBuffer header(long pos, int count) throws IOException {
        byte[] b = new byte[count];
        raw.readFully(pos, b, 0, b.length);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }
    NczSource(Source raw, String name, File scratch, BooleanSupplier cancelled) throws IOException {
        this.raw = raw;
        this.scratch = scratch;
        this.cancelled = cancelled;
        String lower = name.toLowerCase(Locale.ROOT);
        id = lower.matches("[0-9a-f]{32}(\\.cnmt)?\\.nca") ? lower.substring(0, 32) : null;
        ByteBuffer head = header(HEADER, 16);
        if (!magic(head, "NCZSECTN")) throw new IOException("NCZ 压缩包缺少段表。");
        long count = head.getLong(8);
        if (count < 1 || count > 65536) throw new IOException("NCZ 段表长度无效。");
        payload = HEADER + 16 + count * 64;
        if (payload > raw.size() - 4) throw new EOFException("NCZ 压缩数据不完整。");
        ByteBuffer table = header(HEADER + 16, (int)count * 64);
        long end = 0;
        for (int i = 0; i < count; i++) {
            long offset = table.getLong(), size = table.getLong(), type = table.getLong();
            table.getLong();
            byte[] key = new byte[16], counter = new byte[16];
            table.get(key).get(counter);
            if (offset < end || size <= 0 || offset > MAX_SIZE - size || (i > 0 && offset != end))
                throw new IOException("NCZ 加密分区范围无效。");
            if (type != 1 && type != 3 && type != 4) throw new IOException("NCZ 加密格式不受支持。");
            end = offset + size;
            if (end > HEADER) sections.add(new Section(Math.max(HEADER, offset), end, type == 1 ? null : key, counter));
        }
        if (end <= HEADER) throw new IOException("NCZ 解压长度无效。");
        length = end;
    }
    private static boolean magic(ByteBuffer b, String text) {
        byte[] expected = text.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < expected.length; i++) if (b.get(i) != expected[i]) return false;
        return true;
    }
    public long size() { return length; }
    synchronized long remainingScratchBytes() { return ready == null ? length : 0; }
    private void poll() throws IOException {
        if (cancelled.getAsBoolean() || (installCancelled != null && installCancelled.getAsBoolean()) || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("已取消导入。");
    }
    /** The full digest of the restored NCA is accumulated while writing it to scratch. */
    synchronized byte[] digest(BooleanSupplier stop, LongConsumer report) throws IOException {
        if (closed) throw new IOException("NCZ 数据已关闭。");
        installCancelled = stop;
        progress = report;
        try {
            poll();
            if (ready == null) materialize();
            return digest.clone();
        } finally { installCancelled = null; progress = null; }
    }

    public synchronized void readFully(long pos, byte[] b, int off, int len) throws IOException {
        if (closed || len < 0 || pos < 0 || pos > length - len) throw new IOException("NCZ 读取范围无效。");
        poll();
        if (len == 0) return;
        if (ready == null && pos + len <= HEADER) raw.readFully(pos, b, off, len);
        else {
            if (ready == null) materialize();
            ready.readFully(pos, b, off, len);
        }
    }

    private final class Output {
        final OutputStream out;
        final MessageDigest sha;
        final ByteBuffer compressed = ByteBuffer.allocateDirect(CHUNK);
        final ByteBuffer decompressed = ByteBuffer.allocateDirect(CHUNK);
        final byte[] buffer = new byte[CHUNK];
        long position = HEADER;
        int section;
        Output(OutputStream out) {
            this.out = out;
            try { sha = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        }
        void write(byte[] bytes, int off, int len) throws IOException {
            out.write(bytes, off, len);
            sha.update(bytes, off, len);
        }
        void accept(byte[] bytes, int count) throws IOException {
            if (count > length - position) throw new IOException("NCZ 展开后超过声明大小。");
            int offset = 0;
            while (offset < count) {
                Section current = sections.get(section);
                boolean gap = position < current.start;
                int n = (int)Math.min(count - offset, (gap ? current.start : current.end) - position);
                if (gap || current.key == null) write(bytes, offset, n);
                else {
                    byte[] iv = current.counter.clone();
                    ByteBuffer.wrap(iv).putLong(8, position >>> 4);
                    try {
                        Cipher aes = Cipher.getInstance("AES/CTR/NoPadding");
                        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(current.key, "AES"), new IvParameterSpec(iv));
                        // Cipher providers can buffer an incomplete block; discard the keystream before this offset.
                        int lead = (int)(position & 15);
                        if (lead == 0) {
                            write(aes.doFinal(bytes, offset, n), 0, n);
                        } else {
                            byte[] aligned = new byte[lead + n];
                            System.arraycopy(bytes, offset, aligned, lead, n);
                            write(aes.doFinal(aligned), lead, n);
                        }
                    } catch (GeneralSecurityException e) { throw new IOException("还原 NCZ 加密段失败。", e); }
                }
                position += n;
                offset += n;
                if (position == current.end) section++;
            }
            if (progress != null) progress.accept(position);
        }
    }
    private void materialize() throws IOException {
        if (scratch == null || (!scratch.isDirectory() && !scratch.mkdirs() && !scratch.isDirectory()))
            throw new IOException("无法建立 NCZ 临时目录。");
        if (scratch.getUsableSpace() < length) throw new IOException("磁盘空间不足，无法解压选中的 NCZ。");
        temporary = File.createTempFile("ncz-", ".tmp", scratch);
        try {
            try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(temporary), CHUNK)) {
                Output output = new Output(stream);
                byte[] unchanged = header(0, HEADER).array();
                output.write(unchanged, 0, unchanged.length);
                ByteBuffer signature = header(payload, 8);
                if (magic(signature, "NCZBLOCK")) decodeBlocks(output);
                else decodeFrame(payload, raw.size() - payload, length - HEADER, output);
                if (output.position != length) throw new EOFException("NCZ 展开长度与段表不符。");
                digest = output.sha.digest();
                if (id != null) {
                    for (int i = 0; i < 16; i++)
                        if ((digest[i] & 255) != Integer.parseInt(id.substring(i * 2, i * 2 + 2), 16))
                            throw new IOException("NCZ 内容指纹与清单标识不符。");
                }
            }
            ready = new Source.Channel(new FileInputStream(temporary).getChannel(), true);
        } finally {
            if (ready == null) removeTemporary();
        }
    }
    private void decodeBlocks(Output output) throws IOException {
        ByteBuffer b = header(payload, 24);
        int exponent = b.get(11) & 255, count = b.getInt(12);
        long size = b.getLong(16);
        if (b.get(8) != 2 || b.get(9) != 1 || exponent < 14 || exponent > 32 || size != length - HEADER)
            throw new IOException("NCZ 分块头无效。");
        long block = 1L << exponent;
        if (count != (size + block - 1) / block || count > (1 << 22)) throw new IOException("NCZ 分块数无效。");
        long pos = payload + 24 + 4L * count;
        long end = raw.size();
        if (pos > end) throw new EOFException("NCZ 分块表不完整。");
        ByteBuffer sizes = header(payload + 24, count * 4);
        byte[] plain = output.buffer;
        for (int i = 0; i < count; i++) {
            poll();
            long stored = Integer.toUnsignedLong(sizes.getInt()), expected = Math.min(block, length - output.position);
            if (stored == 0 || stored > expected || stored > end - pos) throw new IOException("NCZ 块长度无效。");
            if (stored == expected) {
                for (long j = 0; j < stored;) {
                    poll();
                    int n = (int)Math.min(plain.length, stored - j);
                    raw.readFully(pos + j, plain, 0, n);
                    output.accept(plain, n);
                    j += n;
                }
            } else decodeFrame(pos, stored, expected, output);
            pos += stored;
        }
        if (pos != end) throw new IOException("NCZ 块表与文件长度不符。");
    }

    private static final class Zstd {
        static { System.loadLibrary("engage_zstd"); }
        static native long create() throws IOException;
        static native long step(long ctx, ByteBuffer input, int offset, int size, ByteBuffer output) throws IOException;
        static native void free(long ctx);
    }
    private void decodeFrame(long pos, long stored, long expected, Output sink) throws IOException {
        ByteBuffer input = sink.compressed, output = sink.decompressed;
        byte[] buffer = sink.buffer;
        long start = sink.position, end = pos + stored;
        int used = 0, supplied = 0;
        long ctx = Zstd.create();
        try {
            while (true) {
                poll();
                if (used == supplied && pos < end) {
                    supplied = (int)Math.min(CHUNK, end - pos);
                    raw.readFully(pos, buffer, 0, supplied);
                    input.clear(); input.put(buffer, 0, supplied);
                    used = 0;
                    pos += supplied;
                }
                long step = Zstd.step(ctx, input, used, supplied - used, output);
                int consumed = (int)(step >>> 32), written = (int)(step & 0x7fffffffL);
                used += consumed;
                if (written > expected - (sink.position - start)) throw new IOException("NCZ 帧超过声明长度。");
                output.clear(); output.get(buffer, 0, written);
                sink.accept(buffer, written);
                if ((step & 0x80000000L) != 0) {
                    if (used != supplied || pos != end || sink.position - start != expected)
                        throw new IOException("NCZ 帧与声明长度不符。");
                    return;
                }
                if (consumed == 0 && written == 0) throw new EOFException("NCZ 压缩帧不完整。");
            }
        } finally { Zstd.free(ctx); }
    }
    private void removeTemporary() throws IOException {
        if (temporary != null) Files.deleteIfExists(temporary.toPath());
        temporary = null;
    }
    public synchronized void close() throws IOException {
        closed = true;
        try { if (ready != null) ready.close(); }
        finally { ready = null; removeTemporary(); }
    }
}
