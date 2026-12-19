package com.android.packageinstaller;

import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Glass progress sheet, replaced in place by the result. */
public class ProgressActivity extends GlassActivity {

    static final String EXTRA_FILES = "files";
    static final String EXTRA_LABEL = "label";
    static final String EXTRA_DELAPK = "delapk";
    static final String EXTRA_ORIG = "orig";
    static final String EXTRA_PATHS = "orig_paths";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private TextView titleView;
    private TextView statusView;
    private ProgressBar bar;
    private LinearLayout actions;
    private String appLabel;
    private String installedPkg;
    private int deleteFailed;
    private final List<View> transientViews = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if (content == null) return;
            appLabel = getIntent().getStringExtra(EXTRA_LABEL);
            ArrayList<String> paths = getIntent().getStringArrayListExtra(EXTRA_FILES);

            titleView = title("正在安装");
            content.addView(titleView);

            if (!TextUtils.isEmpty(appLabel)) {
                TextView sub = subtitle(appLabel);
                sub.setPadding(0, dp(4), 0, dp(16));
                content.addView(sub);
                transientViews.add(sub);
            } else {
                content.addView(subtitle(" "));
            }

            bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            if (Settings.show(this, Settings.SHOW_WAVE)) {
                try {
                    bar.setIndeterminateDrawable(new WaveDrawable(accent()));
                } catch (Throwable ignored) { }
            }
            bar.setMax(100);
            bar.setProgress(0);
            bar.setIndeterminate(true);
            int h = dp(12);
            try {
                bar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent()));
                bar.setProgressBackgroundTintList(android.content.res.ColorStateList
                        .valueOf(isDark() ? 0x40FFFFFF : 0x33000000));
                bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent()));
            } catch (Throwable t) {
                Log.w(TAG, "progress tint unavailable", t);
            }
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, h);
            barLp.topMargin = dp(6);
            barLp.bottomMargin = dp(2);
            content.addView(bar, barLp);
            transientViews.add(bar);

            statusView = subtitle("准备中…");
            statusView.setPadding(0, dp(12), 0, dp(12));
            content.addView(statusView);
            transientViews.add(statusView);

            actions = new LinearLayout(this);
            setFooter(actions);

            if (paths == null || paths.isEmpty()) { finishWith(false, "没有可安装的文件", null); return; }
            final List<File> apks = new ArrayList<>();
            for (String p : paths) apks.add(new File(p));
            final boolean delApk = "1".equals(getIntent().getStringExtra(EXTRA_DELAPK));
            final ArrayList<String> orig = getIntent().getStringArrayListExtra(EXTRA_ORIG);
            final ArrayList<String> origPaths = getIntent().getStringArrayListExtra(EXTRA_PATHS);

            io.execute(() -> {
                Installer.Result r = Installer.install(this, apks, new Installer.Progress() {
                    @Override public void stage(String text) {
                        main.post(() -> { if (statusView != null) statusView.setText(text); });
                    }
                    @Override public void progress(long done, long total) {
                        main.post(() -> {
                            if (bar == null) return;
                            if (total <= 0) { bar.setIndeterminate(true); return; }
                            bar.setIndeterminate(false);
                            bar.setProgress((int) (done * 100 / total));
                        });
                    }
                });
                if (r.ok && delApk && orig != null) {
                    for (int i = 0; i < orig.size(); i++) {
                        String uriString = orig.get(i);
                        String path = (origPaths != null && i < origPaths.size())
                                ? origPaths.get(i) : null;
                        try {
                            if (DeleteHelper.delete(this, uriString, path)) {
                                Log.i(TAG, "deleted original " + uriString);
                            } else {
                                deleteFailed++;
                                Log.w(TAG, "failed to delete original " + uriString
                                        + " path=" + path);
                            }
                        } catch (Throwable t) {
                            deleteFailed++;
                            Log.w(TAG, "delete original failed " + uriString, t);
                        }
                    }
                }
                main.post(() -> finishWith(r.ok, r.message, r.packageName));
            });
        } catch (Throwable t) {
            Log.e(TAG, "progress failed", t);
            finishWith(false, String.valueOf(t), null);
        }
    }

    private void finishWith(boolean ok, final String message, String pkg) {
        installedPkg = pkg;
        if (content == null) { finish(); return; }
        for (View v : transientViews) v.setVisibility(View.GONE);
        actions.removeAllViews();

        if (titleView != null) titleView.setText(ok ? "已安装" : "安装失败");
        try { actions.setOrientation(LinearLayout.VERTICAL); } catch (Throwable ignored) { }

        if (ok) {
            boolean showAppInfo = Settings.show(this, Settings.SHOW_RESULT_APPINFO);
            if (showAppInfo) {
                addSuccessHeader();
            } else {
                addDetailText(TextUtils.isEmpty(message) ? "" : message);
            }
            if (deleteFailed > 0) {
                TextView note = new TextView(this);
                note.setText("安装成功，但有 " + deleteFailed
                        + " 个安装包删除失败（可在设置中授予所有文件访问权限）");
                note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                note.setTextColor(destructive());
                note.setGravity(Gravity.CENTER_HORIZONTAL);
                note.setPadding(0, dp(2), 0, dp(8));
                actions.addView(note);
            }
            if (showAppInfo) {
                if (!TextUtils.isEmpty(installedPkg)) {
                    actions.addView(pillRow(primaryPill("打开", this::openInstalled), null));
                }
                actions.addView(pillRow(secondaryPill("完成", this::finish), null));
            } else {
                if (!TextUtils.isEmpty(installedPkg)) {
                    // 完成 narrow on the left, 打开 wide on the right.
                    actions.addView(pillRow(
                            secondaryPill("完成", this::finish),
                            primaryPill("打开", this::openInstalled),
                            1f, 2.2f));
                } else {
                    actions.addView(pillRow(primaryPill("完成", this::finish), null));
                }
            }
            fitSheet();
            // C: after a successful install, auto-dismiss the result sheet so the
            // user lands back in the app they came from. Tap "打开" within the
            // window to launch the installed app instead.
            main.postDelayed(() -> {
                try { if (!isFinishing()) finish(); } catch (Throwable ignored) { }
            }, 2500L);
            return;
        }

        addDetailText(TextUtils.isEmpty(message) ? "" : message);
        if (Settings.show(this, Settings.SHOW_COPY_ERROR)) {
            actions.addView(pillRow(
                    secondaryPill("复制错误", () -> copyError(message)),
                    primaryPill("关闭", this::finish)));
        } else {
            actions.addView(pillRow(primaryPill("关闭", this::finish), null));
        }
        fitSheet();
    }

    private void addDetailText(String text) {
        TextView detail = new TextView(this);
        detail.setText(text);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        detail.setTextColor(textSecondary());
        detail.setGravity(Gravity.CENTER_HORIZONTAL);
        detail.setTextIsSelectable(true);
        detail.setPadding(0, dp(4), 0, dp(16));
        int index = titleView == null ? content.getChildCount() : content.indexOfChild(titleView) + 1;
        content.addView(detail, index);
        transientViews.add(detail);
    }

    /** Success header: app icon + label + package name (ported from YGinstall 8.8.9). */
    private void addSuccessHeader() {
        String pkg = installedPkg;
        if (TextUtils.isEmpty(pkg)) return;
        try {
            LinearLayout head = row();
            head.setGravity(Gravity.CENTER);
            head.setPadding(0, dp(16), 0, dp(6));
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            if (ai != null) {
                Drawable icon = pm.getApplicationIcon(ai);
                if (icon != null) {
                    ImageView iv = new ImageView(this);
                    iv.setImageDrawable(icon);
                    int size = dp(56);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
                    lp.rightMargin = dp(14);
                    head.addView(iv, lp);
                }
            }
            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            name.setTextColor(textPrimary());
            String label = TextUtils.isEmpty(appLabel) ? pkg : appLabel;
            name.setText(label == null ? "" : label);
            meta.addView(name);
            TextView pkgView = new TextView(this);
            pkgView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            pkgView.setTextColor(textSecondary());
            pkgView.setText(pkg);
            meta.addView(pkgView);
            head.addView(meta);
            int index = titleView == null ? content.getChildCount() : content.indexOfChild(titleView) + 1;
            content.addView(head, index);
            transientViews.add(head);
        } catch (Throwable ignored) { }
    }

    private void copyError(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(ClipboardManager.class);
            if (cm != null) cm.setText(text == null ? "" : text);
        } catch (Throwable t) {
            Log.w(TAG, "copy error failed", t);
        }
    }

    /**
     * Launches the app that was just installed.
     *
     * The button is shown whenever a package name is known, not only when
     * getLaunchIntentForPackage() returns something. That call yields null for
     * any package without a MAIN/LAUNCHER activity, which hid the button for
     * services, input methods and wallpapers. When there is no launcher entry we
     * fall back to the package's own launchable activity, then to its settings
     * page, so the button always does something useful.
     */
    private void openInstalled() {
        String pkg = installedPkg;
        if (TextUtils.isEmpty(pkg)) { finish(); return; }
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) {
                i = new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setPackage(pkg);
            }
            if (i == null || i.resolveActivity(getPackageManager()) == null) {
                i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", pkg, null));
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            Log.i(TAG, "opened " + pkg);
        } catch (Throwable t) {
            Log.e(TAG, "open " + pkg + " failed", t);
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        Staging.wipeAll(this);
        super.onDestroy();
    }
}
