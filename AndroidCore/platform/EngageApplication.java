package com.engage.portable;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;

/** First-run defaults for x86 Android emulators running the ARM package. */
public final class EngageApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("x86_64")) return;
        SharedPreferences prefs = getSharedPreferences("sidebar", MODE_PRIVATE);
        File dir = getExternalFilesDir(null);
        if (!prefs.getBoolean("emulator_runtime_defaults", false)) {
            if (dir != null) {
                try {
                    for (String flag : new String[]{"no_prepare", "no_movie_convert", "single_thread_pipelines"}) {
                        new File(dir, flag).createNewFile();
                    }
                    prefs.edit().putBoolean("emulator_runtime_defaults", true).apply();
                } catch (IOException failure) {
                    Log.w("Engage", "Could not initialize emulator graphics settings", failure);
                }
            }
        }
        File reset = dir == null ? null : new File(dir, "apply_emulator_defaults_once");
        boolean requested = reset != null && reset.isFile();
        if (!requested && prefs.getBoolean("emulator_defaults_set", false)) return;
        SharedPreferences.Editor editor = prefs.edit();
        putDefault(prefs, editor, "gfx_profile", 1, requested);
        putDefault(prefs, editor, "fps_target", 30, requested);
        putDefault(prefs, editor, "render_scale", 50, requested);
        putDefault(prefs, editor, "gfx_texsize", 1, requested);
        putDefault(prefs, editor, "gfx_shadows", 3, requested);
        putDefault(prefs, editor, "gfx_fxaa", 1, requested);
        if (requested || !prefs.contains("dynamic_resolution")) editor.putBoolean("dynamic_resolution", false);
        editor.putBoolean("emulator_defaults_set", true);
        if (requested) {
            if (editor.commit() && !reset.delete()) Log.w("Engage", "Could not consume the graphics preset request");
        } else {
            editor.apply();
        }
    }

    private static void putDefault(SharedPreferences prefs, SharedPreferences.Editor editor,
                                   String key, int value, boolean requested) {
        if (requested || !prefs.contains(key)) editor.putInt(key, value);
    }
}
