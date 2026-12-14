package com.glasstv.launcher;

/**
 * Pure-Java dominant accent color picker and calm tvOS-style ambient color tuner.
 * Operates on tiny sampled ARGB arrays (e.g. 12x12 = 144 ints) with negligible RAM cost.
 */
public final class AmbientColorMath {

    public static final int DEFAULT_ACCENT = 0xFF234B8A;

    private AmbientColorMath() {
    }

    public static int pickAccentColor(int[] argbPixels) {
        if (argbPixels == null || argbPixels.length == 0) {
            return DEFAULT_ACCENT;
        }
        long weightedR = 0;
        long weightedG = 0;
        long weightedB = 0;
        long totalWeight = 0;

        for (int pixel : argbPixels) {
            int alpha = (pixel >>> 24) & 0xFF;
            if (alpha < 128) {
                continue;
            }
            int red = (pixel >>> 16) & 0xFF;
            int green = (pixel >>> 8) & 0xFF;
            int blue = pixel & 0xFF;

            int max = Math.max(red, Math.max(green, blue));
            int min = Math.min(red, Math.min(green, blue));
            int chroma = max - min;

            // Skip near-black, near-white, and flat grays so brand hues drive the glow.
            if (max < 36 || min > 225 || chroma < 24) {
                continue;
            }
            int weight = chroma;
            weightedR += (long) red * weight;
            weightedG += (long) green * weight;
            weightedB += (long) blue * weight;
            totalWeight += weight;
        }

        if (totalWeight == 0) {
            return DEFAULT_ACCENT;
        }

        int avgR = (int) (weightedR / totalWeight);
        int avgG = (int) (weightedG / totalWeight);
        int avgB = (int) (weightedB / totalWeight);
        return clampToCalmTvTone(avgR, avgG, avgB);
    }

    /**
     * Keeps ambient glow rich yet calm in a dark living room (no neon glare).
     */
    public static int clampToCalmTvTone(int red, int green, int blue) {
        int r = Math.min(210, Math.max(24, red));
        int g = Math.min(210, Math.max(24, green));
        int b = Math.min(220, Math.max(32, blue));
        return (0xFF << 24) | (r << 16) | (g << 8) | b;
    }

    public static int withAlpha(int rgbColor, int alpha) {
        int clamped = Math.min(255, Math.max(0, alpha));
        return (clamped << 24) | (rgbColor & 0x00FFFFFF);
    }

    public static int lerpColor(int startColor, int endColor, float fraction) {
        float t = Math.min(1.0f, Math.max(0.0f, fraction));
        int a1 = (startColor >>> 24) & 0xFF;
        int r1 = (startColor >>> 16) & 0xFF;
        int g1 = (startColor >>> 8) & 0xFF;
        int b1 = startColor & 0xFF;

        int a2 = (endColor >>> 24) & 0xFF;
        int r2 = (endColor >>> 16) & 0xFF;
        int g2 = (endColor >>> 8) & 0xFF;
        int b2 = endColor & 0xFF;

        int a = Math.round(a1 + (a2 - a1) * t);
        int r = Math.round(r1 + (r2 - r1) * t);
        int g = Math.round(g1 + (g2 - g1) * t);
        int b = Math.round(b1 + (b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
