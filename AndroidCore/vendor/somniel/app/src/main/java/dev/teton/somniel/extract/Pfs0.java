package dev.teton.somniel.extract;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A PFS0 container (an NSP, or an exefs): names and the byte ranges of the files in it. */
final class Pfs0 {
    static final class Entry {
        final String name;
        final long offset, size; // relative to the start of the PFS0 source

        Entry(String name, long offset, long size) {
            this.name = name;
            this.offset = offset;
            this.size = size;
        }
    }

    final List<Entry> entries = new ArrayList<>();
    final Source src;
    private final Map<String, Entry> byName = new HashMap<>();

    Pfs0(Source src) throws IOException {
        this(src, false);
    }

    /** HFS0 shares the PFS0 directory layout with an extended, 64-byte entry. */
    Pfs0(Source src, boolean hashed) throws IOException {
        this.src = src;
        int record = hashed ? 64 : 24;
        byte[] h = new byte[16];
        src.readFully(0, h, 0, 16);
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != (hashed ? 0x30534648 : 0x30534650)) throw new ExtractException("所选文件不是标准 NSP（PFS0），请选择原始 NSP 文件。");
        int count = b.getInt(4), strSize = b.getInt(8);
        if (count < 1 || count > 100000 || strSize < 0 || strSize > (16 << 20)) throw new ExtractException("PFS0 文件头损坏。");
        long limit = src.size();
        int tableSize = count * record + strSize;
        if (limit < 16L + tableSize) throw new ExtractException("PFS0 文件目录不完整。");
        byte[] tbl = new byte[tableSize];
        src.readFully(16, tbl, 0, tbl.length);
        ByteBuffer t = ByteBuffer.wrap(tbl).order(ByteOrder.LITTLE_ENDIAN);
        long dataStart = 16L + tbl.length;
        for (int i = 0; i < count; i++) {
            long off = t.getLong(i * record), size = t.getLong(i * record + 8);
            int nameOff = t.getInt(i * record + 16);
            if (off < 0 || size < 0 || off > limit - dataStart || size > limit - dataStart - off
                    || nameOff < 0 || nameOff >= strSize)
                throw new ExtractException("PFS0 文件范围无效。");
            int end = count * record + nameOff;
            int e = end;
            while (e < tbl.length && tbl[e] != 0 && e - end <= 255) e++;
            if (e == end || e == tbl.length || e - end > 255) throw new ExtractException("PFS0 文件名无效。");
            String name = new String(tbl, end, e - end, StandardCharsets.ISO_8859_1);
            if (name.equals(".") || name.equals("..") || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                    || name.indexOf(':') >= 0) throw new ExtractException("PFS0 含有无效的文件路径。");
            Entry entry = new Entry(name, dataStart + off, size);
            if (byName.put(name, entry) != null) throw new ExtractException("PFS0 文件名重复。");
            entries.add(entry);
        }
    }

    Source open(Entry e) { return new Source.Slice(src, e.offset, e.size); }
    Entry named(String name) { return byName.get(name); }
}
