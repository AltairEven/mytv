package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.BiConsumer;

/** Four digits instead of a touch clock/spinner: at most five taps per digit on a D-pad remote. */
final class RemoteTimeDialog {
    static int[] adjust(int[] current, int digit, int direction) {
        int[] result = current.clone();
        int max = digit == 0 ? 3 : digit == 1 && result[0] == 2 ? 4 : digit == 2 ? 6 : 10;
        result[digit] = Math.floorMod(result[digit] + direction, max);
        if (result[0] == 2 && result[1] > 3) result[1] = 3;
        return result;
    }

    static void show(Activity activity, String title, int hour, int minute, BiConsumer<Integer, Integer> chosen) {
        int density = Math.max(1, Math.round(activity.getResources().getDisplayMetrics().density));
        LinearLayout body = new LinearLayout(activity); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(24 * density, 16 * density, 24 * density, 16 * density);
        TextView hint = new TextView(activity);
        hint.setText("左右选择数字，上下调整。按确定移到下一位，最后选“保存”。");
        hint.setTextSize(18); hint.setTextColor(0xffeeeeee); body.addView(hint);
        LinearLayout row = new LinearLayout(activity); row.setGravity(Gravity.CENTER);
        row.setPadding(0, 16 * density, 0, 8 * density); body.addView(row);
        int[][] value = {{hour / 10, hour % 10, minute / 10, minute % 10}};
        TextView[] fields = new TextView[4];
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setView(body)
                .setPositiveButton("保存", (d, which) -> chosen.accept(value[0][0] * 10 + value[0][1], value[0][2] * 10 + value[0][3]))
                .setNegativeButton("取消", null).create();
        for (int index = 0; index < 4; index++) {
            if (index == 2) {
                TextView colon = new TextView(activity); colon.setText(":"); colon.setTextSize(32);
                colon.setTextColor(0xffffffff); colon.setGravity(Gravity.CENTER);
                row.addView(colon, new LinearLayout.LayoutParams(28 * density, 72 * density));
            }
            final int position = index;
            TextView field = new TextView(activity); fields[index] = field;
            field.setFocusable(true); field.setFocusableInTouchMode(true); field.setClickable(true); field.setGravity(Gravity.CENTER);
            field.setTextSize(32); field.setTextColor(0xffffffff);
            StateListDrawable background = new StateListDrawable();
            for (boolean focused : new boolean[]{true, false}) {
                GradientDrawable shape = new GradientDrawable(); shape.setCornerRadius(10 * density);
                shape.setColor(focused ? 0xff167f8c : 0xff243547);
                shape.setStroke(2 * density, focused ? 0xff6ef5ef : 0xff42556a);
                background.addState(focused ? new int[]{android.R.attr.state_focused} : new int[0], shape);
            }
            field.setBackground(background);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(58 * density, 72 * density);
            params.setMargins(3 * density, 0, 3 * density, 0); row.addView(field, params);
            field.setText(String.valueOf(value[0][index]));
            field.setContentDescription((index < 2 ? "小时" : "分钟") + (index % 2 == 0 ? "十位" : "个位"));
            field.setOnClickListener(v -> {
                if (position < 3) fields[position + 1].requestFocus();
                else dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
            });
            field.setOnKeyListener((v, key, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
                    value[0] = adjust(value[0], position, key == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1);
                    for (int i = 0; i < 4; i++) fields[i].setText(String.valueOf(value[0][i]));
                    return true;
                }
                if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    int next = position + (key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    if (next >= 0 && next < 4) fields[next].requestFocus();
                    else dialog.getButton(next < 0 ? AlertDialog.BUTTON_NEGATIVE : AlertDialog.BUTTON_POSITIVE).requestFocus();
                    return true;
                }
                return false;
            });
        }
        dialog.setOnShowListener(d -> {
            ViewingUi.dialog(dialog);
            for (int button : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
                dialog.getButton(button).setOnKeyListener((v, key, event) -> {
                    if (event.getAction() == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_UP) {
                        fields[button == AlertDialog.BUTTON_POSITIVE ? 3 : 0].requestFocus(); return true;
                    }
                    return false;
                });
            }
            fields[0].requestFocus();
        });
        dialog.show();
    }
}
