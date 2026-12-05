package com.android.packageinstaller;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private TextView titleView;
    private TextView statusView;
    private ProgressBar bar;
    private LinearLayout actions;
    private String installedPkg;
    private final List<View> transientViews = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if (content == null) return;
            String label = getIntent().getStringExtra(EXTRA_LABEL);
            ArrayList<String> paths = getIntent().getStringArrayListExtra(EXTRA_FILES);

            titleView = title("正在安装");
            content.addView(titleView);

            if (!TextUtils.isEmpty(label)) {
                TextView sub = subtitle(label);
                sub.setPadding(0, dp(4), 0, dp(16));
                content.addView(sub);
                transientViews.add(sub);
            } else {
                content.addView(subtitle(" "));
            }

            bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(0);
            bar.setIndeterminate(true);
            // 5dp was effectively invisible on a 3x-density screen. 12dp reads as a
            // proper bar, and the tint makes the filled part iOS blue so it stands
            // out against the translucent sheet.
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
            content.addView(actions);
            fitSheet();

            if (paths == null || paths.isEmpty()) { finishWith(false, "没有可安装的文件", null); return; }
            final List<File> apks = new ArrayList<>();
            for (String p : paths) apks.add(new File(p));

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
                main.post(() -> finishWith(r.ok, r.message, r.packageName));
            });
        } catch (Throwable t) {
            Log.e(TAG, "progress failed", t);
            finishWith(false, String.valueOf(t), null);
        }
    }

    private void finishWith(boolean ok, String message, String pkg) {
        installedPkg = pkg;
        if (content == null) { finish(); return; }
        for (View v : transientViews) v.setVisibility(View.GONE);
        actions.removeAllViews();

        if (titleView != null) titleView.setText(ok ? "已安装" : "安装失败");

        TextView detail = new TextView(this);
        detail.setText(TextUtils.isEmpty(message) ? "" : message);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        detail.setTextColor(textSecondary());

        detail.setGravity(Gravity.CENTER_HORIZONTAL);
        detail.setTextIsSelectable(true);
        detail.setPadding(0, dp(4), 0, dp(16));
        content.addView(detail, content.indexOfChild(titleView) + 1);
        transientViews.add(detail);

        if (ok && !TextUtils.isEmpty(installedPkg)) {
            // 完成 narrow on the left, 打开 wide on the right: the primary action
            // gets the space, the dismissal stays reachable but secondary.
            actions.addView(pillRow(
                    secondaryPill("完成", this::finish),
                    primaryPill("打开", this::openInstalled),
                    1f, 2.2f));
        } else {
            actions.addView(pillRow(primaryPill(ok ? "完成" : "关闭", this::finish), null));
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