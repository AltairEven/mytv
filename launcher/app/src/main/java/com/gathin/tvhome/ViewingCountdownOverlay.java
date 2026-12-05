package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

/** One read-only window on the service's display. Ticks never touch policy or usage storage. */
final class ViewingCountdownOverlay {
    private final AccessibilityService service;
    private final WindowManager windows;
    private final Handler handler;
    private final Runnable tick = this::render;
    private TextView label;
    private long deadline, retryAt, displayedNumber;
    private boolean displayedSeconds;

    ViewingCountdownOverlay(AccessibilityService service, Handler handler) {
        this.service = service;
        this.windows = service.getSystemService(WindowManager.class);
        this.handler = handler;
    }

    @SuppressWarnings("deprecation")
    boolean ownsWindow(CharSequence pkg, int id) {
        if (id < 0 || label == null || !label.isAttachedToWindow()
                || !service.getPackageName().equals(pkg)) return false;
        AccessibilityNodeInfo node = label.createAccessibilityNodeInfo();
        int windowId = node.getWindowId();
        node.recycle();
        return windowId == id;
    }

    void setDeadline(long elapsedDeadline) {
        if (deadline == elapsedDeadline) return;
        deadline = elapsedDeadline;
        render();
    }

    static final class Frame {
        final boolean seconds;
        final long number, delayMs;
        final float alpha;

        private Frame(long remainingMs) {
            seconds = remainingMs <= ViewingNotice.MINUTE_MS;
            long unit = seconds ? 1000 : ViewingNotice.MINUTE_MS;
            number = 1 + (remainingMs - 1) / unit;
            delayMs = 1 + (remainingMs - 1) % unit;
            alpha = seconds ? 1f : 0.35f;
        }

        static Frame forRemaining(long remainingMs) {
            return remainingMs > 0 ? new Frame(remainingMs) : null;
        }
    }

    private void render() {
        handler.removeCallbacks(tick);
        long now = SystemClock.elapsedRealtime();
        Frame frame = Frame.forRemaining(deadline - now);
        if (frame == null) {
            deadline = retryAt = 0;
            if (label != null && label.getParent() != null) {
                try {
                    windows.removeViewImmediate(label);
                } catch (IllegalArgumentException alreadyRemoved) {
                    // Android can revoke the service window before onUnbind runs.
                }
            }
            label = null;
            return;
        }
        if (retryAt > now) {
            handler.postDelayed(tick, Math.min(retryAt, deadline) - now);
            return;
        }
        boolean attach = label == null;
        if (attach) {
            label = new TextView(service);
            label.setSingleLine();
            label.setIncludeFontPadding(false);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setFontFeatureSettings("tnum");
            label.setTextColor(Color.WHITE);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        if (attach || frame.number != displayedNumber || frame.seconds != displayedSeconds) {
            int format = frame.seconds ? R.string.viewing_seconds_remaining : R.string.viewing_notice_remaining;
            label.setText(service.getString(format, frame.number));
            label.setAlpha(frame.alpha);
            displayedSeconds = frame.seconds;
            displayedNumber = frame.number;
        }
        if (attach) {
            try {
                windows.addView(label, layout());
                retryAt = 0;
            } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException | SecurityException error) {
                // A revoked token or a disappearing display must not interrupt schedule enforcement.
                if (retryAt == 0) Log.w("ViewingHours", "Cannot attach viewing countdown", error);
                label = null;
                retryAt = now + 15_000;
                handler.postDelayed(tick, Math.max(1, Math.min(deadline, retryAt) - SystemClock.elapsedRealtime()));
                return;
            }
        }
        handler.postDelayed(tick, Math.max(1, now + frame.delayMs - SystemClock.elapsedRealtime()));
    }

    @SuppressLint("RtlHardcoded") // The TV design fixes the clock to the physical top-left corner.
    @SuppressWarnings("deprecation")
    private WindowManager.LayoutParams layout() {
        DisplayMetrics display = new DisplayMetrics();
        windows.getDefaultDisplay().getRealMetrics(display);
        float scale = Math.min(display.widthPixels / 1920f, display.heightPixels / 1080f);
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, 28 * scale);
        label.setShadowLayer(2 * scale, 0, scale, 0x99000000);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = Math.round(32 * scale);
        params.y = Math.round(24 * scale);
        return params;
    }
}
