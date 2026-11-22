package com.gathin.tvhome;

import android.content.Context;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** Lightweight glass styling: gradients and outlines, no blur or bitmap allocation. */
final class ViewingUi {
    static final int TEXT = 0xfff1f8fb, MUTED = 0xffa4bac8, ACCENT = 0xff68ead3;
    static int dp(Context c, int value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }
    static GradientDrawable panel(Context c, int fill, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(fill);
        shape.setCornerRadius(dp(c, radius)); shape.setStroke(dp(c, 1), stroke); return shape;
    }
    static GradientDrawable background() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff061522, 0xff0b3440, 0xff07121e});
    }
    static void button(Button button) {
        Context c = button.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, panel(c, 0xff185d69, ACCENT, 13));
        states.addState(new int[]{android.R.attr.state_pressed}, panel(c, 0xff217c7e, ACCENT, 13));
        states.addState(new int[]{android.R.attr.state_selected}, panel(c, 0xff174952, 0xff52bba9, 13));
        states.addState(new int[]{-android.R.attr.state_enabled}, panel(c, 0x661b3547, 0x337fabb6, 13));
        states.addState(new int[0], panel(c, 0xc51b3547, 0x557fabb6, 13));
        button.setBackground(states); button.setTextColor(TEXT); button.setTextSize(18);
        button.setAllCaps(false); button.setMinHeight(dp(c, 50));
        button.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        button.setOnFocusChangeListener((v, focused) -> {
            button.setTextColor(focused ? Color.WHITE : TEXT);
            button.setTypeface(null, focused ? Typeface.BOLD : Typeface.NORMAL);
        });
    }
    static TextView text(Context c, String value, int size, int color) {
        TextView text = new TextView(c); text.setText(value); text.setTextSize(size); text.setTextColor(color);
        text.setFontFeatureSettings("tnum"); return text;
    }
    static void dialog(AlertDialog dialog) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(panel(dialog.getContext(), 0xff102b3b, 0x7788bdc5, 20));
            dialog.getWindow().setDimAmount(.6f);
        }
        for (int id : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button action = dialog.getButton(id);
            if (action != null) { button(action); action.setTextSize(16); }
        }
    }
    static AlertDialog show(AlertDialog.Builder builder) {
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> dialog(dialog)); dialog.show(); return dialog;
    }
    static boolean allowPreviewCapture(boolean debuggable, String packageName) {
        return debuggable && "com.gathin.tvhome.preview".equals(packageName);
    }
}
