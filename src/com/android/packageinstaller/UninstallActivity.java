package com.android.packageinstaller;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Glass confirm for DELETE / UNINSTALL_PACKAGE. */
public class UninstallActivity extends GlassActivity {

    private boolean keepData;
    private TextView keepToggle;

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
            sub.setPadding(0, dp(6), 0, dp(12));
            content.addView(sub);

            if (Settings.show(this, Settings.SHOW_UNINSTALL_DETAILS)) {
                String dataDir = null;
                try {
                    ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
                    if (ai != null) dataDir = ai.dataDir;
                } catch (Throwable ignored) { }
                String sizeText = dataDir == null
                        ? "未知（" + pkg + "）"
                        : humanSize(dirSize(new File(dataDir)));
                TextView dataView = subtitle("数据：" + sizeText);
                dataView.setPadding(0, dp(2), 0, dp(10));
                content.addView(dataView);
                keepToggle = secondaryPill(keepLabel(), this::toggleKeep);
                content.addView(keepToggle);
            }

            content.addView(pillRow(
                    secondaryPill("取消", this::finish),
                    pill("卸载", destructive(), Color.WHITE, () -> {
                        runUninstall(pkg);
                        finish();
                    })));
            fitSheet();
        } catch (Throwable t) {
            Log.e(TAG, "uninstall prompt failed", t);
            finish();
        }
    }

    private String keepLabel() {
        return "保留数据：" + (keepData ? "是" : "否");
    }

    private void toggleKeep() {
        keepData = !keepData;
        if (keepToggle != null) keepToggle.setText(keepLabel());
    }

    private static long dirSize(File file) {
        long total = 0;
        try {
            if (!file.isDirectory()) return file.length();
            File[] kids = file.listFiles();
            if (kids != null) {
                for (File k : kids) total += dirSize(k);
            }
        } catch (Throwable ignored) { }
        return total;
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private void runUninstall(String pkg) {
        if (keepData && tryKeepDataUninstall(pkg)) return;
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

    /**
     * "Keep data" asks PackageManager to delete the package but leave its data
     * behind (DELETE_KEEP_DATA = 0x1). The API is hidden, so it goes through
     * reflection and silently falls back to a normal uninstall if unavailable.
     */
    private boolean tryKeepDataUninstall(String pkg) {
        try {
            final Class<?> observerClass = Class.forName("android.content.pm.IPackageDeleteObserver");
            InvocationHandler handler = (proxy, method, args) -> {
                String name = method.getName();
                if ("packageDeleted".equals(name)) {
                    Log.i(TAG, "keep-data uninstall callback " + java.util.Arrays.toString(args));
                    return null;
                }
                if ("asBinder".equals(name)) return null;
                if ("toString".equals(name)) return "IPackageDeleteObserver";
                if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                if ("equals".equals(name)) return proxy == args[0];
                Class<?> rt = method.getReturnType();
                if (rt == boolean.class) return false;
                if (rt == int.class) return 0;
                if (rt == long.class) return 0L;
                return null;
            };
            Object observer = Proxy.newProxyInstance(
                    observerClass.getClassLoader(), new Class<?>[]{observerClass}, handler);
            Method m = PackageManager.class.getMethod("deletePackageAsUser",
                    String.class, observerClass, int.class, int.class);
            m.invoke(getPackageManager(), pkg, observer, 1 /* DELETE_KEEP_DATA */,
                    android.os.Process.myUid() / 100000);
            Log.i(TAG, "keep-data uninstall requested for " + pkg);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "keep-data uninstall unavailable, falling back", t);
            return false;
        }
    }
}
