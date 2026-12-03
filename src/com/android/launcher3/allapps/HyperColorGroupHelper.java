package com.android.launcher3.allapps;

import android.graphics.Bitmap;
import android.graphics.Color;

import com.android.launcher3.model.data.AppInfo;

import java.util.HashMap;
import java.util.Map;

/**
 * Classifies app icons into 7 HyperOS color buckets for "Group icons by color".
 */
public class HyperColorGroupHelper {

    public static final int COLOR_NONE = -1;
    public static final int COLOR_RED = 0;
    public static final int COLOR_ORANGE = 1;
    public static final int COLOR_YELLOW = 2;
    public static final int COLOR_GREEN = 3;
    public static final int COLOR_BLUE = 4;
    public static final int COLOR_PURPLE = 5;
    public static final int COLOR_NEUTRAL = 6;

    public static final int[] DOT_COLORS = {
            0xFFEF4444, // Red
            0xFFF97316, // Orange
            0xFFEAB308, // Yellow
            0xFF22C55E, // Green
            0xFF3B82F6, // Blue
            0xFFA855F7, // Purple
            0xFF4B5563, // Neutral/Dark
    };

    private static final Map<String, Integer> CACHE = new HashMap<>();

    public static int getColorBucket(AppInfo app) {
        if (app == null || app.componentName == null) return COLOR_NEUTRAL;
        String key = app.componentName.flattenToShortString();
        Integer cached = CACHE.get(key);
        if (cached != null) return cached;

        Bitmap bmp = app.bitmap != null ? app.bitmap.icon : null;
        int bucket = classifyBitmap(bmp);
        CACHE.put(key, bucket);
        return bucket;
    }

    private static int classifyBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return COLOR_NEUTRAL;
        Bitmap readable = bmp;
        boolean copied = false;
        try {
            if (bmp.getConfig() == Bitmap.Config.HARDWARE) {
                readable = bmp.copy(Bitmap.Config.ARGB_8888, false);
                if (readable == null) return COLOR_NEUTRAL;
                copied = true;
            }
            int w = readable.getWidth();
            int h = readable.getHeight();
            if (w <= 0 || h <= 0) return COLOR_NEUTRAL;

            float[] hsv = new float[3];
            int[] counts = new int[DOT_COLORS.length];
            int stepX = Math.max(1, w / 10);
            int stepY = Math.max(1, h / 10);

            for (int y = stepY; y < h - stepY; y += stepY) {
                for (int x = stepX; x < w - stepX; x += stepX) {
                    int pixel = readable.getPixel(x, y);
                    if (Color.alpha(pixel) < 128) continue;
                    Color.colorToHSV(pixel, hsv);
                    float hue = hsv[0];
                    float sat = hsv[1];
                    float val = hsv[2];

                    if (sat < 0.22f || val < 0.20f) {
                        counts[COLOR_NEUTRAL]++;
                    } else if (hue < 18f || hue >= 335f) {
                        counts[COLOR_RED]++;
                    } else if (hue < 42f) {
                        counts[COLOR_ORANGE]++;
                    } else if (hue < 70f) {
                        counts[COLOR_YELLOW]++;
                    } else if (hue < 165f) {
                        counts[COLOR_GREEN]++;
                    } else if (hue < 255f) {
                        counts[COLOR_BLUE]++;
                    } else {
                        counts[COLOR_PURPLE]++;
                    }
                }
            }

            int best = COLOR_NEUTRAL;
            int bestCount = -1;
            // Prefer chromatic buckets if they have meaningful presence
            for (int i = 0; i < COLOR_NEUTRAL; i++) {
                if (counts[i] > bestCount) {
                    bestCount = counts[i];
                    best = i;
                }
            }
            if (bestCount < 3) {
                return COLOR_NEUTRAL;
            }
            return best;
        } catch (Throwable t) {
            return COLOR_NEUTRAL;
        } finally {
            if (copied && readable != null && !readable.isRecycled()) {
                readable.recycle();
            }
        }
    }
}
