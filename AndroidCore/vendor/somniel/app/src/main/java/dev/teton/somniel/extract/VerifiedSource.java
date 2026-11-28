package dev.teton.somniel.extract;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** Reads only bytes from the blocks that contributed to the accepted whole-NCA digest. */
final class VerifiedSource implements Source {
    static final int BLOCK_SIZE = 2 << 20;
    private final Source source;
    private final long length;
    private final byte[][] hashes;
    private final byte[] cache;
    private final MessageDigest sha = sha256();
    private int cachedBlock = -1;

    VerifiedSource(Source source, long length, byte[][] hashes) {
        this.source = source;
        this.length = length;
        this.hashes = hashes;
        this.cache = new byte[(int)Math.min(length,BLOCK_SIZE)];
    }

    static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException ex) { throw new AssertionError(ex); }
    }

    public long size() { return length; }

    public synchronized void readFully(long pos, byte[] out, int off, int len) throws IOException {
        if (len < 0 || pos < 0 || pos > length - len) throw new IOException("NCA 读取范围无效。");
        while (len > 0) {
            int block = (int)(pos / BLOCK_SIZE);
            long start = (long)block * BLOCK_SIZE;
            int size = (int)Math.min(BLOCK_SIZE,length - start);
            if (block != cachedBlock) {
                cachedBlock = -1; // A failed read may have overwritten part of the old cache.
                source.readFully(start,cache,0,size);
                sha.update(cache,0,size);
                if (!Arrays.equals(sha.digest(),hashes[block]))
                    throw new ExtractException("游戏来源在校验后发生变化，请重新扫描。");
                cachedBlock = block;
            }
            int offset = (int)(pos - start);
            int count = Math.min(len,size - offset);
            System.arraycopy(cache,offset,out,off,count);
            pos += count;
            off += count;
            len -= count;
        }
    }
}
