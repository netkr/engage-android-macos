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
        Path root = Files.createTempDirectory(Path.of(args[0]), "publish").toFile().getCanonicalFile().toPath();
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
        assert Files.isRegularFile(home.resolve("portable-game/.engage-import-v2"));
        Files.delete(home.resolve("spike.on"));
        Files.delete(home.resolve("game_dir")); // killed between complete directory rename and pointer publication
        PortableInstall.recover(home.toFile());
        assert Files.readString(home.resolve("game_dir")).trim().equals(home.resolve("portable-game").toString());
        assert Files.exists(home.resolve("spike.on"));
        Files.move(home.resolve("portable-game/.engage-import-v2"),
                home.resolve("portable-game/.engagepack-v1-complete"));
        Files.delete(home.resolve("game_dir"));
        PortableInstall.recover(home.toFile());
        assert Files.readString(home.resolve("game_dir")).trim().equals(home.resolve("portable-game").toString());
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
        Path first = Path.of(Files.readString(home.resolve("game_dir")).trim());
        try {
            PortableInstall.replace(home.toFile(), dir -> {
                game(dir.toPath());
                throw new IOException("cancelled");
            });
            throw new AssertionError("failed replacement was accepted");
        } catch (IOException expected) { assert expected.getMessage().equals("cancelled"); }
        assert Path.of(Files.readString(home.resolve("game_dir")).trim()).equals(first);
        PortableInstall.replace(home.toFile(), dir -> {
            game(dir.toPath());
            Files.writeString(dir.toPath().resolve("engage-dlc.txt"), "engage-dlc-v1\n2\n");
        });
        Path replacement = Path.of(Files.readString(home.resolve("game_dir")).trim());
        assert !replacement.equals(first) && Files.exists(first.resolve("romfs.bin"));
        assert Files.readString(replacement.resolve("engage-dlc.txt")).equals("engage-dlc-v1\n2\n");
        PortableInstall.recover(home.toFile());
        PortableInstall.replace(home.toFile(), dir -> game(dir.toPath()));
        Path selectedAfterRetry = Path.of(Files.readString(home.resolve("game_dir")).trim());
        assert !selectedAfterRetry.equals(replacement);
        PortableInstall.recover(home.toFile());
        assert Files.isRegularFile(selectedAfterRetry.resolve("exefs/main"));
        assert !Files.exists(replacement);
        Files.createDirectory(replacement);
        Path keeper = Files.writeString(replacement.resolve("keep.txt"), "unmanaged");
        try {
            PortableInstall.replace(home.toFile(), dir -> {throw new AssertionError("occupied destination used");});
            throw new AssertionError("unknown files overwritten");
        } catch (IOException expected) { assert expected.getMessage().contains("已存在"); }
        assert Files.readString(keeper).equals("unmanaged");
        assert Path.of(Files.readString(home.resolve("game_dir")).trim()).equals(selectedAfterRetry);
        assert Files.readString(save).equals("original");
        System.out.println("PASS: initial install, replacement, recovery, occupied slots, save preservation and concurrent imports");
    }
}
