package com.android.packageinstaller;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * Animated wave for the indeterminate progress bar, ported from the
 * YGinstall 8.8.9 fork. Dots follow a sine wave and scroll leftwards.
 */
final class WaveDrawable extends Drawable {

    private final Paint pt;
    private boolean scheduled;

    WaveDrawable(int color) {
        pt = new Paint(color);
        pt.setAntiAlias(true);
        pt.setStyle(Paint.Style.FILL);
    }

    @Override
    public void draw(Canvas canvas) {
        try {
            Rect bounds = getBounds();
            int w = bounds.width();
            int h = bounds.height();
            if (w > 0 && h > 0) {
                float f = h;
                float dot = Math.max(0.2f * f, 1.5f);
                float amp = Math.max(0.2f * f, 1.0f);
                float cy = f / 2f;
                float step = 2.3f * dot;
                float wavelength = 0.55f * w;
                float phase = ((System.nanoTime() % 1400000000L) / 1.4e9f) * 2f;
                for (float x = dot; x < w - dot; x += step) {
                    canvas.drawCircle(x,
                            (float) (Math.sin(((x / wavelength) - phase) * 6.28318f) * amp) + cy,
                            dot, pt);
                }
                if (!scheduled) {
                    scheduled = true;
                    scheduleSelf(() -> invalidateSelf(), 32L);
                }
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void setAlpha(int alpha) {
        pt.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        pt.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
