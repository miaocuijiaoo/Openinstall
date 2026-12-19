package com.android.packageinstaller;

import android.content.Context;
import android.content.pm.PackageInstaller;
import android.util.Log;

import java.lang.reflect.Method;

/** PackageInstaller#setPermissionsResult is @SystemApi @hide, reached reflectively. */
final class SessionApprover {

    private static final String TAG = "YGInstaller";
    private static Method cached;

    static {
        try {
            org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable ignored) { }
    }

    private SessionApprover() { }

    static boolean approve(Context context, int sessionId, boolean accepted) {
        if (sessionId < 0) return false;
        try {
            if (cached == null) {
                cached = PackageInstaller.class.getMethod(
                        "setPermissionsResult", int.class, boolean.class);
                cached.setAccessible(true);
            }
            PackageInstaller pi = context.getPackageManager().getPackageInstaller();
            cached.invoke(pi, sessionId, accepted);
            Log.i(TAG, "session " + sessionId + " accepted=" + accepted);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "setPermissionsResult failed for " + sessionId, t);
            return false;
        }
    }
}
