package com.android.packageinstaller;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** PackageInstaller plumbing with progress reporting. */
final class Installer {

    static final String TAG = "YGInstaller";

    static {
        // The standalone LSPosed build is not a system app, so hidden-API
        // enforcement would otherwise block setParentSessionId().
        try {
            org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable ignored) { }
    }

    interface Progress {
        void stage(String text);
        void progress(long done, long total);
    }

    static final class Result {
        final boolean ok;
        final String message;
        final String packageName;
        Result(boolean ok, String message) {
            this(ok, message, null);
        }
        Result(boolean ok, String message, String packageName) {
            this.ok = ok;
            this.message = message;
            this.packageName = packageName;
        }
    }

    private Installer() { }

    static Result install(Context ctx, List<File> apks, Progress p) {
        String pkgName = null;
        try {
            PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
            p.stage("正在准备安装会话…");

            try {
                if (!apks.isEmpty()) {
                    android.content.pm.PackageInfo pi0 = ctx.getPackageManager()
                            .getPackageArchiveInfo(apks.get(0).getAbsolutePath(), 0);
                    if (pi0 != null) pkgName = pi0.packageName;
                }
            } catch (Throwable ignored) { }

            long total = 0;
            for (File f : apks) total += f.length();
            long[] written = {0L};

            int sessionId;
            if (apks.size() == 1) {
                sessionId = pi.createSession(fullParams());
                write(pi, sessionId, apks.get(0), p, written, total);
            } else {
                sessionId = pi.createSession(multiParams());
                for (File apk : apks) {
                    int child = pi.createSession(childParams(sessionId));
                    write(pi, child, apk, p, written, total);
                }
            }

            p.stage("正在安装…");
            p.progress(0, 0);
            return commit(ctx, pi, sessionId, pkgName);
        } catch (SecurityException se) {
            Log.e(TAG, "permission denied", se);
            return new Result(false, "没有安装权限（包名或 priv-app 位置不对）：" + se.getMessage());
        } catch (Throwable t) {
            Log.e(TAG, "install failed", t);
            return new Result(false, String.valueOf(t));
        }
    }

    private static Result commit(Context ctx, PackageInstaller pi, int sessionId, String pkgName)
            throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final int[] status = {Integer.MIN_VALUE};
        final String[] msg = {null};

        String action = ctx.getPackageName() + ".STATUS." + sessionId + "." + System.nanoTime();
        Intent statusIntent = new Intent(action).setPackage(ctx.getPackageName());
        android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(
                ctx, sessionId, statusIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        | android.app.PendingIntent.FLAG_MUTABLE);

        android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                status[0] = i.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE);
                msg[0] = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                latch.countDown();
            }
        };
        android.content.IntentFilter filter = new android.content.IntentFilter(action);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(receiver, filter);
        }

        PackageInstaller.Session s = pi.openSession(sessionId);
        if (s == null) {
            try { ctx.unregisterReceiver(receiver); } catch (Throwable ignored) { }
            return new Result(false, "openSession 返回 null（会话 " + sessionId + "）");
        }
        try {
            s.commit(pending.getIntentSender());
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }

        boolean done = latch.await(180, TimeUnit.SECONDS);
        try { ctx.unregisterReceiver(receiver); } catch (Throwable ignored) { }
        if (!done) return new Result(false, "等待安装结果超时（包管理器没有回调）");

        int st = status[0];
        Log.i(TAG, "status=" + st + " msg=" + msg[0]);
        if (st == PackageInstaller.STATUS_SUCCESS) return new Result(true, "已安装", pkgName);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (SessionApprover.approve(ctx, sessionId, true)) {
                return new Result(true, "已安装", pkgName);
            }
            return new Result(false, "系统要求二次确认，自动批准失败");
        }
        return new Result(false, describe(st) + " " + (msg[0] == null ? "" : msg[0]));
    }

    private static String describe(int status) {
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: return "安装被中止";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return "被系统阻止";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return "签名或版本冲突（若签名与原版不一致，ROM 开了签名白名单时需要 Core Patch）";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "与系统不兼容（ABI / minSDK 可能不匹配）";
            case PackageInstaller.STATUS_FAILURE_INVALID: return "安装包无效";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "存储空间不足（清理空间后重试）";
            default: return "安装失败(" + status + ")";
        }
    }

    private static PackageInstaller.SessionParams fullParams() {
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setInstallReason(PackageManager.INSTALL_REASON_USER);
        return p;
    }

    private static PackageInstaller.SessionParams multiParams() {
        PackageInstaller.SessionParams p = fullParams();
        p.setMultiPackage();
        return p;
    }

    private static PackageInstaller.SessionParams childParams(int parentId) {
        PackageInstaller.SessionParams p = fullParams();
        try {
            java.lang.reflect.Method m = PackageInstaller.SessionParams.class
                    .getMethod("setParentSessionId", int.class);
            m.setAccessible(true);
            m.invoke(p, parentId);
        } catch (Throwable t) {
            Log.e(TAG, "setParentSessionId", t);
        }
        return p;
    }

    private static void write(PackageInstaller pi, int sessionId, File apk,
                              Progress p, long[] written, long total) throws Exception {
        PackageInstaller.Session s = pi.openSession(sessionId);
        if (s == null) throw new IllegalStateException("openSession " + sessionId);
        try {
            InputStream in = new FileInputStream(apk);
            OutputStream os = s.openWrite(apk.getName(), 0, apk.length());
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    written[0] += n;
                    p.progress(written[0], total);
                }
                s.fsync(os);
            } finally {
                try { in.close(); } catch (Throwable ignored) { }
                try { os.close(); } catch (Throwable ignored) { }
            }
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
        Log.i(TAG, "session " + sessionId + " written " + apk.length() + "B");
    }
}
