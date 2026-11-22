package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class ViewingUiTest {
    @Test public void screenCaptureIsLimitedToDebugPreviewPackage() {
        assertTrue(ViewingUi.allowPreviewCapture(true, "com.gathin.tvhome.preview"));
        assertFalse(ViewingUi.allowPreviewCapture(false, "com.gathin.tvhome.preview"));
        assertFalse(ViewingUi.allowPreviewCapture(true, "com.gathin.tvhome"));
        assertFalse(ViewingUi.allowPreviewCapture(false, "com.gathin.tvhome"));
        assertFalse(ViewingUi.allowPreviewCapture(true, "other.preview"));
    }
}
