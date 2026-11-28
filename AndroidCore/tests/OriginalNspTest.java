package dev.teton.somniel.extract;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Offline integration fixture. Every encryption key is randomly generated for this process. */
public final class OriginalNspTest {
    static final long BASE = 0x0100A6301214E000L, PATCH = BASE + 0x800;
    static final byte[] HEADER = new byte[32], AREA = new byte[16];
    static final String[] NAMES = {"main","main.npdm","rtld","sdk","subsdk0"};
    static final byte[] ID = { (byte)0x8c,8,(byte)0xb9,0x71,(byte)0x9e,8,0x5f,(byte)0x91,
            (byte)0x84,0x7b,0x5e,15,(byte)0x93,0x5d,(byte)0x94,(byte)0x88 };
    static final byte[] ORIGINAL_ID = Keys.fromHex("e7e1382d5eb931b0d4bda894b707ac9200000000000000000000000000000000");
    static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    static byte[] pfs(Map<String,byte[]> files) {
        int names = files.keySet().stream().mapToInt(s -> s.length()+1).sum();
        int start = 16+24*files.size()+names, n=0, i=0, off=0;
        byte[] out = new byte[start+files.values().stream().mapToInt(a->a.length).sum()];
        ByteBuffer b = le(out);
        b.put(ascii("PFS0")).putInt(files.size()).putInt(names);
        for (Map.Entry<String,byte[]> e:files.entrySet()) {
            int ent=16+24*i++;
            b.putLong(ent,off).putLong(ent+8,e.getValue().length).putInt(ent+16,n);
            System.arraycopy(ascii(e.getKey()),0,out,16+24*files.size()+n,e.getKey().length());
            n+=e.getKey().length()+1;
            System.arraycopy(e.getValue(),0,out,start+off,e.getValue().length); off+=e.getValue().length;
        }
        return out;
    }
    static void encryptHeader(byte[] raw) throws Exception {
        Cipher a=Cipher.getInstance("AES/ECB/NoPadding"), t=Cipher.getInstance("AES/ECB/NoPadding");
        a.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(Arrays.copyOfRange(HEADER,0,16),"AES"));
        t.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(Arrays.copyOfRange(HEADER,16,32),"AES"));
        for(int sector=0;sector<6;sector++) {
            byte[] seed=new byte[16]; seed[15]=(byte)sector;
            byte[] tweak=t.doFinal(seed);
            for(int off=sector*512;off<(sector+1)*512;off+=16) {
                byte[] block=new byte[16];
                for(int j=0;j<16;j++) block[j]=(byte)(raw[off+j]^tweak[j]);
                block=a.doFinal(block);
                for(int j=0;j<16;j++) raw[off+j]=(byte)(block[j]^tweak[j]);
                int carry=0;
                for(int j=0;j<16;j++){int val=(tweak[j]&255)*2+carry; tweak[j]=(byte)val; carry=val>>8;}
                if(carry!=0)tweak[0]^=(byte)0x87;
            }
        }
    }
    static byte[] nca(long title, boolean meta, byte[] exfs, byte[] rom) throws Exception {
        int end0=6+(exfs.length+511)/512, end1=end0+(rom==null?0:(rom.length+511)/512);
        byte[] raw=new byte[end1*512]; ByteBuffer b=le(raw);
        b.position(0x200); b.put(ascii("NCA3")); raw[0x205]=(byte)(meta?1:0);
        b.putLong(0x208,raw.length).putLong(0x210,title);
        b.putInt(0x240,6).putInt(0x244,end0);
        raw[0x402]=1;raw[0x403]=2;raw[0x404]=1;b.putLong(0x448,exfs.length);
        System.arraycopy(exfs,0,raw,6*512,exfs.length);
        if(rom!=null){
            b.putInt(0x250,end0).putInt(0x254,end1);
            raw[0x602]=0;raw[0x603]=3;raw[0x604]=1;
            b.position(0x608);b.put(ascii("IVFC"));b.putInt(0x614,7);
            b.putLong(0x618+5*0x18+8,rom.length);
            System.arraycopy(rom,0,raw,end0*512,rom.length);
        }
        encryptHeader(raw); return raw;
    }
    // A two-range BKTR: the first 255 bytes come from the base, byte 255 from the patch.
    static byte[] delta(byte[] full) throws Exception {
        for (int i=0;i<6;i++) Crypto.xtsDecrypt(HEADER,i,full,i*512,512);
        int start=le(full).getInt(0x250)*512;
        int rel=512, sub=rel+0x8000, sectionSize=sub+0x8000;
        byte[] raw=Arrays.copyOf(full,start+sectionSize), plain=new byte[sectionSize];
        System.arraycopy(full,start,plain,0,256);
        Arrays.fill(plain,0,255,(byte)0xcd); // wrong for RomFS unless base selection is correct
        ByteBuffer p=le(plain);
        p.putInt(rel+4,1).putLong(rel+8,256);
        int bucket=rel+0x4000;p.putInt(bucket+4,2);
        p.putLong(bucket+0x10,0).putLong(bucket+0x18,0).putInt(bucket+0x20,0);
        p.putLong(bucket+0x24,255).putLong(bucket+0x2c,255).putInt(bucket+0x34,1);
        p.putInt(sub+4,1).putLong(sub+8,rel);
        bucket=sub+0x4000;p.putInt(bucket+4,1).putLong(bucket+0x10,0).putInt(bucket+0x1c,0);
        ByteBuffer h=le(raw);
        raw[0x604]=4;h.putInt(0x254,raw.length/512).putLong(0x208,raw.length);
        h.putLong(0x700,rel).putLong(0x708,0x8000).putInt(0x710,0x52544b42).putInt(0x718,2);
        h.putLong(0x720,sub).putLong(0x728,0x8000).putInt(0x730,0x52544b42).putInt(0x738,1);
        byte[] iv=new byte[16]; ByteBuffer.wrap(iv).putLong(8,start/16);
        Cipher ctr=Cipher.getInstance("AES/CTR/NoPadding");
        byte[] ctrKey=Crypto.ecbDecrypt(AREA,new byte[16]);
        ctr.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(ctrKey,"AES"),new IvParameterSpec(iv));
        System.arraycopy(ctr.doFinal(plain),0,raw,start,sectionSize);
        encryptHeader(raw);
        return raw;
    }
    static Map<String,byte[]> title(long id, boolean patch, boolean supported, int marker) throws Exception {
        return title(id,patch,supported,marker,false);
    }
    static Map<String,byte[]> title(long id, boolean patch, boolean supported, int marker, boolean bktr) throws Exception {
        return title(id,patch,supported ? ID : new byte[32],marker,bktr);
    }
    static Map<String,byte[]> title(long id, boolean patch, byte[] buildId, int marker, boolean bktr) throws Exception {
        return title(id,patch,buildId,marker,bktr,false);
    }
    static Map<String,byte[]> title(long id, boolean patch, byte[] buildId, int marker,
                                    boolean bktr, boolean compressed) throws Exception {
        Map<String,byte[]> files=new LinkedHashMap<>(), ex=new LinkedHashMap<>();
        if (compressed) ex.put("pad",new byte[0x4000]); // Ensure the main ID is beyond the NCZ header.
        for(String n:NAMES){
            byte[] module=new byte[256]; System.arraycopy(ascii(n.equals("main.npdm")?"META":"NSO0"),0,module,0,4);
            if(n.equals("main"))System.arraycopy(buildId,0,module,0x40,buildId.length);
            ex.put(n,module);
        }
        byte[] rom=new byte[256]; ByteBuffer r=le(rom);
        r.putLong(0x50).putLong(80).putLong(4).putLong(84).putLong(24).putLong(108).putLong(4).putLong(112).putLong(32).putLong(144);
        rom[255]=(byte)marker;
        byte[] prog=nca(id,false,pfs(ex),rom);
        if(bktr)prog=delta(prog);
        byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(prog);
        byte[] cid=Arrays.copyOf(hash,16);
        byte[] catalog=new byte[0x20+0x10+0x38+32]; ByteBuffer c=le(catalog);
        c.putLong(0,id).putInt(8,patch?393216:0);catalog[12]=(byte)(patch?0x81:0x80);
        c.putShort(14,(short)16).putShort(16,(short)1).putLong(0x20,patch?BASE:id+0x800);
        System.arraycopy(hash,0,catalog,0x30,32);
        System.arraycopy(cid,0,catalog,0x50,16);
        c.putInt(0x60,prog.length);catalog[0x65]=1;catalog[0x66]=1;
        if (compressed) {
            int head = 0x4000, payload = prog.length-head;
            if (payload <= 0 || payload > head) throw new AssertionError("expected one raw NCZ block");
            ByteBuffer packed = le(new byte[prog.length+108]);
            packed.put(prog,0,head).put(ascii("NCZSECTN")).putLong(1);
            packed.putLong(head).putLong(payload).putLong(1).position(head+80);
            packed.put(ascii("NCZBLOCK")).put((byte)2).put((byte)1).put((byte)0).put((byte)14);
            packed.putInt(1).putLong(payload).putInt(payload).put(prog,head,payload);
            files.put(Keys.hex(cid,0,16)+".ncz",packed.array());
        } else files.put(Keys.hex(cid,0,16)+".nca",prog);
        files.put(String.format("%032x.cnmt.nca",marker+4096),
                nca(id,true,pfs(Map.of("manifest.cnmt",catalog)),null));
        return files;
    }
    static Source bytes(byte[] data) {
        return new Source(){
            public long size(){return data.length;}
            public void readFully(long pos,byte[] dest,int off,int len)throws IOException{
                if(pos<0||pos>data.length-len)throw new EOFException();
                System.arraycopy(data,(int)pos,dest,off,len);
            }
        };
    }
    static Path root;
    static String fakeKeys() {
        return "header_key = "+Keys.hex(HEADER,0,32)+"\nkey_area_key_application_00 = "+Keys.hex(AREA,0,16)
                +"\nmaster_key_00 = "+Keys.hex(AREA,0,16)+"\n";
    }
    static Path run(Map<String,byte[]> base,Map<String,byte[]> update)throws Exception{
        return runRaw(pfs(base),update==null?null:pfs(update));
    }
    static Path runRaw(byte[] base,byte[] update)throws Exception{
        Path out=Files.createTempDirectory(root,"extract-");
        Extractor.runSingle(bytes(base),update==null?null:bytes(update),
                new InputStream[]{new ByteArrayInputStream(ascii(fakeKeys()))},out.toFile(),new Extractor.Progress(){
                    public void update(String s,long x,long y){} public boolean cancelled(){return false;}
                });
        return out;
    }
    interface Task { void go() throws Exception; }
    static void fails(Class<?> type, Task task) throws Exception {
        try{task.go();}catch(IOException ex){if(type.isInstance(ex))return;throw ex;}
        throw new AssertionError("expected "+type.getSimpleName());
    }
    static void result(Path out,int marker)throws Exception{
        if (!Files.readString(out.resolve("engage-dlc.txt")).equals("engage-dlc-v1\n")) throw new AssertionError("wrong empty DLC manifest");
        byte[] rom=Files.readAllBytes(out.resolve("romfs.bin"));
        if(rom[255]!=(byte)marker||!Files.isRegularFile(out.resolve("exefs/sdk")))throw new AssertionError("wrong NCA selected");
    }
    public static void main(String[] args)throws Exception{
        boolean fixtures = args.length == 2 && args[0].equals("--fixtures");
        root=Paths.get(args[fixtures?1:0]);Files.createDirectories(root);
        SecureRandom rng=new SecureRandom();rng.nextBytes(HEADER);rng.nextBytes(AREA);
        Map<String,byte[]> base=title(BASE,false,false,1), upd=title(PATCH,true,true,2);
        Map<String,byte[]> combined=new LinkedHashMap<>(upd);combined.putAll(base);
        if (fixtures) {
            Files.writeString(root.resolve("prod.keys"),fakeKeys(),StandardOpenOption.CREATE_NEW);
            Files.write(root.resolve("base-only.nsp"),pfs(base),StandardOpenOption.CREATE_NEW);
            Files.write(root.resolve("update-only.nsp"),pfs(upd),StandardOpenOption.CREATE_NEW);
            Files.write(root.resolve("combined-2.0.0.nsp"),pfs(combined),StandardOpenOption.CREATE_NEW);
            Files.write(root.resolve("complete-2.0.0.nsp"),pfs(title(BASE,false,true,3)),StandardOpenOption.CREATE_NEW);
            System.out.println("Created randomized test fixtures (no game data).");
            return;
        }
        fails(Extractor.NeedUpdateException.class,()->run(base,null));
        var original = title(BASE,false,ORIGINAL_ID,11,false);
        Path originalOut = run(original,null);
        result(originalOut,11);
        byte[] originalMain = Files.readAllBytes(originalOut.resolve("exefs/main"));
        assert Arrays.equals(Arrays.copyOfRange(originalMain,0x40,0x60),ORIGINAL_ID);
        result(run(original,upd),2);
        byte[] nearMatch = ORIGINAL_ID.clone();
        nearMatch[31] = 1;
        fails(Extractor.NeedUpdateException.class,()->run(title(BASE,false,nearMatch,12,false),null));
        fails(ExtractException.class,()->run(original,title(PATCH,true,ORIGINAL_ID,13,false)));
        result(run(base,upd),2);
        Map<String,byte[]> patched=title(PATCH,true,true,6,true);
        result(run(base,patched),6);
        result(run(title(BASE,false,true,19),patched),19);
        Map<String,byte[]> combinedDelta=new LinkedHashMap<>(patched);combinedDelta.putAll(base);
        result(run(combinedDelta,null),6);
        result(run(combined,null),2);
        Map<String,byte[]> mixedNames=new LinkedHashMap<>(combined);
        String metaName=String.format("%032x.cnmt.nca",4097);
        mixedNames.put(metaName.replace(".cnmt.nca",".nca"),mixedNames.remove(metaName));
        result(run(mixedNames,null),2);
        result(run(title(BASE,false,true,3),null),3);
        fails(ExtractException.class,()->run(upd,null));
        fails(ExtractException.class,()->run(title(BASE+0x2000,false,true,4),null));
        fails(ExtractException.class,()->run(base,title(PATCH,true,false,5)));
        // The legacy explicit update picker must honor its selected file, even for a bootable base.
        fails(ExtractException.class,()->run(title(BASE,false,true,3),title(PATCH,true,false,5)));
        result(run(combined,title(PATCH,true,true,7)),7);
        fails(ExtractException.class,()->run(upd,combined));
        byte[] malformed=pfs(base);le(malformed).putLong(16,Long.MAX_VALUE);
        fails(IOException.class,()->runRaw(malformed,null));
        fails(IOException.class,()->run(Map.of("../escape",new byte[2]),null));
        System.out.println("PASS original NSP: base, composite, separate update, complete image, rejected wrong inputs and bad bounds");
    }
}
