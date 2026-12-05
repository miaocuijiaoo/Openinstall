package com.android.packageinstaller;

import android.app.Activity;
import android.content.pm.PackageInstaller;
import android.os.Bundle;
import android.util.Log;

/**
 * Answers the framework's CONFIRM_INSTALL callback. This fires AFTER the user
 * already tapped 安装 in PromptActivity, so approving here is the tail of a
 * decision the user made, not a bypass of it.
 */
public class ConfirmActivity extends Activity {

    private static final String TAG = "YGInstaller";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            int sessionId = getIntent().getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            Log.i(TAG, "confirm action=" + getIntent().getAction() + " session=" + sessionId);
            if (sessionId >= 0) {
                SessionApprover.approve(getApplicationContext(), sessionId, true);
            }
        } catch (Throwable t) {
            Log.e(TAG, "confirm failed", t);
        }
        finish();
    }
}
