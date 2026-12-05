package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Build;
import android.os.PowerManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Runs in the existing bound helper; never needs ADB to enforce a saved schedule. */
final class ViewingGuard {
    enum ReturnAction { NONE, DEFER, RETURN }

    private static volatile ViewingGuard active;
    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AlarmManager alarms;
    private final PowerManager power;
    private final ViewingAuthorization authorization = new ViewingAuthorization();
    private final Set<String> restricted = new HashSet<>();
    private final Set<String> inputMethods = new HashSet<>();
    /** Never restricted: this app, viewing_maintenance_packages and the input methods. */
    private final Set<String> maintenance = new HashSet<>();
    private volatile String foreground = "";
    private volatile long lastCheckAt, lastReturnAt, nextBoundary;
    private volatile boolean lastAllowed = true;
    private volatile boolean lastCharging;
    private volatile String recentWindowText = "";
    private final java.util.ArrayDeque<String> recentWindows = new java.util.ArrayDeque<>();
    private long lastReturn;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private boolean holdingFocus;
    private boolean wasAllowed = true;
    private final ViewingUsage usage;
    private final ViewingCountdownOverlay countdown;
    private boolean screenOn, closed;
    static void visibilityChanged() {
        ViewingGuard guard = active;
        if (guard != null) guard.check(true);
    }

    static ViewingRules.Decision authorizationDecision() {
        ViewingGuard guard = active;
        if (guard == null || guard.authorization.deadline() == 0 || !guard.power.isInteractive()) return null;
        return guard.authorization.decision(SystemClock.elapsedRealtime());
    }

    static boolean startAuthorization(int minutes) {
        ViewingGuard guard = active;
        if (guard == null || !guard.screenOn || !guard.power.isInteractive()) return false;
        guard.authorization.start(minutes, SystemClock.elapsedRealtime());
        guard.check(true);
        return guard.authorization.deadline() != 0;
    }

    static void endAuthorization() {
        ViewingGuard guard = active;
        if (guard == null) return;
        guard.authorization.end();
        guard.check(true);
    }

