package com.android.packageinstaller;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Base for the floating sheets.
 *
 * One rule above all: the dialog must always appear. Every step that could fail
 * is guarded, and a failure degrades to a plain card rather than calling
 * finish(). The previous version swallowed a glass failure by finishing, which
 * meant clicking an APK did nothing at all.
 */
abstract class GlassActivity extends Activity {

    static final String TAG = "YGInstaller";

    LinearLayout content;
    private GlassSheet sheet;
    private FrameLayout root;
    private boolean blurEnabled = true;
    private java.util.function.Consumer<Boolean> blurListener;
    private android.view.WindowManager windowManager;
    /**
     * Requests both blur channels. ROMs gate them separately, so a sheet can end
     * up with no blur at all if only one is asked for:
     *   background blur  blurs what is inside this window's bounds
     *   blur behind      blurs the whole screen behind the window
     */
    private void applyWindowBlur(Window w) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
            Log.i(TAG, "API " + android.os.Build.VERSION.SDK_INT + " < 31, no window blur");
            return;
        }
        try {
            windowManager = getSystemService(android.view.WindowManager.class);
            boolean on = windowManager != null && windowManager.isCrossWindowBlurEnabled();
            blurEnabled = on;
            Log.i(TAG, "cross window blur enabled=" + on);

            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.flags |= android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            // Android docs recommend keeping blur radii at or below 150 px.
            // dp(60) on a high-density tablet can exceed that and lose the blur.
            lp.setBlurBehindRadius(Math.min(dp(40), 150));
            w.setAttributes(lp);

            // Set background blur unconditionally; unsupported devices ignore it.
            // Calling it behind isCrossWindowBlurEnabled() made tablets that
            // report false before attach fall back to a clear, unblurred card.
            try {
                w.setBackgroundBlurRadius(Math.min(dp(60), 150));
            } catch (Throwable t) {
                Log.w(TAG, "setBackgroundBlurRadius failed", t);
            }
            try {
                w.setDimAmount(on ? 0.15f : 0.30f);
            } catch (Throwable ignored) { }

            if (windowManager != null) {
                blurListener = enabled -> {
                    blurEnabled = enabled;
                    Log.i(TAG, "cross window blur changed=" + enabled);
                    try {
                        if (sheet != null) sheet.setBlurAvailable(enabled);
                    } catch (Throwable ignored) { }
                    try {
                        getWindow().setDimAmount(enabled ? 0.15f : 0.30f);
                    } catch (Throwable ignored) { }
                };
                windowManager.addCrossWindowBlurEnabledListener(blurListener);
            }
        } catch (Throwable t) {
            Log.w(TAG, "window blur setup failed", t);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i(TAG, "onCreate " + getClass().getSimpleName());

        // Window setup. If even this fails we still want a usable dialog.
        try {
            Window w = getWindow();
            w.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            // Light dim: the blurred backdrop has to stay bright to read as glass.
            w.setDimAmount(0.15f);
            applyWindowBlur(w);
        } catch (Throwable t) {
            Log.e(TAG, "window setup failed", t);
        }

        try {
            root = new FrameLayout(this);
            root.setBackgroundColor(Color.TRANSPARENT);

            sheet = new GlassSheet(this, 28f, 320f);
            content = sheet.content();
            sheet.setBlurAvailable(blurEnabled);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER;
            root.addView(sheet, lp);
            setContentView(root);
            Log.i(TAG, "sheet mounted, glass=" + sheet.isGlassActive());
        } catch (Throwable t) {
            // Last resort: a bare LinearLayout as the content view, so subclasses
            // still have somewhere to put their widgets.
            Log.e(TAG, "sheet mount failed, using bare content view", t);
            content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(24);
            content.setPadding(pad, pad, pad, pad);
            content.setBackgroundColor(0xF2FFFFFF);
            setContentView(content);
            sheet = null;
        }

        // No backdrop binding: SurfaceFlinger blurs the real screen behind the
        // window, so there is nothing for the sheet to record.
    }

    /**
     * Sizes the glass to the content that was just added. LiquidGlassView does
     * not size itself from its children, so this has to run after the widgets
     * exist or the glass stays 0x0 and draws nothing.
     */
    void fitSheet() {
        try {
            if (sheet != null) sheet.fitToContent();
        } catch (Throwable t) {
            Log.e(TAG, "fitSheet failed", t);
        }
    }

    /**
     * Pins the action row below the scrollable body. Without this, a tall sheet
     * in landscape pushed its buttons past the bottom of the display, where
     * they were clipped and could not be tapped.
     */
    void setFooter(View view) {
        if (sheet != null) {
            sheet.setFooter(view);
            fitSheet();
        } else {
            try {
                content.addView(view);
            } catch (Throwable t) {
                Log.e(TAG, "addView footer failed", t);
            }
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (sheet != null) {
            sheet.post(() -> {
                try {
                    fitSheet();
                } catch (Throwable ignored) { }
            });
        }
    }

    @Override
    protected void onDestroy() {
        if (android.os.Build.VERSION.SDK_INT >= 31
                && windowManager != null && blurListener != null) {
            try {
                windowManager.removeCrossWindowBlurEnabledListener(blurListener);
            } catch (Throwable ignored) { }
        }
        super.onDestroy();
    }

    /* ------------------------------------------------------------------ */
    /* widgets                                                            */
    /* ------------------------------------------------------------------ */

    TextView title(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        t.setTextColor(textPrimary());
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(0, 0, 0, dp(6));
        return t;
    }

    TextView subtitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(textSecondary());
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    TextView pill(String text, int fill, int ink, Runnable onClick) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(ink);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(20), dp(14), dp(20), dp(14));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(v -> { if (onClick != null) onClick.run(); });

        float r = dp(999);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(r);
        shape.setColor(fill);
        shape.setStroke(Math.max(1, dp(1)), isDark() ? 0x40FFFFFF : 0x30FFFFFF);

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(r);
        mask.setColor(Color.WHITE);

        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2E000000), shape, mask));
        return b;
    }

    TextView primaryPill(String text, Runnable onClick) {
        return pill(text, accent(), Color.WHITE, onClick);
    }

    TextView secondaryPill(String text, Runnable onClick) {
        int fill = isDark() ? 0x4DFFFFFF : 0x66FFFFFF;
        return pill(text, fill, textPrimary(), onClick);
    }

    boolean isDark() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    int textPrimary() {
        return isDark() ? Color.WHITE : 0xFF1C1C1E;
    }

    int textSecondary() {
        return isDark() ? 0xB3FFFFFF : 0x993C3C43;
    }

    int accent() {
        return isDark() ? 0xFF0A84FF : 0xFF007AFF;
    }

    int destructive() {
        return isDark() ? 0xFFFF453A : 0xFFFF3B30;
    }

    int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v);
    }

    /** Two equal pills side by side. */
    LinearLayout pillRow(View left, View right) {
        return pillRow(left, right, 1f, 1f);
    }

    /**
     * Two pills with independent weights, so one action can read as primary.
     *
     * The result sheet uses 1 : 2.2, which puts the wider primary pill on the
     * right and leaves the secondary one narrow. Equal widths made 完成 and
     * 打开 look like two options of the same weight, which is wrong: 完成 is the
     * expected dismissal and 打开 is the offer.
     */
    LinearLayout pillRow(View left, View right, float leftWeight, float rightWeight) {
        LinearLayout r = row();
        r.setPadding(0, dp(18), 0, 0);
        // The row must claim the full width of the sheet. With WRAP_CONTENT the
        // weights resolve against an unmeasured width and the weighted children
        // collapse to 0, which is why the second pill vanished.
        r.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, leftWeight);
        r.addView(left, lp);
        if (right != null) {
            View gap = new View(this);
            r.addView(gap, new LinearLayout.LayoutParams(dp(12), 1));
            r.addView(right, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, rightWeight));
        }
        return r;
    }
}
