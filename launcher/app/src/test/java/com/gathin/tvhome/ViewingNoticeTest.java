package com.gathin.tvhome;

import java.time.ZonedDateTime;

import org.junit.Test;

import static com.gathin.tvhome.ViewingNotice.MINUTE_MS;
import static com.gathin.tvhome.ViewingRulesTest.at;
import static com.gathin.tvhome.ViewingRulesTest.day;
import static com.gathin.tvhome.ViewingRulesTest.days;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ViewingNoticeTest {
    private static ViewingNotice notice(ViewingRules rules, String time, long used) {
        ZonedDateTime now = at(time);
        return ViewingNotice.evaluate(rules, now, date -> date.toLocalDate().equals(now.toLocalDate()) ? used : 0, true);
    }

    @Test public void quotaWarningUsesStrictTenMinuteThreshold() {
        ViewingRules rules = ViewingRulesTest.quota(false, 60);
        ViewingNotice ten = notice(rules, "2026-11-02T18:00:00", 50 * MINUTE_MS);
        assertEquals(ViewingNotice.State.AVAILABLE, ten.state);
        assertEquals(10 * MINUTE_MS, ten.remainingMs);
        assertNull(ten.changeAt);
        assertEquals(Long.MAX_VALUE, ten.delayUntilWarning());

        ViewingNotice underTen = notice(rules, "2026-11-02T18:00:00", 50 * MINUTE_MS + 1);
        assertEquals(ViewingNotice.State.LOW_TIME, underTen.state);
        assertEquals(10 * MINUTE_MS - 1, underTen.remainingMs);
        assertEquals(ViewingNotice.State.BLOCKED, notice(rules, "2026-11-02T18:00:00", 60 * MINUTE_MS).state);
    }

    @Test public void windowWarningUsesItsClosingTime() {
        ViewingRules.Day[] schedule = days();
        schedule[0] = day("18:00-21:00", false, "windows", "18:30-19:00,20:00-20:30", 60);
        ViewingRules rules = new ViewingRules(true, schedule);

        ViewingNotice ten = notice(rules, "2026-11-02T18:50:00", 0);
        assertEquals(ViewingNotice.State.AVAILABLE, ten.state);
        assertEquals(1, ten.delayUntilWarning());
        ViewingNotice low = notice(rules, "2026-11-02T18:50:00.001", 0);
        assertEquals(ViewingNotice.State.LOW_TIME, low.state);
        assertEquals(at("2026-11-02T19:00:00"), low.changeAt);
        ViewingNotice blocked = notice(rules, "2026-11-02T19:00:00", 0);
        assertEquals(ViewingNotice.State.BLOCKED, blocked.state);
        assertEquals(at("2026-11-02T20:00:00"), blocked.changeAt);
    }

    @Test public void upcomingClosureTakesPrecedenceOverAHigherDailyQuota() {
        ViewingRules rules = ViewingRulesTest.quota(false, 60);
        ViewingNotice low = notice(rules, "2026-11-02T11:53:00", 0);
        assertEquals(ViewingNotice.State.LOW_TIME, low.state);
        assertEquals(7 * MINUTE_MS, low.remainingMs);
        assertEquals(at("2026-11-02T12:00:00"), low.changeAt);
    }

    @Test public void laterQuotaSchedulesWarningBeforeItsControlledPeriodStarts() {
        ViewingRules.Day[] schedule = days();
        schedule[0] = day("12:00-13:00", true, "quota", "", 60);
        ViewingRules rules = new ViewingRules(true, schedule);
        long usedWithFiveMinutesLeft = 55 * MINUTE_MS;
        long usedWithFiveAndAHalfMinutesLeft = usedWithFiveMinutesLeft - 30_000;

        ViewingNotice early = notice(rules, "2026-11-02T11:55:00", usedWithFiveAndAHalfMinutesLeft);
        assertEquals(ViewingNotice.State.AVAILABLE, early.state);
        assertEquals(30_001, early.delayUntilWarning());
        assertNull(early.changeAt);
        assertEquals(1, notice(rules, "2026-11-02T11:55:30", usedWithFiveAndAHalfMinutesLeft).delayUntilWarning());
        assertEquals(ViewingNotice.State.LOW_TIME,
                notice(rules, "2026-11-02T11:55:30.001", usedWithFiveAndAHalfMinutesLeft).state);

        ViewingNotice exact = notice(rules, "2026-11-02T11:55:00", usedWithFiveMinutesLeft);
        assertEquals(ViewingNotice.State.AVAILABLE, exact.state);
        assertEquals(1, exact.delayUntilWarning());
        assertNull(exact.changeAt);
    }

    @Test public void deadlineFromTomorrowQuotaStillCountsDownOnHome() {
        ViewingRules.Day[] schedule = days();
        schedule[0] = day("22:00-24:00", false, "quota", "", 60);
        schedule[1] = day("00:00-01:00", false, "quota", "", 3);
        ViewingNotice notice = notice(new ViewingRules(true, schedule), "2026-11-02T23:52:30", 0);
        assertEquals(ViewingRules.Reason.QUOTA_AVAILABLE, notice.decision.reason);
        assertEquals(ViewingNotice.State.AVAILABLE, notice.state);
        assertEquals(30_001, notice.delayUntilWarning());
    }

    @Test public void quotaExhaustionAtTheStartOfAllowedTimeDoesNotWarn() {
        ViewingRules rules = ViewingRulesTest.quota(true, 60);
        ViewingNotice result = notice(rules, "2026-11-02T20:59:00", 59 * MINUTE_MS);
        assertEquals(ViewingNotice.State.AVAILABLE, result.state);
        assertEquals(at("2026-11-03T00:00:00"), result.changeAt);
    }

    @Test public void exhaustedQuotaDoesNotAdvertiseAnotherSlotOnTheSameDay() {
        ViewingRules.Day[] schedule = days();
        schedule[0] = day("09:00-10:00,18:00-19:00", false, "quota", "", 10);
        schedule[1] = day("08:00-10:00", false, "quota", "", 10);
        ViewingNotice blocked = notice(new ViewingRules(true, schedule), "2026-11-02T09:10:00", 10 * MINUTE_MS);
        assertEquals(ViewingNotice.State.BLOCKED, blocked.state);
        assertEquals(at("2026-11-03T08:00:00"), blocked.changeAt);
    }

    @Test public void exhaustedMorningPeriodAdvertisesTheIndependentEveningQuota() {
        ViewingRules.Day[] week = days();
        week[0] = ViewingRulesTest.independent("09:00-10:00,18:00-19:00",
                new ViewingRules.Period("09:00-10:00", "quota", "", 10),
                new ViewingRules.Period("18:00-19:00", "quota", "", 20));
        ViewingRules rules = new ViewingRules(true, week);
        ZonedDateTime now = at("2026-11-02T09:10:00");
        ViewingNotice notice = ViewingNotice.evaluate(rules, now,
                time -> rules.quotaKey(time).equals(rules.quotaKey(now)) ? 10 * MINUTE_MS : 0, true);
        assertEquals(ViewingNotice.State.BLOCKED, notice.state);
        assertEquals(at("2026-11-02T18:00:00"), notice.changeAt);
    }

    @Test public void projectionKeepsEarlierUsageWhenReturningToTheSharedDailyBucket() {
        ViewingRules.Day[] week = days();
        week[0] = new ViewingRules.Day("09:00-10:00", false, "quota", "", 10,
                java.util.Collections.singletonList(new ViewingRules.Period("09:10-09:20", "windows", "09:10-09:20", 60)));
        ViewingRules rules = new ViewingRules(true, week);
        ViewingNotice notice = notice(rules, "2026-11-02T09:05:00", 0);
        assertEquals(20 * MINUTE_MS, notice.remainingMs);
    }
}
