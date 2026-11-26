package dev.teton.somniel;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.locks.ReentrantLock;

/** Publishes game assets separately from the host's external-files save and settings directory. */
final class PortableInstall {
    interface Extraction { void extract(File emptyDir) throws IOException; }
    private static final ReentrantLock LOCK = new ReentrantLock();
    private static final String DEST = "portable-game";
    private static final String INCOMING = ".portable-game.incoming";
    private static final String RECEIPT = ".engagepack-v1-complete";

    private PortableInstall() {}

    private static boolean playable(File dir) {
        return new File(dir, "exefs/main").isFile() && new File(dir, "romfs.bin").isFile();
    }

    // Match both SetupDialog.gameFilesPresent and SDL's game_dir lookup.
    private static File active(File home) throws IOException {
        Path pointer = new File(home, "game_dir").toPath();
        if (Files.isRegularFile(pointer)) {
            try (BufferedReader r = Files.newBufferedReader(pointer, StandardCharsets.UTF_8)) {
                String line = r.readLine();
                if (line != null && !line.trim().isEmpty()) {
                    File dir = new File(line.trim());
                    if (new File(dir, "exefs/main").isFile()) return dir;
                }
            }
        }
        return home;
    }

    private static void clearIncoming(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return;
        // walkFileTree's default is not to follow links. Never recurse into game_dir or a save.
        Files.walkFileTree(path, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path entry, BasicFileAttributes attrs) throws IOException {
                Files.delete(entry);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static boolean committed(File dest) {
        return Files.isDirectory(dest.toPath(), LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(new File(dest, RECEIPT).toPath(), LinkOption.NOFOLLOW_LINKS)
                && playable(dest);
    }

    private static void activate(File home, File dest) throws IOException {
        File flag = new File(home, "spike.on");
        if (!flag.isFile() && !flag.createNewFile()) throw new IOException("无法启用游戏，请检查手机存储。");
        // Publication is last. A crash before the rename leaves the previous pointer untouched.
        Path pointer = home.toPath().resolve("game_dir");
        Path tmp = Files.createTempFile(home.toPath(), ".engagepack-pointer-", ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                out.write((dest.getAbsolutePath() + "\n").getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(tmp, pointer, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static boolean restoreOrKeep(File home) throws IOException {
        File selected = active(home);
        File dest = new File(home, DEST);
        if (playable(selected)) {
            if (selected.equals(dest) && committed(dest) && !new File(home, "spike.on").isFile())
                activate(home, dest);
            return true;
        }
        if (!committed(dest)) return false;
        activate(home, dest);
        return true;
    }

    static void recover(File home) throws IOException {
        if (home == null || !LOCK.tryLock()) return;
        try {
            restoreOrKeep(home);
            clearIncoming(home.toPath().resolve(INCOMING));
        } finally { LOCK.unlock(); }
    }

    static void install(File home, Extraction extraction) throws IOException {
        if (home == null || !home.isDirectory()) throw new IOException("无法访问手机的应用存储。");
        if (!LOCK.tryLock()) throw new IOException("已有导入任务正在运行，请稍后重试。");
        try {
            Path incoming = home.toPath().resolve(INCOMING);
            clearIncoming(incoming);
            if (restoreOrKeep(home)) return;
            File dest = new File(home, DEST);
            if (Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("目标游戏目录已存在且不完整，已保留其内容。可选择「使用原始游戏文件」。");
            Files.createDirectory(incoming);
            try {
                Path stage = Files.createTempDirectory(incoming, "import-");
                extraction.extract(stage.toFile());
                if (!playable(stage.toFile())) throw new IOException("游戏数据不完整，请重新制作游戏数据包。");
                Files.createFile(stage.resolve(RECEIPT));
                if (restoreOrKeep(home)) return;
                Files.move(stage, dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
                activate(home, dest);
            } finally { clearIncoming(incoming); }
        } finally { LOCK.unlock(); }
    }
}
