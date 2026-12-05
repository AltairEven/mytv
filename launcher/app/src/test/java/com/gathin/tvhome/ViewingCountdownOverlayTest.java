package com.gathin.tvhome;

import java.time.ZonedDateTime;
import org.junit.Test;
import static com.gathin.tvhome.ViewingNotice.MINUTE_MS;
import static com.gathin.tvhome.ViewingRulesTest.at;
import static com.gathin.tvhome.ViewingRulesTest.day;
import static com.gathin.tvhome.ViewingRulesTest.days;
import static org.junit.Assert.*;

public class ViewingCountdownOverlayTest {
    private static void frame(long left, boolean seconds, long number, long delay, float alpha) {
        ViewingCountdownOverlay.Frame frame = ViewingCountdownOverlay.Frame.forRemaining(left);
        assertEquals(seconds, frame.seconds);
        assertEquals(number, frame.number);
        assertEquals(delay, frame.delayMs);
        assertEquals(alpha, frame.alpha, 0f);
    }

    @Test public void minuteReadoutAlignsWithDeadlineEvenAfterALateTick() {
        frame(18 * MINUTE_MS, false, 18, MINUTE_MS, .35f);
        frame(16 * MINUTE_MS + 500, false, 17, 500, .35f);
        frame(60_001, false, 2, 1, .35f);
    }

    @Test public void exactlySixtySecondsSwitchesToOpaqueSecondsUntilExpiry() {
        frame(60_000, true, 60, 1000, 1f);
        frame(59_999, true, 60, 999, 1f);
        frame(59_000, true, 59, 1000, 1f);
        frame(1, true, 1, 1, 1f);
        assertNull(ViewingCountdownOverlay.Frame.forRemaining(0));
        assertNull(ViewingCountdownOverlay.Frame.forRemaining(-500));
    }

    private static long playback(ViewingRules rules, String time, long used, boolean watching) {
        ZonedDateTime now = at(time);
        return ViewingNotice.playbackRemainingMs(watching, rules, now, rules.decide(now, used, true),
                date -> rules.quotaKey(now).equals(rules.quotaKey(date)) ? used : 0, true);
    }

    @Test public void hidesWhileOnGlassOrAsleepOrOutsideActiveControls() {
        ViewingRules rules = ViewingRulesTest.quota(true, 20);
        String inside = "2026-11-02T18:15:00";
        assertEquals(0, playback(rules, inside, 0, false));
        assertEquals(0, playback(new ViewingRules(false, rules.days), inside, 0, true));
        assertEquals(0, playback(rules, "2026-11-02T12:00:00", 0, true));
        assertEquals(0, playback(rules, inside, 20 * MINUTE_MS, true));
    }

    @Test public void subtractsRecordedUsageAndStopsAtTheEndOfControlEvenWhenOutsideIsOpen() {
        ViewingRules rules = ViewingRulesTest.quota(true, 60);
        assertEquals(18 * MINUTE_MS, playback(rules, "2026-11-02T18:15:00", 42 * MINUTE_MS, true));
        assertEquals(1, playback(rules, "2026-11-02T20:59:59.999", 0, true));
    }

    @Test public void windowsCountToTheClosingTimeEvenIfTheQuotaFieldIsShorter() {
        ViewingRules.Day[] week = days();
        week[0] = day("18:00-21:00", true, "windows", "18:00-20:00", 1);
        ViewingRules rules = new ViewingRules(true, week);
        assertEquals(25 * MINUTE_MS, playback(rules, "2026-11-02T19:35:00", 0, true));
        assertEquals(0, playback(rules, "2026-11-02T20:00:00", 0, true));
    }

    @Test public void continuousOvernightViewingUsesTheNextDaysActualLimit() {
        ViewingRules.Day[] week = days();
        week[0] = day("23:00-01:00", false, "windows", "23:00-24:00", 60);
        week[1] = day("", true, "quota", "", 5);
        assertEquals(6 * MINUTE_MS, playback(new ViewingRules(true, week), "2026-11-02T23:59:00", 0, true));
    }

    @Test public void grantKeepsItsDeadlineAcrossTheEndOfControlledTime() {
        ViewingRules rules = ViewingRulesTest.quota(false, 10);
        ViewingAuthorization grant = new ViewingAuthorization();
        grant.start(2, 100);
        assertEquals(120_000, ViewingNotice.playbackRemainingMs(true, rules, at("2026-11-02T20:59:30"),
                grant.decision(100), t -> 10 * MINUTE_MS, true));
        assertEquals(90_000, ViewingNotice.playbackRemainingMs(true, rules, at("2026-11-02T21:00:00"),
                grant.decision(30_100), t -> 10 * MINUTE_MS, true));
    }

    @Test public void grantStartedBeforeSaturdayControlHidesOnGlassAndResumesWithActualTimeLeft() {
        ViewingRules.Day[] week = days();
        week[5] = day("12:00-20:30", false, "quota", "", 180);
        ViewingRules rules = new ViewingRules(true, week);
        ZonedDateTime start = at("2026-12-05T11:59:00");
        ViewingAuthorization grant = new ViewingAuthorization();
        grant.start(3, 0);
        assertFalse(rules.decide(start, 0, true).allowed);
        assertEquals(180_000, ViewingNotice.playbackRemainingMs(true, rules, start,
                grant.decision(0), t -> 0, true));
        assertEquals(0, ViewingNotice.playbackRemainingMs(false, rules, start.plusSeconds(30),
                grant.decision(30_000), t -> 0, true));
        assertEquals(60_000, ViewingNotice.playbackRemainingMs(true, rules, start.plusMinutes(2),
                grant.decision(120_000), t -> 0, true));
        assertNull(grant.decision(180_000));
        assertEquals(180 * MINUTE_MS, playback(rules, "2026-12-05T12:02:00", 0, true));
    }

    @Test public void activeGrantAlsoDisplaysWhenTheWeeklyScheduleIsOff() {
        ViewingRules rules = new ViewingRules(false, days());
        ZonedDateTime now = at("2026-12-05T11:30:00");
        ViewingAuthorization grant = new ViewingAuthorization();
        grant.start(2, 0);
        assertEquals(120_000, ViewingNotice.playbackRemainingMs(true, rules, now,
                grant.decision(0), t -> 0, true));
        grant.end();
        assertNull(grant.decision(1000));
        assertEquals(0, playback(rules, "2026-12-05T11:30:01", 0, true));
    }

    @Test public void allWeekOpenShowsTimeLeftInTodaysSchedule() {
        ViewingRules.Day[] week = days();
        java.util.Arrays.fill(week, day("00:00-24:00", true, "windows", "00:00-24:00", 1));
        assertEquals(35 * MINUTE_MS, playback(new ViewingRules(true, week), "2026-11-02T23:25:00", 0, true));
    }
}
