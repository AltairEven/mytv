package com.gathin.tvhome;
import org.junit.Test;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;
public class IptvBackTest {
    private static final Set<String> WINDOWS = new HashSet<>(Arrays.asList(
            "tv.player/tv.player.TVActivity", "tv.player/tv.player.infobar.TvInfoBar"));
    private static boolean matches(String pkg, String cls) { return HomeKeyService.isIptvWindow(WINDOWS, pkg, cls); }

    @Test public void onlyTheListedPlayerWindowsMatch() {
        assertTrue(matches("tv.player", "tv.player.TVActivity"));
        assertTrue(matches("tv.player", "tv.player.infobar.TvInfoBar"));
    }
    @Test public void otherAppsAndPlayerDialogsAreLeftAlone() {
        assertFalse(matches("other.app", "tv.player.TVActivity"));
        assertFalse(matches("other.app", "tv.player.infobar.TvInfoBar"));
        assertFalse(matches("tv.player", "android.app.Dialog"));
        assertFalse(matches("tv.player", "tv.player.chscan.TuningActivity"));
    }
    @Test public void missingWindowIdentityDoesNotCaptureBack() {
        assertFalse(matches(null, null));
        assertFalse(matches("tv.player", null));
        assertFalse(HomeKeyService.isIptvWindow(new HashSet<>(), "tv.player", "tv.player.TVActivity"));
    }
}