    private final AlarmManager.OnAlarmListener boundary = this::check;
    private final Runnable timer = this::check;
    private final Runnable returnRetry = this::retryReturn;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener policyChanges =
            (prefs, key) -> { if (ViewingPolicy.isScheduleKey(key)) check(true); };
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action) || Intent.ACTION_SHUTDOWN.equals(action)) {
                screenOn = false;
                authorization.end();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                authorization.end();
                screenOn = true; foreground = "";
                wasAllowed = true; // Recheck restrictions immediately after a sleeping boundary.
            }
            check(true);
        }
    };

    ViewingGuard(AccessibilityService service) {
        this.service = service;
        countdown = new ViewingCountdownOverlay(service, handler);
        maintenance.add(service.getPackageName());
        maintenance.addAll(Arrays.asList(service.getResources().getStringArray(R.array.viewing_maintenance_packages)));
        usage = ViewingUsage.get(service);
        power = service.getSystemService(PowerManager.class);
        screenOn = power.isInteractive();
        alarms = service.getSystemService(AlarmManager.class);
        audio = service.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(change -> {}, handler).build();
        for (InputMethodInfo input : service.getSystemService(InputMethodManager.class).getInputMethodList()) {
            maintenance.add(input.getPackageName()); inputMethods.add(input.getPackageName());
        }
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo info : service.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0))
                if (!maintenance.contains(info.activityInfo.packageName)) restricted.add(info.activityInfo.packageName);
        }
        restricted.add("com.tcl.qiyiguo");
        restricted.add("com.tcl.tv");
        IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_DATE_CHANGED); filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT); filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SHUTDOWN);
        service.registerReceiver(changes, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS, handler,
                Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_NOT_EXPORTED : 0);
        ViewingPolicy.prefs(service).registerOnSharedPreferenceChangeListener(policyChanges);
        active = this;
        check();
    }

    void window(CharSequence pkg, CharSequence cls) {
        if (closed || pkg == null) return;
        String name = pkg.toString();
        if (recentWindows.size() == 12) recentWindows.removeFirst();
        recentWindows.addLast(SystemClock.elapsedRealtime() + " " + name + "/" + String.valueOf(cls));
        recentWindowText = recentWindows.toString();
        if (ignoredWindow(name, cls == null ? "" : cls.toString(), inputMethods.contains(name))) return;
        if (!restricted.contains(name) && !maintenance.contains(name)) {
            for (InputMethodInfo input : service.getSystemService(InputMethodManager.class).getInputMethodList())
                if (input.getPackageName().equals(name)) { maintenance.add(name); inputMethods.add(name); return; }
            if (service.getPackageManager().getLeanbackLaunchIntentForPackage(name) == null
                    && service.getPackageManager().getLaunchIntentForPackage(name) == null) return;
            restricted.add(name);
        }
        foreground = name;
        check(); // Totals reach storage at the next checkpoint, not on every window event.
    }

    boolean isCountdownWindow(CharSequence pkg, int windowId) {
        return countdown.ownsWindow(pkg, windowId);
    }

    private void check() { check(false); }

    private void check(boolean forceSave) {
        if (closed) return;
        if (!power.isInteractive()) {
            screenOn = false;
            authorization.end();
        }
        ViewingPolicy policy = new ViewingPolicy(service);
        long checkedAt = SystemClock.elapsedRealtime();
        ZonedDateTime now = ZonedDateTime.now();
        boolean glassForeground = ViewingApplication.foreground();
        boolean watching = ViewingApplication.countsUsage(screenOn, glassForeground);
        long grantDeadline = authorization.deadline();
        usage.update(now, policy.rules, watching, grantDeadline, forceSave);
        ViewingRules.Decision decision = policy.decision(now);
        boolean allowed = decision.allowed;
        boolean temporarilyAllowed = decision.reason == ViewingRules.Reason.TEMPORARY_AUTHORIZATION;
        long remaining = ViewingNotice.playbackRemainingMs(watching, policy.rules, now, decision,
                time -> usage.used(time, policy.rules), usage.healthy());
        long countdownDeadline = temporarilyAllowed ? grantDeadline : checkedAt + remaining;
        countdown.setDeadline(remaining > 0 ? countdownDeadline : 0);
        if (!temporarilyAllowed) authorization.end();
        lastCharging = watching && !temporarilyAllowed && policy.rules.charges(now);
        lastCheckAt = System.currentTimeMillis(); lastAllowed = allowed;
        // Closing must not depend on a stale HDMI window; never wake a sleeping television.
        boolean quotaMode = policy.rules.quotaMode(now);
        boolean mustReturn = quotaMode ? !allowed : needsReturn(allowed, wasAllowed, restricted.contains(foreground));
        ViewingApplication application = (ViewingApplication) service.getApplication();
        ReturnAction returnAction = returnAction(mustReturn, screenOn, glassForeground, application.departurePending());
        if (returnAction == ReturnAction.RETURN) returnHome();
        if (allowed) handler.removeCallbacks(returnRetry);
        if (allowed && holdingFocus) { audio.abandonAudioFocusRequest(focus); holdingFocus = false; }
        // The lifecycle callback rechecks a pending departure after the 200 ms debounce.
        if (returnAction != ReturnAction.DEFER) wasAllowed = allowed;
        alarms.cancel(boundary); handler.removeCallbacks(timer);
        if ((policy.enabled || temporarilyAllowed) && screenOn) {
            long elapsed = SystemClock.elapsedRealtime();
            long untilBoundary = temporarilyAllowed ? grantDeadline - elapsed
                    : policy.nextChange(now) - now.toInstant().toEpochMilli();
            long delay = checkDelay(untilBoundary, lastCharging, allowed, decision.remainingMs);
            nextBoundary = System.currentTimeMillis() + delay;
            // Monotonic deadline; time/date broadcasts rearm civil-time boundaries. Non-WAKEUP.
            alarms.setExact(AlarmManager.ELAPSED_REALTIME, elapsed + delay, "viewing-rules", boundary, handler);
            handler.postDelayed(timer, delay);
        } else nextBoundary = 0;
    }

    static boolean ignoredWindow(String pkg, String cls, boolean inputMethod) {
        // A transient volume panel/keyboard/probe does not pause the underlying content session.
        return inputMethod || "android".equals(pkg) || "com.android.systemui".equals(pkg)
                || "com.gathin.tvhome.ProbeActivity".equals(cls);
    }

    static long checkDelay(long untilBoundary, boolean charging, boolean allowed, long remaining) {
        long delay = Math.max(1, untilBoundary);
        if (charging) {
            delay = Math.min(delay, ViewingUsage.CHECKPOINT_MS);
            if (allowed) delay = Math.min(delay, Math.max(1, remaining));
        }
        return delay;
    }

    static boolean needsReturn(boolean allowed, boolean wasAllowed, boolean restrictedForeground) {
        return !allowed && (wasAllowed || restrictedForeground);
    }

    static ReturnAction returnAction(boolean mustReturn, boolean screenOn, boolean glassForeground, boolean departurePending) {
        if (!mustReturn || !screenOn) return ReturnAction.NONE;
        if (!glassForeground) return ReturnAction.RETURN;
        return departurePending ? ReturnAction.DEFER : ReturnAction.NONE;
    }

    private void retryReturn() {
        if (screenOn && !ViewingApplication.foreground() && !new ViewingPolicy(service).allowed()) returnHome();
    }

    static android.os.Bundle diagnostics() {
        android.os.Bundle result = new android.os.Bundle();
        ViewingGuard guard = active;
        result.putBoolean("bound", guard != null);
        if (guard != null) {
            result.putString("foreground", guard.foreground);
            result.putBoolean("screen_on", guard.screenOn);
            result.putBoolean("glass_foreground", ViewingApplication.foreground());
            result.putBoolean("charging", guard.lastCharging);
            result.putString("recent_windows", guard.recentWindowText);
            result.putString("mode", guard.lastAllowed ? "allowed" : "blocked");
            result.putLong("last_check_ms", guard.lastCheckAt);
            result.putLong("last_return_ms", guard.lastReturnAt);
            result.putLong("next_boundary_ms", guard.nextBoundary);
        }
        return result;
    }

    private void returnHome() {
        if (closed || !screenOn || !power.isInteractive()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastReturn < 600) {
            handler.removeCallbacks(returnRetry);
            handler.postDelayed(returnRetry, 610 - (now - lastReturn));
            return;
        }
        handler.removeCallbacks(returnRetry);
        lastReturn = now;
        lastReturnAt = System.currentTimeMillis();
        // Best effort only: Android 9 cannot force an uncooperative HDMI player to honor audio focus.
        try {
            holdingFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE));
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE));
        } catch (RuntimeException error) {
            android.util.Log.w("ViewingHours", "Player did not accept pause/audio focus", error);
        }
        service.startActivity(new Intent(service, MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    void close() {
        closed = true;
        countdown.setDeadline(0);
        authorization.end();
        usage.update(ZonedDateTime.now(), new ViewingPolicy(service).rules, false, 0, true);
        service.unregisterReceiver(changes);
        ViewingPolicy.prefs(service).unregisterOnSharedPreferenceChangeListener(policyChanges);
        alarms.cancel(boundary);
        handler.removeCallbacks(timer);
        handler.removeCallbacks(returnRetry);
        if (active == this) active = null;
        if (holdingFocus) audio.abandonAudioFocusRequest(focus);
    }
}
