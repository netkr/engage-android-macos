package dev.teton.somniel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.util.Log;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;
import dev.teton.somniel.extract.Extractor;
import dev.teton.somniel.extract.ImportSelection;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Player-owned SAF selection, preview and explicit publication of a compatible installation. */
final class PortableSetup {
    private static final int REQ_FILES = 0x5D13, REQ_TREE = 0x5D14;
    static final int REQ_PACK = REQ_TREE;
    private final SomnielActivity act;
    private final SetupDialog legacy;
    private final SharedPreferences pending;
    private final Set<String> trees, files, owned;
    private final Map<String,String> choices = new HashMap<>();
    private final FrameLayout root;
    private final ScrollView panel;
    private final LinearLayout conflicts;
    private final TextView status;
    private final ProgressBar progress;
    private final Button folder, documents, action, clear, cancel;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "EngageImport"));
    private enum Step { PICK, KEYS, COPY, REVIEW, READY, RETRY, REAUTHORIZE }
    private Step step = Step.PICK;
    private boolean replacing, working, picking;
    private volatile boolean destroyed;
    private CancellationSignal signal;
    // Only the worker opens, uses and closes these descriptors and extraction scratch files.
    private GameDocuments opened;
    private ImportSelection.Scan scan;
    private ImportSelection selection;
    private Uri failedGrant;

    static void recover(Context context) {
        File home = context.getExternalFilesDir(null);
        try {
            PortableInstall.recover(home);
            GameDocuments.recover(home);
        } catch (IOException | RuntimeException e) { Log.w("EngageSetup", "Game import recovery", e); }
    }

    PortableSetup(SomnielActivity activity) {
        act = activity;
        legacy = new SetupDialog(act);
        pending = act.getSharedPreferences("raw_game_import", Context.MODE_PRIVATE);
        trees = saved("trees"); files = saved("files"); owned = saved("owned");
        String old = pending.getString("base", null);
        if (old != null) {
            files.add(old);
            if (pending.getBoolean("own_grant", false)) owned.add(old);
            pending.edit().remove("base").remove("own_grant").putBoolean("keys", true)
                    .putStringSet("files", new HashSet<>(files)).putStringSet("owned", new HashSet<>(owned)).apply();
        }
        replacing = pending.getBoolean("replace", false);
        root = new FrameLayout(act);
        root.addView(legacy.view(), new FrameLayout.LayoutParams(-1,-1));
        panel = new ScrollView(act);
        panel.setFillViewport(true);
        panel.setClickable(true);
        panel.setBackgroundColor(Color.rgb(15,24,37));
        panel.setVisibility(View.GONE);
        panel.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets safe = insets.getSystemGestureInsets();
            if (Build.VERSION.SDK_INT >= 30)
                safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.systemGestures());
            DisplayCutout cut = insets.getDisplayCutout();
            v.setPadding(Math.max(safe.left, cut == null ? 0 : cut.getSafeInsetLeft()),
                    Math.max(safe.top, cut == null ? 0 : cut.getSafeInsetTop()),
                    Math.max(safe.right, cut == null ? 0 : cut.getSafeInsetRight()),
                    Math.max(safe.bottom, cut == null ? 0 : cut.getSafeInsetBottom()));
            return insets;
        });
        root.addView(panel, new FrameLayout.LayoutParams(-1,-1));
        LinearLayout center = new LinearLayout(act);
        center.setGravity(Gravity.CENTER);
        center.setOrientation(LinearLayout.VERTICAL);
        panel.addView(center);
        LinearLayout form = new LinearLayout(act) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(dp(550), MeasureSpec.getSize(w)), MeasureSpec.EXACTLY), h);
            }
        };
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(16), dp(16), dp(16));
        center.addView(form, new LinearLayout.LayoutParams(-1,-2));
        TextView title = label(form, "导入《火焰纹章 Engage》", 23);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label(form, "选择包含本体、更新和 DLC 的文件夹。也可以单选或多选 NSP、XCI、NSZ 文件。", 16);
        folder = button(form, "选择游戏文件夹", v -> pick(REQ_TREE));
        documents = button(form, "选择游戏文件（可多选）", v -> pick(REQ_FILES));
        status = label(form, "", 16);
        status.setTextIsSelectable(true);
        progress = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        form.addView(progress, new LinearLayout.LayoutParams(-1, dp(12)));
        conflicts = new LinearLayout(act);
        conflicts.setOrientation(LinearLayout.VERTICAL);
        form.addView(conflicts);
        action = button(form, "", v -> primary());
        clear = button(form, "清空选择", v -> reset());
        cancel = button(form, "取消", v -> back());
        if (pending.getBoolean("keys", false)) step = Step.KEYS;
        else if (hasInputs()) step = Step.RETRY;
        idle(step == Step.KEYS ? "已保留之前的选择，请补选自己的密钥文件。" :
                hasInputs() ? "已保留之前的选择，可重新扫描或继续添加。" : "");
    }

    private Set<String> saved(String name) {
        return new LinkedHashSet<>(pending.getStringSet(name, Collections.emptySet()));
    }

    private void save() {
        pending.edit().putStringSet("trees", new HashSet<>(trees)).putStringSet("files", new HashSet<>(files))
                .putStringSet("owned", new HashSet<>(owned)).putBoolean("replace", replacing)
                .putBoolean("keys", step == Step.KEYS).apply();
    }

    private boolean hasInputs() { return !files.isEmpty() || !trees.isEmpty(); }
    private int dp(int n) { return Math.round(n * act.getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout form, String text, int size) {
        TextView v = new TextView(act);
        v.setText(text); v.setTextSize(size); v.setTextColor(Color.WHITE);
        v.setPadding(0, dp(4), 0, dp(4));
        form.addView(v); return v;
    }
    private Button button(LinearLayout form, String text, View.OnClickListener click) {
        Button b = new Button(act); b.setText(text); b.setOnClickListener(click);
        form.addView(b, new LinearLayout.LayoutParams(-1,-2)); return b;
    }
    private static void visible(View view, boolean yes) { view.setVisibility(yes ? View.VISIBLE : View.GONE); }

    View view() { return root; }
    boolean isShowing() { return panel.getVisibility() == View.VISIBLE || legacy.isShowing(); }
    void show() {
        visible(panel, true);
        panel.requestApplyInsets();
        SomnielActivity.nativeSidebarOpen(true);
        folder.requestFocus();
    }
    void resumePending() { if (replacing) show(); }
    void showReplacement() {
        if (working || picking) return;
        replacing = SetupDialog.gameFilesPresent(act);
        save();
        show();
        idle(hasInputs() ? "可重新扫描或继续添加文件。" : "请先在游戏内保存进度。安装完成后需要重新启动游戏。");
    }

    private void idle(String message) {
        working = false;
        panel.setKeepScreenOn(false);
        status.setText(message); visible(status, !message.isEmpty());
        visible(progress, false);
        visible(folder, step != Step.READY); visible(documents, step != Step.READY);
        folder.setText(hasInputs() ? "添加游戏文件夹" : "选择游戏文件夹");
        documents.setText(hasInputs() ? "补选游戏文件（可多选）" : "选择游戏文件（可多选）");
        visible(action, step != Step.PICK);
        switch (step) {
            case KEYS: action.setText("选择自己的密钥文件"); break;
            case COPY: action.setText("允许临时复制并扫描"); break;
            case RETRY: action.setText("重新扫描已选来源"); break;
            case READY: action.setText("启动游戏"); break;
            case REVIEW: action.setText(replacing ? "确认重新导入" : "确认导入"); break;
            case REAUTHORIZE: action.setText("重新选择无法读取的来源"); break;
            default: break;
        }
        visible(clear, hasInputs() && step != Step.READY);
        visible(cancel, replacing && step != Step.READY);
        cancel.setEnabled(true); cancel.setText("返回游戏");
        for (Button b : new Button[]{folder, documents, action, clear}) b.setEnabled(!picking);
    }

    private void primary() {
        if (working || picking) return;
        switch (step) {
            case READY: act.restartGame(); break;
            case KEYS: pick(SetupDialog.REQ_KEYS); break;
            case COPY: startScan(true); break;
            case RETRY: startScan(false); break;
            case REVIEW: install(); break;
            case REAUTHORIZE:
                if (failedGrant != null) {
                    pending.edit().putString("reauthorize", failedGrant.toString()).apply();
                    pick(trees.contains(failedGrant.toString()) ? REQ_TREE : REQ_FILES);
                }
                break;
            default: break;
        }
    }

    private void pick(int req) {
        if (working || picking) return;
        try {
            picking = true;
            if (req == REQ_TREE) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                act.startActivityForResult(i, req);
            } else act.pickFile(req, new String[]{"*/*"}, true);
        } catch (RuntimeException e) {
            picking = false;
            pending.edit().remove("reauthorize").apply();
            idle("无法打开系统文件选择器，请确认手机已启用「文件」应用。");
        }
    }

    void onPicked(int req, int result, Intent data) {
        picking = false;
        String replaceGrant = pending.getString("reauthorize", null);
        pending.edit().remove("reauthorize").apply();
        if (result != Activity.RESULT_OK || data == null || working) return;
        if (req == SetupDialog.REQ_KEYS && step == Step.KEYS) {
            if (legacy.onPicked(req, result, data)) startScan(false);
            else idle("未能导入密钥，请选择自己的 prod.keys 或 title.keys。");
            return;
        }
        if (req != REQ_TREE && req != REQ_FILES) { legacy.onPicked(req,result,data); return; }
        LinkedHashSet<Uri> picked = new LinkedHashSet<>();
        if (data.getData() != null) picked.add(data.getData());
        ClipData clip = data.getClipData();
        if (req == REQ_FILES && clip != null)
            for (int i = 0; i < clip.getItemCount(); i++) picked.add(clip.getItemAt(i).getUri());
        picked.removeIf(u -> u == null || !"content".equalsIgnoreCase(u.getScheme()));
        if (picked.isEmpty()) { idle("没有收到可读取的来源。请通过系统文件选择器重新选择。"); return; }
        if (replaceGrant != null && !picked.contains(Uri.parse(replaceGrant))
                && (req == REQ_TREE) == trees.contains(replaceGrant)) remove(replaceGrant);
        failedGrant = null;
        for (Uri uri : picked) {
            keepGrant(uri);
            (req == REQ_TREE ? trees : files).add(uri.toString());
        }
        choices.clear();
        startScan(false);
    }

    private void keepGrant(Uri uri) {
        for (UriPermission perm : act.getContentResolver().getPersistedUriPermissions())
            if (perm.isReadPermission() && uri.equals(perm.getUri())) return;
        try {
            act.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            owned.add(uri.toString());
        } catch (SecurityException ignored) { /* A session-only provider remains usable this time. */ }
    }

    private void remove(String uri) {
        trees.remove(uri); files.remove(uri);
        if (!owned.remove(uri)) return;
        try { act.getContentResolver().releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) { }
    }

    private void forget() {
        for (String uri : new ArrayList<>(owned)) remove(uri);
        files.clear(); trees.clear(); choices.clear(); failedGrant = null;
        pending.edit().remove("reauthorize").apply();
    }
    private void reset() {
        if (working || picking) return;
        worker.execute(this::closePreview);
        forget(); selection = null; conflicts.removeAllViews();
        step = Step.PICK; save(); idle("");
    }
    void back() {
        if (picking) return;
        if (working) {
            signal.cancel();
            cancel.setEnabled(false);
            status.setText("正在取消并清理临时文件…");
        } else if (step == Step.READY) act.restartGame();
        else if (replacing) {
            reset(); replacing = false; save(); visible(panel,false);
            SomnielActivity.nativeSidebarOpen(false); act.sidebarClosed();
        } else if (hasInputs()) reset();
    }

    private void closePreview() {
        if (scan != null) {
            try { scan.close(); } catch (Exception e) { Log.w("EngageSetup","Could not close game preview"); }
            scan = null;
        }
        if (opened != null) { opened.close(); opened = null; }
    }

    private InputStream key(String name) throws IOException {
        File local = new File(new File(act.getFilesDir(), "keys"), name);
        if (local.isFile()) return new FileInputStream(local);
        try { return act.getAssets().open("private-import/" + name); }
        catch (FileNotFoundException missing) { return null; }
    }

    private void busy(String text) {
        working = true;
        panel.setKeepScreenOn(true);
        for (View v : new View[]{folder, documents, action, clear}) visible(v, false);
        conflicts.removeAllViews();
        status.setText(text); visible(status, true);
        progress.setIndeterminate(true); visible(progress,true);
        cancel.setText("取消"); cancel.setEnabled(true); visible(cancel,true);
    }

    private void startScan(boolean allowCopy) {
        selection = null; step = Step.RETRY; save();
        busy("正在扫描所选来源…");
        signal = new CancellationSignal();
        CancellationSignal job = signal;
        List<String> dirList = new ArrayList<>(trees), fileList = new ArrayList<>(files);
        Map<String,String> prefs = new HashMap<>(choices);
        worker.execute(() -> {
            closePreview();
            try (InputStream prod = key("prod.keys"); InputStream title = key("title.keys")) {
                if (prod == null) throw new IOException("缺少密钥。");
                opened = new GameDocuments(act, act.getExternalFilesDir(null), job);
                opened.load(dirList, fileList, allowCopy, new ImportProgress(job,false));
                InputStream[] keys = title == null ? new InputStream[]{prod} : new InputStream[]{prod, title};
                scan = Extractor.scan(opened.sources, keys, opened.scratch, new ImportProgress(job,true));
                publishPreview(scan.resolve(prefs), job);
            } catch (IOException | RuntimeException e) { failure(e, job); }
        });
    }

    private void publishPreview(ImportSelection result, CancellationSignal job) {
        job.throwIfCanceled();
        post(() -> {
            if (job.isCanceled()) { cancelPreview(); return; }
            selection = result;
            StringBuilder out = new StringBuilder("导入预览");
            if (result.base != null) out.append("\n本体　").append(describe(result.base));
            if (result.update != null) out.append("\n更新　").append(describe(result.update));
            if (result.targetDisplayVersion != null) {
                out.append("\n目标版本　").append(result.targetDisplayVersion).append("（导入时校验主程序与资源）");
                if ("1.0.0".equals(result.targetDisplayVersion)) {
                    out.append("\n原版 1.0.0 使用原生帧率，内置金手指需要 2.0.0。");
                    if (replacing) out.append("从新版切回原版前，建议先导出已有存档。");
                }
            }
            out.append("\nDLC　").append(result.dlc.size()).append(" 项");
            for (ImportSelection.Candidate dlc : result.dlc)
                out.append("\n　").append(String.format(Locale.ROOT,"%016X", dlc.titleId)).append("　").append(describe(dlc));
            for (String skipped : result.skipped) out.append("\n跳过　").append(skipped);
            if (result.problem != null) out.append("\n").append(result.problem);
            if (result.scratchBytes > 0) out.append(String.format(Locale.SIMPLIFIED_CHINESE,
                    "\n解压临时空间约 %.2f GB。", result.scratchBytes / 1e9));
            step = result.problem == null && result.conflicts.isEmpty() ? Step.REVIEW : Step.PICK;
            conflicts.removeAllViews();
            for (Map.Entry<String,List<ImportSelection.Candidate>> entry : result.conflicts.entrySet()) {
                List<ImportSelection.Candidate> options = entry.getValue();
                String[] names = new String[options.size()];
                for (int i = 0; i < names.length; i++)
                    names[i] = describe(options.get(i)) + "　内容指纹 " + fingerprint(options.get(i).token);
                button(conflicts, "选择冲突项　" + entry.getKey(), v ->
                        new AlertDialog.Builder(act).setTitle("选择要使用的来源").setItems(names, (d, which) -> {
                            choices.put(entry.getKey(), options.get(which).token);
                            resolveAgain();
                        }).setNegativeButton("取消", null).show());
            }
            idle(out.toString());
        });
    }

    static String fingerprint(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return String.format(Locale.ROOT, "%08X", ByteBuffer.wrap(hash).getInt());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String describe(ImportSelection.Candidate c) { return c.source + "　(v" + c.version + ")"; }
    private void resolveAgain() {
        Map<String,String> prefs = new HashMap<>(choices);
        CancellationSignal job = signal;
        busy("正在更新导入预览…");
        worker.execute(() -> {
            try { publishPreview(scan.resolve(prefs),job); }
            catch (Exception e) { failure(e,job); }
        });
    }

    private void install() {
        if (working || step != Step.REVIEW) return;
        ImportSelection chosen = selection;
        boolean replace = replacing;
        CancellationSignal job = signal;
        busy("正在准备安装…");
        worker.execute(() -> {
            try {
                File home = act.getExternalFilesDir(null);
                PortableInstall.Extraction extraction = dir -> {
                    Extractor.runSelected(chosen, dir, new ImportProgress(job,false));
                    job.throwIfCanceled();
                };
                if (replace) PortableInstall.replace(home, extraction);
                else PortableInstall.install(home, extraction);
                closePreview();
                post(() -> {
                    forget(); selection = null; replacing = false; step = Step.READY; save();
                    idle("游戏已导入。点「启动游戏」重新启动并载入本次选择。");
                });
            } catch (IOException | RuntimeException e) { failure(e,job); }
        });
    }

    private void cancelPreview() {
        worker.execute(this::closePreview);
        step = Step.RETRY;
        idle("已取消，可重新扫描或继续添加文件。");
    }

    private void failure(Exception error, CancellationSignal job) {
        closePreview();
        post(() -> {
            String detail = error.getMessage() == null ? "" : error.getMessage();
            Throwable cause = error;
            while (cause != null && !(cause instanceof GameDocuments.ReadFailure)) cause = cause.getCause();
            GameDocuments.ReadFailure unreadable = (GameDocuments.ReadFailure)cause;
            selection = null; failedGrant = null;
            step = Step.RETRY;
            if (job.isCanceled()) detail = "已取消，可重新扫描或继续添加文件。";
            else if (error instanceof GameDocuments.DirectoryLoading) step = Step.RETRY;
            else if (error instanceof GameDocuments.CopyNeeded) step = Step.COPY;
            else if (unreadable != null) {
                failedGrant = unreadable.grant;
                detail = unreadable.getMessage();
                step = Step.REAUTHORIZE;
            } else if (needsKeys(error)) {
                step = Step.KEYS;
                detail = "请选择自己的 prod.keys，以及需要时的 title.keys。应用会继续扫描已选来源。";
            } else if (detail.toLowerCase(Locale.ROOT).contains("enospc"))
                detail = "手机可用空间不足。请腾出空间后重新扫描。";
            else if (detail.isEmpty()) detail = "无法导入，请确认文件已完整复制并可读取。";
            save(); idle(detail);
        });
    }

    private static boolean needsKeys(Throwable error) {
        while (error.getCause() != null) error = error.getCause();
        String detail = String.valueOf(error.getMessage()).toLowerCase(Locale.ROOT);
        return detail.contains("密钥") || detail.contains("keys file") || detail.contains("no title key");
    }

    private void post(Runnable result) {
        act.runOnUiThread(() -> { if (!destroyed && !act.isFinishing() && !act.isDestroyed()) result.run(); });
    }
    private final class ImportProgress implements Extractor.Progress {
        final CancellationSignal job;
        final boolean scanning;
        long next;
        ImportProgress(CancellationSignal job, boolean scanning) { this.job = job; this.scanning = scanning; }
        public boolean cancelled() { return destroyed || job.isCanceled(); }
        public void update(String stage, long done, long total) {
            long now = SystemClock.elapsedRealtime();
            if (done != total && now < next) return;
            next = now + 250;
            post(() -> {
                if (!working || cancelled()) return;
                progress.setIndeterminate(total <= 0);
                progress.setProgress(total <= 0 ? 0 : (int)Math.min(1000, 1000.0 * done / total));
                status.setText(scanning || total <= 0 ? stage : String.format(Locale.SIMPLIFIED_CHINESE,
                        "%s　%.2f / %.2f GB", stage, done / 1e9, total / 1e9));
            });
        }
    }
    void destroy() {
        destroyed = true;
        if (signal != null) signal.cancel();
        worker.execute(this::closePreview);
        worker.shutdown();
    }
}
