package com.gathin.tvhome;

import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.gathin.tvhome.ViewingRulesTest.*;

public class UsageLedgerTest {
    @Test public void pruningKeepsTheNewestDatesWithTheirPeriodBucketsAndAlwaysToday() {
        Map<String, Long> saved = new HashMap<>();
        for (int day = 20; day <= 29; day++) saved.put("2026-10-" + day, (long) day);
        saved.put("2026-10-20@1080", 1L); saved.put("2026-10-29@540", 2L);
        UsageLedger ledger = new UsageLedger(saved);
        ledger.prune(8, java.time.LocalDate.parse("2026-10-29"));
        Map<String, Long> expected = new HashMap<>();
        for (int day = 22; day <= 29; day++) expected.put("2026-10-" + day, (long) day);
        expected.put("2026-10-29@540", 2L);
        assertEquals(expected, ledger.snapshot());
        // A clock set years back still keeps its own day while the real newest dates stay.
        ledger.prune(8, java.time.LocalDate.parse("2022-01-01"));
        assertEquals(expected, ledger.snapshot());
    }

    @Test public void aClockThatJumpsAheadCannotEvictTodaysRealTotal() {
        Map<String, Long> saved = new HashMap<>();
        for (int day = 15; day <= 22; day++) saved.put("2026-11-" + day, (long) day);
        saved.put("2030-01-01", 5L);
        UsageLedger ledger = new UsageLedger(saved);
        ledger.prune(8, java.time.LocalDate.parse("2026-11-22"));
        assertEquals(22L, ledger.used("2026-11-22"));
        assertEquals(5L, ledger.used("2030-01-01"));
        assertEquals(0L, ledger.used("2026-11-15"));
    }

    @Test public void adjacentPeriodsHaveSeparateQuotaBucketsAndRetainTheLegacyDailyTotal() {
        ZonedDateTime start = at("2026-11-02T09:18:00");
        ZonedDateTime next = start.plusMinutes(2);
        ViewingRules.Day[] week = days();
        week[0] = independent("09:00-10:00",
                new ViewingRules.Period("09:00-09:20", "quota", "", 5),
                new ViewingRules.Period("09:20-10:00", "quota", "", 10));
        ViewingRules rules = new ViewingRules(true, week);
        UsageLedger ledger = new UsageLedger(Collections.singletonMap("2026-11-02", 60_000L));
        ledger.update(start, 0, rules, true, 0);
        ledger.advance(420_000);
        assertEquals(120_000, ledger.used(rules.quotaKey(start)));
        assertEquals(300_000, ledger.used(rules.quotaKey(next)));
        UsageLedger reloaded = new UsageLedger(ledger.snapshot());
        assertEquals(480_000, reloaded.used(start.toLocalDate()));
        assertEquals(300_000, reloaded.used(rules.quotaKey(next)));
    }

    @Test public void temporaryAuthorizationPausesBothPeriodsAndChargingResumesInTheCurrentOne() {
        ZonedDateTime start = at("2026-11-02T09:19:00");
        ViewingRules.Day[] week = days();
        week[0] = independent("09:00-10:00",
                new ViewingRules.Period("09:00-09:20", "quota", "", 5),
                new ViewingRules.Period("09:20-10:00", "quota", "", 10));
        ViewingRules rules = new ViewingRules(true, week);
        UsageLedger ledger = new UsageLedger(Collections.emptyMap());
        ledger.update(start, 0, rules, true, 120_000);
        ledger.advance(125_000);
        assertEquals(0, ledger.used(rules.quotaKey(start)));
        assertEquals(5000, ledger.used(rules.quotaKey(start.plusMinutes(1))));
    }

    @Test public void authorizationPausesExistingQuotaAndLateExpiryChargesOnlyTheOverrun() {
        ZonedDateTime start = at("2026-11-02T18:00:00");
        ViewingRules rules = quota(false, 60);
        UsageLedger ledger = new UsageLedger(Collections.emptyMap());
        ledger.update(start, 0, rules, true, 0);
        ledger.update(start.plusMinutes(10), 600_000, rules, true, 720_000);
        ledger.advance(719_999);
        assertEquals(600_000, ledger.used(start.toLocalDate()));
        ledger.advance(720_000);
        assertEquals(600_000, ledger.used(start.toLocalDate()));
        ledger.advance(725_000);
        assertEquals(605_000, ledger.used(start.toLocalDate()));
    }

