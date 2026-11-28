package dev.teton.somniel.extract;

import static dev.teton.somniel.extract.OriginalNspTest.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Real, randomly keyed NSP fixtures exercise catalog recognition as well as selection. */
public final class ImportSelectionTest {
    private static final Extractor.Progress PROGRESS = new Extractor.Progress() {
        public void update(String text, long done, long total) {}
        public boolean cancelled() { return false; }
    };
    private static Path temp;

    static Map<String,byte[]> addon(int index, int marker, int required) throws Exception {
        return addon(index,marker,required,index == 1 ? "e0" : "h0");
    }

    static Map<String,byte[]> addon(int index, int marker, int required, String markerName) throws Exception {
        long id = BASE + 0x1000 + index;
        byte[] rom = new byte[256];
        le(rom).putLong(80).putLong(80).putLong(4).putLong(84).putLong(24)
               .putLong(108).putLong(4).putLong(112).putLong(36).putLong(148);
        le(rom).putInt(112+28,2);
        System.arraycopy(ascii(markerName),0,rom,112+32,2);
        rom[255] = (byte)marker;
        byte[] data = nca(id,false,ascii("fixture"),rom);
        for(int i=0;i<6;i++) Crypto.xtsDecrypt(HEADER,i,data,i*512,512);
        data[0x205] = (byte)(index == 1 ? 4 : 5); // Data or PublicData in a CNMT Data record
        encryptHeader(data);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
        byte[] cnmt = new byte[32+16+56+32];
        ByteBuffer b = le(cnmt);
        b.putLong(id).putInt(0).put((byte)0x82);
        b.putShort(14,(short)16).putShort(16,(short)1).putLong(32,BASE).putInt(40,required);
        b.position(48); b.put(hash).put(hash,0,16).putInt(data.length);
        cnmt[48+54] = 2;
        Map<String,byte[]> contents = new LinkedHashMap<>();
        contents.put(Keys.hex(hash,0,16)+".nca",data);
        contents.put(String.format("%032x.cnmt.nca", 0xd000+marker),nca(id,true,pfs(Map.of("info.cnmt",cnmt)),null));
        return contents;
    }

    static Map<String,byte[]> version(Map<String,byte[]> packageFiles, int version) throws Exception {
        for (var entry : packageFiles.entrySet()) {
            if (!entry.getKey().endsWith(".cnmt.nca")) continue;
            byte[] archive = entry.getValue();
            Pfs0 fs = new Pfs0(new Source.Slice(bytes(archive),3072,archive.length-3072));
            le(archive).putInt(3072+(int)fs.entries.get(0).offset+8,version);
        }
        return packageFiles;
    }

    /** A card-to-NSP conversion writes distributionType 0 into the header but keeps the card CNMT. */
    static Map<String,byte[]> convertedBase() throws Exception {
        var files = title(BASE,false,false,67);
        var program = files.entrySet().iterator().next();
        byte[] download = program.getValue(), card = download.clone();
        for (int i=0;i<6;i++) Crypto.xtsDecrypt(HEADER,i,card,i*512,512);
        card[0x204] = 1;
        encryptHeader(card);
        byte[] expected = MessageDigest.getInstance("SHA-256").digest(card);
        files.remove(program.getKey());
        byte[] meta = files.values().iterator().next();
        Pfs0 fs = new Pfs0(new Source.Slice(bytes(meta),3072,meta.length-3072));
        int hashes = 3072+(int)fs.entries.get(0).offset+0x30;
        System.arraycopy(expected,0,meta,hashes,32);
        System.arraycopy(expected,0,meta,hashes+32,16);
        files.put(Keys.hex(expected,0,16)+".nca",download);
        return files;
    }

    static Map<String,byte[]> requireExternalTicket(Map<String,byte[]> packageFiles) throws Exception {
        byte[] program = packageFiles.values().iterator().next(), rights = new byte[16], ticket = new byte[704];
        Arrays.fill(rights,(byte)0x21);
        for (int i=0;i<6;i++) Crypto.xtsDecrypt(HEADER,i,program,i*512,512);
        System.arraycopy(rights,0,program,0x230,rights.length);
        encryptHeader(program);
        le(ticket).putInt(0,0x10004);
        System.arraycopy(rights,0,ticket,0x140+0x160,rights.length);
        return Map.of("rights.tik",ticket);
    }

