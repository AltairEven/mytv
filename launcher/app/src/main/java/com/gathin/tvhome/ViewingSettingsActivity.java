package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.view.Gravity;
import android.text.TextWatcher;
import android.text.Editable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.List;
import java.util.function.Consumer;

/** PIN gate and remote-friendly native time pickers. Never displays a stored PIN or a reset shortcut. */
public final class ViewingSettingsActivity extends Activity {
    static final String ACTION_VERIFY_LIBRARY_PIN = "com.gathin.tvhome.action.VERIFY_LIBRARY_PIN";
    private LinearLayout rows;
    private SharedPreferences prefs;
    private String authorizedDigest = "";
    private long expires;
    private ViewingRules originalRules;
    private ViewingRules.Day[] days;
    private boolean enabled;
    private boolean verifying;
    private int loginGeneration;
    private EditText pinInput;
    private Button pinSubmit;
    private int selectedDays;
    private boolean bulkEditing;
    private ViewingRules.Day editRule;
    private ViewingRules.Period editPeriod;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = ViewingPolicy.prefs(this);
    }

    @Override protected void onResume() { super.onResume(); login(); }
    @Override protected void onPause() {
        loginGeneration++;
        super.onPause();
    }
    @Override protected void onStop() {
        expires = 0; authorizedDigest = "";
        super.onStop();
    }

    private void page(String title) {
        pinInput = null; pinSubmit = null;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); scroll.setBackground(ViewingUi.background());
        rows = new LinearLayout(this); rows.setOrientation(LinearLayout.VERTICAL);
        int horizontal = ViewingUi.dp(this, 48), vertical = ViewingUi.dp(this, 24);
        rows.setPadding(horizontal, vertical, horizontal, vertical);
        scroll.addView(rows); setContentView(scroll);
        TextView eyebrow = ViewingUi.text(this, "观看管理", 14, ViewingUi.ACCENT);
        rows.addView(eyebrow); label(title, 28);
    }

    private TextView label(String text, int size) {
        TextView view = ViewingUi.text(this, text, size, size >= 24 ? ViewingUi.TEXT : ViewingUi.MUTED);
        view.setPadding(0, ViewingUi.dp(this, 5), 0, ViewingUi.dp(this, 10));
        rows.addView(view); return view;
    }

    private Button makeButton(String text, Runnable action) {
        Button view = new Button(this); view.setText(text); ViewingUi.button(view);
        view.setOnClickListener(v -> action.run()); return view;
    }

    private Button button(String text, Runnable action) {
        Button view = makeButton(text, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = ViewingUi.dp(this, 10); rows.addView(view, params); return view;
    }

    private void login() {
        final int generation = ++loginGeneration;
        final boolean forLibrary = ACTION_VERIFY_LIBRARY_PIN.equals(getIntent().getAction());
        final String unlock = forLibrary ? getString(R.string.viewing_open_library) : "解锁设置";
        expires = 0; authorizedDigest = "";
        if (!ViewingUi.allowPreviewCapture((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0, getPackageName()))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        page("家长验证");
        label(forLibrary ? getString(R.string.viewing_library_pin_prompt) : "输入 6 位管理 PIN，调整观看时间与每日额度。", 18);
        LinearLayout content = new LinearLayout(this); content.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout introduction = new LinearLayout(this); introduction.setOrientation(LinearLayout.VERTICAL);
        introduction.setPadding(0, 0, ViewingUi.dp(this, 48), 0);
        introduction.addView(ViewingUi.text(this, forLibrary ? getString(R.string.app_library) : "让观看\n更有节奏", 42, ViewingUi.TEXT));
        TextView description = ViewingUi.text(this, forLibrary ? getString(R.string.viewing_library_pin_help)
                : "为每天安排合适的观看时间。\n设置受 PIN 保护，取消即可返回。", 19, ViewingUi.MUTED);
        description.setPadding(0, ViewingUi.dp(this, 24), 0, ViewingUi.dp(this, 24)); introduction.addView(description);
        introduction.addView(ViewingUi.text(this, "使用遥控器数字键或键盘输入\n输入完成后确认解锁", 16, ViewingUi.ACCENT));
        content.addView(introduction, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL);
        int inset = ViewingUi.dp(this, 20); panel.setPadding(inset, inset, inset, inset);
        panel.setBackground(ViewingUi.panel(this, 0xc5102737, 0x6688aeb7, 24));
        content.addView(panel, new LinearLayout.LayoutParams(ViewingUi.dp(this, 420), -2));
        rows.addView(content, new LinearLayout.LayoutParams(-1, -2));
        if (prefs.getString("digest", "").isEmpty()) {
            panel.addView(ViewingUi.text(this, "请先通过项目初始化管理 PIN。", 20, ViewingUi.MUTED)); return;
        }
        EditText input = new EditText(this);
        input.setTextColor(0xffffffff); input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setTransformationMethod(new android.text.method.ReplacementTransformationMethod() {
            @Override protected char[] getOriginal() { return "0123456789".toCharArray(); }
            @Override protected char[] getReplacement() { return "••••••••••".toCharArray(); }
        });
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setTextSize(28); input.setGravity(Gravity.CENTER);
        input.setHint("输入 6 位 PIN"); input.setHintTextColor(ViewingUi.MUTED);
        input.setShowSoftInputOnFocus(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        input.setPadding(ViewingUi.dp(this, 16), ViewingUi.dp(this, 10), ViewingUi.dp(this, 16), ViewingUi.dp(this, 10));
        input.setBackground(ViewingUi.panel(this, 0x99132b3e, ViewingUi.ACCENT, 12));
        panel.addView(input, new LinearLayout.LayoutParams(-1, ViewingUi.dp(this, 64))); pinInput = input;
        TextView feedback = ViewingUi.text(this, "数字键输入 · 退格键删除", 16, ViewingUi.MUTED);
        feedback.setGravity(Gravity.CENTER); feedback.setMinHeight(ViewingUi.dp(this, 48)); panel.addView(feedback);
        Button submit = makeButton(unlock, () -> {}); pinSubmit = submit;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, ViewingUi.dp(this, 50));
        sp.topMargin = ViewingUi.dp(this, 10); panel.addView(submit, sp);
        Button back = makeButton("返回桌面", this::finish);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, ViewingUi.dp(this, 46));
        bp.topMargin = ViewingUi.dp(this, 8); panel.addView(back, bp);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (text.length() == 6 && !verifying) submit.requestFocus();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        submit.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_DEL || verifying) return false;
            input.requestFocus();
            input.setSelection(input.length());
            return input.dispatchKeyEvent(event);
        });
        View.OnClickListener check = v -> {
            if (verifying) return;
            feedback.setTextColor(0xffffb6b6);
            long retry = PinVerifier.cooldownLeft(prefs.getLong("retry_after", 0), System.currentTimeMillis());
            if (retry > 0) { feedback.setText("尝试过多，请 " + ((retry + 999) / 1000) + " 秒后重试"); return; }
            char[] candidate = new char[input.length()];
            input.getText().getChars(0, candidate.length, candidate, 0);
            input.getText().clear();
            if (candidate.length != 6) { Arrays.fill(candidate, '\0'); feedback.setText("请输入 6 位 PIN"); input.requestFocus(); return; }
            String salt = prefs.getString("salt", ""), digest = prefs.getString("digest", "");
            verifying = true; input.setEnabled(false); submit.setEnabled(false); submit.setText("验证中…");
            new Thread(() -> {
                boolean valid;
                try { valid = PinVerifier.verify(candidate, salt, digest); }
                catch (Exception error) { valid = false; Arrays.fill(candidate, '\0'); }
                final boolean accepted = valid;
                runOnUiThread(() -> {
                    verifying = false;
                    if (isFinishing() || isDestroyed() || generation != loginGeneration) return;
                    input.setEnabled(true); submit.setEnabled(true); submit.setText(unlock);
                    if (accepted && digest.equals(prefs.getString("digest", ""))) {
                        prefs.edit().putInt("failures", 0).putLong("retry_after", 0).apply();
                        if (forLibrary) {
                            setResult(RESULT_OK);
                            finish();
                            return;
                        }
                        authorizedDigest = digest; expires = SystemClock.elapsedRealtime() + 300000;
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                        originalRules = new ViewingPolicy(this).rules;
                        days = originalRules.days.clone();
                        enabled = originalRules.enabled;
                        pinInput = null; pinSubmit = null; editor();
                    } else {
                        int failures = prefs.getInt("failures", 0) + 1;
                        prefs.edit().putInt("failures", failures >= 5 ? 0 : failures)
                                .putLong("retry_after", failures >= 5 ? System.currentTimeMillis() + PinVerifier.COOLDOWN_MS : 0).apply();
                        feedback.setText(failures >= 5 ? "PIN 错误，暂停尝试 30 秒" : "PIN 错误，请重新输入");
                        input.requestFocus();
                    }
                });
            }, "pin-check").start();
        };
        submit.setOnClickListener(check);
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE) { check.onClick(submit); return true; } return false;
        });
        input.requestFocus();
    }

    private boolean authorized() {
        if (SystemClock.elapsedRealtime() < expires && !authorizedDigest.isEmpty()
                && authorizedDigest.equals(prefs.getString("digest", ""))) return true;
        login(); return false;
    }

    private void editor() {
        page("电视时间管控");
        label("可单独设置，也可多天共用一份配置 · 每天额度独立计算", 16);
        button(getString(R.string.viewing_authorization_title), () -> { if (authorized()) editAuthorization(); });
        LinearLayout actions = new LinearLayout(this);
        Button toggle = makeButton(enabled ? "时间管控：已启用（点击关闭）" : "时间管控：未启用（点击开启）", () -> {
            if (authorized()) { enabled = !enabled; editor(); }
        });
        Button batch = makeButton("多天统一设置", () -> { if (authorized()) { selectedDays = 0; chooseDays(); } });
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -2, 1);
        left.setMargins(0, 0, ViewingUi.dp(this, 12), ViewingUi.dp(this, 10)); actions.addView(toggle, left);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1);
        right.bottomMargin = ViewingUi.dp(this, 10); actions.addView(batch, right); rows.addView(actions);
        for (int row=0;row<4;row++) {
            LinearLayout pair = new LinearLayout(this);
            for (int col=0;col<2;col++) {
                final int day = row*2+col;
                if (day>=7) { pair.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1)); continue; }
                ViewingRules.Day rule = days[day];
                String mode = !rule.periods.isEmpty() ? getString(R.string.viewing_period_summary, rule.periods.size())
                        : ViewingRules.QUOTA.equals(rule.mode) ? "累计 " + rule.quotaMinutes + " 分钟" : getString(R.string.viewing_period_mode_windows);
                String summary = ViewingPolicy.DAY_NAMES[day] + "   ·   " + mode
                        + "\n管控 " + (rule.controlled.isEmpty() ? "未设置" : rule.controlled)
                        + "  /  范围外" + (rule.outsideAllowed ? "可用" : "不可用");
                Button card = makeButton(summary, () -> { if (authorized()) beginRuleEdit(1 << day, false); });
                card.setTextSize(16); card.setMaxLines(3); card.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.setContentDescription(summary); card.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewingUi.dp(this, 88), 1);
                cp.setMargins(0, 0, ViewingUi.dp(this, col==0 ? 12 : 0), ViewingUi.dp(this, 10)); pair.addView(card, cp);
            }
            rows.addView(pair);
        }
        button("保存全部规则", () -> {
            if (!authorized()) return;
            try {
                ViewingRules rules = new ViewingRules(enabled, days);
                Runnable save = () -> {
                    if (!authorized()) return;
                    try {
                        ViewingPolicy.save(this, rules);
                        int today = java.time.LocalDate.now().getDayOfWeek().getValue() - 1;
                        Toast.makeText(this, ViewingBatchEdit.restartsPeriodUsage(originalRules.days[today], rules.days[today])
                                ? R.string.viewing_saved_period_restart : R.string.viewing_saved, Toast.LENGTH_LONG).show();
                        finish();
                    } catch (RuntimeException error) { error(error); }
                };
                int closed = enabled ? rules.unavailableDays() : 0;
                if (closed != 0)
                    ViewingUi.show(new AlertDialog.Builder(this)
                            .setMessage(getString(R.string.viewing_save_unavailable_days, selectionName(closed)))
                            .setPositiveButton("保存", (dialog, which) -> save.run()).setNegativeButton("取消", null));
                else save.run();
            } catch (IllegalArgumentException error) { error(error); }
        });
        button("取消修改并返回", this::finish);
    }

    private void editAuthorization() {
        boolean replacing = ViewingGuard.authorizationDecision() != null;
        page(getString(R.string.viewing_authorization_title));
        label(getString(R.string.viewing_authorization_instructions), 18);
        if (replacing) label(getString(R.string.viewing_authorization_replace), 16);

        EditText duration = new EditText(this);
        duration.setSingleLine(true);
        duration.setInputType(InputType.TYPE_CLASS_NUMBER);
        duration.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(3)});
        duration.setShowSoftInputOnFocus(false);
        duration.setSelectAllOnFocus(true);
        duration.setGravity(Gravity.CENTER);
        duration.setTextColor(ViewingUi.TEXT);
        duration.setTextSize(28);
        duration.setContentDescription(getString(R.string.viewing_authorization_minutes));
        duration.setText(String.format(Locale.ROOT, "%d", 30));
        duration.setBackground(ViewingUi.panel(this, 0x99132b3e, ViewingUi.ACCENT, 12));
        LinearLayout.LayoutParams input = new LinearLayout.LayoutParams(ViewingUi.dp(this, 220), ViewingUi.dp(this, 64));
        input.bottomMargin = ViewingUi.dp(this, 16);
        rows.addView(duration, input);

        Button confirm = button(getString(R.string.viewing_authorization_confirm), () -> {
            if (!authorized()) return;
            int minutes = enteredMinutes(duration);
            if (minutes < 1 || minutes > ViewingAuthorization.MAX_MINUTES) {
                duration.setError(getString(R.string.viewing_authorization_range));
                duration.requestFocus();
            } else if (ViewingGuard.startAuthorization(minutes)) {
                finishAuthorization();
            } else {
                Toast.makeText(this, R.string.viewing_authorization_guard_unavailable, Toast.LENGTH_LONG).show();
            }
        });
        duration.setOnKeyListener((v, key, event) -> {
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    int step = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                    int minutes = Math.max(1, Math.min(ViewingAuthorization.MAX_MINUTES, enteredMinutes(duration) + step));
                    duration.setText(String.format(Locale.ROOT, "%d", minutes));
                    duration.selectAll();
                }
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_UP) confirm.requestFocus();
                return true;
            }
            return false;
        });
        if (replacing) button(getString(R.string.viewing_authorization_end), () -> {
            if (!authorized()) return;
            ViewingGuard.endAuthorization();
            finishAuthorization();
        });
        button(getString(android.R.string.cancel), () -> { if (authorized()) editor(); });
        duration.requestFocus();
    }

    private void finishAuthorization() {
        if (ViewingBatchEdit.hasUnsavedChanges(originalRules, enabled, days)) {
            editor();
            Toast.makeText(this, R.string.viewing_authorization_draft_kept, Toast.LENGTH_LONG).show();
        } else {
            finish();
        }
    }

    private static int enteredMinutes(EditText field) {
        return field.length() == 0 ? 0 : Integer.parseInt(field.getText().toString());
    }

    private void error(RuntimeException error) { Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); }

    private String selectionName(int mask) {
        if (mask == 127) return "每天";
        if (mask == 31) return "工作日";
        if (mask == 96) return "周末";
        ArrayList<String> names = new ArrayList<>();
        for (int i=0;i<7;i++) if ((mask & 1 << i) != 0) names.add(ViewingPolicy.DAY_NAMES[i]);
        return names.isEmpty() ? "尚未选择日期" : String.join("、", names);
    }

    private void chooseDays() {
        page("选择要统一设置的日期");
        label("选择多天后，只需编辑一份规则；应用时会覆盖所选日期的全部管控配置。", 16);
        Button[] choices = new Button[7];
        TextView summary = ViewingUi.text(this, "", 18, ViewingUi.ACCENT);
        Button next = makeButton("编辑所选日期", () -> { if (authorized()) beginRuleEdit(selectedDays, true); });
        Runnable refresh = () -> {
            for (int i=0;i<7;i++) {
                boolean selected = (selectedDays & 1 << i) != 0;
                choices[i].setText((selected ? "✓  " : "○  ") + ViewingPolicy.DAY_NAMES[i]);
                choices[i].setSelected(selected);
            }
            summary.setText("已选：" + selectionName(selectedDays));
            next.setText(selectedDays == 0 ? "请先选择日期" : "编辑所选 " + Integer.bitCount(selectedDays) + " 天");
            next.setEnabled(selectedDays != 0);
        };
        LinearLayout presets = new LinearLayout(this);
        String[] labels = {"工作日", "周末", "全选", "清空"}; int[] masks = {31, 96, 127, 0};
        for (int i=0;i<labels.length;i++) {
            final int mask = masks[i];
            Button preset = makeButton(labels[i], () -> { if (authorized()) { selectedDays = mask; refresh.run(); } });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, -2, 1);
            pp.setMargins(0, 0, ViewingUi.dp(this, i == 3 ? 0 : 10), ViewingUi.dp(this, 12)); presets.addView(preset, pp);
        }
        rows.addView(presets);
        LinearLayout choicesRow = new LinearLayout(this);
        for (int i=0;i<7;i++) {
            final int index = i;
            choices[i] = makeButton("", () -> {
                if (authorized()) { selectedDays ^= 1 << index; refresh.run(); }
            });
            choices[i].setTextSize(16);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewingUi.dp(this, 64), 1);
            cp.setMargins(0, 0, ViewingUi.dp(this, i == 6 ? 0 : 8), ViewingUi.dp(this, 12)); choicesRow.addView(choices[i], cp);
        }
        rows.addView(choicesRow);
        summary.setPadding(0, ViewingUi.dp(this, 12), 0, ViewingUi.dp(this, 18)); rows.addView(summary);
        rows.addView(next, new LinearLayout.LayoutParams(-1, -2));
        button("返回每周设置", () -> { if (authorized()) editor(); });
        refresh.run();
    }

    private void beginRuleEdit(int mask, boolean bulk) {
        selectedDays = mask; bulkEditing = bulk;
        editRule = days[ViewingBatchEdit.first(mask)];
        editRulePage();
    }

    private void editRulePage() {
        ViewingRules.Day d = editRule;
        page(selectionName(selectedDays) + "的观看安排");
        label(bulkEditing ? "以" + ViewingPolicy.DAY_NAMES[ViewingBatchEdit.first(selectedDays)] + "现有配置为起点，应用时覆盖所选日期。每天额度独立计算。"
                : "修改后应用到本日，再在每周页面保存。", 16);
        button("管控时间段：" + (d.controlled.isEmpty() ? "无" : d.controlled), () -> {
            if (authorized()) editRanges(true);
        });
        button("管控外：" + (d.outsideAllowed ? "完全可用" : "完全不可用") + "（点击切换）", () -> {
            if (!authorized()) return;
            editRule = new ViewingRules.Day(d.controlled, !d.outsideAllowed, d.mode, d.windows, d.quotaMinutes, d.periods);
            editRulePage();
        });
        button(getString(R.string.viewing_period_title), () -> { if (authorized()) periodList(); });
        button(getString(R.string.viewing_default_mode, modeLabel(d.mode)), () -> {
            if (!authorized()) return;
            editRule = new ViewingRules.Day(d.controlled, d.outsideAllowed,
                    nextMode(d.mode), d.windows, d.quotaMinutes, d.periods);
            editRulePage();
        });
        if (ViewingRules.QUOTA.equals(d.mode)) {
            button("每日共享额度：" + d.quotaMinutes + " 分钟", () -> {
                if (!authorized()) return;
                int minutes = Math.min(d.quotaMinutes, 1439);
                RemoteTimeDialog.show(this, "累计额度（小时:分钟，至少 1 分钟）", minutes / 60, minutes % 60, (h, m) -> {
                    if (!authorized()) return;
                    try {
                        editRule = new ViewingRules.Day(d.controlled, d.outsideAllowed, d.mode, d.windows, h * 60 + m, d.periods);
                        editRulePage();
                    } catch (IllegalArgumentException error) { error(error); }
                });
            });
            button("设为 1440 分钟（24 小时）", () -> {
                if (!authorized()) return;
                editRule = new ViewingRules.Day(d.controlled, d.outsideAllowed, d.mode, d.windows, 1440, d.periods);
                editRulePage();
            });
            label("每天独立享有上述额度，不在所选日期之间共用。修改不会清零已经使用的时长。", 16);
        } else button(getString(R.string.viewing_day_windows,
                d.windows.isEmpty() ? getString(R.string.viewing_period_none) : d.windows), () -> {
            if (authorized()) editRanges(false);
        });
        label("跨夜时段会延续到次日；若影响未选日期，应用前会再次提示。", 15);
        button("应用到" + selectionName(selectedDays), this::applyRuleEdit);
        button("取消本次编辑", () -> { if (authorized()) { editRule = null; editor(); } });
    }

    private void applyRuleEdit() {
        if (!authorized()) return;
        try {
            ViewingRules.Day[] result = ViewingBatchEdit.apply(enabled, days, selectedDays, editRule);
            int extraDays = ViewingBatchEdit.changedOutside(days, result, selectedDays);
            Runnable apply = () -> {
                if (!authorized()) return;
                days = result; editRule = null; editor();
                Toast.makeText(this, "已应用到所选日期，请保存全部规则", Toast.LENGTH_LONG).show();
            };
            if (extraDays == 0) apply.run();
            else ViewingUi.show(new AlertDialog.Builder(this).setTitle("跨夜时段影响确认")
                    .setMessage("跨夜时段还会调整" + selectionName(extraDays) + "的时间段，是否继续？")
                    .setPositiveButton("应用", (dialog, which) -> apply.run()).setNegativeButton("继续编辑", null));
        } catch (IllegalArgumentException error) { error(error); }
    }

    private void editRanges(boolean controlled) {
        String value = controlled ? editRule.controlled : editRule.windows;
        editRanges(controlled ? "管控时间段" : "可用时间段（必须在管控范围内）", value, "00:00-24:00",
                changed -> setRanges(controlled, changed));
    }

    private void editRanges(String title, String value, String entireRange, Consumer<String> changed) {
        ArrayList<String> items = new ArrayList<>(Arrays.asList("新增时间段", "设为 " + entireRange, "清空时间段"));
        if (!value.isEmpty()) for (String range : value.split(",")) items.add("删除 " + range);
        ViewingUi.show(new AlertDialog.Builder(this).setTitle(title)
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    if (!authorized()) return;
                    if (which == 0) pickRange(entireRange, range -> changed.accept(value.isEmpty() ? range : value + "," + range));
                    else {
                        String replacement = "";
                        if (which == 1) replacement = entireRange;
                        else if (which > 2) {
                            ArrayList<String> ranges = new ArrayList<>(Arrays.asList(value.split(",")));
                            ranges.remove(which - 3); replacement = String.join(",", ranges);
                        }
                        changed.accept(replacement);
                    }
                }).setNegativeButton("返回", null));
    }

    private void setRanges(boolean controlled, String value) {
        try {
            WeekSchedule coverage = localSchedule(value);
            ViewingRules.Day old = editRule;
            if (controlled) for (ViewingRules.Period period : old.periods) {
                if (!covers(coverage, period.start, period.end))
                    throw new IllegalArgumentException(getString(R.string.viewing_period_remove_first, period.range()));
            }
            editRule = new ViewingRules.Day(controlled ? value : old.controlled, old.outsideAllowed,
                    old.mode, controlled ? old.windows : value, old.quotaMinutes, old.periods);
            editRulePage();
        } catch (IllegalArgumentException error) { error(error); }
    }

    private void pickRange(String initial, Consumer<String> chosen) {
        int[] bounds = WeekSchedule.parseRange(initial.equals("00:00-24:00") ? "18:00-20:00" : initial);
        RemoteTimeDialog.show(this, "开始时间", bounds[0] / 60, bounds[0] % 60, (hour, minute) -> {
            if (!authorized()) return;
            int from = hour * 60 + minute;
            RemoteTimeDialog.show(this, "结束时间（早于开始表示次日）", bounds[1] / 60 % 24, bounds[1] % 60, (h, m) -> {
                if (authorized()) chosen.accept(WeekSchedule.clock(from) + "-" + WeekSchedule.clock(h * 60 + m));
            });
        });
    }

    private static WeekSchedule localSchedule(String value) {
        return new WeekSchedule(new String[]{value, "", "", "", "", "", ""});
    }

    private static boolean covers(WeekSchedule schedule, int start, int end) {
        for (int[] range : schedule.ranges(0)) if (range[0] <= start && end <= range[1]) return true;
        return false;
    }

    private String modeLabel(String mode) {
        return getString(ViewingRules.QUOTA.equals(mode) ? R.string.viewing_period_mode_quota : R.string.viewing_period_mode_windows);
    }

    private static String nextMode(String mode) {
        return ViewingRules.QUOTA.equals(mode) ? ViewingRules.WINDOWS : ViewingRules.QUOTA;
    }

    private void periodList() {
        page(getString(R.string.viewing_period_title));
        label(getString(R.string.viewing_period_help), 16);
        List<int[]> ranges = localSchedule(editRule.controlled).ranges(0);
        for (int[] range : ranges) {
            int start = range[0];
            for (ViewingRules.Period period : editRule.periods) {
                if (period.end <= start) continue;
                if (period.start >= range[1]) break;
                if (start < period.start) defaultPeriodButton(start, period.start);
                boolean blocked = ViewingRules.WINDOWS.equals(period.mode) && period.windows.isEmpty();
                button(period.range() + "  ·  " + (blocked ? getString(R.string.viewing_period_blocked) : modeLabel(period.mode)), () -> {
                    if (authorized()) { editPeriod = period; periodPage(); }
                });
                start = period.end;
            }
            if (start < range[1]) defaultPeriodButton(start, range[1]);
        }
        if (!ranges.isEmpty()) button(getString(R.string.viewing_period_add), () -> {
            if (authorized()) pickRange("18:00-20:00", value -> {
                try {
                    int[] bounds = WeekSchedule.parseRange(value);
                    if (!covers(localSchedule(editRule.controlled), bounds[0], bounds[1]))
                        throw new IllegalArgumentException(getString(R.string.viewing_period_outside));
                    for (ViewingRules.Period period : editRule.periods) {
                        if (bounds[0] < period.end && bounds[1] > period.start)
                            throw new IllegalArgumentException(getString(R.string.viewing_period_overlap));
                    }
                    startPeriod(bounds[0], bounds[1]);
                } catch (IllegalArgumentException error) { error(error); }
            });
        });
        button(getString(android.R.string.cancel), () -> { if (authorized()) editRulePage(); });
    }

    private void defaultPeriodButton(int start, int end) {
        String range = WeekSchedule.clock(start) + "-" + WeekSchedule.clock(end);
        button(getString(R.string.viewing_period_inherited, range), () -> { if (authorized()) startPeriod(start, end); });
    }

    private void startPeriod(int start, int end) {
        ArrayList<String> windows = new ArrayList<>();
        for (int[] range : localSchedule(editRule.windows).ranges(0)) {
            int from = Math.max(start, range[0]), to = Math.min(end, range[1]);
            if (from < to) windows.add(WeekSchedule.clock(from) + "-" + WeekSchedule.clock(to));
        }
        editPeriod = new ViewingRules.Period(new int[]{start, end}, editRule.mode,
                String.join(",", windows), editRule.quotaMinutes);
        periodPage();
    }

    private void periodPage() {
        ViewingRules.Period period = editPeriod;
        page(getString(R.string.viewing_period_edit, period.range()));
        button(getString(R.string.viewing_period_mode, modeLabel(period.mode)), () -> {
            if (authorized()) setPeriodLimit(nextMode(period.mode), period.windows, period.quotaMinutes);
        });
        if (ViewingRules.QUOTA.equals(period.mode)) {
            button(getString(R.string.viewing_period_quota, period.quotaMinutes), () -> {
                if (!authorized()) return;
                int minutes = Math.min(period.quotaMinutes, 1439);
                RemoteTimeDialog.show(this, getString(R.string.viewing_period_quota_picker),
                        minutes / 60, minutes % 60, (h, m) -> {
                            if (authorized()) setPeriodLimit(period.mode, period.windows, h * 60 + m);
                        });
            });
            button(getString(R.string.viewing_period_quota_full), () -> {
                if (authorized()) setPeriodLimit(period.mode, period.windows, 1440);
            });
            label(getString(R.string.viewing_period_quota_help), 16);
        } else {
            button(getString(R.string.viewing_period_windows, period.windows.isEmpty() ? getString(R.string.viewing_period_none)
                    : period.windows), () -> {
                if (authorized()) editRanges(getString(R.string.viewing_period_window_title), period.windows, period.range(),
                        value -> setPeriodLimit(period.mode, value, period.quotaMinutes));
            });
        }
        button(getString(R.string.viewing_period_apply), () -> { if (authorized()) applyPeriod(true); });
        if (editRule.periodAt(period.start) != null)
            button(getString(R.string.viewing_period_reset), () -> { if (authorized()) applyPeriod(false); });
        button(getString(android.R.string.cancel), () -> { if (authorized()) periodList(); });
    }

    private void setPeriodLimit(String mode, String windows, int minutes) {
        try {
            editPeriod = new ViewingRules.Period(editPeriod.range(), mode, windows, minutes);
            periodPage();
        } catch (IllegalArgumentException error) { error(error); }
    }

    private void applyPeriod(boolean keep) {
        ArrayList<ViewingRules.Period> periods = new ArrayList<>(editRule.periods);
        periods.removeIf(period -> period.start == editPeriod.start);
        if (keep) periods.add(editPeriod);
        ViewingRules.Day day = editRule;
        editRule = new ViewingRules.Day(day.controlled, day.outsideAllowed, day.mode, day.windows, day.quotaMinutes, periods);
        periodList();
    }
}
