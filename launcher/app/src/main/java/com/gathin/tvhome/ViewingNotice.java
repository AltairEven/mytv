package com.gathin.tvhome;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Projects the next opening or viewing limit for the desktop card and playback readout. */
final class ViewingNotice {
    enum State { AVAILABLE, BLOCKED, LOW_TIME }

    static final long MINUTE_MS = 60_000;
    private static final long WARNING_MS = 10 * MINUTE_MS;

    final State state;
    final ViewingRules.Decision decision;
    final ZonedDateTime changeAt;
    final long remainingMs;
    private final boolean clockCountdown;

    ViewingNotice(ViewingRules.Decision decision, ZonedDateTime changeAt, long remainingMs, boolean clockCountdown) {
        this.decision = decision;
        this.changeAt = changeAt;
        this.remainingMs = remainingMs;
        this.clockCountdown = clockCountdown;
        if (!decision.allowed) state = State.BLOCKED;
        else if (remainingMs > 0 && remainingMs < WARNING_MS) state = State.LOW_TIME;
        else state = State.AVAILABLE;
    }

    static ViewingNotice evaluate(ViewingRules rules, ZonedDateTime now,
                                  ToLongFunction<ZonedDateTime> recordedUse, boolean usageHealthy) {
        return project(rules, now, recordedUse, usageHealthy, false);
    }

    /** Show the active grant first; otherwise count down to the first limit within controlled time. */
    static long playbackRemainingMs(boolean watching, ViewingRules rules, ZonedDateTime now,
                                    ViewingRules.Decision decision, ToLongFunction<ZonedDateTime> recordedUse,
                                    boolean usageHealthy) {
        if (!watching || !decision.allowed) return 0;
        if (decision.reason == ViewingRules.Reason.TEMPORARY_AUTHORIZATION) return decision.remainingMs;
        if (!rules.enabled || !rules.controlled.allowed(now)) return 0;
        ViewingNotice notice = project(rules, now, recordedUse, usageHealthy, true);
        if (!notice.decision.allowed) return 0;
        if (notice.remainingMs >= 0) return notice.remainingMs;
        // With an unrestricted full week there is no viewing limit. Show the rest of today's schedule.
        return rules.controlled.nextChange(now) - now.toInstant().toEpochMilli();
    }

    private static ViewingNotice project(ViewingRules rules, ZonedDateTime now,
                                         ToLongFunction<ZonedDateTime> recordedUse, boolean usageHealthy,
                                         boolean stopAtEndOfControl) {
        long used = recordedUse.applyAsLong(now);
        ViewingRules.Decision current = rules.decide(now, used, usageHealthy);
        if (!rules.enabled) return new ViewingNotice(current, null, -1, false);

        ViewingRules.Decision segment = current;
        ViewingRules.Period activePeriod = rules.period(now), projectedPeriod = activePeriod;
        Map<String, Long> projectedUse = new HashMap<>();
        ZonedDateTime cursor = now;
        long start = now.toInstant().toEpochMilli();
        long lastMs = now.plusWeeks(1).toInstant().toEpochMilli();
        long cursorMs = start;
        // Decisions only change where the rules change (midnight included). Quota can run out between those.
        while (cursorMs < lastMs) {
            long edgeMs = Math.min(rules.nextChange(cursor), lastMs);
            ZonedDateTime edge = Instant.ofEpochMilli(edgeMs).atZone(now.getZone());
            long span = edgeMs - cursorMs;
            boolean quotaRunsOutAtEdge = false;
            if (segment.reason == ViewingRules.Reason.QUOTA_AVAILABLE) {
                if (segment.remainingMs < span) {
                    return quotaLimit(current, now, cursor, activePeriod == projectedPeriod,
                            cursorMs - start + segment.remainingMs);
                }
                quotaRunsOutAtEdge = segment.remainingMs == span;
                used += span;
            }
            if (stopAtEndOfControl && !rules.controlled.allowed(edge))
                return new ViewingNotice(current, edge, edgeMs - start, true);
            ViewingRules.Period nextPeriod = rules.period(edge);
            boolean sameBucket = nextPeriod == projectedPeriod && edge.toLocalDate().equals(cursor.toLocalDate());
            if (!sameBucket) {
                projectedUse.put(rules.quotaKey(cursor), used);
                Long projected = projectedUse.get(rules.quotaKey(edge));
                used = projected == null ? recordedUse.applyAsLong(edge) : projected;
                projectedPeriod = nextPeriod;
            }
            segment = rules.decide(edge, used, usageHealthy);
            if (segment.allowed != current.allowed) {
                if (quotaRunsOutAtEdge && sameBucket && segment.reason == ViewingRules.Reason.QUOTA_EXHAUSTED) {
                    return quotaLimit(current, now, edge, activePeriod == projectedPeriod, edgeMs - start);
                }
                return new ViewingNotice(current, edge, current.allowed ? edgeMs - start : -1, current.allowed);
            }
            cursor = edge;
            cursorMs = edgeMs;
        }
        return new ViewingNotice(current, null, -1, false);
    }

    private static ViewingNotice quotaLimit(ViewingRules.Decision current, ZonedDateTime now,
                                            ZonedDateTime quotaDay, boolean samePeriod, long remainingMs) {
        boolean clockCountdown = current.reason != ViewingRules.Reason.QUOTA_AVAILABLE || !samePeriod
                || !now.toLocalDate().equals(quotaDay.toLocalDate());
        return new ViewingNotice(current, null, remainingMs, clockCountdown);
    }

    long delayUntilWarning() {
        if (state == State.AVAILABLE && clockCountdown) return remainingMs - WARNING_MS + 1;
        return Long.MAX_VALUE;
    }
}
