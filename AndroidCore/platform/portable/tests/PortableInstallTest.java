package dev.teton.somniel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** java -ea ...PortableInstallTest <scratch directory> */
public class PortableInstallTest {
    private static void game(Path dir) throws IOException {
        Files.createDirectories(dir.resolve("exefs"));
        Files.write(dir.resolve("exefs/main"), new byte[]{1});
        Files.write(dir.resolve("romfs.bin"), new byte[]{2});
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of(args[0]), "publish");
        Path home = Files.createDirectory(root.resolve("internal"));
        Path save = Files.createDirectories(home.resolve("save/user")).resolve("Manual0");
        Files.writeString(save, "original");
        try {
            PortableInstall.install(home.toFile(), dir -> {game(dir.toPath()); throw new IOException("cancelled");});
            throw new AssertionError("cancelled import reported success");
        } catch (IOException expected) { assert expected.getMessage().equals("cancelled"); }
        assert !Files.exists(home.resolve("game_dir"));
        assert !Files.exists(home.resolve("portable-game"));
        Path partial = Files.createDirectory(home.resolve(".portable-game.incoming"));
        Files.writeString(partial.resolve("partial"), "stale");
        PortableInstall.install(home.toFile(), dir -> {
            assert dir.list().length == 0;
            game(dir.toPath());
        });
        assert Files.readString(home.resolve("game_dir")).trim().equals(home.resolve("portable-game").toString());
        assert Files.exists(home.resolve("spike.on"));
        Files.delete(home.resolve("spike.on"));
        Files.delete(home.resolve("game_dir")); // killed between complete directory rename and pointer publication
        PortableInstall.recover(home.toFile());
        assert Files.readString(home.resolve("game_dir")).trim().equals(home.resolve("portable-game").toString());
        assert Files.exists(home.resolve("spike.on"));
        Path legacy = root.resolve("sdcard");
        game(legacy);
        Files.writeString(home.resolve("game_dir"), legacy.toString());
        PortableInstall.recover(home.toFile());
        PortableInstall.install(home.toFile(), dir -> {throw new AssertionError("valid legacy data overwritten");});
        assert Files.readString(home.resolve("game_dir")).equals(legacy.toString());
        assert Files.readString(save).equals("original");
        Path homeLegacy = Files.createDirectory(root.resolve("old-internal"));
        game(homeLegacy);
        PortableInstall.install(homeLegacy.toFile(), dir -> {throw new AssertionError("valid internal data overwritten");});
        assert !Files.exists(homeLegacy.resolve("game_dir"));
        Path guarded = Files.createDirectories(root.resolve("guard/portable-game"));
        Path marker = Files.writeString(guarded.resolve("keep.txt"), "original directory");
        try {
            PortableInstall.install(guarded.getParent().toFile(), dir -> {throw new AssertionError("unexpected extraction");});
            throw new AssertionError("import used an occupied directory");
        } catch (IOException expected) { assert expected.getMessage().contains("已存在"); }
        assert Files.readString(marker).equals("original directory");
        assert !Files.exists(guarded.getParent().resolve("game_dir"));
        Path busy = Files.createDirectory(root.resolve("busy"));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                PortableInstall.install(busy.toFile(), dir -> {
                    entered.countDown();
                    try {
                        if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("test timeout");
                    } catch (InterruptedException e) { throw new IOException(e); }
                    game(dir.toPath());
                });
            } catch (Throwable e) { failed.set(e); }
        });
        worker.start();
        try {
            if (!entered.await(10, TimeUnit.SECONDS)) throw new AssertionError("worker did not start");
            PortableInstall.recover(busy.toFile());
            try {
                PortableInstall.install(busy.toFile(), dir -> {throw new AssertionError("duplicate writer");});
                throw new AssertionError("concurrent import accepted");
            } catch (IOException expected) { assert expected.getMessage().contains("正在运行"); }
        } finally { release.countDown(); }
        worker.join(10_000);
        assert !worker.isAlive() && failed.get() == null : failed.get();
        assert Files.isRegularFile(busy.resolve("portable-game/romfs.bin"));
        System.out.println("PASS: cancellation, stale staging, commit, interrupted publication, SD and internal games, save, occupied destination and concurrent imports");
    }
}
