package com.glasstv.launcher;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;

public final class LauncherVerificationTests {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        String iosQrPath = args.length > 0 ? args[0] : "build/test-qr-ios.png";
        String androidQrPath = args.length > 1 ? args[1] : "build/test-qr-android.png";
        testAmbientColorMath();
        testQrCode("https://apps.apple.com/app/id746894884", iosQrPath);
        testQrCode("https://play.google.com/store/apps/details?id=com.google.android.videos", androidQrPath);
        System.out.println("ALL " + passed + " VERIFICATION CHECKS PASSED.");
    }

    private static void testAmbientColorMath() {
        int[] redBanner = new int[16];
        Arrays.fill(redBanner, 0xFFE50914);
        int redGlow = AmbientColorMath.pickAccentColor(redBanner);
        assertTrue(((redGlow >>> 16) & 0xFF) > (redGlow & 0xFF), "red banner picks warm red glow");

        int[] monoIcon = {0xFFFFFFFF, 0xFF000000, 0xFF808080};
        assertEqual(AmbientColorMath.DEFAULT_ACCENT, AmbientColorMath.pickAccentColor(monoIcon),
                "monochrome icon falls back to midnight blue");

        int mid = AmbientColorMath.lerpColor(0xFF000000, 0xFFFFFFFF, 0.5f);
        assertEqual(128, (mid >>> 16) & 0xFF, "lerp midpoint red channel");
    }

    private static void testQrCode(String url, String outputPath) throws Exception {
        boolean[][] matrix = QrCodeEncoder.encode(url);
        assertTrue(matrix.length >= 25 && matrix.length <= 45, "qr matrix valid");

        int quiet = 4;
        int scale = 10;
        int size = (matrix.length + quiet * 2) * scale;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                image.setRGB(x, y, Color.WHITE.getRGB());
            }
        }
        for (int my = 0; my < matrix.length; my++) {
            for (int mx = 0; mx < matrix.length; mx++) {
                if (matrix[my][mx]) {
                    for (int dy = 0; dy < scale; dy++) {
                        for (int dx = 0; dx < scale; dx++) {
                            image.setRGB((mx + quiet) * scale + dx, (my + quiet) * scale + dy, Color.BLACK.getRGB());
                        }
                    }
                }
            }
        }
        File outFile = new File(outputPath);
        if (outFile.getParentFile() != null) {
            outFile.getParentFile().mkdirs();
        }
        ImageIO.write(image, "png", outFile);
        assertTrue(outFile.exists() && outFile.length() > 500, "qr png written");
    }

    private static void assertEqual(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL [" + label + "]: expected <" + expected + "> but got <" + actual + ">");
        }
        passed++;
    }

    private static void assertTrue(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError("FAIL [" + label + "]");
        }
        passed++;
    }
}
