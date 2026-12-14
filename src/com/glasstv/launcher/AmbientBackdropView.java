package com.glasstv.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Zero-bitmap-allocation ambient background for Android TV.
 * Cross-fades a soft radial light bloom to match the currently focused app's color
 * in 360 ms, then stays completely idle at 0% CPU until focus moves again.
 */
public final class AmbientBackdropView extends View {

    private static final int BASE_TOP = Color.parseColor("#0D1322");
    private static final int BASE_BOTTOM = Color.parseColor("#06080F");
    private static final int SECONDARY_COOL = Color.parseColor("#183059");

    private final Paint basePaint = new Paint(Paint.DITHER_FLAG);
    private final Paint primaryGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint secondaryGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

    private int currentAccent = AmbientColorMath.DEFAULT_ACCENT;
    private int targetAccent = AmbientColorMath.DEFAULT_ACCENT;
    private ValueAnimator colorAnimator;

    public AmbientBackdropView(Context context) {
        super(context);
    }

    public void transitionToAccent(int nextAccent) {
        if (nextAccent == targetAccent) {
            return;
        }
        targetAccent = nextAccent;
        final int startColor = currentAccent;
        final int endColor = nextAccent;

        if (colorAnimator != null) {
            colorAnimator.cancel();
        }
        colorAnimator = ValueAnimator.ofFloat(0f, 1f);
        colorAnimator.setDuration(360);
        colorAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        colorAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float fraction = (Float) animation.getAnimatedValue();
                currentAccent = AmbientColorMath.lerpColor(startColor, endColor, fraction);
                rebuildPrimaryShader();
                invalidate();
            }
        });
        colorAnimator.start();
    }

    public void stopAnimations() {
        if (colorAnimator != null) {
            colorAnimator.cancel();
            colorAnimator = null;
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width <= 0 || height <= 0) {
            return;
        }
        basePaint.setShader(new LinearGradient(
                0, 0, width, height,
                BASE_TOP, BASE_BOTTOM, Shader.TileMode.CLAMP));

        secondaryGlowPaint.setShader(new RadialGradient(
                width * 0.85f, height * 0.92f, Math.max(width, height) * 0.58f,
                AmbientColorMath.withAlpha(SECONDARY_COOL, 72),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP));

        rebuildPrimaryShader();
    }

    private void rebuildPrimaryShader() {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        primaryGlowPaint.setShader(new RadialGradient(
                width * 0.24f, height * 0.14f, Math.max(width, height) * 0.68f,
                new int[]{
                        AmbientColorMath.withAlpha(currentAccent, 118),
                        AmbientColorMath.withAlpha(currentAccent, 44),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        canvas.drawRect(0, 0, width, height, basePaint);
        canvas.drawRect(0, 0, width, height, primaryGlowPaint);
        canvas.drawRect(0, 0, width, height, secondaryGlowPaint);
    }

    /**
     * Samples a tiny 12x12 bitmap from an app's banner or icon (< 1 KB temporary allocation).
     */
    public static int sampleDrawableAccent(Drawable drawable) {
        if (drawable == null) {
            return AmbientColorMath.DEFAULT_ACCENT;
        }
        Drawable sampleSource = drawable;
        Drawable.ConstantState state = drawable.getConstantState();
        if (state != null) {
            sampleSource = state.newDrawable().mutate();
        }
        Rect savedBounds = new Rect(sampleSource.getBounds());
        Bitmap tiny = null;
        try {
            int size = 12;
            tiny = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(tiny);
            sampleSource.setBounds(0, 0, size, size);
            sampleSource.draw(canvas);
            int[] pixels = new int[size * size];
            tiny.getPixels(pixels, 0, size, 0, 0, size, size);
            return AmbientColorMath.pickAccentColor(pixels);
        } catch (Throwable ignored) {
            return AmbientColorMath.DEFAULT_ACCENT;
        } finally {
            sampleSource.setBounds(savedBounds);
            if (tiny != null) {
                tiny.recycle();
            }
        }
    }
}
