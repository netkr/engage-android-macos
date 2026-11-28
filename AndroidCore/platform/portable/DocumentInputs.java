package dev.teton.somniel;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.LongConsumer;

/** Shared rules for a SAF tree and explicitly selected files. IDs are provider-qualified. */
final class DocumentInputs {
    static final class Item {
        final String id, label;
        final boolean directory;
        final long size;
        Item(String id, String label, boolean directory, long size) {
            this.id = id; this.label = label; this.directory = directory; this.size = size;
        }
    }

    interface Children { List<Item> read(String id) throws IOException; }

    static final class Index {
        private final Map<String,Item> files = new LinkedHashMap<>();
        Map<String,Item> files() { return files; }

        void file(Item item) {
            if (!item.directory) files.putIfAbsent(item.id, item);
        }

        void tree(String root, Children children) throws IOException {
            Set<String> walked = new HashSet<>();
            walked.add(root);
            for (Item item : children.read(root)) {
                if (!item.directory) include(item, "");
                else if (walked.add(item.id)) {
                    for (Item child : children.read(item.id)) include(child, item.label + "/");
                }
            }
        }

        private void include(Item item, String prefix) {
            String name = item.label.toLowerCase(Locale.ROOT);
            if (!item.directory && (name.endsWith(".nsp") || name.endsWith(".xci") || name.endsWith(".nsz")))
                file(new Item(item.id, prefix + item.label, false, item.size));
        }
    }

    static void copy(InputStream from, Path target, long expected, LongSupplier available,
                     BooleanSupplier cancelled, LongConsumer copied) throws IOException {
        if (expected >= 0 && expected > available.getAsLong()) throw new IOException("临时副本空间不足。");
        OutputStream file = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW);
        try (OutputStream to = file) {
            byte[] chunk = new byte[1024 * 1024];
            long total = 0;
            while (true) {
                if (cancelled.getAsBoolean()) throw new InterruptedIOException("已取消复制。");
                int n = from.read(chunk);
                if (n < 0) break;
                if (expected >= 0 && n > expected - total) throw new IOException("来源大小在复制期间发生变化。");
                if (available.getAsLong() < n) throw new IOException("临时副本空间不足。");
                to.write(chunk, 0, n);
                total += n;
                copied.accept(total);
            }
            if (expected >= 0 && total != expected) throw new IOException("临时副本不完整。");
        } catch (IOException | RuntimeException error) {
            try { Files.deleteIfExists(target); }
            catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }
}
