package com.gathin.tvhome;

import org.junit.Test;
import java.time.ZonedDateTime;
import static org.junit.Assert.*;

public class WeekScheduleTest {
    private String[] days() { return new String[]{"", "", "", "", "", "", ""}; }
    private ZonedDateTime at(String time) { return ZonedDateTime.parse(time + "+08:00[Asia/Shanghai]"); }

    @Test public void aRepeatedFallBackHourNeverYieldsAPastBoundary() {
        String[] d = days(); d[6] = "01:45-03:00";
        WeekSchedule s = new WeekSchedule(d);
        // 2026-11-01 01:30 in New York, second pass (EST): 01:45 EDT was 45 minutes earlier.
        ZonedDateTime now = ZonedDateTime.parse("2026-11-01T01:30:00-05:00[America/New_York]");
        long next = s.nextChange(now);
        assertTrue(next > now.toInstant().toEpochMilli());
        assertEquals(ZonedDateTime.parse("2026-11-01T03:00:00-05:00[America/New_York]").toInstant().toEpochMilli(), next);
    }

    @Test public void exactEndpointsAndSeconds() {
        String[] d = days(); d[0] = "12:00-13:00,18:30-20:00";
        WeekSchedule s = new WeekSchedule(d);
        assertFalse(s.allowed(at("2026-11-02T11:59:59")));
        assertTrue(s.allowed(at("2026-11-02T12:00:00")));
        assertTrue(s.allowed(at("2026-11-02T12:59:59")));
        assertFalse(s.allowed(at("2026-11-02T13:00:00")));
        assertTrue(s.allowed(at("2026-11-02T19:00:00")));
        assertFalse(s.allowed(at("2026-11-03T19:00:00")));
    }

    @Test public void sundayCrossesIntoMondayAndTodayIncludesCarry() {
        String[] d = days(); d[6] = "23:00-01:00";
        WeekSchedule s = new WeekSchedule(d);
        assertTrue(s.allowed(at("2026-11-02T00:59:59")));
        assertFalse(s.allowed(at("2026-11-02T01:00:00")));
        assertEquals("00:00–01:00", s.summary(0));
        assertEquals("23:00–24:00", s.summary(6));
    }

    @Test public void mergesOverlapAndAdjacentRanges() {
        String[] d = days(); d[0] = "12:00-13:00,12:30-14:00,14:00-15:00";
        WeekSchedule s = new WeekSchedule(d);
        assertEquals("12:00–15:00", s.summary(0));
        assertEquals(at("2026-11-02T15:00:00").toInstant().toEpochMilli(), s.nextChange(at("2026-11-02T12:45:00")));
    }

    @Test public void nextBoundaryIsPreciseAndEmptyDaysDeny() {
        String[] d = days(); d[1] = "18:00-19:00";
        WeekSchedule s = new WeekSchedule(d);
        assertEquals(at("2026-11-03T18:00:00").toInstant().toEpochMilli(), s.nextChange(at("2026-11-03T17:59:59")));
        assertEquals("无可用时段", s.summary(0));
        assertFalse(new WeekSchedule(days()).allowed(at("2026-11-03T00:00:00")));
    }

    @Test public void fullDayEndsAtNextMidnight() {
        String[] d = days(); d[0] = "00:00-24:00";
        WeekSchedule s = new WeekSchedule(d);
        assertTrue(s.allowed(at("2026-11-02T23:59:59")));
        assertFalse(s.allowed(at("2026-11-03T00:00:00")));
        assertEquals(at("2026-11-03T00:00:00").toInstant().toEpochMilli(), s.nextChange(at("2026-11-02T23:59:59")));
    }

    @Test public void rejectsMalformedOrAmbiguousTimes() {
        for (String bad : new String[]{"12:00-12:00", "24:00-01:00", "12:60-13:00", "1:00-02:00", "12:00-13:00,", "12:00-25:00"}) {
            String[] d = days(); d[0] = bad;
            assertThrows(bad, IllegalArgumentException.class, () -> new WeekSchedule(d));
        }
        assertThrows(IllegalArgumentException.class, () -> new WeekSchedule(new String[0]));
    }
}
