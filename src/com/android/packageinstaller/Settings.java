package com.android.packageinstaller;

import android.content.Context;
import android.content.SharedPreferences;

/** Persisted display/behaviour switches, edited from SettingsActivity. */
final class Settings {

    private Settings() { }

    private static final String PREFS = "openinstall_settings";

    // Display toggles for the install confirm dialog
    static final String SHOW_VERSION_COMPARE = "show_version_compare";
    static final String SHOW_SIGNATURE = "show_signature";
    static final String SHOW_VERSION_CODE = "show_version_code";
    static final String SHOW_SDK = "show_sdk";
    static final String SHOW_SPLIT = "show_split";
    static final String SHOW_HARDENING = "show_hardening";
    static final String SHOW_NEW_PERMS = "show_new_perms";
    static final String SHOW_DOWNGRADE_TOGGLE = "show_downgrade_toggle";
    static final String SHOW_DELETE_TOGGLE = "show_delete_toggle";

    // Progress / result toggles
    static final String SHOW_WAVE = "show_wave";
    static final String SHOW_RESULT_APPINFO = "show_result_appinfo";
    static final String SHOW_COPY_ERROR = "show_copy_error";

    // Uninstall dialog toggle
    static final String SHOW_UNINSTALL_DETAILS = "show_uninstall_details";

    // Remembered states of the dialog toggles
    static final String ALLOW_DOWN = "allow_down";
    static final String DELETE_APK = "delete_apk";

    // Trusted app store: when it uses the standard PackageInstaller flow,
    // ConfirmActivity approves the session without showing a dialog.
    static final String TRUSTED_STORE_PKG = "trusted_store_pkg";
    static final String TRUSTED_STORE_CERT = "trusted_store_cert";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean get(Context c, String key, boolean def) {
        try {
            return prefs(c).getBoolean(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    static boolean show(Context c, String key) {
        return get(c, key, true);
    }

    static void set(Context c, String key, boolean value) {
        try {
            prefs(c).edit().putBoolean(key, value).apply();
        } catch (Throwable ignored) { }
    }

    static String getString(Context c, String key) {
        try {
            return prefs(c).getString(key, "");
        } catch (Throwable t) {
            return "";
        }
    }

    static void setString(Context c, String key, String value) {
        try {
            prefs(c).edit().putString(key, value == null ? "" : value).apply();
        } catch (Throwable ignored) { }
    }

    static void reset(Context c) {
        try {
            prefs(c).edit().clear().apply();
        } catch (Throwable ignored) { }
    }
}
