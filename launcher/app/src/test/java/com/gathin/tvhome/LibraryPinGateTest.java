package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class LibraryPinGateTest {
    private final LibraryPinGate gate = new LibraryPinGate();

    @Test public void eachOpeningNeedsItsOwnSuccessfulPinResult() {
        assertTrue(gate.begin());
        assertFalse(gate.begin());
        gate.pause(); // Home launches the PIN screen.
        assertFalse(gate.takeApproval());
        gate.result(true);
        assertTrue(gate.takeApproval());
        assertFalse(gate.takeApproval());
        assertTrue(gate.begin());
        assertFalse(gate.takeApproval());
    }

    @Test public void cancelledPinOrLateResultCannotOpenTheLibrary() {
        gate.begin();
        gate.result(false);
        gate.result(true);
        assertFalse(gate.takeApproval());
        assertTrue(gate.begin());
        gate.cancel(); // HOME delivered a new intent while the PIN screen was open.
        gate.result(true);
        assertFalse(gate.takeApproval());
    }

    @Test public void pendingApprovalDoesNotSurviveLeavingOrRecreatingHome() {
        gate.begin();
        gate.result(true);
        gate.pause();
        assertFalse(gate.takeApproval());
        LibraryPinGate recreated = new LibraryPinGate();
        recreated.result(true);
        assertFalse(recreated.takeApproval());
    }
}
