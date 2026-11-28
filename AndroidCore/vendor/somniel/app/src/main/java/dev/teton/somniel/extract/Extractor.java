package dev.teton.somniel.extract;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.security.MessageDigest;

/** Extracts the player's own compatible Engage NSP into a fresh game directory. */
public final class Extractor {
    public interface Progress {
        void update(String stage, long done, long total);
        boolean cancelled();
    }

    /** An original base game is present, but lacks the executable supported by this host. */
    public static final class NeedUpdateException extends ExtractException {
        public NeedUpdateException() {
            super("未识别此本体的主程序版本，请补选自己的 2.0.0 更新文件。");
        }
    }

    private static final String[] MODULES = {"main", "main.npdm", "rtld", "sdk", "subsdk0"};
    private static final byte[] MAIN_200 = Keys.fromHex("8c08b9719e085f91847b5e0f935d948800000000000000000000000000000000");
    private static final byte[] MAIN_100 = Keys.fromHex("e7e1382d5eb931b0d4bda894b707ac9200000000000000000000000000000000");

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
            try (DirectoryStream<Path> files = Files.newDirectoryStream(stage,"dlc-*.romfs")) {
                for (Path part : files) Files.move(part,out.toPath().resolve(part.getFileName()),
                        StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(stage.resolve("engage-dlc.txt"),out.toPath().resolve("engage-dlc.txt"),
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
        Map<String,Source> inputs = new LinkedHashMap<>();
        inputs.put("本体",base);
        if (optionalUpdate != null) inputs.put("更新",optionalUpdate);
        try (ImportSelection.Scan scan = scan(inputs,keyFiles,out.getParentFile(),p)) {
            if (optionalUpdate != null) {
                // The legacy dialog assigns the first file to the base and the second to the patch.
                scan.candidates.removeIf(item -> (item.source.equals("更新") && item.titleId == NspCatalog.BASE_ID)
                        || (item.source.equals("本体") && item.titleId == NspCatalog.PATCH_ID));
            }
            ImportSelection selected = scan.resolve(Collections.emptyMap());
            if (optionalUpdate != null && selected.update == null && !selected.baseIncludesSelectedUpdate && selected.conflicts.isEmpty())
                throw new ExtractException("所选的更新文件没有兼容的 Engage 2.0.0 更新内容。");
            if (selected.base != null && selected.update == null && selected.base.programVersion == NspCatalog.UNKNOWN_VERSION
                    && selected.conflicts.isEmpty() && optionalUpdate == null) throw new NeedUpdateException();
            runSelected(selected,out,p);
        }
    }

    public static ImportSelection.Scan scan(Map<String,Source> sources, InputStream[] keyFiles, File scratch, Progress p)
            throws IOException {
        checkCancelled(p);
        Keys keys = new Keys();
        for (InputStream stream : keyFiles) keys.load(stream);
        Map<String,byte[]> tickets = new HashMap<>();
        ImportSelection.Scan scan = new ImportSelection.Scan();
        Map<String,GameContainer> packages = new LinkedHashMap<>();
        String label = "";
        try {
            for (Map.Entry<String,Source> entry : sources.entrySet()) {
                label = entry.getKey();
                p.update("正在扫描 " + label,packages.size(),sources.size());
                GameContainer container = GameContainer.open(entry.getValue(),scratch,p::cancelled);
                scan.containers.add(container);
                packages.put(label,container);
                readTickets(container,tickets);
            }
            Nca.TitleKeys tk = id -> tickets.containsKey(id) ? tickets.get(id) : keys.find(id);
            for (Map.Entry<String,GameContainer> entry : packages.entrySet()) {
                label = entry.getKey();
                checkCancelled(p);
                List<ImportSelection.Candidate> items = new NspCatalog(label,entry.getValue(),keys,tk).read();
                if (items.isEmpty()) scan.skipped.add(label + "：没有匹配的 Engage 游戏内容");
                scan.candidates.addAll(items);
            }
            return scan;
        } catch (IOException | RuntimeException ex) {
            try { scan.close(); } catch (IOException cleanup) { ex.addSuppressed(cleanup); }
            if (ex instanceof InterruptedIOException) throw ex;
            throw new ExtractException(label + "：" + ex.getMessage(),ex);
        }
    }

    private static Pfs0 programFiles(Nca program) throws IOException {
        Nca.Section ex = program.sections[0];
        if (ex == null || ex.fsType != 1) throw new ExtractException("游戏文件缺少可独立核对版本的主程序。");
        return NspCatalog.partition(program,ex);
    }

    static long programVersion(Nca program) throws IOException {
        return programVersion(programFiles(program));
    }

    private static long programVersion(Pfs0 modules) throws IOException {
        byte[] header = new byte[0x100];
        long version = NspCatalog.UNKNOWN_VERSION;
        for (String name : MODULES) {
            Pfs0.Entry entry = modules.named(name);
            int need = name.equals("main.npdm") ? 0x80 : header.length;
            if (entry == null || entry.size < need || entry.size > (512L << 20))
                throw new ExtractException("游戏程序文件缺失或大小无效：" + name);
            modules.open(entry).readFully(0, header, 0, need);
            String magic = name.equals("main.npdm") ? "META" : "NSO0";
            for (int i = 0; i < 4; i++)
                if (header[i] != magic.charAt(i)) throw new ExtractException("游戏程序文件格式无效：" + name);
            if (name.equals("main")) {
                byte[] id = Arrays.copyOfRange(header, 0x40, 0x60);
                if (Arrays.equals(id, MAIN_100)) version = NspCatalog.BASE_VERSION;
                else if (Arrays.equals(id, MAIN_200)) version = NspCatalog.HOST_VERSION;
            }
        }
        return version;
    }

    /** Verifies and extracts into the caller's empty staging directory. */
    public static void runSelected(ImportSelection selection, File out, Progress p) throws IOException {
        if (selection.problem != null) throw new ExtractException(selection.problem);
        String[] present = out.list();
        if (present == null || present.length != 0) throw new ExtractException("导入需要空的临时目录。");
        checkCancelled(p);
        NspCatalog.Content baseContent = selection.base.contents.get(0);
        NspCatalog.Content updateContent = selection.update == null ? null : selection.update.contents.get(0);
        Nca preview = updateContent == null ? baseContent.nca : updateContent.nca;
        Nca.Section ex = preview.sections[0], romInfo = romSection(preview);
        if (ex == null || romInfo == null) throw new ExtractException("缺少游戏主程序或资源。");
        long romBytes = Nca.ivfcData(romInfo)[1];
        if (romBytes < 0x50 || romBytes > (64L << 30)) throw new ExtractException("RomFS 数据大小无效。");
        long need = selection.remainingScratchBytes() + romBytes + (ex.end - ex.start) + (512L << 20);
        for (ImportSelection.Candidate addon : selection.dlc)
            for (NspCatalog.Content content : addon.contents) need += content.size;
        if (out.getUsableSpace() < need)
            throw new ExtractException(String.format(Locale.ROOT,"手机空间不足，导入至少需要 %.1f GB 可用空间。",need/1e9));
        byte[] buffer = new byte[VerifiedSource.BLOCK_SIZE];
        Nca update = updateContent == null ? null : verifyContent(updateContent,"更新",buffer,p);
        Nca target = update == null ? verifyContent(baseContent,"本体",buffer,p) : update;
        p.update("正在验证主程序与资源",0,0);
        Pfs0 modules = programFiles(target);
        if (programVersion(modules) != selection.targetVersion) {
            if (update == null) throw new NeedUpdateException();
            throw new ExtractException("更新的主程序与 Engage 2.0.0 不匹配，请重新选择更新文件。");
        }
        Nca game = update == null ? target : verifyContent(baseContent,"本体",buffer,p);
        if (update != null && selection.base.contents.get(0).compressed && selection.base.programVersion == NspCatalog.BASE_VERSION
                && programVersion(game) != NspCatalog.BASE_VERSION)
            throw new ExtractException("压缩本体的主程序与原版 1.0.0 不匹配，无法用作差分更新的基础。");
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
        long done = 0;
        for (String name : MODULES) {
            Pfs0.Entry entry = modules.named(name);
            copy(modules.open(entry), new File(exefs, name), buffer, done, total, p);
            done += entry.size;
        }
        copy(image, new File(out, "romfs.bin"), buffer, done, total, p);
        checkCancelled(p);
        StringBuilder manifest = new StringBuilder("engage-dlc-v1\n");
        for (ImportSelection.Candidate addon : selection.dlc) {
            p.update("正在校验 DLC " + addon.dlcIndex,0,0);
            int part = 0;
            boolean marker = false;
            for (NspCatalog.Content content : addon.contents) {
                Nca checked = verifyContent(content,"DLC " + addon.dlcIndex,buffer,p);
                Nca.Section data = romSection(checked);
                if (data == null) throw new ExtractException("DLC 缺少 RomFS 资源。");
                long[] bounds = Nca.ivfcData(data);
                Source dlcImage = NspCatalog.slice(checked.open(data),bounds[0],bounds[1]);
                marker |= hasDlcMarker(dlcImage,addon.dlcIndex);
                File path = new File(out,"dlc-" + addon.dlcIndex + "-" + (++part) + ".romfs");
                copy(dlcImage,path,buffer,0,dlcImage.size(),p);
            }
            if (!marker) throw new ExtractException("DLC " + addon.dlcIndex + " 缺少对应的游戏标记文件。");
            manifest.append(addon.dlcIndex).append('\n');
        }
        checkCancelled(p);
        Files.write(new File(out,"engage-dlc.txt").toPath(),
                manifest.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),StandardOpenOption.CREATE_NEW);
        p.update("导入完成", total, total);
    }

    /** Engage reads availability for the empty e0 and h0 files in the two add-on RomFS roots. */
    private static boolean hasDlcMarker(Source image, int index) throws IOException {
        byte[] header = new byte[80];
        image.readFully(0,header,0,header.length);
        ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        if (h.getLong(0) != header.length) throw new ExtractException("DLC 的 RomFS 文件头无效。");
        Source files = NspCatalog.slice(image,h.getLong(56),h.getLong(64));
        byte[] entry = new byte[32], name = new byte[2];
        ByteBuffer info = ByteBuffer.wrap(entry).order(ByteOrder.LITTLE_ENDIAN);
        for (long pos = 0; pos < files.size();) {
            files.readFully(pos,entry,0,entry.length);
            long nameLength = Integer.toUnsignedLong(info.getInt(28));
            long length = entry.length + ((nameLength + 3) & ~3L);
            if (length > files.size()-pos) throw new ExtractException("DLC 的 RomFS 文件表损坏。");
            if (nameLength == name.length && info.getInt(0) == 0 && info.getLong(16) == 0) {
                files.readFully(pos+entry.length,name,0,name.length);
                if (name[0] == (index == 1 ? 'e' : 'h') && name[1] == '0') return true;
            }
            pos += length;
        }
        return false;
    }

    private static Nca verifyContent(NspCatalog.Content content, String label, byte[] buffer, Progress p)
            throws IOException {
        String stage = (content.compressed ? "正在解压并校验" : "正在校验") + label;
        byte[] expected = Keys.fromHex(content.hash);
        p.update(stage,0,content.size);
        if (content.raw instanceof NczSource) {
            NczSource ncz = (NczSource)content.raw;
            byte[] digest = ncz.digest(p::cancelled,done -> p.update(stage,done,content.size));
            if (!Arrays.equals(digest,expected)) throw new ExtractException(label + " 的 SHA-256 与清单不符。");
            return content.openVerified(ncz);
        }

        MessageDigest direct = VerifiedSource.sha256(), block = VerifiedSource.sha256();
        MessageDigest card = content.cardMediaBlock == null ? null : VerifiedSource.sha256();
        byte[][] hashes = new byte[(int)((content.size + buffer.length - 1) / buffer.length)][];
        for (long pos = 0; pos < content.size;) {
            checkCancelled(p);
            int length = (int)Math.min(content.size-pos,buffer.length);
            content.raw.readFully(pos,buffer,0,length);
            direct.update(buffer,0,length);
            block.update(buffer,0,length);
            hashes[(int)(pos / buffer.length)] = block.digest();
            if (card != null && pos == 0 && !Arrays.equals(Arrays.copyOfRange(buffer,0x200,0x210),content.scanMediaBlock))
                card = null; // An in-place edit since preview cannot qualify for the one-field conversion.
            if (card != null && pos == 0) {
                card.update(buffer,0,0x200);
                card.update(content.cardMediaBlock);
                card.update(buffer,0x210,length-0x210);
            } else if (card != null) {
                card.update(buffer,0,length);
            }
            pos += length;
            p.update(stage,pos,content.size);
        }
        if (!Arrays.equals(direct.digest(),expected) && (card == null || !Arrays.equals(card.digest(),expected)))
            throw new ExtractException(label + " 的 SHA-256 与清单不符。");
        return content.openVerified(new VerifiedSource(content.raw,content.size,hashes));
    }

    static boolean hasRomLayout(Nca nca, boolean allowDelta) {
        Nca.Section rom = romSection(nca);
        if (rom == null || (rom.encType != 1 && rom.encType != 3 && !(allowDelta && rom.encType == 4))) return false;
        try {
            long[] range = Nca.ivfcData(rom);
            return range[0] >= 0 && range[1] >= 0x50 && range[1] <= (64L << 30)
                    && (rom.encType == 4 || range[0] <= rom.end - rom.start - range[1]);
        } catch (ExtractException invalid) { return false; }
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
    private static void readTickets(GameContainer nsp, Map<String, byte[]> out) throws IOException {
        for (GameContainer.Entry e : nsp.entries()) {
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
            byte[] previous = out.put(Keys.hex(t, body + 0x160, 16), key);
            if (previous != null && !Arrays.equals(previous,key)) throw new ExtractException("所选文件包含冲突的票据。");
        }
    }

}
