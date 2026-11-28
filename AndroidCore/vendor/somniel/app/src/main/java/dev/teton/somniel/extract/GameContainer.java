package dev.teton.somniel.extract;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.function.BooleanSupplier;

/** A Switch package or the secure partition of a game card. Caller owns the input. */
public final class GameContainer implements Closeable {
    public static final class Entry {
        public final String name;
        public final long size;
        public final boolean compressed;
        private final Source data;
        private Entry(String name, Source data) throws IOException {
            this.name = name;
            this.size = data.size();
            this.compressed = data instanceof NczSource;
            this.data = data;
        }
    }
    private final List<Entry> entries = new ArrayList<>();
    private boolean closed;
    private GameContainer() {}

    public static GameContainer open(Source src, File scratch, BooleanSupplier cancelled) throws IOException {
        byte[] magic = new byte[4];
        src.readFully(0, magic, 0, 4);
        Pfs0 files;
        if (Arrays.equals(magic, new byte[]{'P','F','S','0'})) {
            files = new Pfs0(src);
        } else {
            src.readFully(0x100, magic, 0, 4);
            if (!Arrays.equals(magic, new byte[]{'H','E','A','D'}))
                throw new IOException("无法识别游戏包格式。");
            byte[] h = new byte[8];
            src.readFully(0x130, h, 0, h.length);
            long root = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getLong();
            long length = src.size();
            if (root < 0x200 || root > length - 16) throw new IOException("XCI 根分区越界。");
            Pfs0 card = new Pfs0(new Source.Slice(src, root, length - root), true);
            Pfs0.Entry secure = card.named("secure");
            if (secure == null) throw new IOException("XCI 缺少 secure 游戏分区。");
            files = new Pfs0(card.open(secure), true);
        }
        GameContainer result = new GameContainer();
        Set<String> names = new HashSet<>();
        for (Pfs0.Entry entry : files.entries) {
            if (cancelled.getAsBoolean()) throw new InterruptedIOException("已取消导入。");
            String name = entry.name;
            Source data = files.open(entry);
            if (name.toLowerCase(Locale.ROOT).endsWith(".ncz")) {
                name = name.substring(0, name.length() - 4) + ".nca";
                data = new NczSource(data, name, scratch, cancelled);
            }
            if (!names.add(name.toLowerCase(Locale.ROOT))) throw new IOException("游戏包中存在重复的内容文件。");
            result.entries.add(new Entry(name, data));
        }
        return result;
    }
    public List<Entry> entries() { return Collections.unmodifiableList(entries); }
    public Source open(Entry entry) throws IOException {
        if (closed || !entries.contains(entry)) throw new IOException("无效的游戏包条目。");
        return entry.data;
    }
    public void close() throws IOException {
        closed = true;
        IOException failed = null;
        for (Entry entry : entries) {
            try { entry.data.close(); }
            catch (IOException e) { if (failed == null) failed = e; else failed.addSuppressed(e); }
        }
        if (failed != null) throw failed;
    }
}
