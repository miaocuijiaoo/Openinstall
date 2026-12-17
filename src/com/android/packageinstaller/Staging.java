package com.android.packageinstaller;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Copies incoming APK streams into the app cache so they can be inspected and installed. */
final class Staging {

    private static final String TAG = "YGInstaller";

    private Staging() { }

    static File dir(Context ctx) {
        File dir = new File(ctx.getCacheDir(), "incoming");
        wipe(dir);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    static List<File> stage(Context ctx, List<Uri> uris) throws Exception {
        File dir = dir(ctx);
        List<File> out = new ArrayList<>();
        for (int i = 0; i < uris.size(); i++) {
            try {
                out.add(stageOne(ctx, uris.get(i), dir, i));
            } catch (Throwable t) {
                Log.e(TAG, "skip unreadable uri " + uris.get(i), t);
            }
        }
        return out;
    }

    private static File stageOne(Context ctx, Uri uri, File dir, int index) throws Exception {
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty()) name = "pkg" + index;
        int cut = Math.max(name.lastIndexOf('/'), name.lastIndexOf('%'));
        if (cut >= 0) name = name.substring(cut + 1);
        if (!name.toLowerCase().endsWith(".apk")) name = name + ".apk";
        File out = new File(dir, index + "-" + name);

        InputStream in = "file".equals(uri.getScheme())
                ? new FileInputStream(new File(uri.getPath()))
                : ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new IllegalStateException("无法读取 " + uri);
        OutputStream os = new FileOutputStream(out);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.flush();
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
            try { os.close(); } catch (Throwable ignored) { }
        }
        Log.i(TAG, "staged " + out.getAbsolutePath() + " " + out.length() + "B");
        return out;
    }

    static void wipe(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) wipe(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static void wipeAll(Context ctx) {
        wipe(new File(ctx.getCacheDir(), "incoming"));
    }
}
