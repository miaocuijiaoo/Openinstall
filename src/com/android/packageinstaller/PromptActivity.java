package com.android.packageinstaller;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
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
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Liquid-glass confirm sheet: icon, identity, 取消 / 安装. Default action is 取消. */
public class PromptActivity extends GlassActivity {


    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicBoolean decided = new AtomicBoolean(false);
    private final List<File> staged = new ArrayList<>();

    private TextView installButton;
    private ImageView iconView;
    private String label = "";
    private boolean launched;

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
                content = new android.widget.LinearLayout(this);
                content.setOrientation(android.widget.LinearLayout.VERTICAL);
                int pad = dp(24);
                content.setPadding(pad, pad, pad, pad);
                content.setBackgroundColor(0xF2FFFFFF);
                setContentView(content);
            }
            final List<Uri> uris = collect(getIntent());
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
                    List<File> files = Staging.stage(this, uris);
                    List<PackageInfo> infos = new ArrayList<>();
                    for (File f : files) infos.add(parse(f));
                    main.post(() -> bind(files, infos));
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
        content.addView(pillRow(cancelBtn, installButton));
    }

    private TextView nameView;
    private TextView pkgView;
    private LinearLayout detailView;

    private void bind(List<File> files, List<PackageInfo> infos) {
        if (decided.get()) return;
        staged.clear();
        staged.addAll(files);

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
            addLine("版本", TextUtils.isEmpty(info.versionName)
                    ? String.valueOf(info.versionCode)
                    : info.versionName + " (" + info.versionCode + ")");
        } else {
            nameView.setText(files.isEmpty() ? "未知" : files.get(0).getName());
        }
        addLine("大小", human(bytes));
        if (files.size() > 1) addLine("分卷", files.size() + " 个 APK");
        if (info != null && getPackageName().equals(info.packageName)) {
            addLine("注意", "正在覆盖安装安装器自身");
        }

        installButton.setEnabled(true);
        installButton.setAlpha(1f);
    }

    private void addLine(String key, String value) {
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
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        detailView.addView(line);
    }

    private void onInstall() {
        if (!decided.compareAndSet(false, true)) return;
        try {
            ArrayList<String> paths = new ArrayList<>();
            for (File f : staged) paths.add(f.getAbsolutePath());
            Intent next = new Intent(this, ProgressActivity.class)
                    .putStringArrayListExtra(ProgressActivity.EXTRA_FILES, paths)
                    .putExtra(ProgressActivity.EXTRA_LABEL, label);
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
            PackageInfo info = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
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