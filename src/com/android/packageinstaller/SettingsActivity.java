package com.android.packageinstaller;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Settings screen for Openinstall, restyled after KernelSU Manager's Miuix
 * (HyperOS) mode: large top headline, grouped rounded cards with thin inset
 * dividers, big rows, and pill switches.
 */
public class SettingsActivity extends Activity {

    boolean dark;
    int fg;
    int sub;
    int accent;
    int cardBg;
    int dividerColor;
    int bgColor;
    Runnable openTrustedStorePage;
    private TextView storageStatus;
    private TextView trustedStoreSummary;

    void initPalette() {
        dark = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        bgColor = dark ? 0xFF000000 : 0xFFF7F7F7;
        cardBg = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
        fg = dark ? 0xFFEDEDED : 0xFF151515;
        sub = dark ? 0xFF98989F : 0xFF86868B;
        accent = dark ? 0xFF4C9AFF : 0xFF3482FF;
        dividerColor = dark ? 0xFF2C2C2E : 0xFFEEEFF0;
    }

    void applySystemBars() {
        try {
            getWindow().setStatusBarColor(bgColor);
            getWindow().setNavigationBarColor(bgColor);
            if (!dark) {
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Throwable ignored) { }
    }

    protected boolean hostsOwnContent() { return false; }

    /** Height of the status bar / cutout area in pixels, so page content can
     *  start below the system bar instead of hugging the clock. */
    int statusBarInset() {
        try {
            android.view.WindowMetrics wm = getWindowManager().getCurrentWindowMetrics();
            android.view.WindowInsets insets = wm.getWindowInsets();
            android.graphics.Insets bars = insets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.displayCutout());
            return bars.top;
        } catch (Throwable t) {
            int res = getResources().getIdentifier("status_bar_height", "dimen", "android");
            return res > 0 ? getResources().getDimensionPixelSize(res) : dp(28);
        }
    }

    /** Top padding for a scroll page: status bar inset + comfortable breathing room. */
    int pageTopPadding() {
        return statusBarInset() + dp(18);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        initPalette();
        applySystemBars();
        if (!hostsOwnContent()) setContentView(buildSettingsPage());
    }

