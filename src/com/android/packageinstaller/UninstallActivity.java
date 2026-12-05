package com.android.packageinstaller;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Glass confirm for DELETE / UNINSTALL_PACKAGE. */
public class UninstallActivity extends GlassActivity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if (content == null) return;
            Uri data = getIntent().getData();
            final String pkg = data != null ? data.getSchemeSpecificPart() : null;
            if (pkg == null || pkg.isEmpty()) { finish(); return; }

            String label = pkg;
            try {
                PackageManager pm = getPackageManager();
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                CharSequence cs = pm.getApplicationLabel(ai);
                if (cs != null) label = cs.toString();
            } catch (Throwable ignored) { }

            content.addView(title("卸载「" + label + "」？"));
            fitSheet();
            TextView sub = subtitle(pkg);
            sub.setPadding(0, dp(6), 0, dp(18));
            content.addView(sub);

            content.addView(pillRow(
                    secondaryPill("取消", this::finish),
                    pill("卸载", destructive(), Color.WHITE, () -> {
                        runUninstall(pkg);
                        finish();
                    })));
        } catch (Throwable t) {
            Log.e(TAG, "uninstall prompt failed", t);
            finish();
        }
    }

    private void runUninstall(String pkg) {
        try {
            String action = getPackageName() + ".UNINSTALL." + System.nanoTime();
            Intent status = new Intent(action).setPackage(getPackageName());
            PendingIntent pending = PendingIntent.getBroadcast(this, 0, status,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            final BroadcastReceiver[] holder = new BroadcastReceiver[1];
            holder[0] = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    Log.i(TAG, "uninstall status="
                            + i.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE));
                    try { c.unregisterReceiver(holder[0]); } catch (Throwable ignored) { }
                }
            };
            IntentFilter filter = new IntentFilter(action);
            if (Build.VERSION.SDK_INT >= 33) {
                getApplicationContext().registerReceiver(holder[0], filter, Context.RECEIVER_EXPORTED);
            } else {
                getApplicationContext().registerReceiver(holder[0], filter);
            }
            getPackageManager().getPackageInstaller().uninstall(pkg, pending.getIntentSender());
        } catch (Throwable t) {
            Log.e(TAG, "uninstall failed", t);
        }
    }
}