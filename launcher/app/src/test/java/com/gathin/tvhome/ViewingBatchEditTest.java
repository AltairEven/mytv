package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class ViewingBatchEditTest {
    private ViewingRules.Day[] original() {
        ViewingRules.Day[] days = new ViewingRules.Day[7];
        for (int i=0;i<7;i++) days[i] = new ViewingRules.Day("00:00-24:00", false, "windows", "12:00-13:00", 60 + i);
        return days;
    }
    @Test public void unsavedChangesIncludeTheGlobalSwitchAndAnyEditedDay() {
        ViewingRules saved = new ViewingRules(true, original());
        assertTrue(ViewingBatchEdit.hasUnsavedChanges(saved, false, saved.days.clone()));
        ViewingRules.Day[] draft = ViewingBatchEdit.apply(true, saved.days, 64,
                new ViewingRules.Day("18:00-21:00", false, "quota", "", 45));
        assertTrue(ViewingBatchEdit.hasUnsavedChanges(saved, true, draft));
        assertFalse(ViewingBatchEdit.hasUnsavedChanges(saved, true, ViewingBatchEdit.apply(true, draft, 64, saved.days[6])));
    }
    @Test public void bulkEditCopiesPeriodStrategiesAndDetectsUnsavedChanges() {
        ViewingRules saved = new ViewingRules(true, original());
        ViewingRules.Day template = ViewingRulesTest.independent("09:00-11:00",
                new ViewingRules.Period("09:00-10:00", "quota", "", 20),
                new ViewingRules.Period("10:00-11:00", "windows", "10:30-11:00", 30));
        ViewingRules.Day[] after = ViewingBatchEdit.apply(true, saved.days, 31, template);
        assertTrue(ViewingBatchEdit.same(template, after[4]));
        assertTrue(ViewingBatchEdit.same(after[0], after[3]));
        assertTrue(ViewingBatchEdit.same(saved.days[5], after[5]));
        assertTrue(ViewingBatchEdit.hasUnsavedChanges(saved, true, after));
    }
    @Test public void workdaysReceiveAllCommonFieldsAndWeekendIsUntouched() {
        ViewingRules.Day[] before = original();
        ViewingRules.Day template = new ViewingRules.Day("18:00-21:00", true, "quota", "19:00-20:00", 45);
        ViewingRules.Day[] result = ViewingBatchEdit.apply(true, before, 31, template);
        for (int d=0;d<5;d++) assertTrue(ViewingBatchEdit.same(template, result[d]));
        for (int d=5;d<7;d++) assertTrue(ViewingBatchEdit.same(before[d], result[d]));
        assertEquals(0, ViewingBatchEdit.changedOutside(before, result, 31));
        assertEquals("00:00-24:00", before[0].controlled);
        assertEquals(60, before[0].quotaMinutes);
    }
    @Test public void arbitraryDaysCanShareWindowsWithoutChangingOtherDays() {
        ViewingRules.Day[] before = original();
        ViewingRules.Day template = new ViewingRules.Day("09:00-12:00,18:00-21:00", false, "windows", "10:00-11:00,19:00-20:00", 90);
        int mask = 1 | 4 | 64;
        ViewingRules.Day[] result = ViewingBatchEdit.apply(false, before, mask, template);
        for (int d=0;d<7;d++) assertTrue(ViewingBatchEdit.same((mask & 1 << d) != 0 ? template : before[d], result[d]));
        assertEquals(0, ViewingBatchEdit.changedOutside(before, result, mask));
    }
    @Test public void allDaysAndSingleDayAreValidSelections() {
        ViewingRules.Day[] before = original();
        ViewingRules.Day template = new ViewingRules.Day("", true, "quota", "", 1);
        ViewingRules.Day[] result = ViewingBatchEdit.apply(true, before, 127, template);
        for (ViewingRules.Day d : result) assertTrue(ViewingBatchEdit.same(template, d));
        assertEquals(0, ViewingBatchEdit.first(127));
        assertEquals(5, ViewingBatchEdit.first(96));
        assertEquals(6, ViewingBatchEdit.first(64));
        assertEquals(0, ViewingBatchEdit.changedOutside(before, ViewingBatchEdit.apply(true, before, 64, template), 64));
    }
    @Test public void crossMidnightReportsOnlyUnselectedDaysActuallyChanged() {
        ViewingRules.Day[] before = original();
        // Empty ranges make the carried part observable on Wednesday; its other policies must stay intact.
        before[2] = new ViewingRules.Day("", true, "quota", "", 25);
        ViewingRules.Day template = new ViewingRules.Day("23:00-01:00", false, "quota", "", 30);
        ViewingRules.Day[] result = ViewingBatchEdit.apply(true, before, 2, template);
        assertEquals("00:00-01:00", result[2].controlled);
        assertEquals("23:00-24:00", result[1].controlled);
        assertEquals(4, ViewingBatchEdit.changedOutside(before, result, 2));
        assertTrue(result[2].outsideAllowed); assertEquals(25, result[2].quotaMinutes);
    }
    @Test public void sundayCarryWrapsAndIsIncludedInConfirmationMask() {
        ViewingRules.Day[] before = original(); before[0] = new ViewingRules.Day("", true, "quota", "", 20);
        ViewingRules.Day template = new ViewingRules.Day("23:00-02:00", false, "quota", "", 30);
        ViewingRules.Day[] result = ViewingBatchEdit.apply(true, before, 64, template);
        assertEquals(1, ViewingBatchEdit.changedOutside(before, result, 64));
        assertEquals("00:00-02:00", result[0].controlled);
    }
    @Test public void invalidSelectionsAndInvalidWindowsCannotPartiallyApply() {
        ViewingRules.Day[] before = original();
        for (int mask : new int[]{0, -1, 128, 255})
            assertThrows(IllegalArgumentException.class, () -> ViewingBatchEdit.apply(true, before, mask, before[0]));
        assertThrows(IllegalArgumentException.class, () -> ViewingBatchEdit.apply(true, before, 1, null));
        ViewingRules.Day bad = new ViewingRules.Day("18:00-20:00", false, "windows", "17:00-19:00", 60);
        assertThrows(IllegalArgumentException.class, () -> ViewingBatchEdit.apply(true, before, 31, bad));
        assertEquals("00:00-24:00", before[0].controlled);
        assertEquals("12:00-13:00", before[0].windows);
    }

    @Test public void onlyAQuotaPeriodWithANewStartRestartsTodaysPeriodUsage() {
        ViewingRules.Day before = ViewingRulesTest.independent("18:00-21:00",
                new ViewingRules.Period("18:00-19:00", "quota", "", 30));
        assertFalse(ViewingBatchEdit.restartsPeriodUsage(before, ViewingRulesTest.independent("18:00-21:00",
                new ViewingRules.Period("18:00-20:00", "quota", "", 45))));
        assertFalse(ViewingBatchEdit.restartsPeriodUsage(before, ViewingRulesTest.independent("18:00-21:00",
                new ViewingRules.Period("18:00-19:00", "quota", "", 30),
                new ViewingRules.Period("20:00-21:00", "windows", "20:00-20:30", 60))));
        assertTrue(ViewingBatchEdit.restartsPeriodUsage(before, ViewingRulesTest.independent("18:00-21:00",
                new ViewingRules.Period("18:30-19:00", "quota", "", 30))));
    }
}
