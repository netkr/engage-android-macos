package dev.teton.somniel.extract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Validate a picker stream before replacing any previously imported key file. */
public final class KeyFileImport {
    private KeyFileImport() {}

    public static void save(InputStream input, File directory) throws IOException {
        if (input == null) throw new IOException("无法读取所选密钥文件。");
        Path dir = Files.createDirectories(directory.toPath());
        Path temp = Files.createTempFile(dir, ".import-", ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                byte[] block = new byte[16384];
                int read, total = 0;
                while ((read = input.read(block)) != -1) {
                    total += read;
                    if (total > (2 << 20)) throw new IOException("密钥文件超过 2 MiB，请检查所选文件。");
                    out.write(block, 0, read);
                }
                out.getFD().sync();
            }
            Keys parsed = new Keys();
            try (InputStream stored = Files.newInputStream(temp)) { parsed.load(stored); }
            Path target = dir.resolve(parsed.importFilename());
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
