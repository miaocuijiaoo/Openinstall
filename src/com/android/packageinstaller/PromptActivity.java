package com.android.packageinstaller;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Liquid-glass confirm sheet: icon, identity, 取消 / 安装. Default action is 取消.
 * The extra rows (version comparison, signature, split check, hardening,
 * permissions, toggles) can each be switched off from SettingsActivity.
 */
public class PromptActivity extends GlassActivity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicBoolean decided = new AtomicBoolean(false);
    private final List<File> staged = new ArrayList<>();
    private final List<String> oriFiles = new ArrayList<>();
    private final List<String> oriPaths = new ArrayList<>();

    private TextView installButton;
    private ImageView iconView;
    private TextView nameView;
    private TextView pkgView;
    private TextView downToggle;
    private TextView delToggle;
    private LinearLayout detailView;

    private String label = "";
    private boolean launched;
    private boolean delApk;
    private boolean downRequired;
    private boolean splitMissing;
    private boolean allowDown = true;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i(TAG, "PromptActivity.onCreate intent=" + getIntent());
        try {
            if (content == null) {
                // GlassActivity could not provide a content view. Build one here
                // rather than returning silently, which is what made the dialog
                // vanish without a trace.
                Log.e(TAG, "content was null, building an emergency content view");
                content = new LinearLayout(this);
                content.setOrientation(LinearLayout.VERTICAL);
                int pad = dp(24);
                content.setPadding(pad, pad, pad, pad);
                content.setBackgroundColor(0xF2FFFFFF);
                setContentView(content);
            }
            final List<Uri> uris = collect(getIntent());
            delApk = Settings.get(this, Settings.DELETE_APK, false);
            allowDown = Settings.get(this, Settings.ALLOW_DOWN, true);
            oriFiles.clear();
            oriPaths.clear();
            for (Uri uri : uris) {
                try {
                    // Keep the URI itself (content:// included), not just file paths.
                    oriFiles.add(uri.toString());
                } catch (Throwable ignored) { }
            }
            build();
            fitSheet();
            if (uris.isEmpty()) {
                // Showing nothing is worse than showing a wrong-looking dialog:
                // the user taps an APK and has no idea what happened. Surface it.
                Log.e(TAG, "no apk uri in intent: " + getIntent());
                nameView.setText("未识别到安装包");
                pkgView.setText(getIntent() == null ? "intent 为空"
                        : String.valueOf(getIntent().getAction()));
                detailView.removeAllViews();
                addLine("原因", "传入的 Intent 不含 APK 路径");
                addLine("action", getIntent() == null ? "null"
                        : String.valueOf(getIntent().getAction()));
                addLine("data", getIntent() == null ? "null"
                        : String.valueOf(getIntent().getData()));
                installButton.setEnabled(false);
                installButton.setAlpha(0.45f);
                return;
            }
            io.execute(() -> {
                try {
                    // Resolve real paths now, while the URI read grant from the
                    // caller is still valid; ProgressActivity runs after we finish.
                    final List<String> resolvedPaths = new ArrayList<>();
                    for (Uri uri : uris) {
                        String path = null;
                        try {
                            if ("file".equals(uri.getScheme())) {
                                path = uri.getPath();
                            } else if ("content".equals(uri.getScheme())) {
                                path = DeleteHelper.resolvePath(this, uri);
                            }
                        } catch (Throwable ignored) { }
                        resolvedPaths.add(path == null ? "" : path);
                    }
                    List<File> files = Staging.stage(this, uris);
                    List<PackageInfo> infos = new ArrayList<>();
                    for (File f : files) infos.add(parse(f));
                    main.post(() -> {
                        oriPaths.clear();
                        oriPaths.addAll(resolvedPaths);
                        bind(files, infos);
                    });
                } catch (Throwable t) {
                    Log.e(TAG, "staging failed", t);
                    main.post(() -> cancel("读取安装包失败: " + t.getMessage()));
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "prompt failed", t);
            finish();
        }
    }

    private void build() {
        content.addView(title("安装此应用？"));

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER);
        head.setPadding(0, dp(16), 0, dp(6));
        iconView = new ImageView(this);
        int size = dp(56);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(size, size);
        iconLp.rightMargin = dp(14);
        head.addView(iconView, iconLp);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        nameView = new TextView(this);
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameView.setTextColor(textPrimary());

        nameView.setText("正在读取安装包…");
        meta.addView(nameView);
        pkgView = new TextView(this);
        pkgView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pkgView.setTextColor(textSecondary());

        meta.addView(pkgView);
        head.addView(meta);
        content.addView(head);

        detailView = new LinearLayout(this);
        detailView.setOrientation(LinearLayout.VERTICAL);
        detailView.setPadding(0, dp(12), 0, 0);
        content.addView(detailView);

        installButton = primaryPill("安装", this::onInstall);
        installButton.setEnabled(false);
        installButton.setAlpha(0.45f);

        TextView cancelBtn = secondaryPill("取消", () -> cancel("用户取消"));
        setFooter(pillRow(cancelBtn, installButton));
    }

    private void bind(List<File> files, List<PackageInfo> infos) {
        if (decided.get()) return;
        staged.clear();
        staged.addAll(files);
        downRequired = false;
        splitMissing = false;
        downToggle = null;
        delToggle = null;

        PackageInfo info = infos.isEmpty() ? null : infos.get(0);
        long bytes = 0;
        for (File f : files) bytes += f.length();

        if (info != null && info.applicationInfo != null) {
            try {
                CharSequence cs = getPackageManager().getApplicationLabel(info.applicationInfo);
                label = cs == null ? "" : cs.toString();
            } catch (Throwable ignored) { }
            if (!TextUtils.isEmpty(label)) nameView.setText(label);
            pkgView.setText(info.packageName);
            try {
                Drawable d = getPackageManager().getApplicationIcon(info.applicationInfo);
                if (d != null) iconView.setImageDrawable(d);
            } catch (Throwable ignored) { }
            bindVersions(info);
        } else {
            nameView.setText(files.isEmpty() ? "未知" : files.get(0).getName());
        }
        addLine("大小", human(bytes));
        if (files.size() > 1) addLine("分卷", files.size() + " 个 APK");
        if (info != null && getPackageName().equals(info.packageName)) {
            addLine("注意", "正在覆盖安装安装器自身");
        }

        if (Settings.show(this, Settings.SHOW_DELETE_TOGGLE)) {
            try {
                delToggle = secondaryPill(delLabel(), this::toggleDel);
                detailView.addView(delToggle);
            } catch (Throwable ignored) { }
        }
        updateInstallEnabled();
        fitSheet();
    }

    private void updateInstallEnabled() {
        boolean blocked = downRequired
                && Settings.show(this, Settings.SHOW_DOWNGRADE_TOGGLE)
                && !allowDown;
        boolean enabled = !staged.isEmpty() && !splitMissing && !blocked;
        installButton.setEnabled(enabled);
        installButton.setAlpha(enabled ? 1f : 0.45f);
    }

    /**
     * Compares the APK being installed with the copy already on the device.
     * Each block is gated by its own Settings toggle.
     */
    private void bindVersions(PackageInfo info) {
        boolean showCompare = Settings.show(this, Settings.SHOW_VERSION_COMPARE);
        boolean showSig = Settings.show(this, Settings.SHOW_SIGNATURE);
        boolean showCode = Settings.show(this, Settings.SHOW_VERSION_CODE);
        boolean showSdk = Settings.show(this, Settings.SHOW_SDK);
        boolean showSplit = Settings.show(this, Settings.SHOW_SPLIT);

        try {
            if (showCode) addLine("版本号", String.valueOf(longVersionCode(info)));
            if (showSdk && info.applicationInfo != null) {
                addLine("minSDK", info.applicationInfo.minSdkVersion
                        + " / 目标 " + info.applicationInfo.targetSdkVersion);
            }
        } catch (Throwable ignored) { }

        if (showSplit) {
            try {
                String[] splitNames = info.splitNames;
                if (splitNames != null && splitNames.length > 1) {
                    boolean missing = staged.size() < splitNames.length;
                    addLine("分卷", staged.size() + " / " + splitNames.length
                                    + (missing ? "（缺件）" : ""),
                            missing ? destructive() : textPrimary());
                    if (missing) splitMissing = true;
                }
            } catch (Throwable ignored) { }
        }

        PackageInfo installed = null;
        try {
            installed = getPackageManager().getPackageInfo(info.packageName, 0);
        } catch (PackageManager.NameNotFoundException ignored) {
            // not installed yet
        } catch (Throwable t) {
            Log.w(TAG, "installed package query failed", t);
        }

        if (installed == null) {
            if (showCompare) {
                addLine("版本", versionText(info));
                addLine("状态", "新安装", textSecondary());
            }
            bindPerms(null, info);
            return;
        }

        long oldCode = longVersionCode(installed);
        long newCode = longVersionCode(info);
        if (showCompare) {
            addLine("版本", versionText(installed) + " → " + versionText(info));
            String state;
            int color;
            if (newCode > oldCode) {
                state = "升级";
                color = accent();
            } else if (newCode < oldCode) {
                state = "降级";
                color = destructive();
            } else {
                state = "相同版本";
                color = textSecondary();
            }
            addLine("状态", state, color);
        }

        if (newCode <= oldCode) {
            downRequired = true;
            if (Settings.show(this, Settings.SHOW_DOWNGRADE_TOGGLE)) {
                try {
                    downToggle = secondaryPill(dowLabel(), this::toggleDown);
                    detailView.addView(downToggle);
                } catch (Throwable ignored) { }
            }
        }

        if (showSig) {
            try {
                PackageInfo current = getPackageManager()
                        .getPackageInfo(info.packageName, signatureFlags());
                Signature[] oldSigners = signersOf(current);
                Signature[] newSigners = signersOf(info);
                if (oldSigners != null && newSigners != null
                        && oldSigners.length > 0 && newSigners.length > 0) {
                    boolean same = Arrays.equals(oldSigners, newSigners);
                    addLine("签名", same ? "一致" : "不一致，无法覆盖安装",
                            same ? textPrimary() : destructive());
                }
            } catch (Throwable t) {
                Log.w(TAG, "signature check failed", t);
            }
        }
        bindPerms(installed, info);
    }

    private String dowLabel() {
        return "允许降级/同版本覆盖：" + (allowDown ? "是" : "否");
    }

    private void toggleDown() {
        allowDown = !allowDown;
        if (downToggle != null) downToggle.setText(dowLabel());
        Settings.set(this, Settings.ALLOW_DOWN, allowDown);
        updateInstallEnabled();
        fitSheet();
    }

    private String delLabel() {
        return "安装后删除安装包：" + (delApk ? "是" : "否");
    }

    private void toggleDel() {
        delApk = !delApk;
        if (delToggle != null) {
            delToggle.setText(delLabel());
            fitSheet();
        }
        Settings.set(this, Settings.DELETE_APK, delApk);
    }

    private void bindPerms(PackageInfo oldInfo, PackageInfo newInfo) {
        try {
            if (Settings.show(this, Settings.SHOW_HARDENING)) {
                addLine("加固状态", hardeningStatus());
            }
            if (!Settings.show(this, Settings.SHOW_NEW_PERMS)) return;
            String[] requested = newInfo.requestedPermissions;
            if (requested == null) requested = new String[0];
            if (oldInfo != null && oldInfo.requestedPermissions != null) {
                List<String> added = new ArrayList<>();
                for (String p : requested) {
                    if (p == null || added.contains(p)) continue;
                    boolean existed = false;
                    for (String old : oldInfo.requestedPermissions) {
                        if (old != null && old.equals(p)) {
                            existed = true;
                            break;
                        }
                    }
                    if (!existed) added.add(p);
                }
                if (!added.isEmpty()) {
                    addLine("新增权限", added.size() + " 项：" + joinList(added, 6),
                            destructive());
                }
            }
        } catch (Throwable ignored) { }
    }

    private String hardeningStatus() {
        try {
            if (staged.isEmpty()) return "未知";
            ZipFile zip = new ZipFile(staged.get(0));
            try {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = String.valueOf(entries.nextElement()).toLowerCase();
                    if (name.contains("libprotect") || name.contains("libjiagu")) {
                        return "360 / 梆梆加固";
                    }
                    if (name.contains("libshella") || name.contains("libshell")) {
                        return "加固（壳）";
                    }
                    if (name.contains("libdexhelper") || name.contains("libkven")
                            || name.contains("libcoco")) {
                        return "加固";
                    }
                }
            } finally {
                try { zip.close(); } catch (Throwable ignored) { }
            }
            return "未加固";
        } catch (Throwable t) {
            return "未知";
        }
    }

    private static String joinList(List<String> list, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < max; i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        if (list.size() > max) sb.append(" …");
        return sb.toString();
    }

    private static int signatureFlags() {
        return Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signersOf(PackageInfo pi) {
        if (pi == null) return null;
        if (Build.VERSION.SDK_INT >= 28) {
            return pi.signingInfo == null ? null : pi.signingInfo.getApkContentsSigners();
        }
        return pi.signatures;
    }

    @SuppressWarnings("deprecation")
    private static long longVersionCode(PackageInfo pi) {
        return Build.VERSION.SDK_INT >= 28
                ? pi.getLongVersionCode()
                : pi.versionCode;
    }

    private static String versionText(PackageInfo pi) {
        // Only the version name: appending the versionCode in parentheses made
        // both rows visually noisy. Version codes are still compared internally.
        return TextUtils.isEmpty(pi.versionName)
                ? String.valueOf(longVersionCode(pi))
                : pi.versionName;
    }

    private void addLine(String key, String value) {
        addLine(key, value, textPrimary());
    }

    private void addLine(String key, String value, int valueColor) {
        LinearLayout line = row();
        line.setPadding(0, dp(3), 0, dp(3));
        TextView k = new TextView(this);
        k.setText(key);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        k.setTextColor(textSecondary());

        k.setMinWidth(dp(44));
        line.addView(k);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        v.setTextColor(valueColor);

        v.setTextIsSelectable(true);
        line.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        detailView.addView(line);
    }

    private void onInstall() {
        if (splitMissing) return;
        boolean blocked = downRequired
                && Settings.show(this, Settings.SHOW_DOWNGRADE_TOGGLE)
                && !allowDown;
        if (blocked) {
            updateInstallEnabled();
            return;
        }
        if (!decided.compareAndSet(false, true)) return;
        try {
            ArrayList<String> paths = new ArrayList<>();
            for (File f : staged) paths.add(f.getAbsolutePath());
            boolean delete = delApk && Settings.show(this, Settings.SHOW_DELETE_TOGGLE);
            Intent next = new Intent(this, ProgressActivity.class)
                    .putStringArrayListExtra(ProgressActivity.EXTRA_FILES, paths)
                    .putExtra(ProgressActivity.EXTRA_LABEL, label)
                    .putExtra(ProgressActivity.EXTRA_DELAPK, delete ? "1" : "0")
                    .putStringArrayListExtra(ProgressActivity.EXTRA_ORIG,
                            new ArrayList<>(oriFiles))
                    .putStringArrayListExtra(ProgressActivity.EXTRA_PATHS,
                            new ArrayList<>(oriPaths));
            startActivity(next);
            launched = true;
        } catch (Throwable t) {
            Log.e(TAG, "startActivity failed", t);
            launched = false;
        }
        finish();
    }

    private void cancel(String reason) {
        if (!decided.compareAndSet(false, true)) return;
        Log.i(TAG, "cancel: " + reason);
        Staging.wipeAll(this);
        finish();
    }

    @Override
    public void onBackPressed() {
        cancel("返回键");
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        if (!launched) Staging.wipeAll(this);
        super.onDestroy();
    }

    private PackageInfo parse(File apk) {
        try {
            PackageManager pm = getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(apk.getAbsolutePath(), signatureFlags());
            if (info != null && info.applicationInfo != null) {
                info.applicationInfo.sourceDir = apk.getAbsolutePath();
                info.applicationInfo.publicSourceDir = apk.getAbsolutePath();
            }
            return info;
        } catch (Throwable t) {
            Log.w(TAG, "parse failed", t);
            return null;
        }
    }

    private static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private List<Uri> collect(Intent intent) {
        List<Uri> out = new ArrayList<>();
        if (intent == null) return out;
        Uri data = intent.getData();
        if (data != null && !"package".equals(data.getScheme())) out.add(data);
        try {
            ArrayList<Uri> multi = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (multi != null) out.addAll(multi);
            else {
                Object single = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (single instanceof Uri) out.add((Uri) single);
            }
        } catch (Throwable t) {
            Log.w(TAG, "stream extra", t);
        }
        android.content.ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) out.add(u);
            }
        }
        List<Uri> unique = new ArrayList<>();
        for (Uri u : out) if (!unique.contains(u)) unique.add(u);
        return unique;
    }
}
