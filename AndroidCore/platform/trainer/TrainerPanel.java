package dev.teton.somniel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** In-game touch controls. Only the game thread commits queued edits. */
final class TrainerPanel {
    static native long[] nativeState();
    static native String[] nativeRoster();
    static native boolean nativeApply(boolean character, long token, long fieldOrId, int target);
    static native void nativeFactor(boolean sp, int factor);
    static native int[] nativeCheatValues();
    static native boolean nativeSetCheat(int slot, int value);

    private static final String[] TABS = {"军队资源", "角色 SP", "获取倍率", "金手指"};
    private static final String[] RESOURCES = {"金钱", "羁绊碎片", "铁晶石", "钢晶石", "银晶石"};
    private static final int[] FACTORS = {1, 2, 4, 8};
    private static final long[] EMPTY_STATE = new long[11];

    private static final class CheatOption {
        final int slot;
        final String name;
        final int[] choices;

        CheatOption(int slot, String name, int... choices) {
            this.slot = slot;
            this.name = name;
            this.choices = choices;
        }
    }

    // Slots follow Trainer/cheats/trainer_cheats.h; group order follows the desktop menu.
    private static final String[] CHEAT_GROUPS = {
        "战斗判定", "行动与移动", "成长与转职", "道具与资源", "纹章士与支援", "据点活动"
    };
    private static final CheatOption[][] CHEATS = {
        {
            new CheatOption(8, "我方必定命中"),
            new CheatOption(9, "我方必定必杀"),
            new CheatOption(10, "我方必定回避"),
            new CheatOption(11, "敌军攻击不造成伤害"),
            new CheatOption(12, "对敌额外伤害", 0, 2, 5, 8)
        }, {
            new CheatOption(4, "无限行动"),
            new CheatOption(5, "我方额外移动格数", 0, 2, 5, 16),
            new CheatOption(6, "连锁攻击无视距离"),
            new CheatOption(7, "时光回溯次数不减")
        }, {
            new CheatOption(0, "每次战斗结算 100 经验"),
            new CheatOption(1, "升级时九项属性各增加", 0, 1, 3),
            new CheatOption(2, "转职无需证书"),
            new CheatOption(3, "转职无视资质要求")
        }, {
            new CheatOption(13, "库存道具数量 999"),
            new CheatOption(14, "道具数量不减"),
            new CheatOption(15, "携带道具使用次数不减"),
            new CheatOption(16, "金钱不减"),
            new CheatOption(17, "羁绊碎片不减"),
            new CheatOption(18, "三种晶石不减"),
            new CheatOption(19, "SP 不减")
        }, {
            new CheatOption(20, "结合能量不减"),
            new CheatOption(21, "维持结合状态"),
            new CheatOption(22, "结合技能无限使用"),
            new CheatOption(23, "羁绊戒指精炼必为 S 级"),
            new CheatOption(24, "解除纹章士牵绊等级上限"),
            new CheatOption(25, "支援点数快速提升"),
            new CheatOption(26, "牵绊等级快速提升"),
            new CheatOption(27, "解锁全部支援对话"),
            new CheatOption(28, "解锁全部牵绊对话")
        }, {
            new CheatOption(29, "锻炼次数不减"),
            new CheatOption(33, "锻炼小游戏完美完成"),
            new CheatOption(30, "钓鱼次数不减"),
            new CheatOption(34, "钓鱼快速上钩"),
            new CheatOption(35, "轻松垂钓"),
            new CheatOption(31, "料理不限次数"),
            new CheatOption(32, "料理无需食材")
        }
    };

