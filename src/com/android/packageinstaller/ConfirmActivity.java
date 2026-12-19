package com.android.packageinstaller;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Handles the framework's CONFIRM_INSTALL / CONFIRM_PERMISSIONS /
 * CONFIRM_PRE_APPROVAL intents.
 *
 * <p>These intents are sent for sessions created by OTHER apps through the
 * normal PackageInstaller API. They are the real user-confirmation step, so
 * this activity must show what is being installed and only approve after the
 * user taps the positive button. Auto-approving here would let any app using
 * the standard installer flow install packages without asking the user.
 */
public class ConfirmActivity extends GlassActivity {

    private static final String ACTION_CONFIRM_INSTALL =
            "android.content.pm.action.CONFIRM_INSTALL";
    private static final String ACTION_CONFIRM_PERMISSIONS =
            "android.content.pm.action.CONFIRM_PERMISSIONS";
    private static final String ACTION_CONFIRM_PRE_APPROVAL =
            "android.content.pm.action.CONFIRM_PRE_APPROVAL";

    private final AtomicBoolean decided = new AtomicBoolean(false);
    private int sessionId = -1;
    private String action;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent intent = getIntent();
            action = intent == null ? null : intent.getAction();
            sessionId = intent == null ? -1
                    : intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            Log.i(TAG, "confirm action=" + action + " session=" + sessionId);

            if (content == null) {
                Log.e(TAG, "content was null, rejecting confirmation");
                approve(false);
                finish();
                return;
            }
            if (!ACTION_CONFIRM_INSTALL.equals(action)
                    && !ACTION_CONFIRM_PERMISSIONS.equals(action)
                    && !ACTION_CONFIRM_PRE_APPROVAL.equals(action)) {
                Log.w(TAG, "unexpected confirm action: " + action);
                approve(false);
                finish();
                return;
            }
            PackageInstaller.SessionInfo info = null;
            if (sessionId >= 0) {
                try {
                    info = getPackageManager().getPackageInstaller()
                            .getSessionInfo(sessionId);
                } catch (Throwable t) {
                    Log.w(TAG, "getSessionInfo failed", t);
                }
            }
            if (info == null) {
                showExpired();
                return;
            }
            if (TrustedStore.isTrusted(this, info)) {
                Log.i(TAG, "trusted installer " + info.getInstallerPackageName()
                        + ", approving session " + sessionId);
                approve(true);
                finish();
                return;
            }
            showConfirmation(info);
        } catch (Throwable t) {
            Log.e(TAG, "confirm ui failed", t);
            approve(false);
            finish();
        }
    }

    private void showExpired() {
        content.addView(title("安装请求已失效"));
        content.addView(subtitle("会话不存在或已被处理"));
        setFooter(pillRow(primaryPill("关闭", this::finish), null));
        approve(false);
    }

    private void showConfirmation(PackageInstaller.SessionInfo info) {
        boolean preapproval = ACTION_CONFIRM_PRE_APPROVAL.equals(action);
        boolean permissions = ACTION_CONFIRM_PERMISSIONS.equals(action);
        String titleText = preapproval ? "确认预批准安装"
                : (permissions ? "确认安装权限" : "安装此应用？");
        String positiveText = preapproval || permissions ? "允许" : "安装";

        content.addView(title(titleText));
        content.addView(subtitle("系统要求你确认后才可继续"));

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER);
        head.setPadding(0, dp(16), 0, dp(6));

        ImageView iconView = new ImageView(this);
        Bitmap icon = null;
        try {
            icon = info.getAppIcon();
        } catch (Throwable t) {
            Log.w(TAG, "getAppIcon failed", t);
        }
        if (icon != null) iconView.setImageBitmap(icon);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        iconLp.rightMargin = dp(14);
        head.addView(iconView, iconLp);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        TextView nameView = new TextView(this);
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameView.setTextColor(textPrimary());
        String pkg = info.getAppPackageName();
        CharSequence label = info.getAppLabel();
        if (TextUtils.isEmpty(label)) {
            label = TextUtils.isEmpty(pkg) ? "未知应用" : pkg;
        }
        nameView.setText(label);
        meta.addView(nameView);
        if (!TextUtils.isEmpty(pkg)) {
            TextView pkgView = new TextView(this);
            pkgView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            pkgView.setTextColor(textSecondary());
            pkgView.setText(pkg);
            meta.addView(pkgView);
        }
        head.addView(meta);
        content.addView(head);

        LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(0, dp(12), 0, 0);
        content.addView(detail);

        long size = 0;
        try {
            size = info.getSize();
        } catch (Throwable ignored) { }
        if (size > 0) addDetail(detail, "大小", human(size));
        String installer = null;
        try {
            installer = info.getInstallerPackageName();
        } catch (Throwable ignored) { }
        if (!TextUtils.isEmpty(installer)) {
            addDetail(detail, "安装来源",
                    labelOf(installer) + " (" + installer + ")");
        }
        try {
            if (info.isMultiPackage()) addDetail(detail, "类型", "多 APK 会话");
            else if (info.isStaged()) addDetail(detail, "类型", "暂存安装");
        } catch (Throwable ignored) { }

        TextView cancelBtn = secondaryPill("取消", () -> {
            approve(false);
            finish();
        });
        TextView installBtn = primaryPill(positiveText, () -> {
            approve(true);
            finish();
        });
        fitSheet();
        setFooter(pillRow(cancelBtn, installBtn));
        cancelBtn.requestFocus();
    }

    private void addDetail(LinearLayout parent, String key, String value) {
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
        v.setTextColor(textPrimary());
        v.setTextIsSelectable(true);
        line.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(line);
    }

    private CharSequence labelOf(String packageName) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(packageName, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            return TextUtils.isEmpty(label) ? packageName : label;
        } catch (Throwable t) {
            return packageName;
        }
    }

    private static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void approve(boolean accepted) {
        if (!decided.compareAndSet(false, true)) return;
        if (sessionId < 0) return;
        boolean ok = SessionApprover.approve(getApplicationContext(), sessionId, accepted);
        Log.i(TAG, "confirm session=" + sessionId
                + " accepted=" + accepted + " ok=" + ok);
    }

    @Override
    public void onBackPressed() {
        approve(false);
        finish();
    }

    @Override
    protected void onDestroy() {
        approve(false);
        super.onDestroy();
    }
}
