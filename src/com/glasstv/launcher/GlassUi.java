package com.glasstv.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Lightweight tvOS 26 Liquid Glass primitives tuned for 60 fps on 2 GB ARMv7 hardware
 * without expensive per-frame optical blur passes.
 */
public final class GlassUi {

    private static final DecelerateInterpolator FOCUS_INTERPOLATOR = new DecelerateInterpolator(2.0f);

    private GlassUi() {
    }

    public static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable screenBackdrop() {
        return new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{
                        Color.parseColor("#182847"),
                        Color.parseColor("#0D1424"),
                        Color.parseColor("#070A12")
                });
    }

    public static GradientDrawable glassCapsule(Context context, boolean focused) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setCornerRadius(dp(context, 24));
        if (focused) {
            drawable.setColor(Color.parseColor("#47FFFFFF"));
            drawable.setStroke(dp(context, 2), Color.WHITE);
        } else {
            drawable.setColor(Color.parseColor("#1EFFFFFF"));
            drawable.setStroke(dp(context, 1), Color.parseColor("#38FFFFFF"));
        }
        return drawable;
    }

    public static GradientDrawable glassCard(Context context, boolean focused, int cornerDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        focused ? Color.parseColor("#2A3B5E") : Color.parseColor("#1B253A"),
                        focused ? Color.parseColor("#18243D") : Color.parseColor("#101726")
                });
        drawable.setCornerRadius(dp(context, cornerDp));
        if (focused) {
            drawable.setStroke(dp(context, 3), Color.WHITE);
        } else {
            drawable.setStroke(dp(context, 1), Color.parseColor("#2EFFFFFF"));
        }
        return drawable;
    }

    public static GradientDrawable focusRing(Context context, int cornerDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(Color.TRANSPARENT);
        drawable.setCornerRadius(dp(context, cornerDp));
        drawable.setStroke(dp(context, 3), Color.WHITE);
        return drawable;
    }

    public static GradientDrawable movingRing(Context context, int cornerDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(Color.parseColor("#2438BDF8"));
        drawable.setCornerRadius(dp(context, cornerDp));
        drawable.setStroke(dp(context, 4), Color.parseColor("#38BDF8"));
        return drawable;
    }

    public static GradientDrawable solidRounded(Context context, int color, int cornerDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, cornerDp));
        return drawable;
    }

    public static void animateFocusLift(View view, boolean focused, float scaleTarget) {
        float target = focused ? scaleTarget : 1.0f;
        view.animate()
                .scaleX(target)
                .scaleY(target)
                .setDuration(120)
                .setInterpolator(FOCUS_INTERPOLATOR)
                .start();
        view.setElevation(focused ? 16f : 2f);
    }

    public static Bitmap renderQrBitmap(String text, int targetPixels) {
        boolean[][] matrix = QrCodeEncoder.encode(text);
        int moduleCount = matrix.length;
        int quietModules = 2;
        int totalModules = moduleCount + quietModules * 2;
        int scale = Math.max(1, targetPixels / totalModules);
        int bitmapSize = totalModules * scale;

        int[] pixels = new int[bitmapSize * bitmapSize];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = Color.WHITE;
        }
        for (int my = 0; my < moduleCount; my++) {
            for (int mx = 0; mx < moduleCount; mx++) {
                if (matrix[my][mx]) {
                    int startY = (my + quietModules) * scale;
                    int startX = (mx + quietModules) * scale;
                    for (int dy = 0; dy < scale; dy++) {
                        int rowOffset = (startY + dy) * bitmapSize + startX;
                        for (int dx = 0; dx < scale; dx++) {
                            pixels[rowOffset + dx] = Color.BLACK;
                        }
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888);
    }
}
