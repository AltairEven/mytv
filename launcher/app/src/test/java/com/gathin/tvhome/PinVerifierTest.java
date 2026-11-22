package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class PinVerifierTest {
    private static final String SALT = "00000000000000000000000000000000";
    private static final String HASH = "4b6771200fe8c77a96b65a8e4a45eaa36096ecd6031ad321f05f7f2c3cd462e0";
    @Test public void acceptsOnlyTheMatchingPinAndClearsInput() throws Exception {
        char[] correct = "123456".toCharArray();
        assertTrue(PinVerifier.verify(correct, SALT, HASH));
        assertArrayEquals(new char[6], correct);
        char[] wrong = "654321".toCharArray();
        assertFalse(PinVerifier.verify(wrong, SALT, HASH));
        assertArrayEquals(new char[6], wrong);
    }
    @Test public void rejectsMalformedVerifiersAndClearsInput() {
        char[] pin = "123456".toCharArray();
        assertThrows(IllegalArgumentException.class, () -> PinVerifier.verify(pin, "bad", HASH));
        assertArrayEquals(new char[6], pin);
        assertThrows(IllegalArgumentException.class, () -> PinVerifier.hex("g".repeat(64), 32));
    }
    @Test public void cooldownCountsDownAndAClockSetBackCannotExtendIt() {
        long now = 1_800_000_000_000L;
        assertEquals(PinVerifier.COOLDOWN_MS, PinVerifier.cooldownLeft(now + PinVerifier.COOLDOWN_MS, now));
        assertEquals(1, PinVerifier.cooldownLeft(now + 1, now));
        assertEquals(0, PinVerifier.cooldownLeft(now, now));
        assertEquals(0, PinVerifier.cooldownLeft(0, now));
        // The TV booted with a clock four years behind the recorded deadline.
        assertEquals(0, PinVerifier.cooldownLeft(now, now - 4L * 365 * 86_400_000L));
    }
}
