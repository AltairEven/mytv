package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;

/** One process-wide ledger shared by the guard, tiles and protected admin provider. */
final class ViewingUsage {
    static final long CHECKPOINT_MS = 15000;
    static final int KEEP_DATES = 8;
    private static ViewingUsage instance;
    private final SharedPreferences store;
    private final UsageLedger ledger;
    private boolean healthy = true;
    private long savedAt;

    private ViewingUsage(Context context) {
        store = context.getApplicationContext().getSharedPreferences("viewing_usage", Context.MODE_PRIVATE);
        Map<String, Long> saved = new HashMap<>();
        UsageLedger loaded;
        try {
            for (Map.Entry<String, ?> entry : store.getAll().entrySet())
                saved.put(entry.getKey(), (Long) entry.getValue());
            loaded = new UsageLedger(saved);
        } catch (RuntimeException error) {
            // Do not replace corrupt totals with a usable fresh quota.
            healthy = false; loaded = new UsageLedger(new HashMap<>());
        }
        ledger = loaded; savedAt = SystemClock.elapsedRealtime();
    }
    static synchronized ViewingUsage get(Context context) {
        if (instance == null) instance = new ViewingUsage(context);
        return instance;
    }
    synchronized long used(ZonedDateTime now) {
        ledger.advance(SystemClock.elapsedRealtime());
        return ledger.used(now.toLocalDate());
    }
    synchronized long used(ZonedDateTime now, ViewingRules rules) {
        ledger.advance(SystemClock.elapsedRealtime());
        return ledger.used(rules.quotaKey(now));
    }
    synchronized boolean healthy() { return healthy; }
    synchronized void update(ZonedDateTime now, ViewingRules rules, boolean watching,
                             long authorizationDeadline, boolean forceSave) {
        long elapsed = SystemClock.elapsedRealtime();
        ledger.update(now, elapsed, rules, watching, authorizationDeadline);
        if (!healthy || !forceSave && elapsed - savedAt < CHECKPOINT_MS) return;
        ledger.prune(KEEP_DATES, now.toLocalDate());
        // The file holds nothing but ledger totals, so a rewrite also drops the pruned days.
        SharedPreferences.Editor editor = store.edit().clear();
        for (Map.Entry<String, Long> entry : ledger.snapshot().entrySet()) editor.putLong(entry.getKey(), entry.getValue());
        healthy = editor.commit(); savedAt = elapsed;
    }
}
