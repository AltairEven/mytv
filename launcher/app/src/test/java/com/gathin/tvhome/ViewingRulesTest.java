package com.gathin.tvhome;

import java.time.ZonedDateTime;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class ViewingRulesTest {
    static ZonedDateTime at(String time) { return ZonedDateTime.parse(time + "+08:00[Asia/Shanghai]"); }
    static ViewingRules.Day day(String controlled, boolean outside, String mode, String windows, int quota) {
        return new ViewingRules.Day(controlled, outside, mode, windows, quota);
    }
    static ViewingRules.Day[] days() {
        ViewingRules.Day[] result = new ViewingRules.Day[7];
        for (int i = 0; i < 7; i++) result[i] = day("", false, "windows", "", 60);
        return result;
    }
    static ViewingRules quota(boolean outside, int limit) {
        ViewingRules.Day[] days = days();
        days[0] = day("09:00-12:00,18:00-21:00", outside, "quota", "", limit);
        return new ViewingRules(true, days);
    }
    static ViewingRules.Day independent(String coverage, ViewingRules.Period... periods) {
        return new ViewingRules.Day(coverage, false, "quota", "", 60, Arrays.asList(periods));
    }

    @Test public void eachPeriodUsesItsOwnModeAndAcceptsAdjacentRules() {
        ViewingRules.Day[] schedule = days();
        schedule[0] = independent("09:00-12:00",
                new ViewingRules.Period("09:00-10:00", "windows", "09:20-10:00", 60),
                new ViewingRules.Period("10:00-11:00", "quota", "", 15));
        ViewingRules rules = new ViewingRules(true, schedule);
        assertEquals(ViewingRules.Reason.WINDOW_DENIED, rules.decide(at("2026-11-02T09:19:59"), 0, true).reason);
        assertEquals(ViewingRules.Reason.WINDOW_ALLOWED, rules.decide(at("2026-11-02T09:20:00"), 0, false).reason);
        assertFalse(rules.charges(at("2026-11-02T09:30:00")));
        ZonedDateTime boundary = at("2026-11-02T10:00:00");
        assertEquals(boundary.toInstant().toEpochMilli(), rules.nextChange(boundary.minusSeconds(1)));
        assertEquals(15 * 60_000L, rules.decide(boundary, 0, true).remainingMs);
        assertTrue(rules.charges(boundary));
        assertEquals(60 * 60_000L, rules.decide(boundary.plusHours(1), 0, true).remainingMs);
        assertEquals(ViewingRules.Reason.OUTSIDE_DENIED, rules.decide(boundary.plusHours(2), 0, true).reason);
    }

    @Test public void customPeriodsMustBeWithinControlledTimeAndMayNotOverlap() {
        ViewingRules.Period first = new ViewingRules.Period("09:00-10:00", "quota", "", 15);
        ViewingRules.Period overlap = new ViewingRules.Period("09:30-11:00", "quota", "", 30);
        assertThrows(IllegalArgumentException.class, () -> independent("09:00-11:00", first, overlap));
        ViewingRules.Day[] schedule = days();
        schedule[0] = independent("09:30-11:00", first);
        assertThrows(IllegalArgumentException.class, () -> new ViewingRules(true, schedule));
        assertThrows(IllegalArgumentException.class,
                () -> new ViewingRules.Period("09:00-10:00", "windows", "09:30-10:01", 15));
        assertThrows(IllegalArgumentException.class,
                () -> new ViewingRules.Period("23:00-01:00", "quota", "", 15));
    }

    @Test public void overnightCoverageCanHaveDifferentPoliciesOnEachDate() {
        ViewingRules.Day[] schedule = days();
        schedule[6] = independent("23:00-01:00", new ViewingRules.Period("23:00-24:00", "quota", "", 15));
        schedule[0] = independent("", new ViewingRules.Period("00:00-01:00", "windows", "00:30-01:00", 60));
        ViewingRules rules = new ViewingRules(true, schedule);
        assertEquals("00:00-01:00", rules.days[0].controlled);
        assertTrue(rules.charges(at("2026-11-01T23:59:00")));
        assertEquals(ViewingRules.Reason.WINDOW_DENIED, rules.decide(at("2026-11-02T00:00:00"), 0, true).reason);
        assertEquals(ViewingRules.Reason.WINDOW_ALLOWED, rules.decide(at("2026-11-02T00:30:00"), 0, true).reason);
    }
    @Test public void outsideStrategyAndQuotaAreIndependent() {
        for (boolean outside : new boolean[]{false, true}) {
            ViewingRules rules = quota(outside, 60);
            assertEquals(outside, rules.decide(at("2026-11-02T08:59:59"), 3600000, true).allowed);
            assertEquals(outside, rules.decide(at("2026-11-02T21:00:00"), 3600000, true).allowed);
            assertTrue(rules.decide(at("2026-11-02T18:00:00"), 3599999, true).allowed);
            assertFalse(rules.decide(at("2026-11-02T18:00:00"), 3600000, true).allowed);
            assertFalse(rules.charges(at("2026-11-02T12:00:00")));
            assertTrue(rules.charges(at("2026-11-02T11:59:59")));
        }
    }
    @Test public void allFourPolicyCombinations() {
        for (boolean outside : new boolean[]{false, true}) for (String mode : new String[]{"windows", "quota"}) {
            ViewingRules.Day[] days = days();
            days[0] = day("18:00-21:00", outside, mode, "19:00-20:00", 60);
            ViewingRules rules = new ViewingRules(true, days);
            assertEquals(outside, rules.decide(at("2026-11-02T17:00:00"), 0, true).allowed);
            assertTrue(rules.decide(at("2026-11-02T19:00:00"), 0, true).allowed);
            assertEquals(mode.equals("quota"), rules.decide(at("2026-11-02T20:00:00"), 0, true).allowed);
            assertFalse(rules.charges(at("2026-11-02T22:00:00")));
        }
    }
    @Test public void invalidAndOutOfBoundsWindowsAreRejectedWithoutSilentClipping() {
        ViewingRules.Day[] days = days();
        days[0] = day("18:00-21:00", true, "windows", "17:00-19:00", 60);
        assertThrows(IllegalArgumentException.class, () -> new ViewingRules(true, days));
        for (int quota : new int[]{-1, 0, 1441})
            assertThrows(IllegalArgumentException.class, () -> day("", false, "quota", "", quota));
        assertThrows(IllegalArgumentException.class, () -> day("", false, "typo", "", 60));
        assertThrows(IllegalArgumentException.class, () -> new ViewingRules(true, new ViewingRules.Day[7]));
    }
    @Test public void emptyControlUsesOutsideStrategyEvenWithNoWindows() {
        ViewingRules.Day[] days = days(); days[0] = day("", true, "quota", "", 1);
        ViewingRules rules = new ViewingRules(true, days);
        assertTrue(rules.decide(at("2026-11-02T10:00:00"), 999999, false).allowed);
        assertFalse(rules.charges(at("2026-11-02T10:00:00")));
        assertEquals(0b1111110, rules.unavailableDays());
        assertEquals(0b1111111, new ViewingRules(true, days()).unavailableDays());
    }
    static ViewingRules sundayAsSavedOnTheTv(String first, String second) {
        ViewingRules.Day[] week = days();
        for (int i = 0; i < 6; i++) week[i] = day("", true, "quota", "", 60);
        // 2026-11-22 policy_json: outside denied, both independent periods in windows mode.
        week[6] = new ViewingRules.Day("13:00-14:00,18:00-20:00", false, "quota", "", 60, Arrays.asList(
                new ViewingRules.Period("13:00-14:00", "windows", first, 60),
                new ViewingRules.Period("18:00-20:00", "windows", second, 60)));
        return new ViewingRules(true, week);
    }
    @Test public void aDayWhoseWindowPeriodsListNoTimeIsReportedAsClosedAllDay() {
        assertEquals(1 << 6, sundayAsSavedOnTheTv("", "").unavailableDays());
        assertEquals(0, sundayAsSavedOnTheTv("13:00-14:00", "18:00-20:00").unavailableDays());
    }
    @Test public void oldSchedulesMigrateExactlyForEveryMinuteIncludingSundayCarry() {
        String[] old = {"18:00-20:00", "", "12:00-13:00", "", "", "", "23:00-01:00"};
        WeekSchedule previous = new WeekSchedule(old);
        for (boolean enabled : new boolean[]{true, false}) {
            ViewingRules migrated = ViewingRules.legacy(enabled, old);
            ZonedDateTime now = at("2026-11-02T00:00:00");
            for (int minute = 0; minute < 10080; minute++, now = now.plusMinutes(1))
                assertEquals(!enabled || previous.allowed(now), migrated.decide(now, 9999999, true).allowed);
        }
    }
    @Test public void midnightUsesReceivingDaysModeQuotaAndNormalizesRanges() {
        ViewingRules.Day[] days = days();
        days[6] = day("23:00-02:00", false, "quota", "", 60);
        days[0] = day("", true, "windows", "00:30-01:00", 10);
        ViewingRules rules = new ViewingRules(true, days);
        assertEquals("00:00-02:00", rules.days[0].controlled);
        assertEquals("23:00-24:00", rules.days[6].controlled);
        assertTrue(rules.decide(at("2026-11-01T23:30:00"), 0, true).allowed);
        assertFalse(rules.decide(at("2026-11-02T00:00:00"), 0, true).allowed);
        assertTrue(rules.decide(at("2026-11-02T00:30:00"), 9999999, false).allowed);
        assertEquals(at("2026-11-02T00:00:00").toInstant().toEpochMilli(), rules.nextChange(at("2026-11-01T23:30:00")));
    }
    @Test public void loweredLimitsPreserveUsageAndIncreasedLimitsRelease() {
        assertFalse(quota(false, 30).decide(at("2026-11-02T18:00:00"), 2400000, true).allowed);
        assertEquals(1200000, quota(false, 60).decide(at("2026-11-02T18:00:00"), 2400000, true).remainingMs);
    }
    @Test public void failedUsageStorageBlocksOnlyQuotaInsideControlledTime() {
        ViewingRules rules = quota(true, 60);
        assertEquals(ViewingRules.Reason.USAGE_UNAVAILABLE, rules.decide(at("2026-11-02T18:00:00"), 0, false).reason);
        assertTrue(rules.decide(at("2026-11-02T22:00:00"), 0, false).allowed);
        ViewingRules disabled = new ViewingRules(false, rules.days);
        assertTrue(disabled.decide(at("2026-11-02T18:00:00"), 99999999, false).allowed);
        assertFalse(disabled.charges(at("2026-11-02T18:00:00")));
    }
    @Test public void reusingNormalizedCrossDayRulesDoesNotDuplicateOrChangeThem() {
        ViewingRules.Day[] days = days(); days[0] = day("23:00-02:00", false, "quota", "", 60);
        ViewingRules first = new ViewingRules(true, days), second = new ViewingRules(true, first.days);
        for (int d=0;d<7;d++) assertEquals(first.days[d].controlled, second.days[d].controlled);
        days[0] = day("", true, "windows", "", 1);
        assertEquals("23:00-24:00", first.days[0].controlled);
    }
    @Test public void migrationAndReloadKeepTwentyRangesPlusPreviousDayCarry() {
        StringBuilder monday = new StringBuilder();
        for (int m = 120; m < 160; m += 2) {
            if (monday.length() > 0) monday.append(",");
            monday.append(WeekSchedule.clock(m)).append("-").append(WeekSchedule.clock(m + 1));
        }
        ViewingRules migrated = ViewingRules.legacy(true,
                new String[]{monday.toString(), "", "", "", "", "", "23:00-01:00"});
        ViewingRules reloaded = new ViewingRules(true, migrated.days);
        assertEquals(21, reloaded.windows.ranges(0).size());
        assertTrue(reloaded.decide(at("2026-11-02T00:30:00"), 0, true).allowed);
    }
}
