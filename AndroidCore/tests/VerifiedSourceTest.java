package dev.teton.somniel.extract;

import static dev.teton.somniel.extract.OriginalNspTest.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** A seekable SAF document can change while the user is importing it. */
public class VerifiedSourceTest {
    private static void sequentialReads() throws Exception {
        int block = VerifiedSource.BLOCK_SIZE;
        byte[] original = new byte[2 * block + 73];
        new Random(42).nextBytes(original);
        byte[] changing = original.clone();
        long[] read = {0,0};
        Source counted = new Source() {
            public long size() { return changing.length; }
            public void readFully(long pos,byte[] out,int off,int len) {
                read[0]++;
                read[1] += len;
                System.arraycopy(changing,(int)pos,out,off,len);
            }
        };
        byte[][] hashes = new byte[3][];
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < hashes.length; i++) {
            sha.update(original,i * block,Math.min(block,original.length - i * block));
            hashes[i] = sha.digest();
        }
        Source verified = new VerifiedSource(counted,original.length,hashes);
        byte[] out = new byte[original.length];
        for (int offset = 0; offset < out.length;) {
            int length = Math.min(31337,out.length - offset);
            verified.readFully(offset,out,offset,length);
            offset += length;
        }
        assert Arrays.equals(original,out);
        assert read[0] == 3 && read[1] == original.length : Arrays.toString(read);
        changing[block - 1] ^= 1;
        fails(ExtractException.class,()->verified.readFully(0,out,0,1));
        // Reload the evicted final block even if the previous cache fill failed.
        verified.readFully(2L * block,out,0,73);
        assert Arrays.equals(Arrays.copyOf(out,73),Arrays.copyOfRange(original,2 * block,original.length));
    }

    public static void main(String[] args) throws Exception {
        sequentialReads();
        byte[] packed = pfs(title(BASE,false,ORIGINAL_ID,11,false));
        Source raw = bytes(packed);
        Pfs0 container = new Pfs0(raw);
        Pfs0.Entry program = container.entries.stream().filter(e -> !e.name.endsWith(".cnmt.nca"))
                .findFirst().orElseThrow();
        Keys keys = new Keys();
        keys.load(new ByteArrayInputStream(ascii(fakeKeys())));
        Nca nca = new Nca(container.open(program),keys,id -> null);
        int lastRomByte = (int)(program.offset + nca.sections[1].start + 255);
        Extractor.Progress progress = new Extractor.Progress() {
            public boolean cancelled() { return false; }
            public void update(String stage,long done,long total) {
                if (stage.equals("正在校验本体") && total > 0 && done == total) packed[lastRomByte] ^= 1;
            }
        };
        Path out = Files.createTempDirectory(Path.of(args[0]),"mutable-source-");
        try (ImportSelection.Scan scan = Extractor.scan(Map.of("base",raw),
                new InputStream[]{new ByteArrayInputStream(ascii(fakeKeys()))},out.toFile(),progress)) {
            try {
                Extractor.runSelected(scan.resolve(Map.of()),out.toFile(),progress);
                assert Files.readAllBytes(out.resolve("romfs.bin"))[255] == 11 : "installed changed RomFS byte";
            } catch (ExtractException changed) {
                assert !Files.exists(out.resolve("engage-dlc.txt"));
                assert changed.getMessage().contains("变化") : changed;
            }
        }
        System.out.println("PASS stable verified extraction");
    }
}
