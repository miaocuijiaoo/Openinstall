package com.android.packageinstaller;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Liquid-glass pill for the action buttons.
 *
 * Same optical structure as the sheet, at button scale: tinted film, a lit rim that
 * fades from top-left to bottom-right, an inner wall, and a caustic band. The ends
 * are fully round, so the rim normal rotates all the way around the cap and the
 * highlight wraps it, which is what makes a pill read as a glass capsule rather
 * than a rounded rectangle.
 */
final class GlassPillDrawable extends Drawable {

    private final Paint film = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gloss = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF full = new RectF();
    private final RectF tmp = new RectF();

    private final float density;
    private final boolean dark;
    private final int tint;
    private final float strength;

    /**
     * @param tint      base colour of the pill
     * @param strength  0..1, how much glass layering to apply on top of the tint
     */
    GlassPillDrawable(Context ctx, int tint, float strength) {
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.dark = (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        this.tint = tint;
        this.strength = strength;

        film.setStyle(Paint.Style.FILL);
        gloss.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onBoundsChange(android.graphics.Rect b) {
        super.onBoundsChange(b);
        full.set(b);
    }

    @Override
    public void draw(Canvas canvas) {
        if (full.isEmpty()) return;
        float w = full.width();
        float h = full.height();
        float r = h / 2f;

        // film: keep it translucent so the window's backdrop blur reads through the
        // pill exactly as it does through the sheet. An opaque fill here would turn
        // the pill back into a flat sticker.
        int a = (int) (alpha(tint) * (0.55f + 0.25f * (1f - strength)));
        int top = withAlpha(tint, (int) (a * 0.82f));
        film.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{top, withAlpha(tint, a)}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(full, r, r, film);

        // gloss: a soft bright band across the upper third, clipped to the pill
        gloss.setShader(new LinearGradient(0, 0, 0, h * 0.42f,
                new int[]{scale(0x38FFFFFF), 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        tmp.set(full);
        tmp.inset(density * 1.5f, density * 1.5f);
        canvas.drawRoundRect(tmp, Math.max(0f, r - density * 1.5f),
                Math.max(0f, r - density * 1.5f), gloss);

        // Film and gloss only. The rim, inner wall and highlight strokes were
        // removed: on a pill they read as a visible outline around the button.
    }

    private int scale(int color) {
        return withAlpha(color, (int) (alpha(color) * strength));
    }

    private static int alpha(int c) {
        return (c >>> 24) & 0xFF;
    }

    private static int withAlpha(int c, int a) {
        return (c & 0x00FFFFFF) | ((Math.max(0, Math.min(255, a)) & 0xFF) << 24);
    }

    @Override
    public void setAlpha(int alpha) {
        film.setAlpha(alpha);
        gloss.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(android.graphics.ColorFilter cf) {
        for (Paint p : new Paint[]{film, gloss}) p.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }
}