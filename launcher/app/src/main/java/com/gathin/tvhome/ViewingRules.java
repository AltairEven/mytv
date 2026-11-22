package com.gathin.tvhome;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** A day's default rule and optional independent rules inside its controlled ranges. */
final class ViewingRules {
    static final String WINDOWS = "windows", QUOTA = "quota";
    static final class Period {
        final int start, end, quotaMinutes;
        final String mode, windows;
        private final List<int[]> available = new ArrayList<>();

        Period(String range, String mode, String windows, int quotaMinutes) {
            this(WeekSchedule.parseRange(range), mode, windows, quotaMinutes);
        }

        Period(int[] bounds, String mode, String windows, int quotaMinutes) {
            start = bounds[0];
            end = bounds[1];
            if (start < 0 || start >= end || end > 1440)
                throw new IllegalArgumentException("请分别设置跨夜时段在两天内的策略");
            validateLimit(mode, quotaMinutes);
            this.mode = mode;
            this.quotaMinutes = quotaMinutes;
            this.windows = windows.trim();
            if (this.windows.length() > 8640) throw new IllegalArgumentException("时段配置过长");
            if (!this.windows.isEmpty()) for (String window : this.windows.split(",", -1)) {
                int[] range = WeekSchedule.parseRange(window);
                if (range[0] < start || range[1] > end) throw new IllegalArgumentException("可用时段必须在本段范围内");
                available.add(range);
            }
        }

        String range() { return WeekSchedule.clock(start) + "-" + WeekSchedule.clock(end); }
        boolean contains(int minute) { return start <= minute && minute < end; }
        boolean allows(int minute) {
            for (int[] range : available) if (range[0] <= minute && minute < range[1]) return true;
            return false;
        }
    }

    static final class Day {
        final String controlled, windows, mode;
        final boolean outsideAllowed;
        final int quotaMinutes;
        final List<Period> periods;
        Day(String controlled, boolean outsideAllowed, String mode, String windows, int quotaMinutes) {
            this(controlled, outsideAllowed, mode, windows, quotaMinutes, Collections.emptyList());
        }
        Day(String controlled, boolean outsideAllowed, String mode, String windows, int quotaMinutes, List<Period> periods) {
            validateLimit(mode, quotaMinutes);
            this.controlled = controlled; this.outsideAllowed = outsideAllowed; this.mode = mode;
            this.windows = windows; this.quotaMinutes = quotaMinutes;
            ArrayList<Period> sorted = new ArrayList<>(periods);
            sorted.sort(Comparator.comparingInt(period -> period.start));
            int previousEnd = 0;
            for (Period period : sorted) {
                if (period.start < previousEnd) throw new IllegalArgumentException("独立策略的时间段不可重叠");
                previousEnd = period.end;
            }
            this.periods = Collections.unmodifiableList(sorted);
        }
        Period periodAt(int minute) {
            for (Period period : periods) {
                if (period.start > minute) break;
                if (period.contains(minute)) return period;
            }
            return null;
        }
    }

    private static void validateLimit(String mode, int quotaMinutes) {
        if (!WINDOWS.equals(mode) && !QUOTA.equals(mode)) throw new IllegalArgumentException("未知管控模式");
        if (quotaMinutes < 1 || quotaMinutes > 1440) throw new IllegalArgumentException("额度应为 1–1440 分钟");
    }
    enum Reason { DISABLED, OUTSIDE_ALLOWED, WINDOW_ALLOWED, QUOTA_AVAILABLE, OUTSIDE_DENIED, WINDOW_DENIED,
        QUOTA_EXHAUSTED, USAGE_UNAVAILABLE, TEMPORARY_AUTHORIZATION }
    static final class Decision {
        final boolean allowed;
        final Reason reason;
        final long remainingMs;
        Decision(boolean allowed, Reason reason, long remainingMs) {
            this.allowed = allowed; this.reason = reason; this.remainingMs = remainingMs;
        }
    }
    final boolean enabled;
    final Day[] days;
    final WeekSchedule controlled, windows;

