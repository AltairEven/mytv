package com.gathin.tvhome;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Pure elapsed-time accounting. Persistence contains totals only, never a running session. */
final class UsageLedger {
    private final Map<String, Long> totals = new HashMap<>();
    private ZonedDateTime anchor;
    private long elapsed;
    private ViewingRules rules;
    private boolean watching;
    private long authorizationDeadline;

    UsageLedger(Map<String, Long> saved) {
        for (Map.Entry<String, Long> entry : saved.entrySet()) {
            String key = entry.getKey();
            int split = key.indexOf('@');
            date(key);
            if (split >= 0) {
                String start = key.substring(split + 1);
                if (!start.matches("0|[1-9][0-9]{0,3}") || Integer.parseInt(start) >= 1440)
                    throw new IllegalArgumentException("无效的用量时段");
            }
            if (entry.getValue() < 0) throw new IllegalArgumentException("用量不能为负");
            totals.put(entry.getKey(), entry.getValue());
        }
    }
    private static LocalDate date(String key) {
        int split = key.indexOf('@');
        return LocalDate.parse(split < 0 ? key : key.substring(0, split));
    }

    /** Keeps the newest {@code dates} recorded dates plus today. Counting dates instead of cutting by the clock means
     *  a clock that jumps ahead cannot evict today's real totals, and a clock running behind still keeps its today. */
    void prune(int dates, LocalDate today) {
        Set<LocalDate> keep = totals.keySet().stream().map(UsageLedger::date).distinct()
                .sorted(Comparator.reverseOrder()).limit(dates).collect(Collectors.toCollection(HashSet::new));
        keep.add(today);
        totals.keySet().removeIf(key -> !keep.contains(date(key)));
    }

    long used(String key) { return totals.getOrDefault(key, 0L); }
    long used(LocalDate date) {
        String prefix = date.toString();
        long total = used(prefix);
        prefix += '@';
        for (Map.Entry<String, Long> entry : totals.entrySet())
            if (entry.getKey().startsWith(prefix)) total += entry.getValue();
        return total;
    }
    Map<String, Long> snapshot() { return new HashMap<>(totals); }

    void advance(long nowElapsed) {
        if (anchor == null || nowElapsed < elapsed) return;
        long delta = nowElapsed - elapsed;
        ZonedDateTime end = anchor.plusNanos(delta * 1000000L);
        if (watching && rules != null && rules.enabled && nowElapsed > authorizationDeadline) {
            // Charge only the part after expiry, even when the guard's callback arrives late.
            long skip = Math.max(0, authorizationDeadline - elapsed);
            ZonedDateTime cursor = anchor.plusNanos(skip * 1000000L);
            while (cursor.isBefore(end)) {
                long edge = Math.min(end.toInstant().toEpochMilli(), rules.nextChange(cursor));
                long duration = edge - cursor.toInstant().toEpochMilli();
                if (rules.charges(cursor)) {
                    String key = rules.quotaKey(cursor);
                    long limit = rules.quotaMinutes(cursor) * 60000L;
                    long old = used(key);
                    // A lowered limit must never erase already consumed time.
                    totals.put(key, old + Math.min(duration, Math.max(0, limit - old)));
                }
                cursor = java.time.Instant.ofEpochMilli(edge).atZone(cursor.getZone());
            }
        }
        anchor = end; elapsed = nowElapsed;
    }

    void update(ZonedDateTime wall, long nowElapsed, ViewingRules newRules, boolean newWatching,
                long newAuthorizationDeadline) {
        // Settle using the old wall anchor and old rule before a clock, policy or foreground change.
        advance(nowElapsed);
        anchor = wall.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        elapsed = nowElapsed;
        rules = newRules;
        watching = newWatching;
        authorizationDeadline = newAuthorizationDeadline;
    }
}
