package com.android.packageinstaller;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.graphics.drawable.ColorDrawable;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.util.LruCache;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Launcher with three KSU-style pages (首页 / 受信任的应用商店 / 设置), a
 * draggable liquid-glass bottom navigation bar and a secondary authorization
 * page for trusting an app store.
 */
public class MainActivity extends SettingsActivity {

    private TextView updateView;
    private String latestReleaseUrl = "";
    private String latestVersionTag = "";
    private FrameLayout pageHost;
    private LiquidNavBar navBar;
    private int currentTab = 0;
    private final View[] pages = new View[3];
    private boolean switching = false;

    @Override
    protected boolean hostsOwnContent() { return true; }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        initPalette();
        applySystemBars();

        // Enable cross-window blur so the floating nav bar shows the real
        // content behind it blurred (Android 12+ / ColorOS).
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Window w = getWindow();
                w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.setBlurBehindRadius(Math.min(dp(40), 150));
                w.setAttributes(lp);
                w.setBackgroundBlurRadius(Math.min(dp(40), 150));
            } catch (Throwable ignored) { }
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bgColor);

        pageHost = new FrameLayout(this);
        root.addView(pageHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        navBar = new LiquidNavBar(this);
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        navLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        navLp.leftMargin = dp(24);
        navLp.rightMargin = dp(24);
        navLp.bottomMargin = dp(24);
        root.addView(navBar, navLp);

        navBar.setListener(index -> selectTab(index, true));
        openTrustedStorePage = () -> selectTab(1, true);
        setContentView(root);
        selectTab(0, false);

        // Android 13+ predictive back: intercept the gesture so it behaves
        // like the hardware/gesture back key (detail -> tab -> home).
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        this::handleBack);
            } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Check for a newer GitHub release once per foreground entry; the badge
        // stays hidden when nothing newer is found.
        if (updateView != null) updateView.setVisibility(View.GONE);
        checkForUpdates();
    }

    /** Secondary page currently shown over the store list (null when none). */
    private StoreDetailView activeDetail;

    /* ------------------------------------------------------------------ */
    /* Tab switching                                                       */
    /* ------------------------------------------------------------------ */

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void selectTab(int index, boolean animate) {
        if (index < 0 || index > 2) return;
        settleTransition();
        int from = currentTab;
        boolean changed = index != from;
        if (!changed && pages[index] != null && pageHost.getChildCount() == 1) {
            navBar.setSelected(index);
            return;
        }
        closeDetail(false);
        View newPage = pages[index];
        if (newPage == null) {
            newPage = buildPage(index);
            pages[index] = newPage;
        }
        View oldPage = pageHost.getChildCount() > 0 ? pageHost.getChildAt(0) : null;
        currentTab = index;
        if (!animate || oldPage == null || oldPage == newPage) {
            pageHost.removeAllViews();
            if (oldPage != null) oldPage.setTranslationX(0);
            newPage.setTranslationX(0);
            pageHost.addView(newPage, matchParent());
            navBar.setSelected(index);
            if (index == 1) ensureStoreLoaded();
            return;
        }
        int dir = index >= from ? 1 : -1;
        int width = pageHost.getWidth();
        if (width <= 0) width = getResources().getDisplayMetrics().widthPixels;
        switching = true;
        if (newPage.getParent() != null) ((ViewGroup) newPage.getParent()).removeView(newPage);
        newPage.setTranslationX(dir * width);
        pageHost.addView(newPage, matchParent());
        DecelerateInterpolator interp = new DecelerateInterpolator(1.6f);
        newPage.animate().translationX(0).setDuration(260).setInterpolator(interp).start();
        oldPage.animate().translationX(-dir * width).setDuration(260).setInterpolator(interp)
                .withEndAction(() -> {
                    if (oldPage.getParent() == pageHost) pageHost.removeView(oldPage);
                    oldPage.setTranslationX(0);
                    switching = false;
                    if (currentTab == 1) ensureStoreLoaded();
                }).start();
        navBar.setSelected(index);
    }

    private void settleTransition() {
        if (!switching) return;
        View keep = pages[currentTab];
        for (int i = pageHost.getChildCount() - 1; i >= 0; i--) {
            View child = pageHost.getChildAt(i);
            child.animate().cancel();
            if (child != keep) pageHost.removeView(child);
            child.setTranslationX(0);
        }
        switching = false;
    }

    private View buildPage(int index) {
        if (index == 0) return buildHomePage();
        if (index == 1) return buildTrustedPage();
        return buildSettingsPage();
    }

    /* ------------------------------------------------------------------ */
    /* Home                                                                */
    /* ------------------------------------------------------------------ */

    private View buildHomePage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bgColor);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int side = dp(16);
        root.setPadding(side, pageTopPadding(), side, dp(120));

        TextView title = new TextView(this);
        title.setText("Openinstall");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(fg);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        int cardGreen = dark ? 0xFF17331F : 0xFFDDF6E1;
        int onGreen = dark ? 0xFFE6F5E8 : 0xFF111111;
        int onGreenSub = dark ? 0xFF9DBFA5 : 0xFF3E5C46;

        FrameLayout status = new FrameLayout(this);
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setShape(GradientDrawable.RECTANGLE);
        statusBg.setCornerRadius(dp(26));
        statusBg.setColor(cardGreen);
        status.setBackground(statusBg);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(14);
        root.addView(status, statusLp);

        LinearLayout statusTexts = new LinearLayout(this);
        statusTexts.setOrientation(LinearLayout.VERTICAL);
        statusTexts.setPadding(dp(18), dp(18), dp(18), dp(20));
        status.addView(statusTexts, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tag = new TextView(this);
        tag.setText("LSP");
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tag.setTextColor(Color.WHITE);
        tag.setTypeface(null, Typeface.BOLD);
        GradientDrawable tagBg = new GradientDrawable();
        tagBg.setShape(GradientDrawable.RECTANGLE);
        tagBg.setCornerRadius(dp(999));
        tagBg.setColor(0xFF2EC25B);
        tag.setBackground(tagBg);
        tag.setPadding(dp(9), dp(3), dp(9), dp(3));
        statusTexts.addView(tag, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusTexts.addView(new View(this), new LinearLayout.LayoutParams(1, dp(46)));

        boolean lspReady = isLspModuleActive();
        TextView stateText = new TextView(this);
        stateText.setText(lspReady ? "已就绪" : "模块未启用");
        stateText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
        stateText.setTextColor(lspReady ? onGreen : (dark ? 0xFFFFB4AB : 0xFFB3261E));
        stateText.setTypeface(null, Typeface.BOLD);
        statusTexts.addView(stateText);

        TextView versionText = new TextView(this);
        versionText.setText("版本: " + versionName() + " (" + versionCode() + ")");
        versionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        versionText.setTextColor(onGreenSub);
        versionText.setPadding(0, dp(4), 0, 0);
        statusTexts.addView(versionText);

        updateView = new TextView(this);
        updateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        updateView.setTextColor(dark ? 0xFFFFD37A : 0xFF9A5B00);
        updateView.setPadding(0, dp(4), 0, 0);
        updateView.setVisibility(View.GONE);
        updateView.setClickable(true);
        updateView.setOnClickListener(v -> openReleasePage());
        statusTexts.addView(updateView);

        TextView check = new TextView(this);
        check.setText("✓");
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 58);
        check.setTextColor(0xFF2EC25B);
        check.setGravity(Gravity.CENTER);
        check.setTypeface(null, Typeface.BOLD);
        GradientDrawable checkBg = new GradientDrawable();
        checkBg.setShape(GradientDrawable.OVAL);
        checkBg.setColor(Color.TRANSPARENT);
        checkBg.setStroke(dp(8), 0xFF2EC25B);
        check.setBackground(checkBg);
        int checkSize = dp(112);
        FrameLayout.LayoutParams checkLp = new FrameLayout.LayoutParams(checkSize, checkSize);
        checkLp.gravity = Gravity.END | Gravity.BOTTOM;
        checkLp.rightMargin = dp(8);
        checkLp.bottomMargin = dp(-6);
        status.addView(check, checkLp);

        LinearLayout statRow = new LinearLayout(this);
        statRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams statRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statRowLp.topMargin = dp(12);
        root.addView(statRow, statRowLp);

        int trustedCount = TrustedStore.count(this);
        statRow.addView(statCard(String.valueOf(trustedCount), "受信任商店", 1f));
        statRow.addView(new View(this), new LinearLayout.LayoutParams(dp(12), 1));
        statRow.addView(statCard(String.valueOf(Build.VERSION.SDK_INT), "系统 SDK", 1f));

        LinearLayout info = whiteCard(root);
        info.addView(rowLine("设备名称", deviceName()));
        info.addView(divider());
        info.addView(rootRow());
        info.addView(divider());
        info.addView(rowLine("系统版本", Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")"));
        info.addView(divider());
        info.addView(rowLine("软件版本", versionName()));
        info.addView(divider());
        info.addView(rowLine("包名", getPackageName()));

        TextView footer = new TextView(this);
        footer.setText("Openinstall " + versionName() + "\n" + getPackageName());
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.setTextColor(sub);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(24), 0, 0);
        footer.setLineSpacing(0, 1.2f);
        root.addView(footer);

        scroll.addView(root);
        return scroll;
    }

    private View statCard(String value, String label, float weight) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(cardBg, 24));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        v.setTextColor(fg);
        v.setTypeface(null, Typeface.BOLD);
        c.addView(v);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        l.setTextColor(sub);
        l.setPadding(0, dp(2), 0, 0);
        c.addView(l);
        return c;
    }

    private LinearLayout whiteCard(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(cardBg, 24));
        c.setPadding(dp(16), dp(6), dp(16), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        parent.addView(c, lp);
        return c;
    }

    private View rowLine(String key, String value) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(13), 0, dp(13));
        TextView k = new TextView(this);
        k.setText(key);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        k.setTextColor(fg);
        r.addView(k);
        r.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        v.setTextColor(sub);
        v.setGravity(Gravity.END);
        r.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private TextView rootStatusView;

    /** "Root 授权" row: value is checked off the UI thread with su. */
    private View rootRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(13), 0, dp(13));
        TextView k = new TextView(this);
        k.setText("Root 授权");
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        k.setTextColor(fg);
        r.addView(k);
        r.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        rootStatusView = new TextView(this);
        rootStatusView.setText("检测中…");
        rootStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        rootStatusView.setTextColor(sub);
        r.addView(rootStatusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        checkRootStatus();
        return r;
    }

    private void checkRootStatus() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                boolean granted = false;
                try {
                    Process p = new ProcessBuilder("su", "-c", "id")
                            .redirectErrorStream(true).start();
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(p.getInputStream()));
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.contains("uid=0")) { granted = true; break; }
                    }
                    br.close();
                    p.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (Throwable ignored) { }
                final boolean ok = granted;
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed || rootStatusView == null) return;
                        rootStatusView.setText(ok ? "已授权" : "未授权");
                        rootStatusView.setTextColor(ok
                                ? (dark ? 0xFF7EDB8F : 0xFF1E8E3E)
                                : (dark ? 0xFFFF8A80 : 0xFFD93025));
                    }
                });
            }
        }, "root-check");
        t.start();
    }

    /** Checks the GitHub repo's latest release and shows a badge when newer. */
    private void checkForUpdates() {
        new Thread(() -> {
            String[] latest = fetchLatestRelease();
            final String fTag = latest == null ? null : latest[0];
            final String fUrl = latest == null ? "" : latest[1];
            final boolean newer = fTag != null && compareVersion(fTag, versionName()) > 0;
            mainHandler.post(() -> {
                if (destroyed || updateView == null) return;
                if (newer) {
                    latestVersionTag = fTag;
                    latestReleaseUrl = fUrl.isEmpty()
                            ? "https://github.com/miaocuijiaoo/Openinstall/releases" : fUrl;
                    updateView.setText("发现新版本 " + fTag + " · 待更新");
                    updateView.setVisibility(View.VISIBLE);
                } else {
                    updateView.setVisibility(View.GONE);
                }
            });
        }, "update-check").start();
    }

    private void openReleasePage() {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    Uri.parse(latestReleaseUrl)));
        } catch (Throwable ignored) { }
    }

    /** Compares dotted numeric version parts, ignoring a leading v and suffixes. */
    static int compareVersion(String a, String b) {
        try {
            String[] pa = a.replaceFirst("^v", "").split("[-+]")[0].split("\\.");
            String[] pb = b.replaceFirst("^v", "").split("[-+]")[0].split("\\.");
            int n = Math.max(pa.length, pb.length);
            for (int i = 0; i < n; i++) {
                int x = i < pa.length ? Integer.parseInt(pa[i].trim()) : 0;
                int y = i < pb.length ? Integer.parseInt(pb[i].trim()) : 0;
                if (x != y) return x > y ? 1 : -1;
            }
            return 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Returns {tag, htmlUrl} for the latest GitHub release, preferring the
     *  web redirect (no API rate limit) and falling back to the REST API. */
    static String[] fetchLatestRelease() {
        String tag = null;
        String url = "";
        java.net.HttpURLConnection conn = null;
        try {
            java.net.URL u = new java.net.URL(
                    "https://github.com/miaocuijiaoo/Openinstall/releases/latest");
            conn = (java.net.HttpURLConnection) u.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "Openinstall");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                if (loc != null && loc.contains("/releases/tag/")) {
                    url = loc;
                    tag = loc.substring(loc.lastIndexOf("/releases/tag/") + 14);
                    int q = tag.indexOf('?');
                    if (q >= 0) tag = tag.substring(0, q);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (tag == null) {
            try {
                java.net.URL u = new java.net.URL(
                        "https://api.github.com/repos/miaocuijiaoo/Openinstall/releases/latest");
                conn = (java.net.HttpURLConnection) u.openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "Openinstall");
                if (conn.getResponseCode() == 200) {
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    org.json.JSONObject o = new org.json.JSONObject(sb.toString());
                    tag = o.optString("tag_name", null);
                    url = o.optString("html_url", "");
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        if (tag == null) return null;
        if (url == null || url.isEmpty()) {
            url = "https://github.com/miaocuijiaoo/Openinstall/releases/tag/" + tag;
        }
        return new String[]{tag, url};
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(dividerColor);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return d;
    }

    private String deviceName() {
        try {
            String name = android.provider.Settings.Global.getString(
                    getContentResolver(), android.provider.Settings.Global.DEVICE_NAME);
            if (!TextUtils.isEmpty(name)) return name;
        } catch (Throwable ignored) { }
        String model = Build.MANUFACTURER + " " + Build.MODEL;
        return model.trim();
    }

    /** True only when the LSPosed module reported itself loaded in system_server. */
    /** LSP is ready only when this package's module reported itself loaded in
     *  system_server. The property is package-scoped, so stale values written
     *  by an older package name can never be mistaken for ready state. */
    private boolean isLspModuleActive() {
        String key = "sys." + getPackageName() + ".lsp.ready";
        try {
            Process p = new ProcessBuilder("getprop", key)
                    .redirectErrorStream(true).start();
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            String line = br.readLine();
            br.close();
            p.waitFor(800, java.util.concurrent.TimeUnit.MILLISECONDS);
            return line != null && "1".equals(line.trim());
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean hasInstallPermission() {
        try {
            return getPackageManager().checkPermission(
                    android.Manifest.permission.INSTALL_PACKAGES, getPackageName())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /* ------------------------------------------------------------------ */
    /* Trusted store page (KSU superuser-list style)                       */
    /* ------------------------------------------------------------------ */

    private static final class StoreApp {
        String label;
        String pkg;
        Drawable icon;
        boolean system;
        boolean trusted;
    }

    private final List<StoreApp> storeApps = new ArrayList<>();
    private final List<StoreApp> visibleApps = new ArrayList<>();
    private boolean storeAppsLoaded = false;
    private boolean storeLoading = false;
    private int storeFilter = 0;
    private String storeQuery = "";
    private ListView storeListView;
    private StoreAdapter storeAdapter;
    private TextView storeSummary;
    private TextView storeEmpty;
    private TextView[] storeChips;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService iconPool = Executors.newFixedThreadPool(3);
    private final LruCache<String, Drawable> iconCache = new LruCache<>(160);
    private volatile boolean destroyed = false;

    @Override
    protected void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        iconPool.shutdownNow();
        super.onDestroy();
    }

    private View buildTrustedPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bgColor);
        int side = dp(16);
        root.setPadding(side, pageTopPadding(), side, 0);

        TextView title = new TextView(this);
        title.setText("受信任的应用商店");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(fg);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        EditText search = new EditText(this);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(12);
        root.addView(search, searchLp);
        search.setHint("搜索应用");
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        search.setTextColor(fg);
        search.setHintTextColor(sub);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setShape(GradientDrawable.RECTANGLE);
        searchBg.setCornerRadius(dp(24));
        searchBg.setColor(dark ? 0xFF1C1C1E : 0xFFE9E9EB);
        search.setBackground(searchBg);
        search.setPadding(dp(18), dp(12), dp(18), dp(12));

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                storeQuery = s == null ? "" : s.toString().trim();
                refreshTrustedList();
            }
        });

        storeSummary = new TextView(this);
        storeSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        storeSummary.setTextColor(sub);
        storeSummary.setPadding(dp(2), dp(14), 0, dp(10));
        root.addView(storeSummary);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(chips);
        String[] chipLabels = {"全部", "已信任", "用户", "系统"};
        storeChips = new TextView[chipLabels.length];
        for (int i = 0; i < chipLabels.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(chipLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), dp(7), dp(16), dp(7));
            chip.setClickable(true);
            chip.setOnClickListener(v -> {
                storeFilter = idx;
                refreshTrustedList();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(8);
            chips.addView(chip, clp);
            storeChips[i] = chip;
        }

        FrameLayout listArea = new FrameLayout(this);
        LinearLayout.LayoutParams areaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        areaLp.topMargin = dp(10);
        root.addView(listArea, areaLp);

        storeListView = new ListView(this);
        storeListView.setDivider(null);
        storeListView.setDividerHeight(dp(10));
        storeListView.setSelector(new ColorDrawable(Color.TRANSPARENT));
        storeListView.setClipToPadding(false);
        storeListView.setPadding(0, 0, 0, dp(120));
        storeListView.setVerticalScrollBarEnabled(false);
        storeListView.setCacheColorHint(Color.TRANSPARENT);
        storeAdapter = new StoreAdapter();
        storeListView.setAdapter(storeAdapter);
        storeListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < visibleApps.size()) {
                openStoreDetail(visibleApps.get(position));
            }
        });
        listArea.addView(storeListView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        storeEmpty = new TextView(this);
        storeEmpty.setText("没有匹配的应用");
        storeEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        storeEmpty.setTextColor(sub);
        storeEmpty.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams emptyLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyLp.gravity = Gravity.CENTER;
        listArea.addView(storeEmpty, emptyLp);
        storeListView.setEmptyView(storeEmpty);

        refreshTrustedList();
        ensureStoreLoaded();
        return root;
    }

    private void updateStoreSummary() {
        if (storeSummary == null) return;
        if (storeLoading) {
            storeSummary.setText("正在加载应用列表…");
            return;
        }
        int total = storeApps.size();
        int trustedTotal = 0;
        for (StoreApp a : storeApps) if (a.trusted) trustedTotal++;
        storeSummary.setText("已信任 " + trustedTotal + " / " + total + " 个应用");
    }

    private void ensureStoreLoaded() {
        if (storeAppsLoaded || storeLoading) return;
        storeLoading = true;
        updateStoreSummary();
        new Thread(() -> {
            final List<StoreApp> loaded = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                java.util.Set<String> trustedSet = new java.util.HashSet<>(
                        TrustedStore.trustedPackages(this));
                List<ApplicationInfo> installed = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : installed) {
                    if (ai == null || getPackageName().equals(ai.packageName)) continue;
                    StoreApp app = new StoreApp();
                    app.pkg = ai.packageName;
                    CharSequence cs = null;
                    try { cs = pm.getApplicationLabel(ai); } catch (Throwable ignored) { }
                    app.label = TextUtils.isEmpty(cs) ? ai.packageName : cs.toString();
                    app.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    app.trusted = trustedSet.contains(app.pkg);
                    loaded.add(app);
                }
                sortStoreApps(loaded);
            } catch (Throwable ignored) { }
            mainHandler.post(() -> {
                if (destroyed) return;
                storeLoading = false;
                storeApps.clear();
                storeApps.addAll(loaded);
                storeAppsLoaded = true;
                refreshTrustedList();
            });
        }, "store-loader").start();
    }

    private static void sortStoreApps(List<StoreApp> list) {
        Collections.sort(list, (a, b) -> {
            if (a.trusted != b.trusted) return a.trusted ? -1 : 1;
            if (a.system != b.system) return a.system ? 1 : -1;
            return a.label.compareToIgnoreCase(b.label);
        });
    }

    private void refreshTrustedList() {
        if (storeChips != null) {
            for (int i = 0; i < storeChips.length; i++) {
                TextView chip = storeChips[i];
                boolean sel = i == storeFilter;
                chip.setTextColor(sel ? Color.WHITE : fg);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(999));
                bg.setColor(sel ? accent : cardBg);
                chip.setBackground(bg);
            }
        }
        updateStoreSummary();
        visibleApps.clear();
        if (!storeLoading) {
            String q = storeQuery == null ? "" : storeQuery.toLowerCase();
            for (StoreApp app : storeApps) {
                if (storeFilter == 1 && !app.trusted) continue;
                if (storeFilter == 2 && app.system) continue;
                if (storeFilter == 3 && !app.system) continue;
                if (!q.isEmpty() && !app.label.toLowerCase().contains(q)
                        && !app.pkg.toLowerCase().contains(q)) continue;
                visibleApps.add(app);
            }
        }
        if (storeEmpty != null) {
            storeEmpty.setText(storeLoading ? "正在加载…" : "没有匹配的应用");
        }
        if (storeAdapter != null) storeAdapter.notifyDataSetChanged();
    }

    private final class StoreAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleApps.size(); }
        @Override public StoreApp getItem(int position) { return visibleApps.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setBackground(rounded(cardBg, 22));
                card.setPadding(dp(14), dp(12), dp(14), dp(12));
                card.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                h = new Holder();
                h.icon = new ImageView(MainActivity.this);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(48), dp(48));
                ilp.rightMargin = dp(14);
                card.addView(h.icon, ilp);

                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.label = new TextView(MainActivity.this);
                h.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                h.label.setTextColor(fg);
                h.label.setSingleLine(true);
                h.label.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(h.label);

                h.pkg = new TextView(MainActivity.this);
                h.pkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                h.pkg.setTextColor(sub);
                h.pkg.setSingleLine(true);
                h.pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                h.pkg.setPadding(0, dp(2), 0, 0);
                texts.addView(h.pkg);
                card.addView(texts);

                h.badge = new TextView(MainActivity.this);
                h.badge.setText("已信任");
                h.badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                h.badge.setTextColor(accent);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(8));
                bg.setColor(dark ? 0x334C9AFF : 0x1F3482FF);
                h.badge.setBackground(bg);
                h.badge.setPadding(dp(8), dp(4), dp(8), dp(4));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.rightMargin = dp(6);
                card.addView(h.badge, blp);

                h.arrow = new TextView(MainActivity.this);
                h.arrow.setText("›");
                h.arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
                h.arrow.setTextColor(sub);
                card.addView(h.arrow);
                card.setTag(h);
                convertView = card;
            } else {
                h = (Holder) convertView.getTag();
            }

            StoreApp app = visibleApps.get(position);
            h.label.setText(app.label);
            h.pkg.setText(app.pkg);
            h.badge.setVisibility(app.trusted ? View.VISIBLE : View.GONE);
            bindIcon(app, h.icon);
            return convertView;
        }
    }

    private static final class Holder {
        ImageView icon;
        TextView label;
        TextView pkg;
        TextView badge;
        TextView arrow;
    }

    private void loadIconAsync(final StoreApp app, final ImageView view) {
        bindIcon(app, view);
    }

    private void bindIcon(final StoreApp app, final ImageView view) {
        view.setTag(app.pkg);
        Drawable cached = iconCache.get(app.pkg);
        if (cached != null) {
            app.icon = cached;
            view.setImageDrawable(cached);
            return;
        }
        if (app.icon != null) {
            view.setImageDrawable(app.icon);
            return;
        }
        view.setImageDrawable(null);
        iconPool.execute(() -> {
            Drawable d = null;
            try {
                PackageManager pm = getPackageManager();
                ApplicationInfo ai = pm.getApplicationInfo(app.pkg, 0);
                d = pm.getApplicationIcon(ai);
            } catch (Throwable ignored) { }
            if (d == null) return;
            final Drawable result = d;
            iconCache.put(app.pkg, result);
            app.icon = result;
            mainHandler.post(() -> {
                if (destroyed) return;
                if (app.pkg.equals(view.getTag())) view.setImageDrawable(result);
            });
        });
    }

    /* ------------------------------------------------------------------ */
    /* Secondary store authorization page                                  */
    /* ------------------------------------------------------------------ */

    private void openStoreDetail(StoreApp app) {
        if (activeDetail != null) closeDetail(false);
        StoreDetailView detail = new StoreDetailView(this, app, () -> {
            closeDetail(true);
        });
        activeDetail = detail;
        navBar.setVisibility(View.GONE);
        pageHost.addView(detail, matchParent());
        detail.setTranslationX(getResources().getDisplayMetrics().widthPixels);
        detail.animate().translationX(0)
                .setDuration(240)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    private void closeDetail(boolean animate) {
        if (activeDetail == null) return;
        final StoreDetailView detail = activeDetail;
        activeDetail = null;
        if (!animate) {
            pageHost.removeView(detail);
            navBar.setVisibility(View.VISIBLE);
            return;
        }
        detail.animate().translationX(getResources().getDisplayMetrics().widthPixels)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .withEndAction(() -> {
                    if (detail.getParent() == pageHost) pageHost.removeView(detail);
                    navBar.setVisibility(View.VISIBLE);
                }).start();
    }

    private void onStoreTrustChanged() {
        storeAppsLoaded = false;
        java.util.Set<String> trustedSet = new java.util.HashSet<>(
                TrustedStore.trustedPackages(this));
        for (StoreApp a : storeApps) {
            a.trusted = trustedSet.contains(a.pkg);
        }
        refreshTrustedList();
        pages[0] = null;
    }

    /** Detail page with app info and an explicit trust / revoke button. */
    private final class StoreDetailView extends ScrollView {
        StoreDetailView(Context ctx, final StoreApp app, final Runnable onClosed) {
            super(ctx);
            setBackgroundColor(bgColor);
            setFillViewport(true);

            final boolean isTrusted = TrustedStore.isTrustedPackage(MainActivity.this, app.pkg);

            LinearLayout root = new LinearLayout(MainActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(16), pageTopPadding(), dp(16), dp(120));

            LinearLayout topBar = new LinearLayout(MainActivity.this);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            TextView back = new TextView(MainActivity.this);
            back.setText("‹ 返回");
            back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            back.setTextColor(accent);
            back.setPadding(0, dp(8), dp(12), dp(8));
            back.setOnClickListener(v -> closeDetail(true));
            topBar.addView(back);
            root.addView(topBar);

            TextView title = new TextView(MainActivity.this);
            title.setText("应用授权");
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
            title.setTextColor(fg);
            title.setTypeface(null, Typeface.BOLD);
            title.setPadding(0, dp(8), 0, dp(16));
            root.addView(title);

            // Identity card.
            LinearLayout identity = new LinearLayout(MainActivity.this);
            identity.setOrientation(LinearLayout.HORIZONTAL);
            identity.setGravity(Gravity.CENTER_VERTICAL);
            identity.setBackground(rounded(cardBg, 24));
            identity.setPadding(dp(16), dp(16), dp(16), dp(16));
            root.addView(identity, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView icon = new ImageView(MainActivity.this);
            int size = dp(56);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
            ilp.rightMargin = dp(14);
            identity.addView(icon, ilp);
            loadIconAsync(app, icon);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(MainActivity.this);
            name.setText(app.label);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
            name.setTextColor(fg);
            name.setTypeface(null, Typeface.BOLD);
            texts.addView(name);
            TextView pkg = new TextView(MainActivity.this);
            pkg.setText(app.pkg);
            pkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            pkg.setTextColor(sub);
            pkg.setPadding(0, dp(2), 0, 0);
            texts.addView(pkg);
            identity.addView(texts);

            // State card.
            LinearLayout stateCard = new LinearLayout(MainActivity.this);
            stateCard.setOrientation(LinearLayout.VERTICAL);
            stateCard.setBackground(rounded(cardBg, 24));
            stateCard.setPadding(dp(16), dp(14), dp(16), dp(14));
            LinearLayout.LayoutParams stateLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stateLp.topMargin = dp(12);
            root.addView(stateCard, stateLp);

            TextView stateTitle = new TextView(MainActivity.this);
            stateTitle.setText(isTrusted ? "已信任" : "未信任");
            stateTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            stateTitle.setTextColor(isTrusted ? accent : fg);
            stateTitle.setTypeface(null, Typeface.BOLD);
            stateCard.addView(stateTitle);

            TextView stateDesc = new TextView(MainActivity.this);
            stateDesc.setText(isTrusted
                    ? "该应用走标准安装流程时会由 Openinstall 直接批准，不弹出确认框。"
                    : "信任后，该应用走标准安装流程时将由 Openinstall 直接批准，不弹出确认框。");
            stateDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            stateDesc.setTextColor(sub);
            stateDesc.setPadding(0, dp(6), 0, 0);
            stateDesc.setLineSpacing(0, 1.2f);
            stateCard.addView(stateDesc);

            // Explicit action button.
            TextView action = new TextView(MainActivity.this);
            action.setText(isTrusted ? "取消信任" : "信任此应用");
            action.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            action.setGravity(Gravity.CENTER);
            action.setTypeface(null, Typeface.BOLD);
            action.setPadding(dp(16), dp(14), dp(16), dp(14));
            GradientDrawable actionBg = new GradientDrawable();
            actionBg.setShape(GradientDrawable.RECTANGLE);
            actionBg.setCornerRadius(dp(999));
            if (isTrusted) {
                actionBg.setColor(dark ? 0xFF3A3A3C : 0xFFE5E5EA);
                action.setTextColor(fg);
            } else {
                actionBg.setColor(accent);
                action.setTextColor(Color.WHITE);
            }
            action.setBackground(actionBg);
            action.setClickable(true);
            action.setOnClickListener(v -> {
                if (isTrusted) {
                    TrustedStore.revoke(MainActivity.this, app.pkg);
                    onStoreTrustChanged();
                    Toast.makeText(MainActivity.this, "已取消信任：" + app.label,
                            Toast.LENGTH_SHORT).show();
                    closeDetail(true);
                    return;
                }
                String cert = TrustedStore.signerFingerprint(MainActivity.this, app.pkg);
                if (TextUtils.isEmpty(cert)) {
                    Toast.makeText(MainActivity.this, "无法读取该应用的签名，未保存",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                TrustedStore.setTrusted(MainActivity.this, app.pkg, cert);
                onStoreTrustChanged();
                Toast.makeText(MainActivity.this, "已信任：" + app.label,
                        Toast.LENGTH_SHORT).show();
                closeDetail(true);
            });
            LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actionLp.topMargin = dp(18);
            root.addView(action, actionLp);

            TextView hint = new TextView(MainActivity.this);
            hint.setText("授权前会记录当前应用签名，应用更新后签名不匹配将自动失效。");
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            hint.setTextColor(sub);
            hint.setPadding(dp(4), dp(12), dp(4), 0);
            hint.setLineSpacing(0, 1.2f);
            root.addView(hint);

            addView(root);
        }
    }

    private void handleBack() {
        if (activeDetail != null) {
            closeDetail(true);
            return;
        }
        if (currentTab != 0) {
            selectTab(0, true);
            return;
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        if (activeDetail != null) {
            closeDetail(true);
            return;
        }
        if (currentTab != 0) {
            selectTab(0, true);
            return;
        }
        super.onBackPressed();
    }

    /* ------------------------------------------------------------------ */
    /* Floating liquid-glass bottom navigation bar                         */
    /* ------------------------------------------------------------------ */

    private final class LiquidNavBar extends View {
        interface Listener { void onSelected(int index); }

        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final String[] labels = {"首页", "商店", "设置"};
        private final ArgbEvaluator colorEvaluator = new ArgbEvaluator();
        private final int touchSlop;
        private final int minVelocity;
        private final int maxVelocity;
        private Listener listener;
        private int selected = 0;
        private float indicatorPos = 0f;
        private ValueAnimator indicatorAnim;
        private boolean dragging = false;
        private float downX = 0f;
        private float lastX = 0f;
        private long lastTime = 0L;
        private float velocity = 0f;
        private VelocityTracker tracker;

        LiquidNavBar(Context ctx) {
            super(ctx);
            setWillNotDraw(false);
            setLayerType(LAYER_TYPE_HARDWARE, null);
            textPaint.setTextAlign(Paint.Align.CENTER);
            iconPaint.setAntiAlias(true);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            ViewConfiguration vc = ViewConfiguration.get(ctx);
            touchSlop = vc.getScaledTouchSlop();
            minVelocity = vc.getScaledMinimumFlingVelocity() * 8;
            maxVelocity = vc.getScaledMaximumFlingVelocity();

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(999));
            bg.setColor(Color.TRANSPARENT);
            setBackground(bg);
            setElevation(dp(12));
            setClickable(true);

            // Real backdrop blur: the window behind this bar is blurred by
            // SurfaceFlinger when the ROM has cross-window blur enabled.
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    WindowManager wm = ctx.getSystemService(WindowManager.class);
                    boolean on = wm != null && wm.isCrossWindowBlurEnabled();
                    if (on) {
                        WindowManager.LayoutParams lp = getRootView() != null
                                ? null : null;
                        setBlurBehind(true);
                    }
                } catch (Throwable ignored) { }
            }
        }

        void setListener(Listener l) { listener = l; }

        private void setBlurBehind(boolean on) {
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    // FLAG_BLUR_BEHIND on the view's window blurs content drawn
                    // behind this window. The nav bar lives inside the page
                    // window, so cross-window blur is requested on the window
                    // instead (see applyNavBlur()).
                }
            } catch (Throwable ignored) { }
        }

        void setSelected(int index) {
            selected = index;
            if (dragging) return;
            if (Math.abs(indicatorPos - index) < 0.001f) { invalidate(); return; }
            if (indicatorAnim != null) indicatorAnim.cancel();
            indicatorAnim = ValueAnimator.ofFloat(indicatorPos, index);
            indicatorAnim.setDuration(260);
            indicatorAnim.setInterpolator(new DecelerateInterpolator(1.6f));
            indicatorAnim.addUpdateListener(a -> {
                indicatorPos = (Float) a.getAnimatedValue();
                invalidate();
            });
            indicatorAnim.start();
        }

        private int indexAt(float x) {
            float pad = dp(6);
            float cellW = (getWidth() - pad * 2) / (float) labels.length;
            int idx = (int) ((x - pad) / cellW);
            if (idx < 0) idx = 0;
            if (idx >= labels.length) idx = labels.length - 1;
            return idx;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float r = h / 2f;
            float pad = dp(6);

            // Glass film: translucent gradient over the blurred backdrop.
            rect.set(0, 0, w, h);
            int top = dark ? 0xE61C1C1E : 0xE6FFFFFF;
            int bottom = dark ? 0xD9141416 : 0xD9F2F2F4;
            LinearGradient g = new LinearGradient(0, 0, 0, h,
                    new int[]{top, bottom}, null, Shader.TileMode.CLAMP);
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setShader(g);
            canvas.drawRoundRect(rect, r, r, fill);

            // Top sheen + rim highlight.
            rect.set(dp(1), dp(1), w - dp(1), h - dp(1));
            sheenPaint.setShader(new LinearGradient(0, 0, 0, h * 0.55f,
                    new int[]{dark ? 0x1FFFFFFF : 0xB3FFFFFF, 0x00FFFFFF},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, sheenPaint);

            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1, dp(1)));
            rim.setColor(dark ? 0x40FFFFFF : 0x66FFFFFF);
            rect.set(dp(1), dp(1), w - dp(1), h - dp(1));
            canvas.drawRoundRect(rect, r, r, rim);

            float cellW = (w - pad * 2) / (float) labels.length;

            // Sliding indicator pill.
            pillPaint.setColor(dark ? 0x334C9AFF : 0x293482FF);
            float left = pad + indicatorPos * cellW + dp(6);
            float right = pad + (indicatorPos + 1) * cellW - dp(6);
            rect.set(left, dp(8), right, h - dp(8));
            canvas.drawRoundRect(rect, r, r, pillPaint);

            int idleColor = dark ? 0xFFEDEDED : 0xFF1A1A1A;
            for (int i = 0; i < labels.length; i++) {
                float cx = pad + cellW * (i + 0.5f);
                float closeness = 1f - Math.min(1f, Math.abs(indicatorPos - i));
                int color = (Integer) colorEvaluator.evaluate(closeness, idleColor, accent);
                iconPaint.setColor(color);
                textPaint.setColor(color);
                textPaint.setTextSize(sp(12));
                textPaint.setTypeface(i == selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);

                float iconY = h * 0.40f;
                drawIcon(canvas, i, cx, iconY, i == selected, color);
                canvas.drawText(labels[i], cx, h * 0.76f, textPaint);
            }
        }

        private void drawIcon(Canvas canvas, int index, float cx, float cy, boolean selected, int color) {
            float s = dp(10);
            if (index == 0) {
                Path p = new Path();
                p.moveTo(cx - s, cy - s * 0.05f);
                p.lineTo(cx, cy - s * 0.90f);
                p.lineTo(cx + s, cy - s * 0.05f);
                p.close();
                iconPaint.setStyle(Paint.Style.FILL);
                canvas.drawPath(p, iconPaint);
                rect.set(cx - s * 0.72f, cy - s * 0.02f, cx + s * 0.72f, cy + s * 0.82f);
                canvas.drawRoundRect(rect, dp(2), dp(2), iconPaint);
            } else if (index == 1) {
                iconPaint.setStyle(Paint.Style.FILL);
                rect.set(cx - s * 0.82f, cy - s * 0.42f, cx + s * 0.82f, cy + s * 0.88f);
                canvas.drawRoundRect(rect, dp(4), dp(4), iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(dp(2));
                rect.set(cx - s * 0.42f, cy - s * 1.02f, cx + s * 0.42f, cy - s * 0.30f);
                canvas.drawArc(rect, 180, 180, false, iconPaint);
            } else {
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(dp(3));
                canvas.drawCircle(cx, cy, s * 0.62f, iconPaint);
                for (int t = 0; t < 8; t++) {
                    double a = Math.PI / 4 * t;
                    canvas.drawLine(
                            cx + (float) Math.cos(a) * s * 0.86f,
                            cy + (float) Math.sin(a) * s * 0.86f,
                            cx + (float) Math.cos(a) * s * 1.10f,
                            cy + (float) Math.sin(a) * s * 1.10f,
                            iconPaint);
                }
                iconPaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, s * 0.22f, iconPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float pad = dp(6);
            float cellW = (getWidth() - pad * 2) / (float) labels.length;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = event.getX();
                    lastTime = System.currentTimeMillis();
                    velocity = 0f;
                    dragging = false;
                    if (indicatorAnim != null) indicatorAnim.cancel();
                    if (tracker == null) tracker = VelocityTracker.obtain();
                    tracker.clear();
                    tracker.addMovement(event);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float x = event.getX();
                    long now = System.currentTimeMillis();
                    float dt = Math.max(1, now - lastTime);
                    velocity = (x - lastX) / dt * 1000f;
                    lastX = x;
                    lastTime = now;
                    if (Math.abs(x - downX) > touchSlop) dragging = true;
                    if (dragging) {
                        float minX = pad + dp(24);
                        float maxX = getWidth() - pad - dp(24);
                        float clamped = Math.max(minX, Math.min(maxX, x));
                        float pos = (clamped - pad) / cellW - 0.5f;
                        indicatorPos = Math.max(0f, Math.min(labels.length - 1, pos));
                        invalidate();
                    }
                    if (tracker != null) tracker.addMovement(event);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (tracker != null) {
                        tracker.addMovement(event);
                        tracker.computeCurrentVelocity(1000, maxVelocity);
                        float vx = tracker.getXVelocity();
                        if (Math.abs(vx) > Math.abs(velocity)) velocity = vx;
                        tracker.recycle();
                        tracker = null;
                    }
                    if (!dragging) {
                        int idx = indexAt(event.getX());
                        snapTo(idx, true);
                    } else {
                        int target = Math.round(indicatorPos);
                        if (Math.abs(velocity) > minVelocity) {
                            target = velocity > 0
                                    ? Math.min(labels.length - 1, (int) Math.ceil(indicatorPos))
                                    : Math.max(0, (int) Math.floor(indicatorPos));
                        }
                        snapTo(target, true);
                    }
                    dragging = false;
                    performClick();
                    return true;
                }
            }
            return super.onTouchEvent(event);
        }

        private void snapTo(int index, boolean notify) {
            if (indicatorAnim != null) indicatorAnim.cancel();
            indicatorAnim = ValueAnimator.ofFloat(indicatorPos, index);
            indicatorAnim.setDuration(200);
            indicatorAnim.setInterpolator(new DecelerateInterpolator(1.6f));
            indicatorAnim.addUpdateListener(a -> {
                indicatorPos = (Float) a.getAnimatedValue();
                invalidate();
            });
            indicatorAnim.start();
            selected = index;
            if (notify && listener != null) listener.onSelected(index);
            invalidate();
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private float sp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                    getResources().getDisplayMetrics());
        }
    }
}
