package com.android.packageinstaller;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageInstaller;
import android.content.pm.Signature;
import android.os.Build;
import android.text.TextUtils;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Verified allow-list of installers that may be approved without a dialog. */
final class TrustedStore {

    private static final String PREFS = "openinstall_trusted_stores";
    private static final String KEY_ENTRIES = "entries";

    private TrustedStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Stored entries are "packageName\ncertFingerprint". */
    private static Set<String> readEntries(Context context) {
        migrateLegacy(context);
        Set<String> raw = prefs(context).getStringSet(KEY_ENTRIES, null);
        return raw == null ? new HashSet<>() : new HashSet<>(raw);
    }

    private static void writeEntries(Context context, Set<String> entries) {
        prefs(context).edit().putStringSet(KEY_ENTRIES, new HashSet<>(entries)).apply();
    }

    /** One-time migration from the old single-store preferences. */
    private static void migrateLegacy(Context context) {
        try {
            SharedPreferences p = prefs(context);
            if (p.contains(KEY_ENTRIES)) return;
            String pkg = Settings.getString(context, Settings.TRUSTED_STORE_PKG);
            String cert = Settings.getString(context, Settings.TRUSTED_STORE_CERT);
            if (TextUtils.isEmpty(pkg) || TextUtils.isEmpty(cert)) return;
            Set<String> entries = new HashSet<>();
            entries.add(pkg + "\n" + cert);
            p.edit().putStringSet(KEY_ENTRIES, entries).apply();
            Settings.setString(context, Settings.TRUSTED_STORE_PKG, "");
            Settings.setString(context, Settings.TRUSTED_STORE_CERT, "");
        } catch (Throwable ignored) { }
    }

    static boolean isTrusted(Context context, PackageInstaller.SessionInfo info) {
        if (context == null || info == null) return false;
        String installerPkg = info.getInstallerPackageName();
        if (TextUtils.isEmpty(installerPkg)) return false;
        String stored = storedCertFor(context, installerPkg);
        if (TextUtils.isEmpty(stored)) return false;

        try {
            PackageManager pm = context.getPackageManager();
            int packageUid = pm.getPackageUid(installerPkg, 0);
            if (info.getInstallerUid() != packageUid) return false;
            String actual = signerFingerprint(context, installerPkg);
            return !TextUtils.isEmpty(actual) && stored.equals(actual);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when the package is trusted and its current signature still matches. */
    static boolean isTrustedPackage(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) return false;
        String stored = storedCertFor(context, pkg);
        if (TextUtils.isEmpty(stored)) return false;
        String actual = signerFingerprint(context, pkg);
        return !TextUtils.isEmpty(actual) && stored.equals(actual);
    }

    static String storedCertFor(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) return "";
        for (String entry : readEntries(context)) {
            int nl = entry.indexOf('\n');
            if (nl <= 0) continue;
            if (pkg.equals(entry.substring(0, nl))) return entry.substring(nl + 1);
        }
        return "";
    }

    static void setTrusted(Context context, String pkg, String cert) {
        if (TextUtils.isEmpty(pkg) || TextUtils.isEmpty(cert)) return;
        Set<String> entries = readEntries(context);
        entries.removeIf(e -> e.startsWith(pkg + "\n"));
        entries.add(pkg + "\n" + cert);
        writeEntries(context, entries);
    }

    static void revoke(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) return;
        Set<String> entries = readEntries(context);
        entries.removeIf(e -> e.startsWith(pkg + "\n"));
        writeEntries(context, entries);
    }

    static void clearAll(Context context) {
        writeEntries(context, new HashSet<>());
    }

    /** Packages currently in the allow-list (signature is verified by callers). */
    static List<String> trustedPackages(Context context) {
        Set<String> pkgs = new LinkedHashSet<>();
        for (String entry : readEntries(context)) {
            int nl = entry.indexOf('\n');
            if (nl > 0) pkgs.add(entry.substring(0, nl));
        }
        return new ArrayList<>(pkgs);
    }

    static int count(Context context) {
        return trustedPackages(context).size();
    }

    /** SHA-256 of the APK signer certificate(s), sorted and joined with ';'. */
    static String signerFingerprint(Context context, String packageName) {
        try {
            PackageManager pm = context.getPackageManager();
            Signature[] signers;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageInfo(packageName,
                        PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo == null) return "";
                signers = pi.signingInfo.getApkContentsSigners();
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo pi = pm.getPackageInfo(packageName,
                        PackageManager.GET_SIGNATURES);
                signers = pi.signatures;
            }
            if (signers == null || signers.length == 0) return "";

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> hashes = new ArrayList<>();
            for (Signature sig : signers) {
                if (sig == null) continue;
                byte[] digest = md.digest(sig.toByteArray());
                StringBuilder sb = new StringBuilder(digest.length * 2);
                for (byte b : digest) {
                    sb.append(Character.forDigit((b >> 4) & 0xf, 16));
                    sb.append(Character.forDigit(b & 0xf, 16));
                }
                hashes.add(sb.toString());
            }
            if (hashes.isEmpty()) return "";
            Collections.sort(hashes);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < hashes.size(); i++) {
                if (i > 0) out.append(';');
                out.append(hashes.get(i));
            }
            return out.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
