package dev.teton.somniel;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.Locale;
import dev.teton.somniel.extract.Extractor;
import dev.teton.somniel.extract.Source;

/** First-run import from the player's NSP, with optional recovery for missing user keys. */
final class PortableSetup {
    private static final int REQ_GAME = 0x5D13;
    // Upper end of the setup request range used by the staged activity.
    static final int REQ_PACK = REQ_GAME;
    private enum Step { GAME, KEYS, READY }
    private final SomnielActivity act;
    private final SetupDialog legacy;
    private final SharedPreferences pending;
    private final FrameLayout root;
    private final ScrollView panel;
    private final TextView status;
    private final ProgressBar progress;
    private final Button select, alternate, cancel;
    private boolean working, picking;
    private Step step = Step.GAME;
    private Uri base;
    private volatile boolean stop;

    static void recover(Context context) {
        try { PortableInstall.recover(context.getExternalFilesDir(null)); }
        catch (IOException | RuntimeException e) { Log.w("EngageSetup", "Game import recovery", e); }
    }

    PortableSetup(SomnielActivity activity) {
        act = activity;
        legacy = new SetupDialog(act);
        pending = act.getSharedPreferences("raw_game_import", Context.MODE_PRIVATE);
        root = new FrameLayout(act);
        root.addView(legacy.view(), new FrameLayout.LayoutParams(-1, -1));
        panel = new ScrollView(act);
        panel.setBackgroundColor(Color.rgb(15, 24, 37));
        panel.setFillViewport(true);
        panel.setClickable(true);
        panel.setVisibility(View.GONE);
        root.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout center = new LinearLayout(act);
        center.setGravity(Gravity.CENTER);
        center.setOrientation(LinearLayout.VERTICAL);
        panel.addView(center, new ScrollView.LayoutParams(-1, -2));
        LinearLayout form = new LinearLayout(act);
        form.setOrientation(LinearLayout.VERTICAL);
        int margin = dp(16);
        form.setPadding(margin, margin, margin, margin);
        int width = Math.min(dp(550), act.getResources().getDisplayMetrics().widthPixels);
        center.addView(form, new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = label("导入《火焰纹章 Engage》", 23);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        form.addView(title);
        TextView info = label("选择包含《火焰纹章 Engage》完整 2.0.0 游戏数据的 .nsp 文件，应用会在手机上完成导入。", 16);
        info.setPadding(0, dp(5), 0, dp(8));
        form.addView(info);
        select = button(form, "选择 2.0.0 游戏 NSP", v -> {
            if (step == Step.READY) act.restartGame();
            else choose(step == Step.KEYS ? SetupDialog.REQ_KEYS : REQ_GAME);
        });
        progress = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setVisibility(View.GONE);
        form.addView(progress, new LinearLayout.LayoutParams(-1, dp(12)));
        status = label("", 15);
        status.setVisibility(View.GONE);
        form.addView(status);
        cancel = button(form, "取消导入", v -> {
            stop = true;
            cancelPending();
        });
        cancel.setVisibility(View.GONE);
        alternate = button(form, "重新选择游戏 NSP", v -> choose(REQ_GAME));
        alternate.setVisibility(View.GONE);
        String savedBase = pending.getString("base", null);
        if (savedBase != null) {
            base = Uri.parse(savedBase);
            step = Step.KEYS;
            showStep("已保留游戏 NSP，选择自己的 prod.keys 后继续。");
        }
    }

    private int dp(int value) {
        return Math.round(value * act.getResources().getDisplayMetrics().density);
    }

    private TextView label(String text, float size) {
        TextView v = new TextView(act);
        v.setTextColor(Color.WHITE);
        v.setTextSize(size);
        v.setText(text);
        return v;
    }

    private Button button(LinearLayout parent, String text, View.OnClickListener click) {
        Button b = new Button(act);
        b.setText(text);
        b.setOnClickListener(click);
        parent.addView(b, new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    private void message(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    View view() { return root; }
    boolean isShowing() { return panel.getVisibility() == View.VISIBLE || legacy.isShowing(); }

    void show() {
        panel.setVisibility(View.VISIBLE);
        SomnielActivity.nativeSidebarOpen(true);
        select.requestFocus();
    }

    private void showLegacy() {
        if (working || picking) return;
        panel.setVisibility(View.GONE);
        legacy.show();
    }

    private void choose(int request) {
        if (working || picking) return;
        picking = true;
        select.setEnabled(false);
        alternate.setEnabled(false);
        try { act.pickFile(request, new String[]{"*/*"}, request == SetupDialog.REQ_KEYS); }
        catch (RuntimeException e) {
            picking = false;
            select.setEnabled(true);
            alternate.setEnabled(true);
            message("无法打开系统文件选择器，请确认手机已启用「文件」应用。");
        }
    }

    void onPicked(int req, int result, Intent data) {
        if (req == SetupDialog.REQ_KEYS && step == Step.KEYS && !legacy.isShowing()) {
            picking = false;
            select.setEnabled(true);
            alternate.setEnabled(true);
            if (result != Activity.RESULT_OK || data == null) return;
            if (legacy.onPicked(req, result, data)) startImport();
            else message("未能导入所选密钥，请重新选择自己的 prod.keys 或 title.keys。");
            return;
        }
        if (req != REQ_GAME) {
            if (!legacy.isShowing()) showLegacy();
            legacy.onPicked(req, result, data);
            return;
        }
        picking = false;
        if (working || step == Step.READY) return;
        select.setEnabled(true);
        alternate.setEnabled(true);
        if (result != Activity.RESULT_OK) return;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equalsIgnoreCase(uri.getScheme())) {
            message("没有收到可读取的文件，请通过系统文件选择器重新选择。");
            return;
        }
        clearPending();
        base = uri;
        step = Step.GAME;
        startImport();
    }

    private void startImport() {
        working = true;
        stop = false;
        panel.setKeepScreenOn(true);
        select.setEnabled(false);
        alternate.setVisibility(View.GONE);
        cancel.setVisibility(View.VISIBLE);
        cancel.setEnabled(true);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        message("正在读取游戏文件…");
        File home = act.getExternalFilesDir(null);
        Uri selectedBase = base;
        new Thread(() -> importGame(home, selectedBase), "EngageNspImport").start();
    }

    private void cancelPending() {
        cancel.setEnabled(false);
        message("正在取消并清理临时文件…");
    }

    private InputStream key(String name) throws IOException {
        File local = new File(new File(act.getFilesDir(), "keys"), name);
        if (local.isFile()) return new FileInputStream(local);
        try { return act.getAssets().open("private-import/" + name); }
        catch (FileNotFoundException missing) { return null; }
    }

    private static final class MissingKeys extends IOException {}

    private ParcelFileDescriptor.AutoCloseInputStream openGame(Uri uri) throws IOException {
        ParcelFileDescriptor descriptor = act.getContentResolver().openFileDescriptor(uri, "r");
        if (descriptor == null) throw new FileNotFoundException();
        return new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
    }

    private void importGame(File home, Uri uri) {
        try {
            PortableInstall.install(home, dir -> {
                try (ParcelFileDescriptor.AutoCloseInputStream file = openGame(uri);
                     InputStream prod = key("prod.keys");
                     InputStream title = key("title.keys")) {
                    if (prod == null) throw new MissingKeys();
                    Source source = new Source.Channel(file.getChannel(), false);
                    InputStream[] keys = title == null ? new InputStream[]{prod} : new InputStream[]{prod, title};
                    Extractor.runSingle(source, null, keys, dir, new ImportProgress());
                    if (stop) throw new InterruptedIOException("已取消导入。");
                }
            });
            act.runOnUiThread(() -> finishImport(Step.READY, "游戏已导入。点「启动游戏」进入游戏。"));
        } catch (MissingKeys missing) {
            act.runOnUiThread(() -> finishImport(Step.KEYS, "此安装包未预置密钥。选择自己的 prod.keys 后，应用会继续导入刚才的游戏 NSP。"));
        } catch (Extractor.NeedUpdateException wrongVersion) {
            act.runOnUiThread(() -> finishImport(Step.GAME, "这个文件缺少可运行的完整 2.0.0 数据。请选择包含游戏本体和 2.0.0 内容的同一个 NSP 文件。"));
        } catch (IOException | RuntimeException e) {
            String detail = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
            String reason;
            Step next = Step.GAME;
            if (e instanceof SecurityException || e instanceof FileNotFoundException)
                reason = "无法读取所选文件。请将 NSP 保存在手机本地，再通过文件选择器打开。";
            else if (detail.contains("space") || detail.contains("enospc") || detail.contains("空间不足"))
                reason = "手机可用空间不足。请腾出存储空间，再重新导入 NSP。";
            else if (detail.contains("key") || detail.contains("密钥")) {
                reason = "现有密钥无法读取这个 NSP。可重新选择自己的 prod.keys，以及需要时的 title.keys。";
                next = Step.KEYS;
            } else
                reason = "导入失败。请确认所选文件是本游戏完整的 2.0.0 NSP，且已经完整复制到手机。";
            Step retry = next;
            act.runOnUiThread(() -> finishImport(retry, reason));
        }
    }

    private final class ImportProgress implements Extractor.Progress {
        private long nextUpdate;

        public boolean cancelled() { return stop; }
        public void update(String stage, long done, long total) {
            long now = SystemClock.elapsedRealtime();
            if (done != total && now < nextUpdate) return;
            nextUpdate = now + 250;
            act.runOnUiThread(() -> {
                if (!working || stop || act.isDestroyed()) return;
                progress.setIndeterminate(total <= 0);
                if (total <= 0) { message("正在识别游戏版本并读取数据…"); return; }
                progress.setProgress((int) Math.min(1000, done * 1000 / total));
                message(String.format(Locale.SIMPLIFIED_CHINESE, "正在导入游戏  %.1f / %.1f GB", done / 1e9, total / 1e9));
            });
        }
    }

    private void rememberBase() {
        // Only hold the URI across process death when the player has to supply a key.
        if (base == null || pending.contains("base")) return;
        try {
            boolean alreadyHeld = false;
            for (android.content.UriPermission permission : act.getContentResolver().getPersistedUriPermissions()) {
                if (permission.getUri().equals(base) && permission.isReadPermission()) alreadyHeld = true;
            }
            act.getContentResolver().takePersistableUriPermission(base, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            pending.edit().putString("base", base.toString()).putBoolean("own_grant", !alreadyHeld).apply();
        } catch (SecurityException ignored) { /* The current activity still holds the picker grant. */ }
    }

    private void clearPending() {
        String uri = pending.getString("base", null);
        if (uri != null && pending.getBoolean("own_grant", false)) {
            try { act.getContentResolver().releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { /* The provider may already have revoked the URI. */ }
        }
        pending.edit().clear().apply();
    }

    private void finishImport(Step next, String text) {
        if (act.isDestroyed() || act.isFinishing()) return;
        working = false;
        if (stop && next != Step.READY) {
            next = Step.GAME;
            text = "已取消导入，可重新选择游戏 NSP。";
        }
        step = next;
        if (step == Step.KEYS) rememberBase();
        else { clearPending(); base = null; }
        panel.setKeepScreenOn(false);
        progress.setVisibility(View.GONE);
        cancel.setVisibility(View.GONE);
        showStep(text);
    }

    private void showStep(String text) {
        select.setEnabled(true);
        alternate.setEnabled(true);
        alternate.setVisibility(step == Step.KEYS ? View.VISIBLE : View.GONE);
        select.setText(step == Step.READY ? "启动游戏" : step == Step.KEYS ? "选择自己的密钥文件" : "重新选择 2.0.0 游戏 NSP");
        message(text);
        select.requestFocus();
    }

    void destroy() { stop = true; }
}
