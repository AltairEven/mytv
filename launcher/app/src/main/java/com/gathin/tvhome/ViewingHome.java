package com.gathin.tvhome;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/** Visible desktop updates; background enforcement belongs to ViewingGuard. */
final class ViewingHome {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_AND_CLOCK = DateTimeFormatter.ofPattern("M/d HH:mm");

    private final Activity activity;
    private final AppAdapter adapter;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean registered;
    private Boolean allowed;
    private final Runnable timer = this::refresh;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener policyChanges =
            (prefs, key) -> { if (ViewingPolicy.isScheduleKey(key)) refresh(); };
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    ViewingHome(Activity activity, AppAdapter adapter) { this.activity = activity; this.adapter = adapter; }

    void resume() {
        if (!registered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            filter.addAction(Intent.ACTION_DATE_CHANGED);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            activity.registerReceiver(changes, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS, handler,
                    Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_NOT_EXPORTED : 0);
            ViewingPolicy.prefs(activity).registerOnSharedPreferenceChangeListener(policyChanges);
            registered = true;
        }
        refresh();
    }

    private void refresh() {
        ViewingPolicy policy = new ViewingPolicy(activity);
        ZonedDateTime now = ZonedDateTime.now();
        ViewingNotice notice = policy.notice(now);
        boolean permitted = notice.decision.allowed;
        boolean authorized = notice.decision.reason == ViewingRules.Reason.TEMPORARY_AUTHORIZATION;
        boolean showCard = policy.enabled || authorized;
        View card = activity.findViewById(R.id.viewing_notice);
        card.setVisibility(showCard ? View.VISIBLE : View.GONE);
        if (showCard) showNotice(card, policy, notice, now, authorized);
        activity.findViewById(R.id.btnInputs).setAlpha(permitted ? 1f : .35f);
        if (allowed != null && allowed != permitted) adapter.notifyItemRangeChanged(0, adapter.getItemCount());
        allowed = permitted;
        handler.removeCallbacks(timer);
        if (showCard) {
            long boundary = authorized ? notice.remainingMs : policy.nextChange(now) - now.toInstant().toEpochMilli();
            long updateIn = Math.min(boundary, notice.delayUntilWarning());
            handler.postDelayed(timer, Math.max(1, Math.min(updateIn, ViewingNotice.MINUTE_MS)));
        }
    }

    private void showNotice(View card, ViewingPolicy policy, ViewingNotice notice, ZonedDateTime now, boolean authorized) {
        ImageView icon = card.findViewById(R.id.viewing_notice_icon);
        TextView title = card.findViewById(R.id.viewing_notice_title);
        TextView detail = card.findViewById(R.id.viewing_notice_detail);
        TextView remaining = card.findViewById(R.id.viewing_notice_remaining);
        int background, foreground, symbol, heading;
        switch (notice.state) {
            case BLOCKED:
                background = R.drawable.viewing_notice_blocked;
                foreground = R.color.viewing_notice_blocked_accent;
                symbol = R.drawable.ic_lock;
                heading = blockedTitle(notice.decision.reason, policy.rules.period(now) != null);
                break;
            case LOW_TIME:
                background = R.drawable.viewing_notice_low_time;
                foreground = R.color.viewing_notice_low_time_accent;
                symbol = R.drawable.ic_viewing_hourglass;
                heading = R.string.viewing_notice_low_time;
                break;
            default:
                background = R.drawable.viewing_notice_available;
                foreground = R.color.viewing_notice_available_accent;
                symbol = R.drawable.ic_viewing_check;
                heading = R.string.viewing_notice_available;
        }
        if (card.getTag() != notice.state) {
            card.setBackgroundResource(background);
            icon.setImageResource(symbol);
            int accent = activity.getColor(foreground);
            icon.setColorFilter(accent);
            remaining.setTextColor(accent);
            card.setTag(notice.state);
        }
        String headingText = activity.getString(authorized ? R.string.viewing_authorization_title : heading);
        if (!TextUtils.equals(title.getText(), headingText)) title.setText(headingText);
        detail.setText(authorized ? activity.getString(R.string.viewing_authorization_restores_rules)
                : noticeDetail(policy, notice, now));
        detail.setVisibility(detail.length() != 0 ? View.VISIBLE : View.GONE);
        long minutes = notice.remainingMs / ViewingNotice.MINUTE_MS;
        boolean showRemaining = notice.remainingMs > 0 && minutes <= 1440;
        remaining.setVisibility(showRemaining ? View.VISIBLE : View.GONE);
        if (showRemaining) {
            if (authorized && minutes > 0) minutes = (notice.remainingMs - 1) / ViewingNotice.MINUTE_MS + 1;
            remaining.setText(minutes == 0 ? activity.getString(R.string.viewing_notice_under_minute)
                    : activity.getString(R.string.viewing_notice_remaining, minutes));
        }
    }

    private static int blockedTitle(ViewingRules.Reason reason, boolean independent) {
        switch (reason) {
            case QUOTA_EXHAUSTED: return independent ? R.string.viewing_period_exhausted : R.string.viewing_notice_quota_exhausted;
            case USAGE_UNAVAILABLE: return R.string.viewing_notice_usage_unavailable;
            default: return R.string.viewing_notice_blocked;
        }
    }

    private String noticeDetail(ViewingPolicy policy, ViewingNotice notice, ZonedDateTime now) {
        if (!policy.valid) return activity.getString(R.string.viewing_notice_invalid);
        if (notice.state == ViewingNotice.State.LOW_TIME) return activity.getString(R.string.viewing_notice_returns_home);
        if (notice.changeAt != null) {
            DateTimeFormatter format = now.toLocalDate().equals(notice.changeAt.toLocalDate()) ? CLOCK : DATE_AND_CLOCK;
            int text = notice.decision.allowed ? R.string.viewing_notice_until : R.string.viewing_notice_opens;
            return activity.getString(text, format.format(notice.changeAt));
        }
        if (notice.decision.reason == ViewingRules.Reason.QUOTA_AVAILABLE) {
            int label = policy.rules.period(now) == null ? R.string.viewing_notice_quota : R.string.viewing_period_quota;
            return activity.getString(label, policy.rules.quotaMinutes(now));
        }
        return "";
    }

    void pause() {
        handler.removeCallbacks(timer);
        if (registered) {
            activity.unregisterReceiver(changes);
            ViewingPolicy.prefs(activity).unregisterOnSharedPreferenceChangeListener(policyChanges);
            registered = false;
        }
    }
}
