package com.gathin.tvhome;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.HashSet;
import java.util.Set;

/** Own lifecycle is reliable even when firmware emits no accessibility event for HDMI. */
public final class ViewingApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private static volatile boolean foreground;
    private final Set<Activity> resumed = new HashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable publish = () -> {
        foreground = !resumed.isEmpty();
        ViewingGuard.visibilityChanged();
    };
    static boolean foreground() { return foreground; }
    boolean departurePending() { return foreground && resumed.isEmpty(); }
    static boolean countsUsage(boolean screenOn, boolean glassForeground) { return screenOn && !glassForeground; }
    @Override public void onCreate() { super.onCreate(); registerActivityLifecycleCallbacks(this); }
    @Override public void onActivityResumed(Activity activity) {
        if (activity instanceof ProbeActivity) return;
        resumed.add(activity); handler.removeCallbacks(publish); publish.run();
    }
    @Override public void onActivityPaused(Activity activity) {
        if (activity instanceof ProbeActivity) return;
        resumed.remove(activity); handler.removeCallbacks(publish);
        // Avoid counting/kicking out the PIN page during the short Main -> settings handover.
        handler.postDelayed(publish, 200);
    }
    @Override public void onActivityDestroyed(Activity activity) { resumed.remove(activity); }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle out) {}
}
