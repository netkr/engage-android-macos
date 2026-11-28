package dev.teton.somniel;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import android.util.Log;

import dev.teton.somniel.extract.Source;
import dev.teton.somniel.extract.Extractor;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** Owns provider descriptors, sequential copies and extractor scratch space for one preview. */
final class GameDocuments implements Closeable {
    static final class ReadFailure extends IOException {
        final Uri grant;
        ReadFailure(Uri grant, String name, Throwable cause) {
            super("无法读取「" + name + "」。请重新授权对应文件或文件夹。", cause);
            this.grant = grant;
        }
    }
    static final class DirectoryLoading extends IOException {
        DirectoryLoading(String folder) {
            super("文件提供方正在加载「" + folder + "」。请稍后点「重新扫描已选来源」。");
        }
    }

    static final class CopyNeeded extends IOException {
        CopyNeeded(String detail) { super(detail); }
    }

    private static boolean recovered;
    private static final String CACHE = ".engage-import-cache";
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};
    private final Context context;
    private final ContentResolver resolver;
    private final CancellationSignal signal;
    final File scratch;
    final Map<String,Source> sources = new LinkedHashMap<>();
    private final Map<String,Uri> uris = new LinkedHashMap<>(), grants = new LinkedHashMap<>();
    private final DocumentInputs.Index index = new DocumentInputs.Index();

    static synchronized void recover(File home) throws IOException {
        if (recovered || home == null) return;
        File root = new File(home, CACHE);
        if (root.exists()) remove(root.toPath());
        recovered = true;
    }

    GameDocuments(Context context, File home, CancellationSignal signal) throws IOException {
        if (home == null) throw new IOException("无法访问应用存储。");
        this.context = context;
        this.resolver = context.getContentResolver();
        this.signal = signal;
        File cache = new File(home, CACHE);
        Files.createDirectories(cache.toPath());
        scratch = Files.createTempDirectory(cache.toPath(), "preview-").toFile();
    }

    void load(List<String> trees, List<String> files, boolean allowCopy, Extractor.Progress progress) throws IOException {
        for (String tree : new TreeSet<>(trees)) enumerate(Uri.parse(tree));
        for (String file : new TreeSet<>(files)) direct(Uri.parse(file));
        List<DocumentInputs.Item> sequential = new ArrayList<>();
        long known = 0;
        boolean unknown = false;
        for (DocumentInputs.Item item : index.files().values()) {
            signal.throwIfCanceled();
            try {
                if (!openSeekable(item)) {
                    sequential.add(item);
                    if (item.size < 0) unknown = true;
                    else known = Math.addExact(known, item.size);
                }
            } catch (IOException | SecurityException failure) {
                throw new ReadFailure(grants.get(item.id), item.label, failure);
            }
        }
        if (known > scratch.getUsableSpace()) throw new IOException("顺序读取来源需要的临时副本超过手机可用空间。");
        if (!allowCopy && !sequential.isEmpty()) {
            String amount = String.format(Locale.SIMPLIFIED_CHINESE, "%.2f GB", known / 1e9);
            throw new CopyNeeded("有 " + sequential.size() + " 个文件仅支持顺序读取。「" + sequential.get(0).label
                    + "」等文件需要临时复制。已知大小 " + amount + (unknown ? "，部分来源未报告大小" : "") + "。");
        }
        int serial = 0;
        for (DocumentInputs.Item item : sequential) {
            Path target = scratch.toPath().resolve("source-" + (++serial));
            try (FileInputStream from = sequential(uris.get(item.id))) {
                signal.setOnCancelListener(() -> quietClose(from));
                try {
                    String stage = "正在临时复制 " + item.label;
                    progress.update(stage, 0, item.size);
                    DocumentInputs.copy(from, target, item.size, scratch::getUsableSpace, signal::isCanceled,
                            done -> progress.update(stage, done, item.size));
                } finally { signal.setOnCancelListener(null); }
            } catch (SecurityException | java.io.FileNotFoundException failure) {
                throw new ReadFailure(grants.get(item.id), item.label, failure);
            } catch (IOException failure) {
                throw new IOException("复制「" + item.label + "」失败。" + failure.getMessage(), failure);
            }
            keep(item, new FileInputStream(target.toFile()));
        }
        if (sources.isEmpty()) throw new IOException("没有找到游戏文件。请选择包含 NSP、XCI 或 NSZ 的文件夹，或直接选择文件。");
    }

    private void keep(DocumentInputs.Item item, FileInputStream stream) {
        String label = item.label;
        for (int n = 2; sources.containsKey(label); n++) label = item.label + " (" + n + ")";
        Source channel = new Source.Channel(stream.getChannel(), false);
        sources.put(label, new Source() {
            public long size() throws IOException {
                try { return channel.size(); }
                catch (IOException | SecurityException e) { throw new ReadFailure(grants.get(item.id), item.label, e); }
            }
            public void readFully(long pos, byte[] data, int offset, int len) throws IOException {
                signal.throwIfCanceled();
                try { channel.readFully(pos, data, offset, len); }
                catch (IOException | SecurityException e) { throw new ReadFailure(grants.get(item.id), item.label, e); }
            }
            public void close() throws IOException { stream.close(); }
        });
    }

    private boolean openSeekable(DocumentInputs.Item item) throws IOException {
        Uri uri = uris.get(item.id);
        ParcelFileDescriptor fd;
        try { fd = resolver.openFileDescriptor(uri, "r", signal); }
        catch (FileNotFoundException wholeFileUnavailable) {
            // A provider may expose an offset/length asset instead of an entire file descriptor.
            try (FileInputStream ignored = sequential(uri)) { return false; }
        }
        if (fd == null) throw new IOException("文件提供方无法打开来源。");
        ParcelFileDescriptor.AutoCloseInputStream stream = new ParcelFileDescriptor.AutoCloseInputStream(fd);
        boolean retained = false;
        try {
            try {
                stream.getChannel().position(0);
                if (stream.getChannel().size() <= 0 || stream.getChannel().read(ByteBuffer.allocate(1), 0) != 1) return false;
            } catch (IOException noSeek) { return false; }
            keep(item, stream);
            retained = true;
            return true;
        } finally { if (!retained) stream.close(); }
    }

    private FileInputStream sequential(Uri uri) throws IOException {
        AssetFileDescriptor asset = resolver.openAssetFileDescriptor(uri, "r", signal);
        if (asset == null) throw new FileNotFoundException("文件提供方无法打开来源。");
        try { return asset.createInputStream(); }
        catch (IOException | RuntimeException e) { asset.close(); throw e; }
    }

    private void enumerate(Uri tree) throws IOException {
        String label = tree.getLastPathSegment();
        try {
            String root = DocumentsContract.getTreeDocumentId(tree);
            Map<String,String> folders = new LinkedHashMap<>();
            folders.put(qualified(tree, root), root);
            index.tree(qualified(tree, root), parent -> {
                String doc = folders.get(parent);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc);
                List<DocumentInputs.Item> rows = new ArrayList<>();
                try (Cursor c = resolver.query(children, COLUMNS, null, null, null, signal)) {
                    if (c == null) throw new IOException("目录读取失败。");
                    if (c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))
                        throw new DirectoryLoading(doc);
                    while (c.moveToNext()) {
                        signal.throwIfCanceled();
                        String id = c.getString(0), name = c.getString(1);
                        if (id == null || name == null) continue;
                        String key = qualified(tree, id);
                        boolean dir = Document.MIME_TYPE_DIR.equals(c.getString(2));
                        if (dir) folders.put(key, id);
                        else remember(key, DocumentsContract.buildDocumentUriUsingTree(tree, id), tree);
                        rows.add(new DocumentInputs.Item(key, name, dir, c.isNull(3) ? -1 : c.getLong(3)));
                    }
                }
                return rows;
            });
        } catch (SecurityException | IllegalArgumentException e) {
            throw new ReadFailure(tree, label, e);
        }
    }

    private static String qualified(Uri uri, String id) { return uri.getAuthority() + "\u0000" + id; }
    private void remember(String id, Uri uri, Uri origin) {
        uris.put(id, uri);
        grants.put(id, origin);
    }

    private void direct(Uri uri) throws IOException {
        String label = uri.getLastPathSegment();
        if (label == null) label = uri.toString();
        try {
            String id = DocumentsContract.isDocumentUri(context, uri)
                    ? qualified(uri, DocumentsContract.getDocumentId(uri)) : uri.toString();
            long size = -1;
            try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null, signal)) {
                if (c != null && c.moveToFirst()) {
                    int nameColumn = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int sizeColumn = c.getColumnIndex(OpenableColumns.SIZE);
                    if (nameColumn >= 0 && !c.isNull(nameColumn)) label = c.getString(nameColumn);
                    if (sizeColumn >= 0 && !c.isNull(sizeColumn)) size = c.getLong(sizeColumn);
                }
            }
            remember(id, uri, uri);
            index.file(new DocumentInputs.Item(id, label, false, size));
        } catch (SecurityException | IllegalArgumentException e) {
            throw new ReadFailure(uri, label, e);
        }
    }

    private static void remove(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(dir); return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void quietClose(Closeable item) {
        try { item.close(); } catch (IOException ignored) { }
    }

    @Override public void close() {
        for (Source source : sources.values()) quietClose(source);
        try { remove(scratch.toPath()); }
        catch (IOException e) { Log.w("EngageSetup", "Temporary files will be recovered at next start"); }
    }
}
