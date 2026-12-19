package com.android.packageinstaller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * The sheet. Draws itself; no third-party glass library.
 *
 * The content above the button footer lives in a ScrollView with a height
 * capped to the current window. In landscape (and on tablets) the dialog used
 * to grow taller than the display, which clipped the pill row: the pills were
 * squashed and the touch target was off-screen. A pinned footer plus a
 * viewport-sized scroll area fixes both.
 *
 * Blur uses SurfaceFlinger's cross-window blur when the device enables it.
 * Some large-screen ROMs disable it at runtime; in that case the film becomes
 * more opaque so text stays readable instead of showing a clear unblurred
 * background.
 */
final class GlassSheet extends LinearLayout {

    private static final String TAG = "YGInstaller";

    private final Paint film = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF full = new RectF();

    private final float density;
    private final float radius;
    private final boolean dark;
    private final LinearLayout body;
    private final ScrollView scroll;
    private final LinearLayout footer;
    private boolean blurAvailable = true;

    GlassSheet(Context ctx, float cornerRadiusDp, float widthDp) {
        super(ctx);
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.radius = cornerRadiusDp * density;
        this.dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;

        setOrientation(VERTICAL);
        setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * density);
        body.setPadding(pad, pad, pad, (int) (18 * density));
        body.setMinimumWidth((int) (widthDp * density));

        scroll = new ScrollView(ctx);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        scroll.addView(body, new ScrollView.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.VERTICAL);
        // Match the body's horizontal inset so the action pills never touch the
        // rounded outline of the sheet; the bottom inset keeps them off the rim.
        footer.setPadding(pad, 0, pad, pad);
        footer.setClipChildren(false);
        footer.setVisibility(GONE);
        addView(footer, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        film.setStyle(Paint.Style.FILL);
        sheen.setStyle(Paint.Style.FILL);

        // Without this onDraw never runs and the card is invisible.
        setWillNotDraw(false);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setClipChildren(false);
    }

    LinearLayout content() {
        return body;
    }

    void setFooter(View view) {
        footer.removeAllViews();
        if (view != null) {
            footer.addView(view);
            footer.setVisibility(VISIBLE);
        } else {
            footer.setVisibility(GONE);
        }
    }

    boolean isGlassActive() {
        return true;
    }

    void setBlurAvailable(boolean available) {
        if (blurAvailable == available) return;
        blurAvailable = available;
        updateShader(getWidth(), getHeight());
        invalidate();
    }

    void fitToContent() {
        try {
            int[] size = availableSize();
            int margin = (int) (20 * density);
            int maxWidth = Math.max((int) (220 * density), size[0] - margin * 2);
            int maxHeight = Math.max((int) (160 * density), size[1] - margin * 2);

            body.measure(
                    MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int bodyW = Math.min(body.getMeasuredWidth(), maxWidth);
            if (bodyW <= 0) bodyW = (int) (320 * density);
            int bodyH = body.getMeasuredHeight();

            int footerH = 0;
            if (footer.getVisibility() == VISIBLE) {
                LayoutParams flp = (LayoutParams) footer.getLayoutParams();
                if (flp.width != bodyW) {
                    flp.width = bodyW;
                    footer.setLayoutParams(flp);
                }
                footer.measure(
                        MeasureSpec.makeMeasureSpec(bodyW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
                footerH = footer.getMeasuredHeight();
            }

            int maxBodyH = Math.max((int) (80 * density), maxHeight - footerH);
            int scrollH = Math.min(Math.max(bodyH, 1), maxBodyH);

            LayoutParams slp = (LayoutParams) scroll.getLayoutParams();
            if (slp.width != bodyW || slp.height != scrollH) {
                slp.width = bodyW;
                slp.height = scrollH;
                scroll.setLayoutParams(slp);
            }
            requestLayout();
        } catch (Throwable t) {
            Log.e(TAG, "fitToContent failed", t);
        }
    }

    private int[] availableSize() {
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowManager wm = getContext().getSystemService(WindowManager.class);
                if (wm != null) {
                    WindowMetrics metrics = wm.getCurrentWindowMetrics();
                    Rect bounds = metrics.getBounds();
                    WindowInsets insets = metrics.getWindowInsets();
                    android.graphics.Insets bars = insets.getInsetsIgnoringVisibility(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    w = bounds.width() - bars.left - bars.right;
                    h = bounds.height() - bars.top - bars.bottom;
                }
            } catch (Throwable ignored) { }
        }
        return new int[]{w, h};
    }

    void setBackdropSource(android.view.ViewGroup source) {
        // The backdrop is the real screen, blurred by SurfaceFlinger. Nothing to bind.
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        full.set(0, 0, w, h);
        if (w <= 0 || h <= 0) return;
        updateShader(w, h);
        invalidate();
    }

    private void updateShader(int w, int h) {
        if (w <= 0 || h <= 0) return;
        // film: light enough to show the blurred backdrop, dense enough for text.
        // When blur is unavailable, raise opacity so the card stays legible
        // instead of showing sharp unblurred content through a clear film.
        int[] colors;
        if (blurAvailable) {
            colors = dark
                    ? new int[]{0x4D1C1C1E, 0x66141416}
                    : new int[]{0x42FFFFFF, 0x57FFFFFF};
        } else {
            colors = dark
                    ? new int[]{0xD91C1C1E, 0xE8141416}
                    : new int[]{0xD9F2F3F7, 0xE8EAECF1};
        }
        film.setShader(new LinearGradient(0, 0, 0, h, colors, null, Shader.TileMode.CLAMP));

        // sheen: light gathering along the upper rim
        sheen.setShader(new LinearGradient(0, 0, 0, h * 0.45f,
                new int[]{dark ? 0x1FFFFFFF : 0x30FFFFFF, 0x00FFFFFF},
                null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (full.isEmpty()) return;
        // Film and sheen only. The specular rim and the inner wall were drawn as
        // two concentric strokes, which read as an outline box around the card.
        canvas.drawRoundRect(full, radius, radius, film);
        canvas.drawRoundRect(full, radius, radius, sheen);
    }

}