    View buildSettingsPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bgColor);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int side = dp(16);
        root.setPadding(side, pageTopPadding(), side, dp(120));

        // Large page headline, like Miuix's top app bar title.
        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(fg);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("安装确认框与操作偏好");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitle.setTextColor(sub);
        subtitle.setPadding(0, dp(4), 0, dp(8));
        root.addView(subtitle);

        groupHeader(root, "安装确认框");
        LinearLayout g1 = group(root);
        toggle(g1, "旧版本对比", "显示已安装版本 → 新版本，以及升级 / 降级 / 相同版本",
                Settings.SHOW_VERSION_COMPARE, true);
        toggle(g1, "签名校验", "对比新旧安装包的签名证书",
                Settings.SHOW_SIGNATURE, true);
        toggle(g1, "版本号", "显示待安装 APK 的 versionCode",
                Settings.SHOW_VERSION_CODE, true);
        toggle(g1, "minSDK / 目标 SDK", "显示 APK 的 minSDK 与 targetSDK",
                Settings.SHOW_SDK, true);
        toggle(g1, "分卷与缺件检测", "识别 split APK，缺件时禁用安装",
                Settings.SHOW_SPLIT, true);
        toggle(g1, "加固状态", "检测 APK 是否加固（壳）",
                Settings.SHOW_HARDENING, true);
        toggle(g1, "新增权限", "列出相对已安装版本新增的权限",
                Settings.SHOW_NEW_PERMS, true);
        toggle(g1, "允许降级 / 同版本开关", "显示「允许降级/同版本覆盖」开关",
                Settings.SHOW_DOWNGRADE_TOGGLE, true);
        toggle(g1, "安装后删除安装包开关", "显示「安装后删除安装包」开关",
                Settings.SHOW_DELETE_TOGGLE, true);

        groupHeader(root, "静默安装授权");
        LinearLayout g2 = group(root);
        addTrustedStoreRow(g2);

        groupHeader(root, "进度与结果");
        LinearLayout g3 = group(root);
        toggle(g3, "波浪进度动画", "不确定进度时显示波浪动画",
                Settings.SHOW_WAVE, true);
        toggle(g3, "结果显示应用信息", "成功时显示应用图标、名称、包名，按钮上下排列",
                Settings.SHOW_RESULT_APPINFO, true);
        toggle(g3, "复制错误按钮", "失败时提供「复制错误」按钮",
                Settings.SHOW_COPY_ERROR, true);

        groupHeader(root, "卸载确认框");
        LinearLayout g4 = group(root);
        toggle(g4, "数据大小与保留数据", "显示应用数据大小和「保留数据」开关",
                Settings.SHOW_UNINSTALL_DETAILS, true);

        groupHeader(root, "删除安装包");
        LinearLayout g5 = group(root);
        addStorageAccessRow(g5);

        groupHeader(root, "更新");
        LinearLayout g6 = group(root);
        addCheckUpdateRow(g6);

        // Reset row as its own tappable card.
        TextView reset = new TextView(this);
        reset.setText("恢复默认");
        reset.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        reset.setTextColor(accent);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(dp(16), dp(14), dp(16), dp(14));
        reset.setBackground(rounded(cardBg, 20));
        reset.setClickable(true);
        reset.setOnClickListener(v -> {
            Settings.reset(this);
            recreate();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        root.addView(reset, rlp);

        TextView footer = new TextView(this);
        footer.setText("Openinstall " + versionName() + " (" + versionCode() + ")\n" + getPackageName());
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.setTextColor(sub);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(24), 0, 0);
        footer.setLineSpacing(0, 1.2f);
        root.addView(footer);

        scroll.addView(root);
        return scroll;
    }


    /** Small gray section label above a group card. */
    void groupHeader(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(sub);
        t.setPadding(dp(8), dp(20), 0, dp(8));
        parent.addView(t);
    }

    /** Rounded group card with vertical children. */
    LinearLayout group(LinearLayout parent) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(rounded(cardBg, 20));
        g.setClipChildren(true);
        g.setClipToPadding(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(g, lp);
        return g;
    }

    /** Thin inset divider between rows of one group. */
    private void addDivider(LinearLayout group, int leftInset) {
        if (group.getChildCount() == 0) return;
        View d = new View(this);
        d.setBackgroundColor(dividerColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = leftInset;
        group.addView(d, lp);
    }

    void toggle(LinearLayout parent, String title, String desc,
                        String key, boolean def) {
        addDivider(parent, dp(16));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(fg);
        texts.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        d.setTextColor(sub);
        d.setPadding(0, dp(2), 0, 0);
        d.setLineSpacing(0, 1.15f);
        texts.addView(d);
        box.addView(texts);

        MiuixSwitch sw = new MiuixSwitch(this, accent, dark);
        sw.setChecked(Settings.get(this, key, def));
        sw.setOnCheckedChangeListener((buttonView, isChecked) ->
                Settings.set(this, key, isChecked));
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(52), dp(32));
        box.addView(sw, swLp);
        box.setOnClickListener(v -> sw.toggle());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(box, lp);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStorageStatus();
        updateTrustedStoreSummary();
    }

    boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                if (android.os.Environment.isExternalStorageManager()) return true;
            } catch (Throwable ignored) { }
        }
        try {
            return getPackageManager().checkPermission(
                    android.Manifest.permission.MANAGE_EXTERNAL_STORAGE, getPackageName())
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    void updateStorageStatus() {
        if (storageStatus == null) return;
        boolean ok = hasAllFilesAccess();
        storageStatus.setText(ok ? "已授予" : "去授予");
        storageStatus.setTextColor(ok ? accent : (dark ? 0xFFFF9F0A : 0xFFFF9500));
        storageStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        storageStatus.setPadding(dp(12), 0, 0, 0);
    }

    private void addStorageAccessRow(LinearLayout parent) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = new TextView(this);
        t.setText("所有文件访问权限");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(fg);
        texts.addView(t);
        TextView d = new TextView(this);
        d.setText("删除下载目录中的原始 APK 需要此权限；未授予时尝试 root 删除");
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        d.setTextColor(sub);
        d.setPadding(0, dp(2), 0, 0);
        d.setLineSpacing(0, 1.15f);
        texts.addView(d);
        box.addView(texts);

        storageStatus = new TextView(this);
        box.addView(storageStatus);
        updateStorageStatus();
        box.setOnClickListener(v -> openAllFilesSettings());
        parent.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addTrustedStoreRow(LinearLayout parent) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView t = new TextView(this);
        t.setText("受信任的应用商店");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(fg);
        box.addView(t);

        trustedStoreSummary = new TextView(this);
        trustedStoreSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        trustedStoreSummary.setPadding(0, dp(4), 0, 0);
        box.addView(trustedStoreSummary);

        TextView d = new TextView(this);
        d.setText("从已安装应用列表中选择应用商店。它走标准安装时会由 Openinstall 直接批准，不弹确认；其他应用仍然弹确认。");
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        d.setTextColor(sub);
        d.setPadding(0, dp(4), 0, 0);
        d.setLineSpacing(0, 1.15f);
        box.addView(d);
        updateTrustedStoreSummary();

        box.setOnClickListener(v -> {
            if (openTrustedStorePage != null) openTrustedStorePage.run();
            else showTrustedStorePicker();
        });
        parent.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    void updateTrustedStoreSummary() {
        if (trustedStoreSummary == null) return;
        List<String> pkgs = TrustedStore.trustedPackages(this);
        if (pkgs.isEmpty()) {
            trustedStoreSummary.setText("当前：未选择");
            trustedStoreSummary.setTextColor(sub);
            return;
        }
        StringBuilder names = new StringBuilder();
        PackageManager pm = getPackageManager();
        for (String pkg : pkgs) {
            if (names.length() > 0) names.append("、");
            String label = pkg;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                CharSequence cs = pm.getApplicationLabel(ai);
                if (!TextUtils.isEmpty(cs)) label = cs.toString();
            } catch (Throwable ignored) { }
            names.append(label);
        }
        trustedStoreSummary.setText("已信任 " + pkgs.size() + " 个：" + names);
        trustedStoreSummary.setTextColor(accent);
    }

    private static final class AppEntry {
        final String label;
        final String pkg;
        final Drawable icon;
        AppEntry(String label, String pkg, Drawable icon) {
            this.label = label;
            this.pkg = pkg;
            this.icon = icon;
        }
    }

    private void showTrustedStorePicker() {
        try {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            ArrayList<AppEntry> entries = new ArrayList<>();
            for (ApplicationInfo ai : installed) {
                if (ai == null || getPackageName().equals(ai.packageName)) continue;
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                CharSequence cs = null;
                try { cs = pm.getApplicationLabel(ai); } catch (Throwable ignored) { }
                Drawable icon = null;
                try { icon = pm.getApplicationIcon(ai); } catch (Throwable ignored) { }
                String label = TextUtils.isEmpty(cs) ? ai.packageName : cs.toString();
                entries.add(new AppEntry(label, ai.packageName, icon));
            }
            Collections.sort(entries, (a, b) -> a.label.compareToIgnoreCase(b.label));
            if (entries.isEmpty()) {
                Toast.makeText(this, "没有可选择的用户应用", Toast.LENGTH_SHORT).show();
                return;
            }

            ArrayAdapter<AppEntry> adapter = new ArrayAdapter<AppEntry>(this, 0, entries) {
                @Override
                public View getView(int position, View convertView, ViewGroup parent) {
                    AppEntry e = getItem(position);
                    LinearLayout row = new LinearLayout(SettingsActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(16), dp(10), dp(16), dp(10));

                    ImageView iconView = new ImageView(SettingsActivity.this);
                    int iconSize = dp(40);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(iconSize, iconSize);
                    ilp.rightMargin = dp(14);
                    row.addView(iconView, ilp);
                    if (e != null) {
                        if (e.icon != null) iconView.setImageDrawable(e.icon);
                        LinearLayout texts = new LinearLayout(SettingsActivity.this);
                        texts.setOrientation(LinearLayout.VERTICAL);
                        texts.setLayoutParams(new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        TextView title = new TextView(SettingsActivity.this);
                        title.setText(e.label);
                        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                        title.setTextColor(fg);
                        texts.addView(title);
                        TextView pkg = new TextView(SettingsActivity.this);
                        pkg.setText(e.pkg);
                        pkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                        pkg.setTextColor(sub);
                        pkg.setSingleLine(true);
                        pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                        texts.addView(pkg);
                        row.addView(texts);
                    }
                    return row;
                }
            };

            Context dialogContext = new ContextThemeWrapper(this,
                    dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                         : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
            new AlertDialog.Builder(dialogContext)
                    .setTitle("选择要信任的应用商店")
                    .setAdapter(adapter, (dialog, which) -> saveTrustedStore(entries.get(which)))
                    .setNegativeButton("取消", null)
                    .setNeutralButton("清除信任", (dialog, which) -> clearTrustedStore())
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, "读取应用列表失败: " + t, Toast.LENGTH_SHORT).show();
        }
    }

    private void saveTrustedStore(AppEntry e) {
        String cert = TrustedStore.signerFingerprint(this, e.pkg);
        if (TextUtils.isEmpty(cert)) {
            Toast.makeText(this, "无法读取该应用的签名，未保存", Toast.LENGTH_SHORT).show();
            return;
        }
        TrustedStore.setTrusted(this, e.pkg, cert);
        updateTrustedStoreSummary();
        Toast.makeText(this, "已信任：" + e.label, Toast.LENGTH_SHORT).show();
    }

    void clearTrustedStore() {
        TrustedStore.clearAll(this);
        updateTrustedStoreSummary();
    }

    private void addCheckUpdateRow(LinearLayout parent) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = new TextView(this);
        t.setText("检查更新");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(fg);
        texts.addView(t);
        TextView d = new TextView(this);
        d.setText("从 GitHub 检查最新版本");
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        d.setTextColor(sub);
        d.setPadding(0, dp(2), 0, 0);
        texts.addView(d);
        box.addView(texts);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        arrow.setTextColor(sub);
        box.addView(arrow);
        box.setClickable(true);
        box.setOnClickListener(v -> checkForUpdatesFromSettings());
        parent.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void checkForUpdatesFromSettings() {
        Toast.makeText(this, "正在检查更新…", Toast.LENGTH_SHORT).show();
        final String current = versionName();
        new Thread(() -> {
            String[] latest = MainActivity.fetchLatestRelease();
            final String fTag = latest == null ? null : latest[0];
            final String fUrl = latest == null ? "" : latest[1];
            final boolean fFailed = latest == null;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (fFailed || fTag == null) {
                    Toast.makeText(this, "检查更新失败，请检查网络", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (compareVersion(fTag, current) > 0) {
                    new AlertDialog.Builder(this)
                            .setTitle("发现新版本 " + fTag)
                            .setMessage("当前版本：" + current)
                            .setPositiveButton("前往下载", (dlg, w) -> {
                                try {
                                    startActivity(new Intent(Intent.ACTION_VIEW,
                                            android.net.Uri.parse(fUrl.isEmpty()
                                                    ? "https://github.com/miaocuijiaoo/Openinstall/releases"
                                                    : fUrl)));
                                } catch (Throwable ignored) { }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                } else {
                    Toast.makeText(this, "已是最新版本（" + current + "）",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }, "update-check-settings").start();
    }

    private static int compareVersion(String a, String b) {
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

    private void openAllFilesSettings() {
        try {
            Intent i;
            if (Build.VERSION.SDK_INT >= 30) {
                i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
            } else {
                i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName()));
            }
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable ignored) { }
        }
    }

    GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radiusDp * getResources().getDisplayMetrics().density);
        g.setColor(color);
        return g;
    }

    int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v);
    }

    String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    @SuppressWarnings("deprecation")
    long versionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * HyperOS / Miuix style pill switch: filled colored track when on, gray
     * track when off, white thumb that slides across.
     */
    private static final class MiuixSwitch extends View {
        interface Listener { void onCheckedChanged(View v, boolean isChecked); }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private final int onColor;
        private final int offColor;
        private final int thumbColor;
        private final ArgbEvaluator evaluator = new ArgbEvaluator();
        private boolean checked;
        private float pos;
        private ValueAnimator anim;
        private Listener listener;

        MiuixSwitch(Context ctx, int accent, boolean dark) {
            super(ctx);
            density = ctx.getResources().getDisplayMetrics().density;
            onColor = accent;
            offColor = dark ? 0xFF3A3A3C : 0xFFE5E5EA;
            thumbColor = dark ? 0xFFEDEDED : 0xFFFFFFFF;
            setClickable(true);
            setFocusable(true);
            setOnClickListener(v -> toggle());
        }

        void setOnCheckedChangeListener(Listener l) { listener = l; }

        void setChecked(boolean value) {
            checked = value;
            pos = value ? 1f : 0f;
            invalidate();
        }

        void toggle() {
            setCheckedAnimated(!checked);
            if (listener != null) listener.onCheckedChanged(this, checked);
        }

        private void setCheckedAnimated(boolean value) {
            checked = value;
            float target = value ? 1f : 0f;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(pos, target);
            anim.setDuration(180);
            anim.addUpdateListener(a -> {
                pos = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(resolveSize((int) (52 * density), widthSpec),
                    resolveSize((int) (32 * density), heightSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float r = h / 2f;
            int track = (Integer) evaluator.evaluate(pos, offColor, onColor);
            paint.setColor(track);
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            float thumbR = (h - 6 * density) / 2f;
            float margin = 3 * density;
            float cx = margin + thumbR + (w - 2 * (margin + thumbR)) * pos;
            float cy = h / 2f;
            paint.setColor(thumbColor);
            canvas.drawCircle(cx, cy, thumbR, paint);
        }
    }
}
