package com.gathin.tvhome;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Local weekly time, ISO weekdays Monday=0. Endpoints are exclusive. */
final class WeekSchedule {
    private final boolean[] minutes = new boolean[7 * 1440];

    WeekSchedule(String[] days) {
        if (days == null || days.length != 7) throw new IllegalArgumentException("需要七天的时段");
        for (int day = 0; day < 7; day++) {
            if (days[day] == null) throw new IllegalArgumentException("时段不能为空值");
            String text = days[day].trim();
            if (text.isEmpty()) continue;
            // A minute-resolution day can have at most 720 disjoint ranges. Leave room for canonical
            // cross-midnight splits; imposing the old 20 input ranges on normalized days loses valid data.
            if (text.length() > 8640) throw new IllegalArgumentException("时段配置过长");
            String[] ranges = text.split(",", -1);
            if (ranges.length > 720) throw new IllegalArgumentException("每天最多 720 个时段");
            for (String range : ranges) {
                int[] bounds = parseRange(range);
                for (int m = bounds[0]; m < bounds[1]; m++) minutes[(day * 1440 + m) % minutes.length] = true;
            }
        }
    }

    static int[] parseRange(String range) {
        String[] pair = range.trim().split("-", -1);
        if (pair.length != 2) throw new IllegalArgumentException("时段格式应为 HH:mm-HH:mm");
        int from = minute(pair[0], false), to = minute(pair[1], true);
        if (from == to) throw new IllegalArgumentException("开始与结束不能相同；全天请用 00:00-24:00");
        return new int[]{from, to < from ? to + 1440 : to};
    }

    private static int minute(String value, boolean end) {
        if (!value.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]") && !(end && value.equals("24:00")))
            throw new IllegalArgumentException("时间必须是 00:00–23:59；结束允许 24:00");
        return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3));
    }

    boolean contains(int day, int minute) { return minutes[day * 1440 + minute]; }

    String text(int day) {
        List<String> out = new ArrayList<>();
        for (int[] range : ranges(day)) out.add(clock(range[0]) + "-" + clock(range[1]));
        return String.join(",", out);
    }

    boolean allowed(ZonedDateTime now) {
        return minutes[(now.getDayOfWeek().getValue() - 1) * 1440 + now.getHour() * 60 + now.getMinute()];
    }

    List<int[]> ranges(int day) {
        List<int[]> out = new ArrayList<>();
        for (int m = 0; m < 1440;) {
            if (!minutes[day * 1440 + m]) { m++; continue; }
            int start = m++;
            while (m < 1440 && minutes[day * 1440 + m]) m++;
            out.add(new int[]{start, m});
        }
        return out;
    }

    String summary(int day) {
        List<String> out = new ArrayList<>();
        for (int[] range : ranges(day)) out.add(clock(range[0]) + "–" + clock(range[1]));
        return out.isEmpty() ? "无可用时段" : String.join("、", out);
    }

    static String clock(int minute) { return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60); }

    long nextChange(ZonedDateTime now) {
        // The next midnight always counts as a change (it refreshes the daily label), so only the rest of today
        // needs scanning.
        LocalDate date = now.toLocalDate();
        long nowMs = now.toInstant().toEpochMilli();
        int base = (now.getDayOfWeek().getValue() - 1) * 1440;
        for (int m = now.getHour() * 60 + now.getMinute() + 1; m < 1440; m++) {
            if (minutes[base + m] == minutes[base + m - 1]) continue;
            // A wall time repeated when clocks go back can map before now; callers loop until the edge, so skip it.
            long edge = date.atTime(m / 60, m % 60).atZone(now.getZone()).toInstant().toEpochMilli();
            if (edge > nowMs) return edge;
        }
        return date.plusDays(1).atStartOfDay(now.getZone()).toInstant().toEpochMilli();
    }
}
