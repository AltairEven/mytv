package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class ViewingAuthorizationTest {
    @Test public void acceptsEveryWholeMinuteThroughFiveHoursAndExpiresOnTheDeadline() {
        ViewingAuthorization authorization = new ViewingAuthorization();
        for (int minutes = 1; minutes <= 300; minutes++) {
            long start = 100_000;
            authorization.start(minutes, start);
            assertEquals(start + minutes * 60_000L, authorization.deadline());
            assertEquals(minutes * 60_000L, authorization.decision(start).remainingMs);
            ViewingRules.Decision last = authorization.decision(authorization.deadline() - 1);
            assertTrue(last.allowed);
            assertEquals(ViewingRules.Reason.TEMPORARY_AUTHORIZATION, last.reason);
            assertEquals(1, last.remainingMs);
            assertNull(authorization.decision(authorization.deadline()));
        }
    }

    @Test public void rejectsInvalidDurationWithoutChangingTheExistingGrant() {
        ViewingAuthorization authorization = new ViewingAuthorization();
        authorization.start(30, 1000);
        assertThrows(IllegalArgumentException.class, () -> authorization.start(0, 1200));
        assertThrows(IllegalArgumentException.class, () -> authorization.start(301, 1200));
        assertEquals(1_801_000, authorization.deadline());
    }

    @Test public void replacementStartsFromConfirmationAndBothEndAndNewGuardDropTheGrant() {
        ViewingAuthorization authorization = new ViewingAuthorization();
        authorization.start(300, 1000);
        authorization.start(1, 5000);
        assertEquals(65_000, authorization.deadline());
        assertNull(new ViewingAuthorization().decision(6000));
        authorization.end();
        assertNull(authorization.decision(6000));
    }
}
