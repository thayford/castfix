package com.thayford.castfix;

import static android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_GENERIC;
import static android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.Test;

/** Which accessibility services the default `auto` mode pauses while a cast is on screen. */
public class CastPauseTest {

    /** Key Mapper on a Chromecast HD: capabilities 105 (window content, key filter, gestures, ...). */
    private static final int KEY_MAPPER = 105;
    /** cleanyourtv launcher's HomeKeyService / InputKeyService: canRequestFilterKeyEvents only. */
    private static final int KEYS_ONLY = 8;
    /** TalkBack: window content, touch exploration, and more. */
    private static final int TALKBACK = 1 | 2 | 8 | 32;

    private static Set<String> keep(String home) {
        Set<String> keep = new LinkedHashSet<>(CastPause.PROTECTED);
        if (home != null) keep.add(home);
        return keep;
    }

    @Test
    public void pausesKeyMapper() {
        assertTrue(CastPause.pausedInAuto("io.github.sds100.keymapper", KEY_MAPPER, FEEDBACK_GENERIC,
                keep("com.google.android.apps.tv.launcherx")));
    }

    @Test
    public void leavesTvHomeHelpersOnEvenIfTheyCouldReadContent() {
        assertFalse(CastPause.pausedInAuto("com.gathin.tvhome", KEYS_ONLY, FEEDBACK_GENERIC, keep(null)));
        assertFalse(CastPause.pausedInAuto("com.gathin.tvhome", KEY_MAPPER, FEEDBACK_GENERIC, keep(null)));
    }

    @Test
    public void leavesTheCurrentHomeAppsServicesOn() {
        // A launcher built with another applicationId, set as Home.
        assertFalse(CastPause.pausedInAuto("org.example.home", KEY_MAPPER, FEEDBACK_GENERIC,
                keep("org.example.home")));
        assertTrue(CastPause.pausedInAuto("org.example.home", KEY_MAPPER, FEEDBACK_GENERIC,
                keep("com.google.android.apps.tv.launcherx")));
    }

    @Test
    public void leavesKeyOnlyServicesOn() {
        assertFalse(CastPause.pausedInAuto("org.example.remap", KEYS_ONLY, FEEDBACK_GENERIC, keep(null)));
    }

    @Test
    public void leavesScreenReadersOn() {
        assertFalse(CastPause.pausedInAuto("com.google.android.marvin.talkback", TALKBACK, FEEDBACK_SPOKEN,
                keep(null)));
    }
}
