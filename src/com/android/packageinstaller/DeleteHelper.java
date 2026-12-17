package com.android.packageinstaller;

import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.util.concurrent.TimeUnit;

/**
 * Best-effort deletion of the original APK after a successful install.
 *
 * Why the old version did nothing:
 *   1. It only recorded file:// URIs; most file managers hand out content://.
 *   2. Even with a path, deleting from shared storage needs write access that
 *      a normal app uid does not have.
 * So: try the provider, then the path, then root (su) as a last resort.
 */
final class DeleteHelper {

    private static final String TAG = "YGInstaller";

    private DeleteHelper() { }

    static boolean delete(Context ctx, String uriString, String pathHint) {
        try {
            Uri uri = uriString == null || uriString.isEmpty() ? null : Uri.parse(uriString);
            String scheme = uri == null ? null : uri.getScheme();

            if ("file".equals(scheme)) {
                String path = uri.getPath();
                return path != null && deletePathOrRoot(path);
            }
            if ("content".equals(scheme)) {
                if (deleteContent(ctx, uri)) return true;
                String path = pathHint;
                if (path == null || path.isEmpty()) path = resolvePath(ctx, uri);
                if (path != null && !path.isEmpty() && deletePathOrRoot(path)) return true;
                return rootContentDelete(uriString);
            }
            if (scheme == null && uriString != null && !uriString.isEmpty()) {
                return deletePathOrRoot(uriString);
            }
        } catch (Throwable t) {
            Log.w(TAG, "delete failed " + uriString, t);
        }
        return false;
    }

    private static boolean deletePathOrRoot(String path) {
        if (deletePath(path)) return true;
        return rootDelete(path);
    }

    static boolean deletePath(String path) {
        if (path == null) return false;
        try {
            File f = new File(path);
            if (!f.exists()) return true;
            return f.delete();
        } catch (Throwable t) {
            Log.w(TAG, "deletePath failed " + path, t);
            return false;
        }
    }

    static boolean rootDelete(String path) {
        if (path == null) return false;
        try {
            boolean ok = runSu("rm -f -- " + shellQuote(path));
            return ok && !new File(path).exists();
        } catch (Throwable t) {
            Log.w(TAG, "rootDelete unavailable", t);
            return false;
        }
    }

    static boolean rootContentDelete(String uriString) {
        if (uriString == null) return false;
        return runSu("content delete --uri " + shellQuote(uriString));
    }