    ViewingRules(boolean enabled, Day[] input) {
        if (input == null || input.length != 7) throw new IllegalArgumentException("需要七天规则");
        String[] c = new String[7], w = new String[7];
        for (int i = 0; i < 7; i++) {
            if (input[i] == null) throw new IllegalArgumentException("缺少每日规则");
            c[i] = input[i].controlled; w[i] = input[i].windows;
        }
        controlled = new WeekSchedule(c); windows = new WeekSchedule(w);
        this.enabled = enabled; days = input.clone();
        for (int i = 0; i < 7; i++) {
            Day d = input[i];
            for (Period period : d.periods) for (int m = period.start; m < period.end; m++)
                if (!controlled.contains(i, m)) throw new IllegalArgumentException("星期" + (i + 1) + "的独立策略超出管控范围");
            if (WINDOWS.equals(d.mode)) for (int m = 0; m < 1440; m++)
                if (windows.contains(i, m) && !controlled.contains(i, m))
                    throw new IllegalArgumentException("星期" + (i + 1) + "的可用时间段超出管控范围");
            // Canonical daily slices avoid ambiguous ownership when editing a cross-midnight range.
            days[i] = new Day(controlled.text(i), d.outsideAllowed, d.mode, windows.text(i), d.quotaMinutes, d.periods);
        }
    }

    static ViewingRules legacy(boolean enabled, String[] ranges) {
        WeekSchedule old = new WeekSchedule(ranges);
        Day[] days = new Day[7];
        for (int i = 0; i < 7; i++) days[i] = new Day("00:00-24:00", false, WINDOWS, old.text(i), 60);
        return new ViewingRules(enabled, days);
    }

    Day day(ZonedDateTime now) { return days[now.getDayOfWeek().getValue() - 1]; }
    private static int minute(ZonedDateTime now) { return now.getHour() * 60 + now.getMinute(); }
    Period period(ZonedDateTime now) { return day(now).periodAt(minute(now)); }
    boolean quotaMode(ZonedDateTime now) {
        Period period = period(now);
        return QUOTA.equals(period == null ? day(now).mode : period.mode);
    }
    int quotaMinutes(ZonedDateTime now) {
        Period period = period(now);
        return period == null ? day(now).quotaMinutes : period.quotaMinutes;
    }
    String quotaKey(ZonedDateTime now) {
        Period period = period(now);
        String date = now.toLocalDate().toString();
        return period == null ? date : date + '@' + period.start;
    }
    boolean charges(ZonedDateTime now) {
        return enabled && quotaMode(now) && controlled.allowed(now);
    }
    Decision decide(ZonedDateTime now, long usedMs, boolean usageHealthy) {
        Day day = day(now);
        Period period = day.periodAt(minute(now));
        int minutes = period == null ? day.quotaMinutes : period.quotaMinutes;
        long remaining = Math.max(0, minutes * 60000L - Math.max(0, usedMs));
        if (!enabled) return new Decision(true, Reason.DISABLED, remaining);
        if (!controlled.allowed(now)) return new Decision(day.outsideAllowed,
                day.outsideAllowed ? Reason.OUTSIDE_ALLOWED : Reason.OUTSIDE_DENIED, remaining);
        if (WINDOWS.equals(period == null ? day.mode : period.mode)) {
            boolean allowed = period == null ? windows.allowed(now) : period.allows(minute(now));
            return new Decision(allowed, allowed ? Reason.WINDOW_ALLOWED : Reason.WINDOW_DENIED, remaining);
        }
        if (!usageHealthy) return new Decision(false, Reason.USAGE_UNAVAILABLE, remaining);
        return new Decision(remaining > 0, remaining > 0 ? Reason.QUOTA_AVAILABLE : Reason.QUOTA_EXHAUSTED, remaining);
    }
    /** Days (bit 0 = Monday) with no minute that a window, quota or open outside time could ever allow. */
    int unavailableDays() {
        int closed = 0;
        for (int d = 0; d < 7; d++) {
            Day day = days[d];
            boolean possible = false;
            for (int m = 0; m < 1440 && !possible; m++) {
                Period period = day.periodAt(m);
                possible = period != null ? QUOTA.equals(period.mode) || period.allows(m)
                        : controlled.contains(d, m) ? QUOTA.equals(day.mode) || windows.contains(d, m) : day.outsideAllowed;
            }
            if (!possible) closed |= 1 << d;
        }
        return closed;
    }
    long nextChange(ZonedDateTime now) {
        long next = Math.min(controlled.nextChange(now), windows.nextChange(now));
        for (Period period : day(now).periods) {
            next = Math.min(next, futureBoundary(now, period.start));
            next = Math.min(next, futureBoundary(now, period.end));
            if (WINDOWS.equals(period.mode)) for (int[] range : period.available) {
                next = Math.min(next, futureBoundary(now, range[0]));
                next = Math.min(next, futureBoundary(now, range[1]));
            }
        }
        return next;
    }

    private static long futureBoundary(ZonedDateTime now, int minute) {
        long edge = now.toLocalDate().plusDays(minute / 1440).atTime(minute % 1440 / 60, minute % 60)
                .atZone(now.getZone()).toInstant().toEpochMilli();
        return edge > now.toInstant().toEpochMilli() ? edge : Long.MAX_VALUE;
    }
}