    private static ImportSelection.Scan scan(Map<String,Map<String,byte[]>> packs) throws Exception {
        Map<String,Source> sources = new LinkedHashMap<>();
        packs.forEach((name,files)->sources.put(name,bytes(pfs(files))));
        return Extractor.scan(sources, new InputStream[]{new ByteArrayInputStream(ascii(fakeKeys()+"titlekek_00 = "+Keys.hex(AREA,0,16)+"\n"))},temp.toFile(),PROGRESS);
    }

    public static void main(String[] args) throws Exception {
        temp = Files.createDirectories(Path.of(args[0]));
        new java.security.SecureRandom().nextBytes(HEADER);
        new java.security.SecureRandom().nextBytes(AREA);
        var base = title(BASE,false,false,1);
        var update = title(PATCH,true,true,2);
        var a = addon(1,10,65536);
        var b = addon(2,20,65536);
        var originalV0 = title(BASE,false,ORIGINAL_ID,15,false);
        try (var scan = scan(Map.of("原版",originalV0,"旧更新",version(title(PATCH,true,false,70),65536)))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null && "1.0.0".equals(result.targetDisplayVersion) && result.update == null;
            assert result.skipped.stream().anyMatch(reason -> reason.contains("仅安装原版 1.0.0"));
            Path out = Files.createTempDirectory(temp,"fallback-");
            Extractor.runSelected(result,out.toFile(),PROGRESS);
            result(out,15);
        }
        for (boolean known : new boolean[]{true,false}) {
            var compressed = title(BASE,false,known ? ORIGINAL_ID : new byte[32],71,false,true);
            try (var scan = scan(Map.of("压缩本体",compressed))) {
                var result = scan.resolve(Map.of());
                assert result.problem == null && "1.0.0".equals(result.targetDisplayVersion);
                assert result.scratchBytes > 0;
                try (var files = Files.list(temp)) {
                    assert files.noneMatch(file -> file.getFileName().toString().startsWith("ncz-"));
                }
                Path out = Files.createTempDirectory(temp,"compressed-");
                if (known) {
                    Extractor.runSelected(result,out.toFile(),PROGRESS);
                    result(out,71);
                } else {
                    fails(Extractor.NeedUpdateException.class,()->Extractor.runSelected(result,out.toFile(),PROGRESS));
                }
            }
        }
        var compressedOriginal = title(BASE,false,ORIGINAL_ID,72,false,true);
        var delta200 = title(PATCH,true,true,73,true);
        try (var scan = scan(Map.of("压缩本体",compressedOriginal,"差分更新",delta200))) {
            var result = scan.resolve(Map.of());
            Path out = Files.createTempDirectory(temp,"compressed-update-");
            Extractor.runSelected(result,out.toFile(),PROGRESS);
            result(out,73);
        }
        var mislabelled = title(BASE,false,ID,74,false,true);
        try (var scan = scan(Map.of("压缩本体",mislabelled,"差分更新",delta200))) {
            var result = scan.resolve(Map.of());
            Path out = Files.createTempDirectory(temp,"compressed-wrong-base-");
            fails(ExtractException.class,()->Extractor.runSelected(result,out.toFile(),PROGRESS));
            assert !Files.exists(out.resolve("engage-dlc.txt"));
        }
        try (var scan = scan(Map.of("本体",originalV0,"扩展包一",a,"扩展包二",addon(2,25,0)))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null && "1.0.0".equals(result.targetDisplayVersion);
            assert result.update == null && result.dlc.isEmpty();
            assert result.skipped.stream().anyMatch(reason -> reason.contains("v65536"));
            assert result.skipped.stream().anyMatch(reason -> reason.contains("尚未验证"));
        }
        try (var scan = scan(Map.of("本体",originalV0,"更新",update,"扩展包",a))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null && "2.0.0".equals(result.targetDisplayVersion);
            assert result.update.source.equals("更新") && result.dlc.size() == 1;
        }
        try (var scan = scan(Map.of("未识别本体",base,"扩展包",addon(1,16,0)))) {
            var result = scan.resolve(Map.of());
            assert result.problem != null && result.targetDisplayVersion == null && result.dlc.isEmpty();
        }
        try (var scan = scan(Map.of("版本不符",version(title(BASE,false,ORIGINAL_ID,17,false),327680)))) {
            var result = scan.resolve(Map.of());
            assert result.problem != null && result.targetDisplayVersion == null;
        }
        var corruptOriginal = title(BASE,false,ORIGINAL_ID,18,false);
        byte[] payload = corruptOriginal.values().iterator().next();
        payload[payload.length-1] ^= 1;
        try (var scan = scan(Map.of("本体",corruptOriginal))) {
            var result = scan.resolve(Map.of());
            var stage = Files.createTempDirectory(temp,"damaged-original-");
            assert "1.0.0".equals(result.targetDisplayVersion);
            fails(ExtractException.class,()->Extractor.runSelected(result,stage.toFile(),PROGRESS));
            assert !Files.exists(stage.resolve("engage-dlc.txt"));
        }
        var bundle = new LinkedHashMap<>(base);
        bundle.putAll(update); bundle.putAll(a);
        try(var scan = scan(Map.of("bundle",bundle,"standalone",a,"other",title(BASE+0x4000,false,true,8),
                        "old",version(title(PATCH,true,false,9),65536),"old2",version(title(PATCH,true,false,7),131072),"second",b))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null : result.problem;
            assert result.update.source.equals("bundle");
            assert result.dlc.size() == 2 && result.skipped.size() >= 4;
            Path out = Files.createTempDirectory(temp,"all-");
            Extractor.runSelected(result,out.toFile(),PROGRESS);
            assert Files.readString(out.resolve("engage-dlc.txt")).equals("engage-dlc-v1\n1\n2\n");
        }
        try(var scan = scan(Map.of("onlyUpdate",update))) {
            assert scan.resolve(Map.of()).problem.contains("本体");
        }
        try(var scan = scan(Map.of("base",base,"secondBase",title(BASE,false,true,6),"first",a,"second",addon(1,11,65536),"update",update))) {
            var result = scan.resolve(Map.of());
            assert result.conflicts.size() >= 1 && result.problem != null;
            Map<String,String> choices = new HashMap<>();
            while (!result.conflicts.isEmpty()) {
                for(var conflict:result.conflicts.entrySet()) choices.put(conflict.getKey(),conflict.getValue().get(0).token);
                result = scan.resolve(choices);
            }
            assert result.problem == null && result.dlc.size() == 1;
        }
        try(var scan = scan(Map.of("base",base,"update",update,"future",addon(2,21,Integer.MAX_VALUE)))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null && result.dlc.isEmpty() && !result.skipped.isEmpty();
        }
        try(var scan = scan(Map.of("newBase",version(title(BASE,false,true,30),500000),
                                   "lowUpdate",version(title(PATCH,true,true,31),400000)))) {
            var result = scan.resolve(Map.of());
            assert result.base != null && result.update == null && result.problem == null && !result.skipped.isEmpty();
        }
        try(var scan = scan(Map.of("base",base,"u1",update,"u2",title(PATCH,true,true,32)))) {
            var result = scan.resolve(Map.of());
            assert result.conflicts.get("更新").size() == 2 && result.problem != null;
        }
        var noResources = title(PATCH,true,true,52);
        byte[] incomplete = noResources.values().iterator().next();
        for (int i=0;i<6;i++) Crypto.xtsDecrypt(HEADER,i,incomplete,i*512,512);
        le(incomplete).putLong(0x250,0);
        encryptHeader(incomplete);
        try (var scan = scan(Map.of("base",base,"valid",update,"missingRomFS",noResources))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null && result.update.source.equals("valid");
        }
        var converted = convertedBase();
        try(var scan = scan(Map.of("converted",converted,"update",update))) {
            var stage = Files.createTempDirectory(temp,"converted-");
            Extractor.runSelected(scan.resolve(Map.of()),stage.toFile(),PROGRESS);
            assert Files.isRegularFile(stage.resolve("romfs.bin"));
        }
        byte[] mutable = pfs(converted);
        Pfs0 packaged = new Pfs0(bytes(mutable));
        String archive = converted.keySet().stream().filter(name -> !name.endsWith(".cnmt.nca")).findFirst().orElseThrow();
        try (var scan = Extractor.scan(Map.of("base",bytes(mutable),"update",bytes(pfs(update))),
                new InputStream[]{new ByteArrayInputStream(ascii(fakeKeys()))},temp.toFile(),PROGRESS)) {
            var result = scan.resolve(Map.of());
            assert result.problem == null;
            mutable[(int)packaged.named(archive).offset + 0x20a] ^= 1;
            var stage = Files.createTempDirectory(temp,"changed-after-preview-");
            fails(IOException.class,()->Extractor.runSelected(result,stage.toFile(),PROGRESS));
        }
        for (var entry : converted.entrySet()) if (!entry.getKey().endsWith(".cnmt.nca")) {
            byte[] changed = entry.getValue();
            changed[changed.length-1] ^= 1;
        }
        try(var scan = scan(Map.of("converted",converted,"update",update))) {
            var stage = Files.createTempDirectory(temp,"bad-conversion-");
            fails(IOException.class,()->Extractor.runSelected(scan.resolve(Map.of()),stage.toFile(),PROGRESS));
        }
        var protectedBase = title(BASE,false,true,33);
        var tickets = requireExternalTicket(protectedBase);
        fails(IOException.class,()->{try(var unused = scan(Map.of("base",protectedBase))) {}});
        try(var scan = scan(Map.of("base",protectedBase,"separate",tickets))) {
            var result = scan.resolve(Map.of());
            assert result.problem == null && result.base.source.equals("base");
        }
        try(var scan = scan(Map.of("base",base,"update",update,"wrongMarker",addon(2,42,0,"e0")))) {
            var result = scan.resolve(Map.of());
            var out = Files.createTempDirectory(temp,"wrong-marker-");
            fails(IOException.class,()->Extractor.runSelected(result,out.toFile(),PROGRESS));
            assert !Files.exists(out.resolve("engage-dlc.txt"));
        }
        try(var scan = scan(Map.of("base",base,"update",update,"second",b))) {
            var out = Files.createTempDirectory(temp,"dlc2-");
            Extractor.runSelected(scan.resolve(Map.of()),out.toFile(),PROGRESS);
            assert Files.readString(out.resolve("engage-dlc.txt")).equals("engage-dlc-v1\n2\n");
            assert Files.isRegularFile(out.resolve("dlc-2-1.romfs"));
        }
        for (boolean corruptBase : new boolean[]{true,false}) {
            var original = title(BASE,false,false,62);
            var patch = title(PATCH,true,true,63);
            byte[] damaged = (corruptBase ? original : patch).values().iterator().next();
            damaged[damaged.length-1] ^= 1;
            try(var scan = scan(Map.of("base",original,"patch",patch))) {
                var result = scan.resolve(Map.of());
                assert result.problem == null;
                var out = Files.createTempDirectory(temp,"damaged-game-");
                fails(IOException.class,()->Extractor.runSelected(result,out.toFile(),PROGRESS));
                assert !Files.exists(out.resolve("engage-dlc.txt"));
            }
        }
        try (var scan = scan(Map.of("base",base,"update",update))) {
            var out = Files.createTempDirectory(temp,"cancel-hash-");
            var stop = new Extractor.Progress() {
                boolean cancel;
                public void update(String stage,long done,long total) {
                    if (stage.equals("正在校验本体") && total > 0) cancel = true;
                }
                public boolean cancelled() { return cancel; }
            };
            fails(InterruptedIOException.class,()->Extractor.runSelected(scan.resolve(Map.of()),out.toFile(),stop));
            assert !Files.exists(out.resolve("engage-dlc.txt"));
        }
        var broken = addon(2,22,0);
        broken.values().iterator().next()[4000] ^= 1;
        try(var scan = scan(Map.of("base",base,"update",update,"damaged",broken))) {
            var result = scan.resolve(Map.of());
            var stage = Files.createTempDirectory(temp,"corrupt-");
            fails(IOException.class,()->Extractor.runSelected(result,stage.toFile(),PROGRESS));
            assert !Files.exists(stage.resolve("engage-dlc.txt"));
        }
        System.out.println("PASS import selection and verified DLC manifest");
    }
}