    @Test public void earlyEndResumesChargingWithoutBackdatingUsage() {
        ZonedDateTime start = at("2026-11-02T18:00:00");
        ViewingRules rules = quota(false, 60);
        UsageLedger ledger = new UsageLedger(Collections.emptyMap());
        ledger.update(start, 1000, rules, true, 121_000);
        ledger.update(start.plusSeconds(15), 16_000, rules, true, 0);
        ledger.advance(21_000);
        assertEquals(5000, ledger.used(start.toLocalDate()));
    }

    @Test public void authorizationSurvivesMidnightWithoutChargingEitherDateBeforeExpiry() {
        ZonedDateTime start = at("2026-11-01T23:59:00");
        ViewingRules.Day[] days = days();
        days[6] = days[0] = day("00:00-24:00", false, "quota", "", 60);
        ViewingRules rules = new ViewingRules(true, days);
        UsageLedger ledger = new UsageLedger(Collections.emptyMap());
        ledger.update(start, 1000, rules, true, 121_000);
        ledger.advance(130_000);
        assertEquals(0, ledger.used(start.toLocalDate()));
        assertEquals(9000, ledger.used(start.toLocalDate().plusDays(1)));
    }

    @Test public void appsShareQuotaWhileHomeAndStandbyPauseIt() {
        UsageLedger ledger = new UsageLedger(new HashMap<>());
        ViewingRules rules = quota(false, 60); ZonedDateTime start = at("2026-11-02T09:00:00");
        ledger.update(start, 0, rules, true, 0); // iQIYI
        ledger.update(start.plusMinutes(10), 600000, rules, true, 0); // HDMI, no new allowance
        ledger.update(start.plusMinutes(20), 1200000, rules, false, 0); // desktop
        ledger.update(start.plusMinutes(30), 1800000, rules, false, 0); // standby
        ledger.update(start.plusMinutes(40), 2400000, rules, true, 0);
        ledger.advance(3000000);
        assertEquals(1800000, ledger.used(start.toLocalDate()));
    }
    @Test public void onlyControlledQuotaMinutesCountEvenAcrossDelayedBoundaryCallback() {
        UsageLedger ledger = new UsageLedger(new HashMap<>());
        ViewingRules rules = quota(true, 1440); ZonedDateTime start = at("2026-11-02T08:30:00");
        ledger.update(start, 0, rules, true, 0); ledger.advance(13 * 3600000L);
        assertEquals(6 * 3600000L, ledger.used(start.toLocalDate()));
    }
    @Test public void exhaustionCapsUsageButDoesNotRefundAfterLimitReduction() {
        UsageLedger ledger = new UsageLedger(new HashMap<>());
        ZonedDateTime start = at("2026-11-02T09:00:00");
        ledger.update(start, 0, quota(false, 60), true, 0); ledger.advance(2400000);
        ledger.update(start.plusMinutes(40), 2400000, quota(false, 30), true, 0); ledger.advance(3000000);
        assertEquals(2400000, ledger.used(start.toLocalDate()));
        ledger.update(start.plusMinutes(50), 3000000, quota(false, 60), true, 0); ledger.advance(6600000);
        assertEquals(3600000, ledger.used(start.toLocalDate()));
    }
    @Test public void persistedTotalsSurviveRestartWithoutCountingPoweredOffTime() {
        UsageLedger ledger = new UsageLedger(new HashMap<>()); ZonedDateTime start = at("2026-11-02T09:00:00");
        ViewingRules rules = quota(false, 60);
        ledger.update(start, 500000, rules, true, 0); ledger.advance(1100000);
        UsageLedger restarted = new UsageLedger(ledger.snapshot());
        restarted.update(start.plusHours(9), 1000, rules, true, 0); restarted.advance(601000);
        assertEquals(1200000, restarted.used(start.toLocalDate()));
    }
    @Test public void midnightSplitsUsageAndUsesTheNextDaysQuota() {
        ViewingRules.Day[] days = days();
        days[6] = day("23:00-02:00", false, "quota", "", 60);
        days[0] = day("", false, "quota", "", 10);
        ViewingRules rules = new ViewingRules(true, days);
        UsageLedger ledger = new UsageLedger(new HashMap<>()); ZonedDateTime start = at("2026-11-01T23:30:00");
        ledger.update(start, 0, rules, true, 0); ledger.advance(3600000);
        assertEquals(1800000, ledger.used(start.toLocalDate()));
        assertEquals(600000, ledger.used(start.toLocalDate().plusDays(1)));
        assertEquals(0, ledger.used(start.toLocalDate().plusDays(2)));
    }
    @Test public void clockChangesUseElapsedTimeAndNeverEraseAnEarlierDate() {
        ViewingRules.Day[] days = days();
        for(int i=0;i<7;i++) days[i] = day("00:00-24:00", false, "quota", "", 120);
        ViewingRules rules = new ViewingRules(true, days);
        UsageLedger ledger = new UsageLedger(new HashMap<>()); ZonedDateTime start = at("2026-11-02T09:00:00");
        ledger.update(start, 0, rules, true, 0);
        ledger.update(start.minusHours(1), 600000, rules, true, 0); // clock back, still 10 min watched
        ledger.update(start.plusDays(1), 1200000, rules, true, 0); // calendar jump isn't viewing
        ledger.update(start, 1800000, rules, true, 0); // back to already used date
        ledger.advance(2400000);
        assertEquals(1800000, ledger.used(start.toLocalDate()));
        assertEquals(600000, ledger.used(start.toLocalDate().plusDays(1)));
    }
    @Test public void disabledAndWindowModeDoNotConsumeOrResetQuota() {
        UsageLedger ledger = new UsageLedger(new HashMap<>()); ZonedDateTime start = at("2026-11-02T09:00:00");
        ViewingRules enabled = quota(false, 60);
        ledger.update(start, 0, enabled, true, 0);
        ledger.update(start.plusMinutes(10), 600000, new ViewingRules(false, enabled.days), true, 0);
        ViewingRules.Day[] days = days(); days[0] = day("00:00-24:00", false, "windows", "00:00-24:00", 60);
        ledger.update(start.plusMinutes(20), 1200000, new ViewingRules(true, days), true, 0);
        ledger.update(start.plusMinutes(30), 1800000, enabled, true, 0); ledger.advance(2400000);
        assertEquals(1200000, ledger.used(start.toLocalDate()));
    }
    @Test public void repeatedReadsAndOverlayEventsNeverDoubleCount() {
        UsageLedger ledger = new UsageLedger(new HashMap<>()); ZonedDateTime start = at("2026-11-02T09:00:00");
        ViewingRules rules = quota(false, 60); ledger.update(start, 0, rules, true, 0);
        ledger.advance(1000); ledger.advance(1000); ledger.update(start.plusSeconds(1), 1000, rules, true, 0);
        ledger.advance(2000); assertEquals(2000, ledger.used(start.toLocalDate()));
    }
    @Test(timeout=1000) public void subMillisecondWallTimesCannotTrapBoundaryLoop() {
        UsageLedger ledger = new UsageLedger(new HashMap<>()); ZonedDateTime start = at("2026-11-02T09:00:00.123456");
        ledger.update(start, 0, quota(false, 60), true, 0); ledger.advance(1000);
        assertEquals(1000, ledger.used(start.toLocalDate()));
    }
    @Test public void savedDataIsCopiedAndInvalidTotalsRejected() {
        Map<String, Long> map = new HashMap<>(); map.put("2026-11-02", 1000L);
        UsageLedger ledger = new UsageLedger(map); map.clear(); ledger.snapshot().clear();
        assertEquals(1000, ledger.used(at("2026-11-02T09:00:00").toLocalDate()));
        map.put("2026-11-02", -1L);
        assertThrows(IllegalArgumentException.class, () -> new UsageLedger(map));
        map.clear(); map.put("invalid date", 0L);
        assertThrows(java.time.format.DateTimeParseException.class, () -> new UsageLedger(map));
    }
}
