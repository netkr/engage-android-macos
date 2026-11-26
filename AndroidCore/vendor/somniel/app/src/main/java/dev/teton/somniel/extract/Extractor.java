package dev.teton.somniel.extract;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Extracts the player's own compatible Engage NSP into a fresh game directory. */
public final class Extractor {
    public interface Progress {
        void update(String stage, long done, long total);
        boolean cancelled();
    }

    /** An original base game is present, but lacks the executable supported by this host. */
    public static final class NeedUpdateException extends ExtractException {
        public NeedUpdateException() {
            super("这个 NSP 的本体主程序与此移植版支持的 2.0.0 不匹配。请重新选择包含 2.0.0 游戏内容的完整 Engage NSP。");
        }
    }

    private static final String[] MODULES = {"main", "main.npdm", "rtld", "sdk", "subsdk0"};
    private static final byte[] MAIN_BUILD = Keys.fromHex("8c08b9719e085f91847b5e0f935d948800000000000000000000000000000000");

    private Extractor() {}

    // Legacy three-file setup writes into an existing home that can also hold settings and saves.
    public static synchronized void run(Source base, Source update, InputStream[] keys, File out, Progress p) throws IOException {
        if (!out.isDirectory() && !out.mkdirs()) throw new ExtractException("无法访问应用存储。");
        Path stage = out.toPath().resolve(".nsp-install.part");
        if (Files.exists(stage, LinkOption.NOFOLLOW_LINKS)) removeTree(stage);
        Files.createDirectory(stage);
        try {
            runSingle(base, update, keys, stage.toFile(), p);
            Path exefs = out.toPath().resolve("exefs");
            if (Files.exists(exefs, LinkOption.NOFOLLOW_LINKS)) removeTree(exefs);
            Files.move(stage.resolve("exefs"), exefs, StandardCopyOption.ATOMIC_MOVE);
            Files.move(stage.resolve("romfs.bin"), out.toPath().resolve("romfs.bin"),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { removeTree(stage); }
    }

    private static void removeTree(Path path) throws IOException {
        Files.walkFileTree(path, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException err) throws IOException {
                if (err != null) throw err;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** optionalUpdate is used by the legacy installer only. Caller owns the streams and staging cleanup. */
    public static void runSingle(Source base, Source optionalUpdate, InputStream[] keyFiles, File out, Progress p) throws IOException {
        String[] present = out.list();
        if (present == null || present.length != 0) throw new ExtractException("导入需要空的临时目录。");
        checkCancelled(p);
        p.update("正在识别游戏与版本", 0, 0);
        Keys keys = new Keys();
        for (InputStream in : keyFiles) keys.load(in);
        Pfs0 input = new Pfs0(base);
        Pfs0 separate = optionalUpdate == null ? null : new Pfs0(optionalUpdate);
        Map<String,byte[]> tickets = new HashMap<>();
        readTickets(input, tickets);
        if (separate != null) readTickets(separate, tickets);
        Nca.TitleKeys tk = id -> tickets.containsKey(id) ? tickets.get(id) : keys.find(id);
        NspCatalog original = new NspCatalog(input, keys, tk);
        Nca game = original.base();
        if (game == null) {
            if (original.patch() != null) throw new ExtractException("这个文件只有更新。请选择包含游戏本体的完整 2.0.0 NSP。");
            throw new ExtractException("未找到《火焰纹章 Engage》游戏本体的内容清单。");
        }
        Nca update = (separate == null ? original : new NspCatalog(separate, keys, tk)).patch();
        if (separate != null && update == null) throw new ExtractException("所选的更新文件没有 Engage 更新内容。");
        Nca target = update == null ? game : update;
        Nca.Section ex = target.sections[0];
        if (ex == null || ex.fsType != 1) throw new ExtractException("游戏文件缺少可独立核对版本的主程序。");
        Pfs0 modules = NspCatalog.partition(target, ex);
        byte[] header = new byte[0x100];
        for (String name : MODULES) {
            Pfs0.Entry entry = modules.named(name);
            int need = name.equals("main.npdm") ? 0x80 : header.length;
            if (entry == null || entry.size < need || entry.size > (512L << 20))
                throw new ExtractException("游戏程序文件缺失或大小无效：" + name);
            modules.open(entry).readFully(0, header, 0, need);
            String magic = name.equals("main.npdm") ? "META" : "NSO0";
            for (int i = 0; i < 4; i++)
                if (header[i] != magic.charAt(i)) throw new ExtractException("游戏程序文件格式无效：" + name);
            if (name.equals("main") && !Arrays.equals(Arrays.copyOfRange(header, 0x40, 0x60), MAIN_BUILD)) {
                if (update == null) throw new NeedUpdateException();
                throw new ExtractException("此更新的主程序与 Engage 2.0.0 不匹配。请选择完整的 2.0.0 NSP。");
            }
        }
        Nca.Section baseRom = romSection(game), rom = romSection(target);
        if (baseRom == null || baseRom.encType == 4 || rom == null)
            throw new ExtractException("游戏文件缺少完整的本体 RomFS 数据。");
        Source section = rom.encType == 4 ? target.openPatch(rom, game.open(baseRom)) : target.open(rom);
        long[] range = Nca.ivfcData(rom);
        Source image = NspCatalog.slice(section, range[0], range[1]);
        long romSize = image.size();
        if (romSize < 0x50 || romSize > (64L << 30)) throw new ExtractException("RomFS 数据大小无效。");
        checkRomFs(image, romSize);
        long total = romSize;
        for (String name : MODULES) total += modules.named(name).size;
        if (out.getUsableSpace() < total + (512L << 20))
            throw new ExtractException(String.format(java.util.Locale.ROOT, "手机空间不足，导入至少需要 %.1f GB 可用空间。", (total + (512L << 20)) / 1e9));
        File exefs = new File(out, "exefs");
        if (!exefs.mkdir()) throw new ExtractException("无法创建临时游戏目录。");
        byte[] buffer = new byte[2 << 20];
        long done = 0;
        for (String name : MODULES) {
            Pfs0.Entry entry = modules.named(name);
            copy(modules.open(entry), new File(exefs, name), buffer, done, total, p);
            done += entry.size;
        }
        copy(image, new File(out, "romfs.bin"), buffer, done, total, p);
        checkCancelled(p);
        p.update("导入完成", total, total);
    }

    private static Nca.Section romSection(Nca n) {
        for (Nca.Section s : n.sections) if (s != null && s.fsType == 0) return s;
        return null;
    }

    private static void checkRomFs(Source image, long size) throws IOException {
        byte[] raw = new byte[80];
        image.readFully(0, raw, 0, raw.length);
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getLong() != raw.length) throw new ExtractException("游戏 RomFS 数据头损坏，或本体与更新不匹配。");
        long[] starts = new long[4], ends = new long[4];
        final int[] minimum = {4, 24, 4, 32};
        for (int i = 0; i < starts.length; i++) {
            long off = b.getLong(), length = b.getLong();
            if (off < raw.length || length < minimum[i] || off > size - length ||
                    ((i == 0 || i == 2) && length % 4 != 0)) throw new ExtractException("RomFS 目录范围无效。");
            starts[i] = off; ends[i] = off + length;
            for (int j = 0; j < i; j++)
                if (starts[i] < ends[j] && starts[j] < ends[i]) throw new ExtractException("RomFS 目录重叠。");
        }
        long data = b.getLong();
        if (data < raw.length || data >= size) throw new ExtractException("RomFS 文件数据范围无效。");
        for (int i = 0; i < starts.length; i++)
            if (data >= starts[i] && data < ends[i]) throw new ExtractException("RomFS 文件与目录重叠。");
    }

    private static void checkCancelled(Progress p) throws IOException {
        if (p.cancelled() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已取消导入。");
    }

    private static void copy(Source src, File file, byte[] buf, long done, long total, Progress p) throws IOException {
        long size = src.size();
        try (OutputStream out = Files.newOutputStream(file.toPath(), StandardOpenOption.CREATE_NEW)) {
            for (long pos = 0; pos < size;) {
                checkCancelled(p);
                int n = (int)Math.min(buf.length, size - pos);
                src.readFully(pos, buf, 0, n);
                out.write(buf, 0, n);
                pos += n;
                p.update("正在导入游戏数据", done + pos, total);
            }
        }
    }

    /** Common tickets: the (encrypted) title key by rights id. Personalized tickets cannot be used without the console's key. */
    private static void readTickets(Pfs0 nsp, Map<String, byte[]> out) throws IOException {
        for (Pfs0.Entry e : nsp.entries) {
            if (!e.name.toLowerCase(java.util.Locale.ROOT).endsWith(".tik") || e.size < 0x2C0 || e.size > 0x4000) continue;
            byte[] t = new byte[(int) e.size];
            nsp.open(e).readFully(0, t, 0, t.length);
            ByteBuffer b = ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN);
            int sig = b.getInt(0);
            if (sig < 0x10000 || sig > 0x10005) sig = Integer.reverseBytes(sig);
            int sigSize = (sig == 0x10000 || sig == 0x10003) ? 0x200 : (sig == 0x10001 || sig == 0x10004) ? 0x100
                    : (sig == 0x10002 || sig == 0x10005) ? 0x3C : -1;
            if (sigSize < 0) continue;
            int body = (4 + sigSize + 0x3F) & ~0x3F;
            if (body + 0x170 > t.length) continue;
            if ((t[body + 0x141] & 0xff) != 0) continue; // personalized (RSA-wrapped) key
            byte[] key = new byte[16];
            System.arraycopy(t, body + 0x40, key, 0, 16);
            out.put(Keys.hex(t, body + 0x160, 16), key);
        }
    }

}
