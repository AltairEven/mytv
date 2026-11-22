package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class ViewingApplicationTest {
    @Test public void allOutsideAppsCountWithoutPackageOrWindowIdentification() {
        assertTrue(ViewingApplication.countsUsage(true, false));
    }
    @Test public void glassAndItsPinSettingsPauseAccounting() {
        assertFalse(ViewingApplication.countsUsage(true, true));
    }
    @Test public void standbyNeverConsumesWhetherGlassOrHdmiWasVisible() {
        assertFalse(ViewingApplication.countsUsage(false, false));
        assertFalse(ViewingApplication.countsUsage(false, true));
    }
}
