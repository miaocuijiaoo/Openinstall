package com.android.packageinstaller;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Launcher entry point: a plain settings screen that controls which extra
 * details the installer sheets show. Every row writes straight to
 * SharedPreferences, so the dialogs pick the change up on their next launch.
 */
public class SettingsActivity extends Activity {

    private boolean dark;
    private int fg;
    private int sub;
    private int accent;
    private int cardBg;
    private TextView storageStatus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dark = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int bg = dark ? 0xFF0F0F12 : 0xFFF2F2F7;
        cardBg = dark ? 0xFF1C1C1F : 0xFFFFFFFF;
        fg = dark ? Color.WHITE : 0xFF1C1C1E;
        sub = dark ? 0x99FFFFFF : 0x99000000;
        accent = dark ? 0xFF0A84FF : 0xFF007AFF;

        try {
            getWindow().setStatusBarColor(bg);
            getWindow().setNavigationBarColor(bg);
        } catch (Throwable ignored) { }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(40), pad, dp(32));

        TextView title = new TextView(this);
        title.setText("Openinstall");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTextColor(fg);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("系统应用安装器 · 操作与显示设置");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setTextColor(sub);
        subtitle.setPadding(0, dp(4), 0, dp(24));
        root.addView(subtitle);

        section(root, "安装确认框");
        toggle(root, "旧版本对比", "显示已安装版本 → 新版本，以及升级 / 降级 / 相同版本",
                Settings.SHOW_VERSION_COMPARE, true);
        toggle(root, "签名校验", "对比新旧安装包的签名证书",
                Settings.SHOW_SIGNATURE, true);
        toggle(root, "版本号", "显示待安装 APK 的 versionCode",
                Settings.SHOW_VERSION_CODE, true);
        toggle(root, "minSDK / 目标 SDK", "显示 APK 的 minSDK 与 targetSDK",
                Settings.SHOW_SDK, true);
        toggle(root, "分卷与缺件检测", "识别 split APK，缺件时禁用安装",
                Settings.SHOW_SPLIT, true);
        toggle(root, "加固状态", "检测 APK 是否加固（壳）",
                Settings.SHOW_HARDENING, true);
        toggle(root, "新增权限", "列出相对已安装版本新增的权限",
                Settings.SHOW_NEW_PERMS, true);
        toggle(root, "允许降级 / 同版本开关", "显示「允许降级/同版本覆盖」开关",
                Settings.SHOW_DOWNGRADE_TOGGLE, true);
        toggle(root, "安装后删除安装包开关", "显示「安装后删除安装包」开关",
                Settings.SHOW_DELETE_TOGGLE, true);

        section(root, "进度与结果");
        toggle(root, "波浪进度动画", "不确定进度时显示波浪动画",
                Settings.SHOW_WAVE, true);
        toggle(root, "结果显示应用信息", "成功时显示应用图标、名称、包名，按钮上下排列",
                Settings.SHOW_RESULT_APPINFO, true);
        toggle(root, "复制错误按钮", "失败时提供「复制错误」按钮",
                Settings.SHOW_COPY_ERROR, true);

        section(root, "卸载确认框");
        toggle(root, "数据大小与保留数据", "显示应用数据大小和「保留数据」开关",
                Settings.SHOW_UNINSTALL_DETAILS, true);

        section(root, "删除安装包");
        addStorageAccessRow(root);

        Button reset = new Button(this);
        reset.setText("恢复默认");
        reset.setAllCaps(false);
        reset.setTextColor(accent);
        reset.setBackgroundColor(Color.TRANSPARENT);
        reset.setPadding(0, dp(8), 0, dp(8));
        reset.setOnClickListener(v -> {
            Settings.reset(this);
            recreate();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        root.addView(reset, rlp);

        TextView footer = new TextView(this);
        footer.setText("Openinstall " + versionName() + " (" + versionCode() + ")\n" + getPackageName());
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.setTextColor(sub);
        footer.setPadding(0, dp(24), 0, 0);
        footer.setLineSpacing(0, 1.2f);
        root.addView(footer);

        scroll.addView(root);
        setContentView(scroll);
    }

    private void section(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(accent);
        t.setPadding(dp(4), dp(18), 0, dp(8));
        parent.addView(t);
    }

    private void toggle(LinearLayout parent, String title, String desc,
                        String key, boolean def) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(rounded(cardBg, 14));
        box.setPadding(dp(16), dp(12), dp(12), dp(12));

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

        Switch sw = new Switch(this);
        sw.setChecked(Settings.get(this, key, def));
        sw.setShowText(false);
        try {
            sw.setThumbTintList(new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{accent, dark ? 0xFF9A9AA0 : 0xFFB0B0B6}));
            sw.setTrackTintList(new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{dark ? 0x800A84FF : 0x80007AFF, dark ? 0x33FFFFFF : 0x33000000}));
        } catch (Throwable ignored) { }
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> Settings.set(this, key, isChecked));
        box.addView(sw);
        box.setOnClickListener(v -> sw.toggle());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        parent.addView(box, lp);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStorageStatus();
    }

    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                if (android.os.Environment.isExternalStorageManager()) return true;
            } catch (Throwable ignored) { }
        }
        try {
            // On privileged system apps the manifest permission can be granted
            // without the appop being flipped to ALLOWED.
            return getPackageManager().checkPermission(
                    android.Manifest.permission.MANAGE_EXTERNAL_STORAGE, getPackageName())
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void updateStorageStatus() {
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
        box.setBackground(rounded(cardBg, 14));
        box.setPadding(dp(16), dp(12), dp(12), dp(12));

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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        parent.addView(box, lp);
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

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radiusDp * getResources().getDisplayMetrics().density);
        g.setColor(color);
        return g;
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v);
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    @SuppressWarnings("deprecation")
    private long versionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }
}
