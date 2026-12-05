package com.android.packageinstaller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.Log;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * The sheet. Draws itself; no third-party glass library.
 *
 * Why not the library: four builds with QmDeve/AndroidLiquidGlassView produced
 * either a transparent card, a 0x0 glass layer, or clipped buttons. Its sizing
 * and backdrop-recording model do not fit a transparent floating window whose
 * backdrop is another app.
 *
 * What this does instead:
 *   1. The window asks SurfaceFlinger for a background blur, which blurs the
 *      real screen content behind the window. This is the part that actually
 *      produces frosted glass, and it is done by the compositor, not by us.
 *   2. On top of that we draw a translucent film. It has to stay light: at 80%
 *      opacity it read as a white block, at 10% the text lost contrast. 26-34%
 *      lets the blurred backdrop show while keeping text legible.
 *   3. The edges carry the glass read: a specular rim that is bright on the
 *      lit top-left and dies out bottom-right, plus a faint inner wall.
 *
 * setWillNotDraw(false) is required: ViewGroup defaults to willNotDraw=true,
 * which means onDraw is never called and the card renders fully transparent.
 */
final class GlassSheet extends FrameLayout {

    private static final String TAG = "YGInstaller";

    private final Paint film = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF full = new RectF();

    private final float density;
    private final float radius;
    private final boolean dark;
    private final LinearLayout body;

    GlassSheet(Context ctx, float cornerRadiusDp, float widthDp) {
        super(ctx);
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.radius = cornerRadiusDp * density;
        this.dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;

        body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * density);
        body.setPadding(pad, pad, pad, (int) (18 * density));
        body.setMinimumWidth((int) (widthDp * density));
        addView(body, new LayoutParams(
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

    boolean isGlassActive() {
        return true;
    }

    void fitToContent() {
        // Sizing is handled by the normal layout pass; nothing to do.
    }

    void setBackdropSource(android.view.ViewGroup source) {
        // The backdrop is the real screen, blurred by SurfaceFlinger. Nothing to bind.
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        full.set(0, 0, w, h);
        if (w <= 0 || h <= 0) return;

        // film: light enough to show the blurred backdrop, dense enough for text
        film.setShader(new LinearGradient(0, 0, 0, h,
                dark ? new int[]{0x4D1C1C1E, 0x66141416}
                     : new int[]{0x42FFFFFF, 0x57FFFFFF},
                null, Shader.TileMode.CLAMP));

        // sheen: light gathering along the upper rim
        sheen.setShader(new LinearGradient(0, 0, 0, h * 0.45f,
                new int[]{dark ? 0x1FFFFFFF : 0x30FFFFFF, 0x00FFFFFF},
                null, Shader.TileMode.CLAMP));

        invalidate();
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