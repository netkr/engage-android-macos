package dev.teton.somniel.extract;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Select the game's program by its packaged content metadata, independently of NSP entry order or tickets. */
final class NspCatalog {
    static final long BASE_ID = 0x0100A6301214E000L;
    static final long PATCH_ID = 0x0100A6301214E800L;
    private final Pfs0 nsp;
    private final Keys keys;
    private final Nca.TitleKeys titleKeys;
    private final Map<String, Pfs0.Entry> archives = new HashMap<>();
    private Record base, patch;

    private static final class Record {
        final long version, size;
        final String id;
        Record(long version, long size, String id) { this.version = version; this.size = size; this.id = id; }
    }

    NspCatalog(Pfs0 nsp, Keys keys, Nca.TitleKeys titleKeys) throws IOException {
        this.nsp = nsp;
        this.keys = keys;
        this.titleKeys = titleKeys;
        for (Pfs0.Entry entry : nsp.entries) {
            String name = entry.name.toLowerCase(Locale.ROOT);
            if (!name.endsWith(".nca")) continue;
            if (archives.put(name, entry) != null) throw new ExtractException("NSP 中有重复的内容文件名。");
        }
        for (Pfs0.Entry file : archives.values()) {
            Source data = nsp.open(file);
            if (!Nca.isGameMeta(data, keys)) continue;
            Nca meta = new Nca(data, keys, titleKeys);
            for (Nca.Section section : meta.sections) {
                if (section == null || section.fsType != 1) continue;
                Pfs0 files = partition(meta, section);
                for (Pfs0.Entry entry : files.entries)
                    if (entry.name.toLowerCase(Locale.ROOT).endsWith(".cnmt")) parse(files.open(entry));
            }
        }
    }

    static Source slice(Source src, long offset, long length) throws IOException {
        if (offset < 0 || length < 0 || offset > src.size() - length)
            throw new ExtractException("游戏内容中的分区超出文件范围。");
        return new Source.Slice(src, offset, length);
    }

    static Pfs0 partition(Nca content, Nca.Section section) throws IOException {
        long[] range = Nca.pfs0Data(section);
        return new Pfs0(slice(content.open(section), range[0], range[1]));
    }

    private void parse(Source file) throws IOException {
        byte[] header = new byte[0x20];
        file.readFully(0, header, 0, header.length);
        ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        long id = h.getLong(0);
        boolean isPatch = (header[12] & 255) == 0x81 && id == PATCH_ID;
        if (!isPatch && ((header[12] & 255) != 0x80 || id != BASE_ID)) return;
        int ext = h.getShort(14) & 0xffff, count = h.getShort(16) & 0xffff;
        long version = h.getInt(8) & 0xffffffffL;
        if (ext < 8 || count < 1 || 0x20L + ext + 0x38L * count > file.size())
            throw new ExtractException("游戏内容清单损坏。");
        byte[] relation = new byte[8];
        file.readFully(0x20, relation, 0, 8);
        long relatedId = ByteBuffer.wrap(relation).order(ByteOrder.LITTLE_ENDIAN).getLong();
        if ((isPatch && relatedId != BASE_ID) || (!isPatch && relatedId != 0 && relatedId != PATCH_ID))
            throw new ExtractException("游戏与更新的内容清单不匹配。");
        byte[] entries = new byte[count * 0x38];
        file.readFully(0x20 + ext, entries, 0, entries.length);
        Record program = null;
        for (int p = 0; p < entries.length; p += 0x38) {
            if (entries[p + 0x36] != 1 || entries[p + 0x37] != 0) continue;
            if (program != null) throw new ExtractException("游戏清单有多个主程序。");
            long size = 0;
            // The size occupies five bytes. The sixth is ContentAttributes.
            for (int j = 0; j < 5; j++) size |= ((long) entries[p + 0x30 + j] & 255) << (8 * j);
            program = new Record(version, size, Keys.hex(entries, p + 0x20, 16));
        }
        if (program == null) throw new ExtractException("游戏内容清单缺少主程序。");
        Record previous = isPatch ? patch : base;
        if (previous != null && previous.version == version && !previous.id.equals(program.id))
            throw new ExtractException("NSP 中同一版本的主程序清单有冲突。");
        if (previous == null || previous.version < version) {
            if (isPatch) patch = program;
            else base = program;
        }
    }

    Nca base() throws IOException { return open(base, false); }
    Nca patch() throws IOException { return open(patch, true); }

    private Nca open(Record rec, boolean isPatch) throws IOException {
        if (rec == null) return null;
        Pfs0.Entry entry = archives.get(rec.id + ".nca");
        if (entry == null || rec.size != entry.size) throw new ExtractException("NSP 缺少清单指定的主程序或其大小不符。");
        Nca n = new Nca(nsp.open(entry), keys, titleKeys);
        if (n.contentType != Nca.TYPE_PROGRAM || (n.programId != BASE_ID && !(isPatch && n.programId == PATCH_ID)))
            throw new ExtractException("主程序与《火焰纹章 Engage》的内容清单不符。");
        return n;
    }
}
