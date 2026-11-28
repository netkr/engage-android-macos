package dev.teton.somniel.extract;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/** Reads one container's packaged content metadata after tickets from every source are available. */
final class NspCatalog {
    static final long BASE_ID = 0x0100A6301214E000L;
    static final long PATCH_ID = BASE_ID + 0x800;
    static final long DLC_ID = BASE_ID + 0x1000;
    static final long UNKNOWN_VERSION = -1, BASE_VERSION = 0;
    static final long HOST_VERSION = 327680; // Engage 2.0.0 CNMT version
    private final String label;
    private final GameContainer container;
    private final Keys keys;
    private final Nca.TitleKeys tickets;
    private final Map<String,GameContainer.Entry> archives = new LinkedHashMap<>();

    final class Content {
        final String hash, id;
        final Source raw;
        final Nca nca;
        final long size;
        final boolean compressed;
        final byte[] scanMediaBlock, cardMediaBlock;

        Content(GameContainer.Entry entry, Source raw, Nca nca, String hash, String id, byte[] scanMediaBlock, byte[] cardMediaBlock) {
            this.scanMediaBlock = scanMediaBlock;
            this.cardMediaBlock = cardMediaBlock;
            this.hash = hash;
            this.id = id;
            this.raw = raw;
            this.nca = nca;
            this.size = entry.size;
            this.compressed = entry.compressed;
        }

        Nca openVerified(Source source) throws IOException {
            Nca checked = new Nca(source,keys,tickets);
            if (!Arrays.equals(checked.hdr,nca.hdr))
                throw new ExtractException("游戏来源在扫描后发生变化，请重新扫描。");
            return checked;
        }
    }

    NspCatalog(String label, GameContainer container, Keys keys, Nca.TitleKeys tickets) {
        this.label = label;
        this.container = container;
        this.keys = keys;
        this.tickets = tickets;
    }

    List<ImportSelection.Candidate> read() throws IOException {
        List<ImportSelection.Candidate> candidates = new ArrayList<>();
        for (GameContainer.Entry entry : container.entries()) {
            String name = entry.name.toLowerCase(Locale.ROOT);
            if (name.endsWith(".nca") && archives.put(name,entry) != null)
                throw new ExtractException("包中有重复的内容文件名。");
        }
        for (GameContainer.Entry entry : archives.values()) {
            Source data = container.open(entry);
            if (!Nca.isGameMeta(data,keys)) continue;
            Nca meta = new Nca(data,keys,tickets);
            for (Nca.Section section : meta.sections) {
                if (section == null || section.fsType != 1) continue;
                Pfs0 files = partition(meta,section);
                for (Pfs0.Entry file : files.entries) {
                    if (!file.name.toLowerCase(Locale.ROOT).endsWith(".cnmt")) continue;
                    ImportSelection.Candidate candidate = parse(files.open(file),meta.programId);
                    if (candidate != null) candidates.add(candidate);
                }
            }
        }
        return candidates;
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

    private ImportSelection.Candidate parse(Source file, long metaId) throws IOException {
        byte[] header = new byte[32];
        file.readFully(0,header,0,header.length);
        ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        long id = h.getLong(0), version = Integer.toUnsignedLong(h.getInt(8));
        int type = header[12] & 255;
        boolean base = type == 0x80 && id == BASE_ID, patch = type == 0x81 && id == PATCH_ID;
        int index = type == 0x82 && (id == DLC_ID+1 || id == DLC_ID+2) ? (int)(id-DLC_ID) : 0;
        if (!base && !patch && index == 0) return null;
        if (id != metaId) throw new ExtractException("清单与所在内容的游戏标识不符。");
        int ext = Short.toUnsignedInt(h.getShort(14)), count = Short.toUnsignedInt(h.getShort(16));
        if (ext < (index != 0 ? 12 : 8) || count == 0 || 32L+ext+56L*count > file.size())
            throw new ExtractException("游戏内容清单损坏。");
        byte[] relation = new byte[Math.min(ext,12)];
        file.readFully(32,relation,0,relation.length);
        ByteBuffer r = ByteBuffer.wrap(relation).order(ByteOrder.LITTLE_ENDIAN);
        long owner = r.getLong(0);
        if (base ? owner != 0 && owner != PATCH_ID : owner != BASE_ID)
            throw new ExtractException("游戏与附加内容的归属不匹配。");
        long required = index == 0 ? 0 : Integer.toUnsignedLong(r.getInt(8));
        List<Content> contents = new ArrayList<>();
        byte[] record = new byte[56];
        for (int i = 0; i < count; i++) {
            file.readFully(32L+ext+56L*i,record,0,record.length);
            if (index == 0 ? record[54] != 1 || record[55] != 0 : record[54] != 2) continue;
            String contentId = Keys.hex(record,32,16);
            long size = 0;
            for (int b = 0; b < 5; b++) size |= (record[48+b] & 255L) << (8*b);
            GameContainer.Entry entry = archives.get(contentId+".nca");
            if (entry == null || size != entry.size) throw new ExtractException("清单指定的内容缺失或大小不符。");
            Source raw = container.open(entry);
            Nca nca = new Nca(raw,keys,tickets);
            if (index != 0 ? (nca.contentType != 4 && nca.contentType != 5) || nca.programId != id
                    : nca.contentType != Nca.TYPE_PROGRAM || (nca.programId != BASE_ID && !(patch && nca.programId == PATCH_ID)))
                throw new ExtractException("数据的类型或游戏标识与清单不符。");
            byte[] scanMediaBlock = null, cardMediaBlock = null;
            if (base && !entry.compressed && !nca.hasRights && nca.hdr[0x204] == 0) {
                // Some card-to-NSP conversions change only distributionType from game card (1) to download (0).
                // Reconstruct that one encrypted block in memory so the original CNMT can prove equivalence.
                byte[] block = Arrays.copyOfRange(nca.hdr,0x200,0x210);
                byte[] key = keys.need("header_key");
                scanMediaBlock = Crypto.xtsEncryptFirstBlock(key,1,block);
                block[4] = 1;
                cardMediaBlock = Crypto.xtsEncryptFirstBlock(key,1,block);
            }
            contents.add(new Content(entry,raw,nca,Keys.hex(record,0,32),contentId,scanMediaBlock,cardMediaBlock));
        }
        if (contents.isEmpty() || (index == 0 && contents.size() != 1))
            throw new ExtractException("清单中的主程序或 DLC 数据无效。");
        long programVersion = UNKNOWN_VERSION;
        if (index == 0) {
            Content program = contents.get(0);
            // A streaming NCZ's main can be at the end. Preview its CNMT, then verify the main ID during import.
            boolean hasRom = Extractor.hasRomLayout(program.nca,patch);
            if (base && !hasRom) throw new ExtractException("游戏本体缺少完整的 RomFS 数据。");
            if (hasRom && (!patch || version >= HOST_VERSION)) {
                if (program.compressed) {
                    if (version == HOST_VERSION || (base && version == BASE_VERSION)) programVersion = version;
                } else {
                    programVersion = Extractor.programVersion(program.nca);
                    if (programVersion == BASE_VERSION && (!base || version != BASE_VERSION))
                        programVersion = UNKNOWN_VERSION;
                }
            }
        }
        return new ImportSelection.Candidate(label,id,version,index,required,contents,programVersion);
    }
}
