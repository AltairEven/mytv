package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class ViewingGuardTest {
    @Test public void closingAlwaysReturnsEvenWhenHdmiWindowCacheIsStale() {
        assertTrue(ViewingGuard.needsReturn(false,true,false));
        assertTrue(ViewingGuard.needsReturn(false,true,true));
    }
    @Test public void closingDuringDebounceDefersReturnUntilTheHdmiDepartureIsPublished() {
        boolean blocked = ViewingGuard.needsReturn(false, true, false);
        assertEquals(ViewingGuard.ReturnAction.DEFER, ViewingGuard.returnAction(blocked, true, true, true));
        assertEquals(ViewingGuard.ReturnAction.RETURN, ViewingGuard.returnAction(blocked, true, false, false));
    }
    @Test public void settledGlassOrStandbyDoNotCarryADeferredReturn() {
        assertEquals(ViewingGuard.ReturnAction.NONE, ViewingGuard.returnAction(true, true, true, false));
        assertEquals(ViewingGuard.ReturnAction.NONE, ViewingGuard.returnAction(true, false, true, true));
        assertEquals(ViewingGuard.ReturnAction.NONE, ViewingGuard.returnAction(false, true, true, true));
    }
    @Test public void anAlreadyBlockedPeriodStillCatchesRestrictedApps() {
        assertTrue(ViewingGuard.needsReturn(false,false,true));
        assertFalse(ViewingGuard.needsReturn(false,false,false));
    }
    @Test public void allowedTimeNeverInterruptsPlayback() {
        for(boolean previous:new boolean[]{true,false})
            for(boolean restricted:new boolean[]{true,false})
                assertFalse(ViewingGuard.needsReturn(true,previous,restricted));
    }
    @Test public void transientOverlaysNeverPauseAnUnderlyingContentSession() {
        assertTrue(ViewingGuard.ignoredWindow("android", "VolumeDialog", false));
        assertTrue(ViewingGuard.ignoredWindow("com.android.systemui", "Volume", false));
        assertTrue(ViewingGuard.ignoredWindow("keyboard", "IME", true));
        assertTrue(ViewingGuard.ignoredWindow("com.gathin.tvhome", "com.gathin.tvhome.ProbeActivity", false));
        assertFalse(ViewingGuard.ignoredWindow("com.tcl.tv", "com.tcl.tv.infobar.TvInfoBar", false));
        assertFalse(ViewingGuard.ignoredWindow("com.gathin.tvhome", "com.gathin.tvhome.MainActivity", false));
        assertFalse(ViewingGuard.ignoredWindow("com.tcl.settings", "Settings", false));
    }
    @Test public void earliestQuotaBoundaryOrCheckpointWinsAndNeverBusyLoops() {
        assertEquals(1000, ViewingGuard.checkDelay(60000, true, true, 1000));
        assertEquals(500, ViewingGuard.checkDelay(500, true, true, 1000));
        assertEquals(15000, ViewingGuard.checkDelay(60000, true, true, 60000));
        assertEquals(60000, ViewingGuard.checkDelay(60000, false, true, 1000));
        assertEquals(15000, ViewingGuard.checkDelay(60000, true, false, 0));
        assertEquals(1, ViewingGuard.checkDelay(0, true, true, 0));
    }
}
