package com.thayford.castfix;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * While an accessibility service such as Key Mapper is on, the Cast receiver's web player builds an
 * accessibility tree for the page, and Disney+'s cast player then keeps its controls (subtitles, scrub
 * bar) on screen after each episode change instead of hiding them after a few seconds. So while a cast
 * is on screen, the services that aren't screen readers are switched off, and switched back on afterwards.
 *
 * <p>Only services that can read window content are paused: that is what makes the page build its tree.
 * Services that only filter keys, such as a launcher's Home-key helper, stay on, and so do screen readers.
 * Services belonging to the app Home resolves to, or to cleanyourtv's launcher, are never paused in any mode.
 *
 * <p>`settings put global castfix_cast_a11y off` turns this off; a comma-separated list of components
 * (e.g. io.github.sds100.keymapper/.system.accessibility.MyAccessibilityService) pauses only those.
 * The default, `auto`, pauses every enabled service that can read window content and doesn't give
 * spoken or braille feedback.
 */
final class CastPause {
    static final String SETTING = "castfix_cast_a11y";
    static final String CAST_PACKAGE = "com.google.android.apps.mediashell";
    static final String CAST_ACTIVITY = "org.chromium.chromecast.shell.CastWebContentsActivity";
    /** cleanyourtv's launcher, whose Home-key helper is an accessibility service; never paused. */
    static final List<String> PROTECTED = Collections.unmodifiableList(Arrays.asList("com.gathin.tvhome"));
    private static final String ENABLED = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    private static final String A11Y_ON = Settings.Secure.ACCESSIBILITY_ENABLED;

    private final Context context;
    private final FixLog log;
    private final SharedPreferences prefs;

    CastPause(Context context, FixLog log) {
        this.context = context;
        this.log = log;
        this.prefs = context.getSharedPreferences("castpause", Context.MODE_PRIVATE);
    }

    static String mode(Context context) {
        String value = Settings.Global.getString(context.getContentResolver(), SETTING);
        return value == null || value.trim().isEmpty() ? "auto" : value.trim();
    }

    boolean isPaused() {
        return !prefs.getString("paused", "").isEmpty();
    }

    /** Switches off the services to pause; returns what it switched off, empty if nothing. */
    List<String> pause() {
        String mode = mode(context);
        if ("off".equalsIgnoreCase(mode)) return new ArrayList<>();
        ContentResolver resolver = context.getContentResolver();
        List<String> enabled = split(Settings.Secure.getString(resolver, ENABLED));
        List<String> toPause = select(enabled, mode);
        if (toPause.isEmpty()) return toPause;
        List<String> remaining = new ArrayList<>(enabled);
        remaining.removeAll(toPause);
        Set<String> paused = new LinkedHashSet<>(split(prefs.getString("paused", "")));
        paused.addAll(toPause);
        // Saved first, so a crash or restart in between still restores them.
        prefs.edit().putString("paused", String.join(":", paused)).commit();
        Settings.Secure.putString(resolver, ENABLED, String.join(":", remaining));
        if (remaining.isEmpty()) Settings.Secure.putInt(resolver, A11Y_ON, 0);
        log.add("cast on screen: paused " + names(toPause));
        return toPause;
    }

    /** Switches the paused services back on, keeping any the user enabled meanwhile. */
    void restore(String why) {
        List<String> paused = split(prefs.getString("paused", ""));
        if (paused.isEmpty()) return;
        ContentResolver resolver = context.getContentResolver();
        Set<String> merged = new LinkedHashSet<>(split(Settings.Secure.getString(resolver, ENABLED)));
        Set<String> present = new LinkedHashSet<>();
        for (String component : merged) present.add(normalize(component));
        for (String component : paused) {
            if (!present.contains(normalize(component))) merged.add(component);
        }
        Settings.Secure.putString(resolver, ENABLED, String.join(":", merged));
        if (!merged.isEmpty()) Settings.Secure.putInt(resolver, A11Y_ON, 1);
        prefs.edit().remove("paused").commit();
        log.add(why + ": restored " + names(paused));
    }

    private List<String> select(List<String> enabled, String mode) {
        Set<String> keep = new LinkedHashSet<>(PROTECTED);
        String home = homePackage();
        if (!home.isEmpty()) keep.add(home);
        Map<String, AccessibilityServiceInfo> installed = installed();
        Set<String> wanted = new LinkedHashSet<>();
        boolean auto = "auto".equalsIgnoreCase(mode);
        if (!auto) {
            for (String entry : mode.split("[,\\s]+")) {
                if (!entry.isEmpty()) wanted.add(normalize(entry));
            }
        }
        List<String> chosen = new ArrayList<>();
        for (String component : enabled) {
            String key = normalize(component);
            ComponentName name = ComponentName.unflattenFromString(key);
            String pkg = name == null ? key : name.getPackageName();
            AccessibilityServiceInfo info = installed.get(key);
            boolean pause = auto
                    ? info != null && pausedInAuto(pkg, info.getCapabilities(), info.feedbackType, keep)
                    : wanted.contains(key) && !keep.contains(pkg);
            if (pause) chosen.add(component);
        }
        return chosen;
    }

    /**
     * Whether `auto` pauses a service: one that can read window content (Key Mapper can), isn't a screen
     * reader (they are how someone uses the TV), and isn't part of a protected app such as the launcher.
     */
    static boolean pausedInAuto(String pkg, int capabilities, int feedbackType, Set<String> keep) {
        if (keep.contains(pkg)) return false;
        int reader = AccessibilityServiceInfo.FEEDBACK_SPOKEN | AccessibilityServiceInfo.FEEDBACK_BRAILLE;
        if ((feedbackType & reader) != 0) return false;
        return (capabilities & AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0;
    }

    /** The package Home resolves to, "" if none or if no default is set (the chooser is "android"). */
    private String homePackage() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo info = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) return "";
        return info.activityInfo.packageName;
    }

    private Map<String, AccessibilityServiceInfo> installed() {
        Map<String, AccessibilityServiceInfo> map = new HashMap<>();
        AccessibilityManager manager = context.getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo info : manager.getInstalledAccessibilityServiceList()) {
            ServiceInfo service = info.getResolveInfo().serviceInfo;
            map.put(new ComponentName(service.packageName, service.name).flattenToString(), info);
        }
        return map;
    }

    private static String normalize(String component) {
        ComponentName name = ComponentName.unflattenFromString(component.trim());
        return name == null ? component.trim() : name.flattenToString();
    }

    private static List<String> split(String value) {
        List<String> parts = new ArrayList<>();
        if (value == null) return parts;
        for (String part : value.split(":")) {
            if (!part.trim().isEmpty()) parts.add(part.trim());
        }
        return parts;
    }

    private static String names(List<String> components) {
        List<String> names = new ArrayList<>();
        for (String component : components) {
            ComponentName name = ComponentName.unflattenFromString(component);
            names.add(name == null ? component : name.getPackageName());
        }
        return String.join(", ", names);
    }
}