    private static boolean runSu(String command) {
        // KernelSU/SukiSU intercept execve("/system/bin/su") directly; the binary
        // is hidden from the app's mount namespace, so a bare "su" PATH lookup
        // fails with ENOENT before the kernel hook gets a chance to run.
        String[] candidates = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "su"};
        for (String su : candidates) {
            try {
                Process p = new ProcessBuilder(su, "-c", command)
                        .redirectErrorStream(true).start();
                boolean done = p.waitFor(20, TimeUnit.SECONDS);
                if (!done) {
                    p.destroy();
                    Log.w(TAG, "su timed out: " + su);
                    continue;
                }
                String out = "";
                try {
                    java.io.InputStream is = p.getInputStream();
                    byte[] buf = new byte[1024];
                    int n = is.read(buf);
                    if (n > 0) out = new String(buf, 0, n);
                } catch (Throwable ignored) { }
                int code = p.exitValue();
                Log.i(TAG, "su(" + su + ") exit=" + code
                        + " out=" + out.trim() + " cmd=" + command);
                if (code == 0) return true;
            } catch (Throwable t) {
                Log.w(TAG, "su unavailable: " + su + " (" + t.getMessage() + ")");
            }
        }
        return false;
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static boolean deleteContent(Context ctx, Uri uri) {
        ContentResolver cr = ctx.getContentResolver();
        // Downloads provider: content://downloads/... or ...downloads.documents/document/msf:ID
        try {
            String host = uri.getHost();
            String last = uri.getLastPathSegment();
            boolean downloads = (host != null && host.contains("downloads"))
                    || (uri.getAuthority() != null && uri.getAuthority().contains("downloads"));
            if (downloads && last != null) {
                String digits = last.substring(last.lastIndexOf(':') + 1);
                if (digits.matches("\\d+")) {
                    long id = Long.parseLong(digits);
                    DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
                    if (dm != null && dm.remove(id) > 0) return true;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "DownloadManager.remove failed", t);
        }
        try {
            if (Build.VERSION.SDK_INT >= 19 && DocumentsContract.isDocumentUri(ctx, uri)) {
                if (DocumentsContract.deleteDocument(cr, uri)) return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "DocumentsContract.deleteDocument failed", t);
        }
        try {
            if (cr.delete(uri, null, null) > 0) return true;
        } catch (Throwable t) {
            Log.w(TAG, "ContentResolver.delete failed", t);
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    static String resolvePath(Context ctx, Uri uri) {
        if (uri == null) return null;
        if ("file".equals(uri.getScheme())) return uri.getPath();
        // Providers that expose _data (MediaStore, some file managers)
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri,
                    new String[]{MediaStore.MediaColumns.DATA}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(MediaStore.MediaColumns.DATA);
                if (idx >= 0) {
                    String p = c.getString(idx);
                    if (p != null && !p.isEmpty()) return p;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        // DocumentsProvider ids: primary:Download/foo.apk, raw:/..., msf:123
        String displayName = null;
        try {
            if (Build.VERSION.SDK_INT >= 19 && DocumentsContract.isDocumentUri(ctx, uri)) {
                String authority = uri.getAuthority() == null ? "" : uri.getAuthority();
                String docId = DocumentsContract.getDocumentId(uri);
                if (docId == null) return null;
                if (docId.startsWith("raw:")) return docId.substring(4);
                if (authority.contains("externalstorage") && docId.contains(":")) {
                    String[] parts = docId.split(":", 2);
                    String type = parts[0];
                    String rel = parts[1];
                    if ("primary".equalsIgnoreCase(type)) {
                        return new File(Environment.getExternalStorageDirectory(), rel)
                                .getAbsolutePath();
                    }
                    return new File("/storage/" + type, rel).getAbsolutePath();
                }
                if (authority.contains("downloads") && docId.startsWith("msf:")) {
                    long id = -1;
                    try { id = Long.parseLong(docId.substring(4)); } catch (Throwable ignored) { }
                    if (id >= 0) {
                        String p = downloadPath(ctx, id);
                        if (p != null) return p;
                    }
                }
            }
        } catch (Throwable ignored) { }
        // Last resort: ask the provider for the display name and look for a file
        // with that name in the usual download locations.
        Cursor nameCursor = null;
        try {
            nameCursor = ctx.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                    null, null, null);
            if (nameCursor != null && nameCursor.moveToFirst()) {
                int idx = nameCursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) displayName = nameCursor.getString(idx);
            }
        } catch (Throwable ignored) {
        } finally {
            if (nameCursor != null) try { nameCursor.close(); } catch (Throwable ignored) { }
        }
        if (displayName != null && !displayName.isEmpty()
                && !displayName.contains("/") && !displayName.contains("..")) {
            String[] dirs = {
                    new File(Environment.getExternalStorageDirectory(), "Download").getAbsolutePath(),
                    Environment.getExternalStorageDirectory().getAbsolutePath(),
                    "/sdcard/Download",
                    "/storage/emulated/0/Download"
            };
            for (String dir : dirs) {
                File found = findByName(new File(dir), displayName, 2);
                if (found != null && found.isFile()) return found.getAbsolutePath();
            }
        }
        return null;
    }

    private static String downloadPath(Context ctx, long id) {
        Cursor c = null;
        try {
            DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return null;
            c = dm.query(new DownloadManager.Query().setFilterById(id));
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
                if (idx >= 0) {
                    String local = c.getString(idx);
                    if (local != null && local.startsWith("file:")) {
                        return Uri.parse(local).getPath();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        return null;
    }

    private static File findByName(File dir, String name, int depth) {
        if (dir == null || depth < 0) return null;
        try {
            File direct = new File(dir, name);
            if (direct.isFile()) return direct;
            if (depth == 0) return null;
            File[] kids = dir.listFiles();
            if (kids == null) return null;
            for (File k : kids) {
                if (k.isDirectory()) {
                    File f = findByName(k, name, depth - 1);
                    if (f != null) return f;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }
}