    private final Activity activity;
    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AlertDialog dialog;
    private final LinearLayout content;
    private final Button[] tabs = new Button[TABS.length];
    private final View[] pages = new View[TABS.length];
    private final Button[] factors = new Button[2];
    private final Editor resources, characters;
    private final CheatPage cheats;
    private final TextView availability;
    private long[] state = EMPTY_STATE;
    private String[] roster = {"0"};
    private long rosterToken;
    private int page;

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new TrainerPanel(activity).open();
    }

    private TrainerPanel(Activity activity) {
        this.activity = activity;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        context = builder.getContext();
        ScrollView scroll = new ScrollView(context);
        content = column();
        content.setPadding(dp(16), dp(4), dp(16), dp(4));
        content.setFocusableInTouchMode(true);
        scroll.addView(content);
        LinearLayout nav = row();
        content.addView(nav);
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            tabs[i] = button(TABS[i], v -> selectPage(index));
            tabs[i].setPadding(dp(4), tabs[i].getPaddingTop(), dp(4), tabs[i].getPaddingBottom());
            nav.addView(tabs[i], weight());
        }
        availability = label(content);
        resources = new Editor(false);
        characters = new Editor(true);
        pages[0] = resources.layout;
        pages[1] = characters.layout;
        LinearLayout gainPage = column();
        pages[2] = gainPage;
        for (int i = 0; i < factors.length; i++) {
            final boolean sp = i == 1;
            factors[i] = button("", v -> chooseFactor(sp));
            gainPage.addView(factors[i]);
        }
        label(gainPage).setText("倍率作用于后续奖励，每次启动恢复为 1 倍。");
        cheats = new CheatPage();
        pages[3] = cheats.layout;
        for (View item : pages) content.addView(item);
        dialog = builder.setTitle("数值与资源").setView(scroll)
                .setPositiveButton("关闭", null).create();
        dialog.setOnDismissListener(d -> handler.removeCallbacks(poll));
    }

    private void open() {
        dialog.show();
        if (dialog.getWindow() != null)
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        content.requestFocus();
        selectPage(0);
        handler.postDelayed(poll, 500);
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!dialog.isShowing() || activity.isDestroyed()) return;
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    private void selectPage(int index) {
        closeKeyboard();
        page = index;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
            tabs[i].setEnabled(i != page);
        }
        refresh();
    }

    private void refresh() {
        long[] next = nativeState();
        if (next == null || next.length != 11) next = EMPTY_STATE;
        if (next[0] != state[0] || next[1] != state[1]) {
            resources.reset();
            characters.reset();
            rosterToken = 0;
            roster = new String[]{"0"};
        }
        state = next;
        boolean supported = state[0] != 0;
        if (page == 3) cheats.refresh(supported);
        if (page == 1 && supported) {
            String[] fresh = nativeRoster();
            if (fresh == null || fresh.length == 0 || (fresh.length - 1) % 3 != 0)
                fresh = new String[]{"0"};
            long token = Long.parseLong(fresh[0]);
            if (token != rosterToken) characters.reset();
            roster = fresh;
            rosterToken = token;
            if (characters.selected && rosterIndex(characters.id) == -1) characters.reset();
        }
        String reason = "";
        if (!supported) reason = "数值与资源和金手指需要游戏 2.0.0。使用该版本时，请先载入游戏。";
        else if (page == 0 && state[1] == 0) reason = "载入存档并进入据点、世界地图或战场后即可编辑。";
        else if (page == 1 && (rosterToken == 0 || roster.length == 1))
            reason = "尚未读取到队伍名单，请在进入地图或据点后查看。";
        else if (page == 3 && cheats.values == null) reason = "当前游戏的金手指尚未就绪。";
        setLabel(availability, reason);
        availability.setVisibility(reason.isEmpty() ? View.GONE : View.VISIBLE);
        if (page == 0) resources.render();
        if (page == 1) characters.render();
        if (page == 2) {
            for (int i = 0; i < factors.length; i++) {
                setLabel(factors[i], (i == 0 ? "经验倍率" : "SP 倍率")
                        + "　" + (supported ? state[7 + i] + " 倍" : "—"));
                factors[i].setEnabled(supported);
            }
        }
    }

    private int rosterIndex(long id) {
        for (int i = 1; i < roster.length; i += 3)
            if (Long.parseLong(roster[i]) == id) return i;
        return -1;
    }

    private String characterName(int i) {
        String name = roster[i + 1];
        return name == null || name.isEmpty() ? "角色 " + (1 + (i - 1) / 3) : name;
    }

    private void chooseFactor(boolean sp) {
        int current = -1;
        String[] labels = new String[FACTORS.length];
        for (int i = 0; i < FACTORS.length; i++) {
            labels[i] = FACTORS[i] + " 倍";
            if (state[sp ? 8 : 7] == FACTORS[i]) current = i;
        }
        new AlertDialog.Builder(context).setTitle(sp ? "SP 倍率" : "经验倍率")
                .setSingleChoiceItems(labels, current, (d, which) -> {
                    if (state[0] != 0) nativeFactor(sp, FACTORS[which]);
                    d.dismiss();
                    refresh();
                }).setNegativeButton("取消", null).show();
    }

    private final class CheatPage {
        final LinearLayout layout = column();
        final Button category = button("", v -> chooseGroup());
        final LinearLayout options = column();
        final TextView message;
        int group;
        int[] values;

        CheatPage() {
            layout.addView(category);
            message = label(layout);
            layout.addView(options);
            label(layout).setText("每次启动游戏时，所有金手指默认关闭。");
            showGroup(0);
        }

        void chooseGroup() {
            new AlertDialog.Builder(context).setTitle("金手指分类")
                    .setSingleChoiceItems(CHEAT_GROUPS, group, (d, which) -> {
                        d.dismiss();
                        showGroup(which);
                        TrainerPanel.this.refresh();
                    }).setNegativeButton("取消", null).show();
        }

        void showGroup(int index) {
            group = index;
            category.setText("分类　" + CHEAT_GROUPS[group] + "　▾");
            message.setVisibility(View.GONE);
            options.removeAllViews();
            for (CheatOption option : CHEATS[group]) {
                if (option.choices.length == 0) {
                    CheckBox toggle = new CheckBox(context);
                    toggle.setText(option.name);
                    toggle.setMinHeight(dp(44));
                    toggle.setOnClickListener(v -> apply(option, toggle.isChecked() ? 1 : 0));
                    options.addView(toggle);
                } else {
                    options.addView(button(option.name, v -> chooseValue(option)));
                }
            }
        }

        int current(CheatOption option) {
            return values != null && option.slot < values.length ? values[option.slot] : -1;
        }

        void refresh(boolean supported) {
            values = supported ? nativeCheatValues() : null;
            CheatOption[] items = CHEATS[group];
            for (int i = 0; i < items.length; i++) {
                CheatOption option = items[i];
                int value = current(option);
                View row = options.getChildAt(i);
                row.setEnabled(value >= 0);
                if (row instanceof CheckBox) {
                    ((CheckBox) row).setChecked(value == 1);
                } else {
                    setLabel((Button) row, option.name + "　" + valueLabel(value) + "　▾");
                }
            }
        }

        String valueLabel(int value) {
            if (value < 0) return "—";
            return value == 0 ? "正常" : "+" + value;
        }

        void chooseValue(CheatOption option) {
            String[] labels = new String[option.choices.length];
            int selected = -1;
            for (int i = 0; i < labels.length; i++) {
                labels[i] = valueLabel(option.choices[i]);
                if (current(option) == option.choices[i]) selected = i;
            }
            new AlertDialog.Builder(context).setTitle(option.name)
                    .setSingleChoiceItems(labels, selected, (d, which) -> {
                        d.dismiss();
                        apply(option, option.choices[which]);
                    }).setNegativeButton("取消", null).show();
        }

        void apply(CheatOption option, int target) {
            boolean accepted = nativeSetCheat(option.slot, target);
            TrainerPanel.this.refresh();
            boolean confirmed = accepted && current(option) == target;
            message.setVisibility(confirmed ? View.GONE : View.VISIBLE);
            if (!confirmed) setLabel(message, "未能应用「" + option.name + "」，请稍后重试。");
        }
    }

    private final class Editor {
        final boolean character;
        final LinearLayout layout;
        final Button choose, apply;
        final TextView current, message;
        final EditText input;
        long id;
        boolean selected, submitted;

        Editor(boolean character) {
            this.character = character;
            layout = column();
            choose = button("", v -> chooseItem());
            layout.addView(choose);
            current = label(layout);
            LinearLayout controls = row();
            layout.addView(controls);
            input = new EditText(context);
            input.setSingleLine();
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    | EditorInfo.IME_FLAG_NO_FULLSCREEN);
            input.setContentDescription(character ? "目标 SP" : "目标数量");
            controls.addView(input, weight());
            apply = button("应用", v -> submit());
            controls.addView(apply);
            message = label(layout);
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    submitted = false;
                    setLabel(message, "");
                }
                @Override public void afterTextChanged(Editable s) {}
            });
        }

        long token() { return character ? rosterToken : state[1]; }

        void reset() {
            selected = false;
            submitted = false;
            input.setText("");
            input.setError(null);
            message.setText("");
        }

        int maximum() { return !character && id < 2 ? 9999999 : 9999; }

        void chooseItem() {
            final long shownToken = token();
            if (shownToken == 0) return;
            final int count = character ? (roster.length - 1) / 3 : RESOURCES.length;
            final long[] ids = new long[count];
            String[] names = new String[count];
            int active = -1;
            for (int i = 0; i < count; i++) {
                int r = 1 + 3 * i;
                ids[i] = character ? Long.parseLong(roster[r]) : i;
                names[i] = character ? characterName(r) + "　" + roster[r + 2] + " SP" : RESOURCES[i];
                if (selected && ids[i] == id) active = i;
            }
            closeKeyboard();
            new AlertDialog.Builder(context).setTitle(character ? "选择角色" : "选择资源")
                    .setSingleChoiceItems(names, active, (d, which) -> {
                        d.dismiss();
                        refresh();
                        if (shownToken != token() || (character && rosterIndex(ids[which]) == -1)) return;
                        if (!selected || id != ids[which]) reset();
                        id = ids[which];
                        selected = true;
                        render();
                    }).setNegativeButton("取消", null).show();
        }

        void render() {
            long status = state[character ? 10 : 9];
            boolean ready = state[0] != 0 && token() != 0 && (!character || roster.length > 1);
            int r = character && selected ? rosterIndex(id) : -1;
            String name = selected ? (character ? characterName(r) : RESOURCES[(int) id]) : "";
            setLabel(choose, selected ? name + "　▾" : (character ? "选择角色" : "选择资源"));
            choose.setEnabled(ready && status != 1);
            String value = selected ? (character ? roster[r + 2] : Long.toString(state[2 + (int) id])) : "—";
            setLabel(current, (character ? "当前 SP　" : "当前数量　") + value);
            String hint = (character ? "目标 SP" : "目标数量") + (selected ? "（0–" + maximum() + "）" : "");
            if (!TextUtils.equals(input.getHint(), hint)) input.setHint(hint);
            input.setEnabled(ready && selected && status != 1);
            apply.setEnabled(ready && selected && status != 1);
            if (submitted) {
                if (status == 2) setLabel(message, "已应用。可在游戏内保存进度。");
                else if (status == -1) setLabel(message, "未应用。请核对当前存档后重试。");
                else setLabel(message, "等待游戏确认…");
            }
        }

        void submit() {
            String text = input.getText().toString().trim();
            int value;
            try { value = Integer.parseInt(text); }
            catch (NumberFormatException e) { value = -1; }
            if (value < 0 || value > maximum()) {
                input.setError("请输入 0 到 " + maximum() + " 之间的整数");
                return;
            }
            closeKeyboard();
            submitted = nativeApply(character, token(), id, value);
            if (!submitted) message.setText("未提交。请核对当前存档和数值后重试。");
            refresh();
        }
    }

    private static void setLabel(TextView view, String text) {
        if (!TextUtils.equals(view.getText(), text)) view.setText(text);
    }

    private void closeKeyboard() {
        InputMethodManager ime = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (ime != null && content.getWindowToken() != null)
            ime.hideSoftInputFromWindow(content.getWindowToken(), 0);
        content.requestFocus();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private Button button(String name, View.OnClickListener action) {
        Button b = new Button(context);
        b.setText(name);
        b.setAllCaps(false);
        b.setOnClickListener(action);
        return b;
    }

    private TextView label(LinearLayout parent) {
        TextView v = new TextView(context);
        v.setTextSize(15);
        v.setPadding(dp(4), dp(4), dp(4), dp(4));
        parent.addView(v);
        return v;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
