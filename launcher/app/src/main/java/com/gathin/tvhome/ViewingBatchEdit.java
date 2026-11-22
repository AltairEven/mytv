package com.gathin.tvhome;

/** Apply one immutable rule to a selection; validate the entire week before changing the UI draft. */
final class ViewingBatchEdit {
    static int first(int mask) {
        if (mask <= 0 || (mask & ~127) != 0) throw new IllegalArgumentException("请至少选择一天");
        return Integer.numberOfTrailingZeros(mask);
    }
    static ViewingRules.Day[] apply(boolean enabled, ViewingRules.Day[] original, int mask, ViewingRules.Day rule) {
        first(mask);
        if (original == null || original.length != 7 || rule == null)
            throw new IllegalArgumentException("每日规则不完整");
        ViewingRules.Day[] proposed = original.clone();
        for (int day=0;day<7;day++) if ((mask & 1 << day) != 0) proposed[day] = rule;
        return new ViewingRules(enabled, proposed).days;
    }
    static int changedOutside(ViewingRules.Day[] before, ViewingRules.Day[] after, int mask) {
        int changed = 0;
        for (int day=0;day<7;day++) if ((mask & 1 << day) == 0 && !same(before[day], after[day])) changed |= 1 << day;
        return changed;
    }
    static boolean hasUnsavedChanges(ViewingRules original, boolean enabled, ViewingRules.Day[] draft) {
        return original.enabled != enabled || changedOutside(original.days, draft, 0) != 0;
    }
    /** Period usage is kept under its start minute: a quota period with a start the day did not have
     *  does not carry over what the period it replaced had used. */
    static boolean restartsPeriodUsage(ViewingRules.Day before, ViewingRules.Day after) {
        return after.periods.stream().anyMatch(period -> ViewingRules.QUOTA.equals(period.mode)
                && before.periods.stream().noneMatch(old -> old.start == period.start));
    }
    static boolean same(ViewingRules.Day a, ViewingRules.Day b) {
        if (!a.controlled.equals(b.controlled) || !a.windows.equals(b.windows) || !a.mode.equals(b.mode)
                || a.outsideAllowed != b.outsideAllowed || a.quotaMinutes != b.quotaMinutes
                || a.periods.size() != b.periods.size()) return false;
        for (int i = 0; i < a.periods.size(); i++) {
            ViewingRules.Period left = a.periods.get(i), right = b.periods.get(i);
            if (left.start != right.start || left.end != right.end || left.quotaMinutes != right.quotaMinutes
                    || !left.mode.equals(right.mode) || !left.windows.equals(right.windows)) return false;
        }
        return true;
    }
}
