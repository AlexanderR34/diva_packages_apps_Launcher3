/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3;

import static com.android.launcher3.Flags.enableCursorDrivenWorkflows;
import static com.android.launcher3.Flags.enableMouseInteractionChanges;
import static com.android.launcher3.Flags.reduceWorkspaceBlurUsage;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.ICON_OVERLAP_FACTOR;
import static com.android.launcher3.graphics.ShapeDelegate.DEFAULT_PATH_SIZE;
import static com.android.launcher3.icons.IconNormalizer.ICON_VISIBLE_AREA_FACTOR;
import static com.android.launcher3.util.SplitConfigurationOptions.STAGE_POSITION_BOTTOM_OR_RIGHT;
import static com.android.launcher3.util.SplitConfigurationOptions.STAGE_POSITION_TOP_OR_LEFT;
import static com.android.launcher3.util.SplitConfigurationOptions.STAGE_TYPE_MAIN;
import static com.android.window.flags.Flags.enableNonDefaultDisplaySplitBugfix;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.Person;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LightingColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.os.Build;
import android.os.Build.VERSION_CODES;
import android.os.DeadObjectException;
import android.os.Handler;
import android.os.Message;
import android.os.TransactionTooLargeException;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.TtsSpan;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.Interpolator;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.android.launcher3.deviceprofile.DeviceProperties;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.graphics.TintedDrawableSpan;
import com.android.launcher3.testing.shared.ResourceUtils;
import com.android.launcher3.util.IntArray;
import com.android.launcher3.util.SplitConfigurationOptions.SplitPositionOption;
import com.android.launcher3.views.BaseDragLayer;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Various utilities shared amongst the Launcher's classes.
 */
public final class Utilities {

    private static final String TAG = "Launcher.Utilities";

    private static final String TRIM_PATTERN = "(^\\h+|\\h+$)";

    private static final Matrix sMatrix = new Matrix();
    private static final Matrix sInverseMatrix = new Matrix();

    public static final String[] EMPTY_STRING_ARRAY = new String[0];
    public static final Person[] EMPTY_PERSON_ARRAY = new Person[0];

    @ChecksSdkIntAtLeast(api = VERSION_CODES.TIRAMISU, codename = "T")
    public static final boolean ATLEAST_T = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;

    @ChecksSdkIntAtLeast(api = VERSION_CODES.UPSIDE_DOWN_CAKE, codename = "U")
    public static final boolean ATLEAST_U = Build.VERSION.SDK_INT >= VERSION_CODES.UPSIDE_DOWN_CAKE;

    @ChecksSdkIntAtLeast(api = VERSION_CODES.VANILLA_ICE_CREAM, codename = "V")
    public static final boolean ATLEAST_V = Build.VERSION.SDK_INT
            >= VERSION_CODES.VANILLA_ICE_CREAM;

    /**
     * Set on a motion event dispatched from the nav bar. See {@link MotionEvent#setEdgeFlags(int)}.
     */
    public static final int EDGE_NAV_BAR = 1 << 8;

    /**
     * Indicates if the device has a debug build. Should only be used to store additional info or
     * add extra logging and not for changing the app behavior.
     * @deprecated Use {@link BuildConfig#IS_DEBUG_DEVICE} directly
     */
    @Deprecated
    public static final boolean IS_DEBUG_DEVICE = BuildConfig.IS_DEBUG_DEVICE;

    public static final int TRANSLATE_UP = 0;
    public static final int TRANSLATE_DOWN = 1;
    public static final int TRANSLATE_LEFT = 2;
    public static final int TRANSLATE_RIGHT = 3;

    @IntDef({TRANSLATE_UP, TRANSLATE_DOWN, TRANSLATE_LEFT, TRANSLATE_RIGHT})
    public @interface AdjustmentDirection{}

    /**
     * Returns true if theme is dark.
     */
    public static boolean isDarkTheme(Context context) {
        Configuration configuration = context.getResources().getConfiguration();
        int nightMode = configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMode == Configuration.UI_MODE_NIGHT_YES;
    }

    private static boolean sIsRunningInTestHarness = ActivityManager.isRunningInUserTestHarness();

    public static boolean isRunningInTestHarness() {
        return sIsRunningInTestHarness;
    }

    public static void enableRunningInTestHarnessForTests() {
        sIsRunningInTestHarness = true;
    }

    /** Disables running test in test harness mode */
    public static void disableRunningInTestHarnessForTests() {
        sIsRunningInTestHarness = false;
    }

    public static boolean isPropertyEnabled(String propertyName) {
        return Log.isLoggable(propertyName, Log.VERBOSE);
    }

    /**
     * Given a coordinate relative to the descendant, find the coordinate in a parent view's
     * coordinates.
     *
     * @param descendant The descendant to which the passed coordinate is relative.
     * @param ancestor The root view to make the coordinates relative to.
     * @param coord The coordinate that we want mapped.
     * @param includeRootScroll Whether or not to account for the scroll of the descendant:
     *          sometimes this is relevant as in a child's coordinates within the descendant.
     * @return The factor by which this descendant is scaled relative to this DragLayer. Caution
     *         this scale factor is assumed to be equal in X and Y, and so if at any point this
     *         assumption fails, we will need to return a pair of scale factors.
     */
    public static float getDescendantCoordRelativeToAncestor(
            View descendant, View ancestor, float[] coord, boolean includeRootScroll) {
        return getDescendantCoordRelativeToAncestor(descendant, ancestor, coord, includeRootScroll,
                false);
    }

    /**
     * Given a coordinate relative to the descendant, find the coordinate in a parent view's
     * coordinates.
     *
     * @param descendant The descendant to which the passed coordinate is relative.
     * @param ancestor The root view to make the coordinates relative to.
     * @param coord The coordinate that we want mapped.
     * @param includeRootScroll Whether or not to account for the scroll of the descendant:
     *          sometimes this is relevant as in a child's coordinates within the descendant.
     * @param ignoreTransform If true, view transform is ignored
     * @return The factor by which this descendant is scaled relative to this DragLayer. Caution
     *         this scale factor is assumed to be equal in X and Y, and so if at any point this
     *         assumption fails, we will need to return a pair of scale factors.
     */
    public static float getDescendantCoordRelativeToAncestor(View descendant, View ancestor,
            float[] coord, boolean includeRootScroll, boolean ignoreTransform) {
        float scale = 1.0f;
        View v = descendant;
        while(v != ancestor && v != null) {
            // For TextViews, scroll has a meaning which relates to the text position
            // which is very strange... ignore the scroll.
            if (v != descendant || includeRootScroll) {
                offsetPoints(coord, -v.getScrollX(), -v.getScrollY());
            }

            if (!ignoreTransform) {
                v.getMatrix().mapPoints(coord);
            }
            offsetPoints(coord, v.getLeft(), v.getTop());
            scale *= v.getScaleX();

            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return scale;
    }

    /**
     * Returns bounds for a child view of DragLayer, in drag layer coordinates.
     *
     * see {@link com.android.launcher3.dragndrop.DragLayer}.
     *
     * @param viewBounds Bounds of the view wanted in drag layer coordinates, relative to the view
     *                   itself. eg. (0, 0, view.getWidth, view.getHeight)
     * @param ignoreTransform If true, view transform is ignored
     * @param outRect The out rect where we return the bounds of {@param view} in drag layer coords.
     */
    public static void getBoundsForViewInDragLayer(BaseDragLayer dragLayer, View view,
            Rect viewBounds, boolean ignoreTransform, float[] recycle, RectF outRect) {
        float[] points = recycle == null ? new float[4] : recycle;
        points[0] = viewBounds.left;
        points[1] = viewBounds.top;
        points[2] = viewBounds.right;
        points[3] = viewBounds.bottom;

        Utilities.getDescendantCoordRelativeToAncestor(view, dragLayer, points,
                false, ignoreTransform);
        outRect.set(
                Math.min(points[0], points[2]),
                Math.min(points[1], points[3]),
                Math.max(points[0], points[2]),
                Math.max(points[1], points[3]));
    }

    /**
     * Similar to {@link #mapCoordInSelfToDescendant(View descendant, View root, float[] coord)}
     * but accepts a Rect instead of float[].
     */
    public static void mapRectInSelfToDescendant(View descendant, View root, Rect rect) {
        float[] coords = new float[]{rect.left, rect.top, rect.right, rect.bottom};
        mapCoordInSelfToDescendant(descendant, root, coords);
        rect.set((int) coords[0], (int) coords[1], (int) coords[2], (int) coords[3]);
    }

    /**
     * Inverse of {@link #getDescendantCoordRelativeToAncestor(View, View, float[], boolean)}.
     */
    public static void mapCoordInSelfToDescendant(View descendant, View root, float[] coord) {
        sMatrix.reset();
        //TODO(b/307488755) when implemented this check should be removed
        if (!Objects.equals(descendant.getWindowId(), root.getWindowId())) {
            return;
        }
        View v = descendant;
        while (v != root) {
            sMatrix.postTranslate(-v.getScrollX(), -v.getScrollY());
            sMatrix.postConcat(v.getMatrix());
            sMatrix.postTranslate(v.getLeft(), v.getTop());
            v = (View) v.getParent();
        }
        sMatrix.postTranslate(-v.getScrollX(), -v.getScrollY());
        sMatrix.invert(sInverseMatrix);
        sInverseMatrix.mapPoints(coord);
    }

    /**
     * Sets {@param out} to be same as {@param in} by rounding individual values
     */
    public static void roundArray(float[] in, int[] out) {
        for (int i = 0; i < in.length; i++) {
            out[i] = Math.round(in[i]);
        }
    }

    public static void offsetPoints(float[] points, float offsetX, float offsetY) {
        for (int i = 0; i < points.length; i += 2) {
            points[i] += offsetX;
            points[i + 1] += offsetY;
        }
    }

    /**
     * Utility method to determine whether the given point, in local coordinates,
     * is inside the view, where the area of the view is expanded by the slop factor.
     * This method is called while processing touch-move events to determine if the event
     * is still within the view.
     */
    public static boolean pointInView(View v, float localX, float localY, float slop) {
        return localX >= -slop && localY >= -slop && localX < (v.getWidth() + slop) &&
                localY < (v.getHeight() + slop);
    }

    public static void scaleRectFAboutCenter(RectF r, float scale) {
        scaleRectFAboutCenter(r, scale, scale);
    }

    /**
     * Similar to {@link #scaleRectAboutCenter(Rect, float)} except this allows different scales
     * for X and Y
     */
    public static void scaleRectFAboutCenter(RectF r, float scaleX, float scaleY) {
        float px = r.centerX();
        float py = r.centerY();
        r.offset(-px, -py);
        r.left = r.left * scaleX;
        r.top = r.top * scaleY;
        r.right = r.right * scaleX;
        r.bottom = r.bottom * scaleY;
        r.offset(px, py);
    }

    public static void scaleRectAboutCenter(Rect r, float scale) {
        if (scale != 1.0f) {
            float cx = r.exactCenterX();
            float cy = r.exactCenterY();
            r.left = Math.round(cx + (r.left - cx) * scale);
            r.top = Math.round(cy + (r.top - cy) * scale);
            r.right = Math.round(cx + (r.right - cx) * scale);
            r.bottom = Math.round(cy + (r.bottom - cy) * scale);
        }
    }

    public static float shrinkRect(Rect r, float scaleX, float scaleY) {
        float scale = Math.min(Math.min(scaleX, scaleY), 1.0f);
        if (scale < 1.0f) {
            int deltaX = (int) (r.width() * (scaleX - scale) * 0.5f);
            r.left += deltaX;
            r.right -= deltaX;

            int deltaY = (int) (r.height() * (scaleY - scale) * 0.5f);
            r.top += deltaY;
            r.bottom -= deltaY;
        }
        return scale;
    }

    /**
     * Sets the x and y pivots for scaling from one Rect to another.
     *
     * @param src the source rectangle to scale from.
     * @param dst the destination rectangle to scale to.
     * @param outPivot the pivots set for scaling from src to dst.
     */
    public static void getPivotsForScalingRectToRect(Rect src, Rect dst, PointF outPivot) {
        float pivotXPct = ((float) src.left - dst.left) / ((float) dst.width() - src.width());
        outPivot.x = dst.left + dst.width() * pivotXPct;

        float pivotYPct = ((float) src.top - dst.top) / ((float) dst.height() - src.height());
        outPivot.y = dst.top + dst.height() * pivotYPct;
    }

    /**
     * Scales a {@code RectF} in place about a specified pivot point.
     *
     * <p>This method modifies the given {@code RectF} directly to scale it proportionally
     * by the given {@code scale}, while preserving its center at the specified
     * {@code (pivotX, pivotY)} coordinates.
     *
     * @param rectF the {@code RectF} to scale, modified directly.
     * @param pivotX the x-coordinate of the pivot point about which to scale.
     * @param pivotY the y-coordinate of the pivot point about which to scale.
     * @param scale the factor by which to scale the rectangle. Values less than 1 will
     *                    shrink the rectangle, while values greater than 1 will enlarge it.
     */
    public static void scaleRectFAboutPivot(RectF rectF, float pivotX, float pivotY, float scale) {
        rectF.offset(-pivotX, -pivotY);
        rectF.left *= scale;
        rectF.top *= scale;
        rectF.right *= scale;
        rectF.bottom *= scale;
        rectF.offset(pivotX, pivotY);
    }

    /**
     * Maps t from one range to another range.
     * @param t The value to map.
     * @param fromMin The lower bound of the range that t is being mapped from.
     * @param fromMax The upper bound of the range that t is being mapped from.
     * @param toMin The lower bound of the range that t is being mapped to.
     * @param toMax The upper bound of the range that t is being mapped to.
     * @return The mapped value of t.
     */
    public static float mapToRange(float t, float fromMin, float fromMax, float toMin, float toMax,
            Interpolator interpolator) {
        if (fromMin == fromMax || toMin == toMax) {
            Log.e(TAG, "mapToRange: range has 0 length");
            return toMin;
        }
        float progress = getProgress(t, fromMin, fromMax);
        return mapRange(interpolator.getInterpolation(progress), toMin, toMax);
    }

    /**
     * Maps t from one range to another range.
     * @param t The value to map.
     * @param fromMin The lower bound of the range that t is being mapped from.
     * @param fromMax The upper bound of the range that t is being mapped from.
     * @param toMin The lower bound of the range that t is being mapped to.
     * @param toMax The upper bound of the range that t is being mapped to.
     * @return The mapped value of t.
     */
    public static int mapToRange(int t, int fromMin, int fromMax, int toMin, int toMax,
            Interpolator interpolator) {
        if (fromMin == fromMax || toMin == toMax) {
            Log.e(TAG, "mapToRange: range has 0 length");
            return toMin;
        }
        float progress = getProgress(t, fromMin, fromMax);
        return (int) mapRange(interpolator.getInterpolation(progress), toMin, toMax);
    }

    /**
     * TODO(b/235886078): workaround needed because of this bug
     * Icons are 10% larger on XML than their visual size, so remove that extra space to get
     * some dimensions correct.
     *
     * When this bug is resolved this method will no longer be needed and we would be able to
     * replace all instances where this method is called with iconSizePx.
     */
    public static int getIconVisibleSizePx(int iconSizePx) {
        return Math.round(ICON_VISIBLE_AREA_FACTOR * iconSizePx);
    }

    public static int getNormalizedIconDrawablePadding(int iconSizePx, int iconDrawablePadding) {
        return Math.max(
                0,
                iconDrawablePadding - ((iconSizePx - getIconVisibleSizePx(iconSizePx)) / 2)
        );
    }

    /** Bounds t between a lower and upper bound and maps the result to a range. */
    public static float mapBoundToRange(float t, float lowerBound, float upperBound,
            float toMin, float toMax, Interpolator interpolator) {
        return mapToRange(boundToRange(t, lowerBound, upperBound), lowerBound, upperBound,
                toMin, toMax, interpolator);
    }

    public static float getProgress(float current, float min, float max) {
        return Math.abs(current - min) / Math.abs(max - min);
    }

    public static float mapRange(float value, float min, float max) {
        return min + (value * (max - min));
    }

    /**
     * Trims the string, removing all whitespace at the beginning and end of the string.
     * Non-breaking whitespaces are also removed.
     */
    @NonNull
    public static String trim(CharSequence s) {
        if (s == null) {
            return "";
        }
        return s.toString().replaceAll(TRIM_PATTERN, "").trim();
    }

    /**
     * Calculates the height of a given string at a specific text size.
     */
    public static int calculateTextHeight(float textSizePx) {
        Paint p = new Paint();
        p.setTextSize(textSizePx);
        Paint.FontMetrics fm = p.getFontMetrics();
        return (int) Math.ceil(fm.bottom - fm.top);
    }

    public static boolean isRtl(Resources res) {
        return res.getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    /** Converts a pixel value (px) to scale pixel value (SP) for the current device. */
    public static float pxToSp(float size, Context context) {
        return size / context.getResources().getDisplayMetrics().scaledDensity;
    }

    public static float dpiFromPx(float size, int densityDpi) {
        float densityRatio = (float) densityDpi / DisplayMetrics.DENSITY_DEFAULT;
        return (size / densityRatio);
    }

    /** Converts a dp value to pixels for the current device. */
    public static int dpToPx(float dp) {
        return (int) (dp * Resources.getSystem().getDisplayMetrics().density);
    }

    /** Converts a dp value to pixels for the current context. */
    public static int dpToPx(float dp, Context context) {
        return (int) (dp * context.getResources().getDisplayMetrics().density);
    }

    /** Converts a dp value to pixels for a certain density. */
    public static int dpToPx(float dp, int densityDpi) {
        float densityRatio = (float) densityDpi / DisplayMetrics.DENSITY_DEFAULT;
        return (int) (dp * densityRatio);
    }

    public static int pxFromSp(float size, DisplayMetrics metrics) {
        return pxFromSp(size, metrics, 1f);
    }

    public static int getIconSizeWithOverlap(int iconSize) {
        return (int) Math.ceil(iconSize * ICON_OVERLAP_FACTOR);
    }

    public static int pxFromSp(float size, DisplayMetrics metrics, float scale) {
        float value = scale * TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics);
        return ResourceUtils.roundPxValueFromFloat(value);
    }

    public static String createDbSelectionQuery(String columnName, IntArray values) {
        return String.format(Locale.ENGLISH, "%s IN (%s)", columnName, values.toConcatString());
    }

    public static boolean isBootCompleted() {
        return "1".equals(getSystemProperty("sys.boot_completed", "1"));
    }

    public static String getSystemProperty(String property, String defaultValue) {
        try {
            Class clazz = Class.forName("android.os.SystemProperties");
            Method getter = clazz.getDeclaredMethod("get", String.class);
            String value = (String) getter.invoke(null, property);
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        } catch (Exception e) {
            Log.d(TAG, "Unable to read system properties");
        }
        return defaultValue;
    }

    /**
     * Ensures that a value is within given bounds. Specifically:
     * If value is less than lowerBound, return lowerBound; else if value is greater than upperBound,
     * return upperBound; else return value unchanged.
     */
    public static int boundToRange(int value, int lowerBound, int upperBound) {
        return Math.max(lowerBound, Math.min(value, upperBound));
    }

    /**
     * @see #boundToRange(int, int, int).
     */
    public static float boundToRange(float value, float lowerBound, float upperBound) {
        return Math.max(lowerBound, Math.min(value, upperBound));
    }

    /**
     * @see #boundToRange(int, int, int).
     */
    public static long boundToRange(long value, long lowerBound, long upperBound) {
        return Math.max(lowerBound, Math.min(value, upperBound));
    }

    /**
     * Wraps a message with a TTS span, so that a different message is spoken than
     * what is getting displayed.
     * @param msg original message
     * @param ttsMsg message to be spoken
     */
    public static CharSequence wrapForTts(CharSequence msg, String ttsMsg) {
        SpannableString spanned = new SpannableString(msg);
        spanned.setSpan(new TtsSpan.TextBuilder(ttsMsg).build(),
                0, spanned.length(), Spannable.SPAN_INCLUSIVE_INCLUSIVE);
        return spanned;
    }

    /**
     * Prefixes a text with the provided icon
     */
    public static CharSequence prefixTextWithIcon(Context context, int iconRes, CharSequence msg) {
        // Update the hint to contain the icon.
        // Prefix the original hint with two spaces. The first space gets replaced by the icon
        // using span. The second space is used for a singe space character between the hint
        // and the icon.
        SpannableString spanned = new SpannableString("  " + msg);
        spanned.setSpan(new TintedDrawableSpan(context, iconRes),
                0, 1, Spannable.SPAN_EXCLUSIVE_INCLUSIVE);
        return spanned;
    }

    public static boolean isWallpaperSupported(Context context) {
        return context.getSystemService(WallpaperManager.class).isWallpaperSupported();
    }

    public static boolean isWallpaperAllowed(Context context) {
        return context.getSystemService(WallpaperManager.class).isSetWallpaperAllowed();
    }

    public static boolean isBinderSizeError(Exception e) {
        return e.getCause() instanceof TransactionTooLargeException
                || e.getCause() instanceof DeadObjectException;
    }

    /**
     * Utility method to post a runnable on the handler, skipping the synchronization barriers.
     */
    public static void postAsyncCallback(Handler handler, Runnable callback) {
        Message msg = Message.obtain(handler, callback);
        msg.setAsynchronous(true);
        handler.sendMessage(msg);
    }

    /**
     * Utility method to allow background activity launch for the provided activity options
     */
    public static ActivityOptions allowBGLaunch(ActivityOptions options) {
        if (ATLEAST_U) {
            options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        }
        return options;
    }

    /**
     * Utility method to know if a device's primary language is English.
     */
    public static boolean isEnglishLanguage(Context context) {
        return context.getResources().getConfiguration().locale.getLanguage()
                .equals(Locale.ENGLISH.getLanguage());
    }

    public static float squaredHypot(float x, float y) {
        return x * x + y * y;
    }

    public static float squaredTouchSlop(Context context) {
        float slop = ViewConfiguration.get(context).getScaledTouchSlop();
        return slop * slop;
    }

    /**
     * Rotates `inOutBounds` by `delta` 90-degree increments. Rotation is visually CW. Parent
     * sizes represent the "space" that will rotate carrying inOutBounds along with it to determine
     * the final bounds.
     *
     * As an example if this is the input:
     * +-------------+
     * |   +-----+   |
     * |   |     |   |
     * |   +-----+   |
     * |             |
     * |             |
     * |             |
     * +-------------+
     * This would be case delta % 4 == 0:
     * +-------------+
     * |   +-----+   |
     * |   |     |   |
     * |   +-----+   |
     * |             |
     * |             |
     * |             |
     * +-------------+
     * This would be case delta % 4 == 1:
     * +----------------+
     * |          +--+  |
     * |          |  |  |
     * |          |  |  |
     * |          +--+  |
     * |                |
     * +----------------+
     * This would be case delta % 4 == 2: // This is case was reverted to previous behaviour which
     * doesn't match the illustration due to b/353965234
     * +-------------+
     * |             |
     * |             |
     * |             |
     * |   +-----+   |
     * |   |     |   |
     * |   +-----+   |
     * +-------------+
     * This would be case delta % 4 == 3:
     * +----------------+
     * |  +--+          |
     * |  |  |          |
     * |  |  |          |
     * |  +--+          |
     * |                |
     * +----------------+
     */
    public static void rotateBounds(Rect inOutBounds, int parentWidth, int parentHeight,
            int delta) {
        int rdelta = ((delta % 4) + 4) % 4;
        int origLeft = inOutBounds.left;
        switch (rdelta) {
            case 0:
                return;
            case 1:
                inOutBounds.left = inOutBounds.top;
                inOutBounds.top = parentWidth - inOutBounds.right;
                inOutBounds.right = inOutBounds.bottom;
                inOutBounds.bottom = parentWidth - origLeft;
                return;
            case 2:
                inOutBounds.left = parentWidth - inOutBounds.right;
                inOutBounds.right = parentWidth - origLeft;
                return;
            case 3:
                inOutBounds.left = parentHeight - inOutBounds.bottom;
                inOutBounds.bottom = inOutBounds.right;
                inOutBounds.right = parentHeight - inOutBounds.top;
                inOutBounds.top = origLeft;
                return;
        }
    }

    /**
     * Make a color filter that blends a color into the destination based on a scalable amout.
     *
     * @param color to blend in.
     * @param tintAmount [0-1] 0 no tinting, 1 full color.
     * @return ColorFilter for tinting, or {@code null} if no filter is needed.
     */
    public static ColorFilter makeColorTintingColorFilter(int color, float tintAmount) {
        if (tintAmount == 0f) {
            return null;
        }
        return new LightingColorFilter(
                // This isn't blending in white, its making a multiplication mask for the base color
                ColorUtils.blendARGB(Color.WHITE, 0, tintAmount),
                ColorUtils.blendARGB(0, color, tintAmount));
    }

    public static Rect getViewBounds(@NonNull View v) {
        int[] pos = new int[2];
        v.getLocationOnScreen(pos);
        return new Rect(pos[0], pos[1], pos[0] + v.getWidth(), pos[1] + v.getHeight());
    }

    /**
     * Returns a list of screen-splitting options depending on the device orientation (split top for
     * portrait, split right for landscape)
     */
    public static List<SplitPositionOption> getSplitPositionOptions(
            DeviceProfile dp) {
        int splitIconRes;
        if (dp.getSysuiProfile().isLeftRightSplit()) {
            splitIconRes = R.drawable.ic_split_horizontal;
        } else {
            splitIconRes = R.drawable.ic_split_vertical;
        }
        int stagePosition = dp.getSysuiProfile().isLeftRightSplit()
                ? STAGE_POSITION_BOTTOM_OR_RIGHT
                : STAGE_POSITION_TOP_OR_LEFT;
        return Collections.singletonList(new SplitPositionOption(
                splitIconRes,
                R.string.recent_task_option_split_screen,
                stagePosition,
                STAGE_TYPE_MAIN
        ));
    }

    /** Logs the Scale and Translate properties of a matrix. Ignores skew and perspective. */
    public static void logMatrix(String label, Matrix matrix) {
        float[] matrixValues = new float[9];
        matrix.getValues(matrixValues);
        Log.d(label, String.format("%s: %s\nscale (x,y) = (%f, %f)\ntranslate (x,y) = (%f, %f)",
                label, matrix, matrixValues[Matrix.MSCALE_X], matrixValues[Matrix.MSCALE_Y],
                matrixValues[Matrix.MTRANS_X], matrixValues[Matrix.MTRANS_Y]
        ));
    }

    /**
     * Translates the {@code targetView} so that it overlaps with {@code exclusionBounds} as little
     * as possible, while remaining within {@code inclusionBounds}.
     * <p>
     * {@code inclusionBounds} will always take precedence over {@code exclusionBounds}, so if
     * {@code targetView} needs to be translated outside of {@code inclusionBounds} to fully fix an
     * overlap with {@code exclusionBounds}, then {@code targetView} will only be translated up to
     * the border of {@code inclusionBounds}.
     * <p>
     * Note: {@code targetViewBounds}, {@code inclusionBounds} and {@code exclusionBounds} must all
     * be in relation to the same reference point on screen.
     * <p>
     * @param targetView the view being translated
     * @param targetViewBounds the bounds of the {@code targetView}
     * @param inclusionBounds the bounds the {@code targetView} absolutely must stay within
     * @param exclusionBounds the bounds to try to move the {@code targetView} away from
     * @param adjustmentDirection the translation direction that should be attempted to fix an
     *                            overlap
     */
    public static void translateOverlappingView(
            @NonNull View targetView,
            @NonNull Rect targetViewBounds,
            @NonNull Rect inclusionBounds,
            @NonNull Rect exclusionBounds,
            @AdjustmentDirection int adjustmentDirection) {
        if (!Rect.intersects(targetViewBounds, exclusionBounds)) {
            return;
        }
        switch (adjustmentDirection) {
            case TRANSLATE_RIGHT:
                targetView.setTranslationX(Math.min(
                        // Translate to the right if the view is overlapping on the left.
                        Math.max(0, exclusionBounds.right - targetViewBounds.left),
                        // Do not translate beyond the inclusion bounds.
                        inclusionBounds.right - targetViewBounds.right));
                break;
            case TRANSLATE_LEFT:
                targetView.setTranslationX(Math.max(
                        // Translate to the left if the view is overlapping on the right.
                        Math.min(0, exclusionBounds.left - targetViewBounds.right),
                        // Do not translate beyond the inclusion bounds.
                        inclusionBounds.left - targetViewBounds.left));
                break;
            case TRANSLATE_DOWN:
                targetView.setTranslationY(Math.min(
                        // Translate downwards if the view is overlapping on the top.
                        Math.max(0, exclusionBounds.bottom - targetViewBounds.top),
                        // Do not translate beyond the inclusion bounds.
                        inclusionBounds.bottom - targetViewBounds.bottom));
                break;
            case TRANSLATE_UP:
                targetView.setTranslationY(Math.max(
                        // Translate upwards if the view is overlapping on the bottom.
                        Math.min(0, exclusionBounds.top - targetViewBounds.bottom),
                        // Do not translate beyond the inclusion bounds.
                        inclusionBounds.top - targetViewBounds.top));
                break;
            default:
                // No-Op
        }
    }

    /**
     * Does a depth-first search through the View hierarchy starting at root, to find a view that
     * matches the predicate. Returns null if no View was found. View has a findViewByPredicate
     * member function but it is currently a @hide API.
     */
    @Nullable
    public static <T extends View> T findViewByPredicate(@NonNull View root,
            @NonNull Predicate<View> predicate) {
        if (predicate.test(root)) {
            return (T) root;
        }
        if (root instanceof ViewGroup parent) {
            int count = parent.getChildCount();
            for (int i = 0; i < count; i++) {
                View view = findViewByPredicate(parent.getChildAt(i), predicate);
                if (view != null) {
                    return (T) view;
                }
            }
        }
        return null;
    }

    /**
     * Returns current icon shape to use for badges if flag is on, otherwise null.
     */
    @Nullable
    public static Path getIconShapeOrNull(Context context) {
        if (Flags.enableLauncherIconShapes()) {
            return ThemeManager.INSTANCE.get(context)
                    .getIconShape()
                    .getPath(DEFAULT_PATH_SIZE);
        } else {
            return null;
        }
    }

    /**
     * Logs with DEBUG priority if the current device is a debug device.
     *
     * <p>Debug devices by default include -eng and -userdebug builds, but not -user builds.
     */
    public static void debugLog(String tag, String message) {
        if (BuildConfig.IS_DEBUG_DEVICE) {
            Log.d(tag, message);
        }
    }

    /**
     * Returns whether mouse interaction changes intended for the desktop form factor should be
     * enabled.
     */
    public static boolean shouldEnableMouseInteractionChanges(Context context) {
        return enableMouseInteractionChanges() && context.getResources().getBoolean(
                R.bool.desktop_form_factor);
    }

    /**
     * Returns whether cursor-driven workflows intended for the desktop form factor should be
     * enabled.
     */
    public static boolean shouldEnableCursorDrivenWorkflows(Context context) {
        return enableCursorDrivenWorkflows() && context.getResources().getBoolean(
                R.bool.desktop_form_factor);
    }

    /**
     * Returns a partial, loggable stack trace.
     */
    public static String getTrimmedStackTrace(String callingMethodName) {
        String stackTrace = Log.getStackTraceString(new Exception());
        return Arrays.stream(stackTrace.split("\\n"))
                .skip(2) // Removes the line "java.lang.Exception" and "getTrimmedStackTrace".
                .filter(traceLine -> !traceLine.contains(callingMethodName))
                .limit(3)
                .collect(Collectors.joining("\n"));
    }

    /**
     * Determines whether the split should be left/right split layout and returns a boolean.
     * The split orientation depends on the device's properties (tablet vs. phone, landscape vs.
     * portrait), if current display is external display, and flags.
     *
     * @return {@code true} if the split should be a left/right split, {@code false} if it should
     *     be a top/bottom split.
     */
    public static boolean calculateIsLeftRightSplit(boolean allowLeftRightSplitInPortrait,
            DeviceProperties deviceProperties, boolean isExternalDisplay) {
        if (allowLeftRightSplitInPortrait && deviceProperties.isLargeScreen()) {
            if (!isExternalDisplay || !enableNonDefaultDisplaySplitBugfix()) {
                return !deviceProperties.isLandscape();
            } else {
                // If split is started in external display and the non_default_display_split
                // is enabled, set isLeftRightSplit to true in landscape mode.
                return deviceProperties.isLandscape();
            }
        } else {
            return deviceProperties.isLandscape();
        }
    }

    /**
     * Checks whether the full workspace blur and zoom effects are disabled behind surfaces like the
     * "All apps" panel or the widget picker.
     */
    public static boolean shouldReduceWorkspaceBlurUsage(Context context) {
        return reduceWorkspaceBlurUsage() && context.getResources().getBoolean(
                R.bool.reduce_workspace_blur_usage);
    }

    /**
     * Returns the user configured app drawer background opacity (0 to 100 percent).
     * 100 = 100% opaque (solid), lower values increase translucency (faux blur).
     */
    public static int getAllAppsOpacity(Context context) {
        if (context == null) return 70;
        try {
            int val = LauncherPrefs.get(context).get(LauncherPrefs.ALLAPPS_OPACITY);
            if (val >= 0 && val <= 100) return val;
            // Legacy fallback if old blur intensity preference was saved
            int oldVal = LauncherPrefs.get(context).get(LauncherPrefs.ALLAPPS_BLUR_INTENSITY);
            return Math.max(0, Math.min(100, 100 - (int) (oldVal * 0.30f)));
        } catch (Exception e) {
            return 70;
        }
    }

    /**
     * Returns the user configured app drawer background mode:
     * "default", "light", "dark", or "blur".
     */
    public static String getAllAppsBgMode(Context context) {
        if (context == null) return "default";
        try {
            String mode = LauncherPrefs.get(context).get(LauncherPrefs.ALLAPPS_BG_MODE);
            return mode != null ? mode : "default";
        } catch (Exception e) {
            return "default";
        }
    }

    /**
     * Returns the user configured app drawer background blur intensity (0 to 100 percent).
     * Kept for backwards compatibility.
     */
    public static int getAllAppsBlurIntensity(Context context) {
        return getAllAppsOpacity(context);
    }

    /**
     * Returns the user configured taskbar app drawer background opacity (0 to 100 percent).
     */
    public static int getTaskbarAllAppsOpacity(Context context) {
        if (context == null) return 70;
        try {
            int val = LauncherPrefs.get(context).get(LauncherPrefs.TASKBAR_ALLAPPS_OPACITY);
            if (val >= 0 && val <= 100) return val;
            int oldVal = LauncherPrefs.get(context).get(LauncherPrefs.TASKBAR_ALLAPPS_BLUR_INTENSITY);
            return Math.max(0, Math.min(100, 100 - (int) (oldVal * 0.30f)));
        } catch (Exception e) {
            return 70;
        }
    }

    /**
     * Returns the user configured taskbar app drawer background blur intensity (0 to 100 percent).
     * Kept for backwards compatibility.
     */
    public static int getTaskbarAllAppsBlurIntensity(Context context) {
        return getTaskbarAllAppsOpacity(context);
    }

    /**
     * Returns the user configured recents background blur intensity (0 to 100 percent).
     */
    public static int getRecentsBackgroundBlurIntensity(Context context) {
        if (context == null) return 100;
        try {
            int val = LauncherPrefs.get(context).get(LauncherPrefs.RECENTS_BACKGROUND_BLUR_INTENSITY);
            return (val >= 0 && val <= 100) ? val : 100;
        } catch (Exception e) {
            return 100;
        }
    }

    /**
     * Returns the user configured background blur intensity (0 to 100 percent).
     */
    public static int getBlurIntensity(Context context) {
        if (context == null) return 100;
        try {
            return Math.max(getAllAppsBlurIntensity(context), getRecentsBackgroundBlurIntensity(context));
        } catch (Exception e) {
            return 100;
        }
    }

    /**
     * Returns the user configured dock blur intensity (0 to 100 percent).
     */
    public static int getDockBlurIntensity(Context context) {
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.DOCK_BLUR_INTENSITY);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Checks if double tap on empty workspace to sleep is enabled.
     */
    public static boolean isDoubleTapToSleepEnabled(Context context) {
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.DOUBLE_TAP_TO_SLEEP);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Puts the device to sleep when double tapping empty space.
     */
    public static void sleepDevice(Context context) {
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            if (pm != null) {
                try {
                    java.lang.reflect.Method m = PowerManager.class.getMethod("goToSleep", long.class, int.class, int.class);
                    m.invoke(pm, SystemClock.uptimeMillis(), 4 /* GO_TO_SLEEP_REASON_POWER_BUTTON */, 0);
                    return;
                } catch (Exception ignored) {}
                pm.goToSleep(SystemClock.uptimeMillis());
            }
        } catch (Exception ignored) {}
    }

    private static int sRecentsStyle = 0;

    /**
     * Returns the user configured recents overview style (0=default, 1=grid, 2=stack, 3=list, 4=oneui).
     */
    public static int getRecentsStyle(Context context) {
        if (context != null) {
            try {
                String val = LauncherPrefs.get(context).get(LauncherPrefs.RECENTS_STYLE);
                sRecentsStyle = Integer.parseInt(val);
                // Fallback: If style was 1 (removed grid), fallback to 0 (AOSP Classic)
                if (sRecentsStyle == 1) {
                    sRecentsStyle = 0;
                }
            } catch (Exception ignored) {}
        }
        return sRecentsStyle;
    }

    public static int getRecentsStyle() {
        return sRecentsStyle;
    }

    private static int sWorkspacePageTransition = 0;

    /**
     * Returns the user configured workspace page transition effect.
     */
    public static int getWorkspacePageTransition(Context context) {
        if (context != null) {
            try {
                String val = LauncherPrefs.get(context).get(LauncherPrefs.WORKSPACE_PAGE_TRANSITION);
                sWorkspacePageTransition = Integer.parseInt(val);
            } catch (Exception ignored) {}
        }
        return sWorkspacePageTransition;
    }


    /**
     * Checks if hotseat app predictions (with colored ring outline) are enabled.
     */
    public static boolean isHotseatPredictionsEnabled(Context context) {
        if (context == null) return true;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.HOTSEAT_PREDICTIONS);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Checks if all apps drawer app predictions are enabled.
     */
    public static boolean isAllAppsPredictionsEnabled(Context context) {
        if (context == null) return true;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.ALL_APPS_PREDICTIONS);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Checks if Google Discover (-1 screen swipe) is enabled.
     */
    public static boolean isGoogleDiscoverEnabled(Context context) {
        return false;
    }

    /**
     * Checks if force taskbar navigation bar mode is enabled on phones.
     */
    public static boolean isForceTaskbarEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.FORCE_TASKBAR);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks if real-time memory info is enabled in recents.
     */
    public static boolean isRecentsMemInfoEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.RECENTS_MEM_INFO);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Gets customized number of hotseat/dock columns, or 0 if default.
     */
    public static int getCustomHotseatColumns(Context context) {
        if (context == null) return 0;
        try {
            String val = LauncherPrefs.get(context).get(LauncherPrefs.HOTSEAT_COLUMNS);
            return Integer.parseInt(val);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Checks if blurring app previews in recents is enabled.
     */
    public static boolean isBlurAppsInRecentsEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.ENABLE_RECENTS_BLUR_APPS);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Gets the set of package names whose previews should be blurred in recents.
     */
    public static java.util.Set<String> getBlurredAppPackages(Context context) {
        if (context == null) return java.util.Collections.emptySet();
        try {
            java.util.Set<String> set = LauncherPrefs.get(context).get(LauncherPrefs.BLURRED_APP_PACKAGES);
            return set != null ? set : java.util.Collections.emptySet();
        } catch (Exception e) {
            return java.util.Collections.emptySet();
        }
    }

    /**
     * Checks if a specific package preview should be blurred in recents.
     */
    public static boolean isPackageBlurredInRecents(Context context, String packageName) {
        if (context == null || packageName == null) return false;
        if (!isBlurAppsInRecentsEnabled(context)) return false;
        try {
            java.util.Set<String> set = getBlurredAppPackages(context);
            return !set.isEmpty() && set.contains(packageName);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Sets whether a package's preview is blurred in recents.
     */
    public static void setPackageBlurredInRecents(Context context, String packageName, boolean blur) {
        if (context == null || packageName == null) return;
        try {
            java.util.Set<String> oldSet = getBlurredAppPackages(context);
            java.util.Set<String> newSet = new java.util.HashSet<>(oldSet);
            if (blur) {
                newSet.add(packageName);
            } else {
                newSet.remove(packageName);
            }
            LauncherPrefs.get(context).put(LauncherPrefs.BLURRED_APP_PACKAGES, newSet);
        } catch (Exception ignored) {}
    }

    /**
     * Gets blur intensity for recents preview (10 to 100, default 35).
     */
    public static int getRecentsBlurIntensity(Context context) {
        if (context == null) return 35;
        try {
            int val = LauncherPrefs.get(context).get(LauncherPrefs.RECENTS_BLUR_INTENSITY);
            return val > 0 ? val : 35;
        } catch (Exception e) {
            return 35;
        }
    }

    /**
     * Sets blur intensity for recents preview.
     */
    public static void setRecentsBlurIntensity(Context context, int intensity) {
        if (context == null) return;
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.RECENTS_BLUR_INTENSITY, intensity);
        } catch (Exception ignored) {}
    }

    /**
     * Checks whether to show the privacy indicator (icon + label) on blurred apps in recents.
     */
    public static boolean shouldShowBlurredAppPrivacyIcon(Context context) {
        if (context == null) return true;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.BLURRED_APP_SHOW_PRIVACY_ICON);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Sets whether to show the privacy indicator on blurred apps in recents.
     */
    public static void setShowBlurredAppPrivacyIcon(Context context, boolean show) {
        if (context == null) return;
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.BLURRED_APP_SHOW_PRIVACY_ICON, show);
        } catch (Exception ignored) {}
    }

    /**
     * Gets custom privacy label text for blurred apps in recents.
     */
    public static String getBlurredAppPrivacyText(Context context) {
        if (context == null) return "Privacidad activa";
        try {
            String text = LauncherPrefs.get(context).get(LauncherPrefs.BLURRED_APP_PRIVACY_TEXT);
            if (text != null && !text.trim().isEmpty()) {
                return text;
            }
            return context.getString(R.string.privacy_active_default_text);
        } catch (Exception e) {
            return "Privacidad activa";
        }
    }

    /**
     * Sets custom privacy label text for blurred apps in recents.
     */
    public static void setBlurredAppPrivacyText(Context context, String text) {
        if (context == null) return;
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.BLURRED_APP_PRIVACY_TEXT, text != null ? text : "");
        } catch (Exception ignored) {}
    }

    /**
     * Reads available, total physical and virtual RAM dynamically for any device.
     * Returns formatted string: e.g. "2365MB / 8192MB (+4GB)"
     */
    public static String getFormattedMemInfo(Context context) {
        if (context == null) return "";
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return "";
            ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(memInfo);

            long availMb = memInfo.availMem / (1024L * 1024L);

            // Dynamically round totalMem to nearest commercial RAM size (4GB, 6GB, 8GB, 12GB, 16GB, etc.)
            long totalGb = Math.round((double) memInfo.totalMem / (1024.0 * 1024.0 * 1024.0));
            long totalMb = (totalGb > 0) ? (totalGb * 1024L) : (memInfo.totalMem / (1024L * 1024L));

            long virtualBytes = getVirtualRamBytes();
            long virtualGb = Math.round((double) virtualBytes / (1024.0 * 1024.0 * 1024.0));

            StringBuilder sb = new StringBuilder();
            sb.append(availMb).append("MB / ").append(totalMb).append("MB");
            if (virtualGb > 0) {
                sb.append(" (+").append(virtualGb).append("GB)");
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static long getVirtualRamBytes() {
        try {
            java.io.File disksize = new java.io.File("/sys/block/zram0/disksize");
            if (disksize.exists()) {
                try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(disksize))) {
                    String line = reader.readLine();
                    if (line != null) {
                        return Long.parseLong(line.trim());
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("SwapTotal:")) {
                        String[] parts = line.split("\\s+");
                        if (parts.length >= 2) {
                            return Long.parseLong(parts[1]) * 1024L;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return 0L;
    }

    /**
     * Checks if Clear All button should be displayed in overview actions bar.
     */
    public static boolean isClearAllInOverviewActions(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.RECENTS_CLEAR_ALL_ACTION);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks if home screen layout is locked.
     */
    public static boolean isLockDesktopEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.LOCK_DESKTOP);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Returns custom desktop rows (0 = default).
     */
    public static int getCustomDesktopRows(Context context) {
        if (context == null) return 0;
        try {
            return Integer.parseInt(LauncherPrefs.get(context).get(LauncherPrefs.DESKTOP_ROWS));
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Returns custom desktop columns (0 = default).
     */
    public static int getCustomDesktopColumns(Context context) {
        if (context == null) return 0;
        try {
            return Integer.parseInt(LauncherPrefs.get(context).get(LauncherPrefs.DESKTOP_COLUMNS));
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Returns custom drawer columns (0 = default).
     */
    public static int getCustomDrawerColumns(Context context) {
        if (context == null) return 0;
        try {
            return Integer.parseInt(LauncherPrefs.get(context).get(LauncherPrefs.DRAWER_COLUMNS));
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Checks if Samsung-style horizontal paged app drawer is enabled.
     */
    public static boolean isDrawerPagedEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.DRAWER_PAGED);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks if the app drawer search bar should float at the bottom above the nav bar.
     */
    public static boolean isAllAppsSearchBottom(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.ALL_APPS_SEARCH_BOTTOM);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks if HyperOS-style app drawer category tabs are enabled.
     */
    public static boolean isAllAppsCategoriesEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.ALL_APPS_CATEGORIES);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks if the HyperOS-style color filter bar in the app drawer is enabled.
     */
    public static boolean isAllAppsColorFilterEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.ALL_APPS_COLOR_FILTER);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isRecentsVerticalEnabled(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.getPrefs(context).getBoolean("pref_recents_vertical", false);
        } catch (Exception e) {
            return false;
        }
    }

    private static final String KEY_RECENTS_LOCKED_PACKAGES = "pref_recents_locked_packages";

    public static boolean isRecentsTaskLocked(Context context, @Nullable String packageName) {
        if (context == null || TextUtils.isEmpty(packageName)) return false;
        try {
            java.util.Set<String> locked = context.getSharedPreferences(
                    LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE)
                    .getStringSet(KEY_RECENTS_LOCKED_PACKAGES, java.util.Collections.emptySet());
            return locked != null && locked.contains(packageName);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean toggleRecentsTaskLocked(Context context, @Nullable String packageName) {
        if (context == null || TextUtils.isEmpty(packageName)) return false;
        try {
            android.content.SharedPreferences sp = context.getSharedPreferences(
                    LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE);
            java.util.Set<String> current = sp.getStringSet(
                    KEY_RECENTS_LOCKED_PACKAGES, java.util.Collections.emptySet());
            java.util.Set<String> updated = new java.util.HashSet<>(
                    current != null ? current : java.util.Collections.emptySet());
            boolean nowLocked;
            if (updated.contains(packageName)) {
                updated.remove(packageName);
                nowLocked = false;
            } else {
                updated.add(packageName);
                nowLocked = true;
            }
            sp.edit().putStringSet(KEY_RECENTS_LOCKED_PACKAGES, updated).apply();
            return nowLocked;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Returns set of hidden app packages.
     */
    public static java.util.Set<String> getHiddenAppPackages(Context context) {
        if (context == null) return java.util.Collections.emptySet();
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.HIDDEN_APP_PACKAGES);
        } catch (Exception e) {
            return java.util.Collections.emptySet();
        }
    }

    /**
     * Checks if an app is hidden from the drawer.
     */
    public static boolean isAppHidden(Context context, String packageName) {
        if (context == null || packageName == null) return false;
        try {
            return getHiddenAppPackages(context).contains(packageName);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Sets whether an app is hidden from the drawer.
     */
    public static void setAppHidden(Context context, String packageName, boolean hidden) {
        if (context == null || packageName == null) return;
        try {
            java.util.Set<String> oldSet = getHiddenAppPackages(context);
            java.util.Set<String> newSet = new java.util.HashSet<>(oldSet);
            if (hidden) {
                newSet.add(packageName);
            } else {
                newSet.remove(packageName);
            }
            LauncherPrefs.get(context).put(LauncherPrefs.HIDDEN_APP_PACKAGES, newSet);
        } catch (Exception ignored) {}
    }

    /**
     * Returns set of app packages protected by App Lock.
     */
    public static java.util.Set<String> getAppLockPackages(Context context) {
        if (context == null) return java.util.Collections.emptySet();
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.APP_LOCK_PACKAGES);
        } catch (Exception e) {
            return java.util.Collections.emptySet();
        }
    }

    /**
     * Checks if an app is locked with biometric/PIN.
     */
    public static boolean isAppLocked(Context context, String packageName) {
        if (context == null || packageName == null) return false;
        try {
            return getAppLockPackages(context).contains(packageName);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Sets whether an app is protected with App Lock.
     */
    public static void setAppLocked(Context context, String packageName, boolean locked) {
        if (context == null || packageName == null) return;
        try {
            java.util.Set<String> oldSet = getAppLockPackages(context);
            java.util.Set<String> newSet = new java.util.HashSet<>(oldSet);
            if (locked) {
                newSet.add(packageName);
            } else {
                newSet.remove(packageName);
            }
            LauncherPrefs.get(context).put(LauncherPrefs.APP_LOCK_PACKAGES, newSet);
        } catch (Exception ignored) {}
    }

    /**
     * Returns configured App Lock re-lock timeout in ms:
     * 0 = Immediately upon exit
     * 60000 = 1 minute
     * 300000 = 5 minutes
     * 600000 = 10 minutes
     * -1 = Until app process closed or screen turned off
     */
    public static long getAppLockTimeout(Context context) {
        if (context == null) return 0;
        try {
            String val = LauncherPrefs.get(context).get(LauncherPrefs.APP_LOCK_TIMEOUT);
            return Long.parseLong(val);
        } catch (Exception e) {
            return 0;
        }
    }

    public static String getAppLockCustomText(Context context) {
        if (context == null) return null;
        try {
            String text = android.provider.Settings.Secure.getString(
                    context.getContentResolver(), "app_lock_custom_text");
            if (text != null && !text.trim().isEmpty()) {
                return text.trim();
            }
        } catch (Exception ignored) {}
        try {
            String text = LauncherPrefs.get(context).get(LauncherPrefs.APP_LOCK_CUSTOM_TEXT);
            if (text != null && !text.trim().isEmpty()) {
                return text.trim();
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static void setAppLockCustomText(Context context, String text) {
        if (context == null) return;
        String val = text != null ? text.trim() : "";
        try {
            android.provider.Settings.Secure.putString(
                    context.getContentResolver(), "app_lock_custom_text", val);
        } catch (Exception ignored) {}
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.APP_LOCK_CUSTOM_TEXT, val);
        } catch (Exception ignored) {}
    }

    private static String sCachedAppLockBgPath = null;
    private static android.graphics.Bitmap sCachedAppLockBgBitmap = null;
    private static long sCachedAppLockBgLastModified = 0;

    public static String getAppLockBackgroundPath(Context context) {
        if (context == null) return null;
        try {
            String path = android.provider.Settings.Secure.getString(
                    context.getContentResolver(), "app_lock_background_path");
            if (path != null && !path.trim().isEmpty() && new java.io.File(path.trim()).exists()) {
                return path.trim();
            }
        } catch (Exception ignored) {}
        try {
            String path = LauncherPrefs.get(context).get(LauncherPrefs.APP_LOCK_BACKGROUND_PATH);
            if (path != null && !path.trim().isEmpty() && new java.io.File(path.trim()).exists()) {
                return path.trim();
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static void setAppLockBackgroundPath(Context context, String path) {
        if (context == null) return;
        String val = path != null ? path.trim() : "";
        try {
            android.provider.Settings.Secure.putString(
                    context.getContentResolver(), "app_lock_background_path", val);
        } catch (Exception ignored) {}
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.APP_LOCK_BACKGROUND_PATH, val);
        } catch (Exception ignored) {}
        synchronized (Utilities.class) {
            sCachedAppLockBgPath = null;
            sCachedAppLockBgBitmap = null;
            sCachedAppLockBgLastModified = 0;
        }
    }

    public static int getAppLockBackgroundBlurRadius(Context context) {
        if (context == null) return 0;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.APP_LOCK_BG_BLUR_INTENSITY);
        } catch (Exception e) {
            return 0;
        }
    }

    public static void setAppLockBackgroundBlurRadius(Context context, int radius) {
        if (context == null) return;
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.APP_LOCK_BG_BLUR_INTENSITY, radius);
        } catch (Exception ignored) {}
    }

    public static synchronized android.graphics.Bitmap getAppLockBackgroundBitmap(Context context) {
        String path = getAppLockBackgroundPath(context);
        if (path == null) {
            sCachedAppLockBgBitmap = null;
            sCachedAppLockBgPath = null;
            sCachedAppLockBgLastModified = 0;
            return null;
        }
        java.io.File file = new java.io.File(path);
        if (!file.exists()) return null;
        long lastMod = file.lastModified();
        if (path.equals(sCachedAppLockBgPath) && sCachedAppLockBgBitmap != null
                && !sCachedAppLockBgBitmap.isRecycled() && lastMod == sCachedAppLockBgLastModified) {
            return sCachedAppLockBgBitmap;
        }
        try {
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(path);
            if (bmp != null) {
                sCachedAppLockBgPath = path;
                sCachedAppLockBgLastModified = lastMod;
                sCachedAppLockBgBitmap = bmp;
                return bmp;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String sCachedPrivacyBgPath = null;
    private static android.graphics.Bitmap sCachedPrivacyBgBitmap = null;
    private static long sCachedPrivacyBgLastModified = 0;

    public static String getPrivacyBackgroundPath(Context context) {
        if (context == null) return null;
        try {
            String path = LauncherPrefs.get(context).get(LauncherPrefs.PRIVACY_BACKGROUND_PATH);
            if (path != null && !path.trim().isEmpty() && new java.io.File(path.trim()).exists()) {
                return path.trim();
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static void setPrivacyBackgroundPath(Context context, String path) {
        if (context == null) return;
        String val = path != null ? path.trim() : "";
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.PRIVACY_BACKGROUND_PATH, val);
        } catch (Exception ignored) {}
        synchronized (Utilities.class) {
            sCachedPrivacyBgPath = null;
            sCachedPrivacyBgBitmap = null;
            sCachedPrivacyBgLastModified = 0;
        }
    }

    public static synchronized android.graphics.Bitmap getPrivacyBackgroundBitmap(Context context) {
        String path = getPrivacyBackgroundPath(context);
        if (path == null) {
            sCachedPrivacyBgBitmap = null;
            sCachedPrivacyBgPath = null;
            sCachedPrivacyBgLastModified = 0;
            return null;
        }
        java.io.File file = new java.io.File(path);
        if (!file.exists()) return null;
        long lastMod = file.lastModified();
        if (path.equals(sCachedPrivacyBgPath) && sCachedPrivacyBgBitmap != null
                && !sCachedPrivacyBgBitmap.isRecycled() && lastMod == sCachedPrivacyBgLastModified) {
            return sCachedPrivacyBgBitmap;
        }
        try {
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(path);
            if (bmp != null) {
                sCachedPrivacyBgPath = path;
                sCachedPrivacyBgLastModified = lastMod;
                sCachedPrivacyBgBitmap = bmp;
                return bmp;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Returns the configured Recents pop-up view mode (default native "bubble").
     */
    public static String getRecentsPopupMode(Context context) {
        return "bubble";
    }

    private static volatile String sLastSyncedIconPack = null;

    /**
     * Returns custom icon pack package name, or empty string for system default.
     */
    public static String getCustomIconPack(Context context) {
        if (context == null) return "";
        try {
            String pack = LauncherPrefs.get(context).get(LauncherPrefs.ICON_PACK);
            if (pack == null) pack = "";
            if (!android.text.TextUtils.equals(pack, sLastSyncedIconPack)) {
                sLastSyncedIconPack = pack;
                try {
                    android.provider.Settings.Secure.putString(
                            context.getContentResolver(), "diva_custom_icon_pack", pack);
                } catch (Exception ignored) {}
            }
            return pack;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Sets custom icon pack package name.
     */
    public static void setCustomIconPack(Context context, String packageName) {
        if (context == null) return;
        String pack = packageName != null ? packageName : "";
        try {
            LauncherPrefs.get(context).put(LauncherPrefs.ICON_PACK, pack);
        } catch (Exception ignored) {}
        sLastSyncedIconPack = pack;
        try {
            android.provider.Settings.Secure.putString(
                    context.getContentResolver(), "diva_custom_icon_pack", pack);
            android.provider.Settings.System.putString(
                    context.getContentResolver(), "diva_custom_icon_pack", pack);
        } catch (Exception ignored) {}
    }

    /**
     * Returns swipe down action: 0 = Notifications, 1 = App Search, 2 = None.
     */
    public static int getSwipeDownAction(Context context) {
        if (context == null) return 0;
        try {
            return Integer.parseInt(LauncherPrefs.get(context).get(LauncherPrefs.SWIPE_DOWN_ACTION));
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Checks if themed icons should be forced for all applications.
     */
    public static boolean isForceMonochromeIcons(Context context) {
        if (context == null) return false;
        if (!android.text.TextUtils.isEmpty(getCustomIconPack(context))) {
            return false;
        }
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.FORCE_MONOCHROME_ICONS);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Returns user configured icon size scale (70 to 130 percent).
     */
    public static float getIconScale(Context context) {
        if (context == null) return 1.0f;
        try {
            int scale = LauncherPrefs.get(context).get(LauncherPrefs.ICON_SIZE_SCALE);
            return scale / 100.0f;
        } catch (Exception e) {
            return 1.0f;
        }
    }

    /**
     * Returns icon size scale, clamped to 100% (1.0f) if columns >= 6.
     * Allows scale up to 130% only for 5 columns or fewer.
     */
    public static float getIconScale(Context context, int numColumns) {
        float userScale = getIconScale(context);
        if (numColumns >= 6 && userScale > 1.0f) {
            return 1.0f;
        }
        return userScale;
    }

    /**
     * Returns icon size scale for dock/hotseat icons.
     * When dock grid has 6 or 7 (or more) columns, scale is clamped to 100% maximum,
     * so icons never touch or crowd each other, even when the user configures icon size up to 130%.
     */
    public static float getHotseatIconScale(Context context, int numHotseatIcons) {
        return getIconScale(context, numHotseatIcons);
    }

    /**
     * Checks if bottom dock search bar (QSB) should be displayed.
     */
    public static boolean isShowDockSearch(Context context) {
        if (context == null) return true;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.SHOW_DOCK_SEARCH);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Checks if all apps (drawer) top search bar should be displayed.
     */
    public static boolean isShowAllAppsSearch(Context context) {
        if (context == null) return false;
        try {
            return LauncherPrefs.get(context).get(LauncherPrefs.SHOW_ALL_APPS_SEARCH);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Returns animation duration scale factor (0.75f for fast, 1.0f for normal, 1.25f for cinematic).
     */
    public static float getAnimationDurationScale(Context context) {
        if (context == null) return 1.0f;
        try {
            String val = LauncherPrefs.get(context).get(LauncherPrefs.ANIMATION_SPEED);
            int speed = Integer.parseInt(val);
            if (speed == 0) return 0.75f;
            if (speed == 2) return 1.25f;
            return 1.0f;
        } catch (Exception e) {
            return 1.0f;
        }
    }

    /**
     * Sets custom renamed label for an app package / component.
     */
    public static void setCustomAppLabel(Context context, android.content.ComponentName cn, String customLabel) {
        if (context == null || cn == null) return;
        String key = "custom_app_label_" + cn.flattenToString();
        String shortKey = "custom_app_label_" + cn.flattenToShortString();
        String pkgKey = "custom_app_label_" + cn.getPackageName();
        String label = customLabel != null ? customLabel.trim() : "";
        LauncherPrefs.getPrefs(context).edit()
                .putString(key, label)
                .putString(shortKey, label)
                .putString(pkgKey, label)
                .apply();
        try {
            android.content.ContentResolver cr = context.getContentResolver();
            if (label.isEmpty()) {
                android.provider.Settings.System.putString(cr, pkgKey, "");
                android.provider.Settings.System.putString(cr, shortKey, "");
                android.provider.Settings.System.putString(cr, key, "");
            } else {
                android.provider.Settings.System.putString(cr, pkgKey, label);
                android.provider.Settings.System.putString(cr, shortKey, label);
                android.provider.Settings.System.putString(cr, key, label);
            }
        } catch (Exception ignored) {}
    }

    /**
     * Syncs all custom app labels stored in LauncherPrefs to Settings.System
     * so that PackageManager and system apps (Settings, SystemUI) can read them.
     */
    public static void syncAllCustomAppLabelsToSystem(Context context) {
        if (context == null) return;
        try {
            android.content.SharedPreferences sp = LauncherPrefs.getPrefs(context);
            android.content.ContentResolver cr = context.getContentResolver();
            java.util.Map<String, ?> all = sp.getAll();
            for (java.util.Map.Entry<String, ?> entry : all.entrySet()) {
                String k = entry.getKey();
                if (k != null && k.startsWith("custom_app_label_")) {
                    Object val = entry.getValue();
                    if (val instanceof String) {
                        String s = (String) val;
                        android.provider.Settings.System.putString(cr, k, s != null ? s.trim() : "");
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    /**
     * Gets custom renamed label for an app package / component if set.
     */
    public static String getCustomAppLabel(Context context, android.content.ComponentName cn) {
        if (context == null || cn == null) return null;
        String key = "custom_app_label_" + cn.flattenToString();
        String val = LauncherPrefs.getPrefs(context).getString(key, null);
        if (val != null && !val.trim().isEmpty()) {
            return val.trim();
        }
        String shortKey = "custom_app_label_" + cn.flattenToShortString();
        val = LauncherPrefs.getPrefs(context).getString(shortKey, null);
        if (val != null && !val.trim().isEmpty()) {
            return val.trim();
        }
        String pkgKey = "custom_app_label_" + cn.getPackageName();
        val = LauncherPrefs.getPrefs(context).getString(pkgKey, null);
        if (val != null && !val.trim().isEmpty()) {
            return val.trim();
        }
        return null;
    }

    public static String getCustomAppLabel(Context context, String packageName) {
        if (context == null || packageName == null || packageName.trim().isEmpty()) return null;
        String pkgKey = "custom_app_label_" + packageName.trim();
        String val = LauncherPrefs.getPrefs(context).getString(pkgKey, null);
        if (val != null && !val.trim().isEmpty()) {
            return val.trim();
        }
        return null;
    }

    private static final java.util.Map<String, android.graphics.Bitmap> sCustomAppIconCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static volatile boolean sSyncedCustomIconAuthority = false;

    public static void ensureCustomIconAuthoritySynced(Context context) {
        if (sSyncedCustomIconAuthority || context == null) return;
        sSyncedCustomIconAuthority = true;
        try {
            android.provider.Settings.Secure.putString(
                    context.getContentResolver(),
                    "diva_custom_app_icon_authority",
                    context.getPackageName() + ".custom_icons");
        } catch (Exception ignored) {}
        syncAllCustomAppLabelsToSystem(context);
    }

    public static void setCustomAppIcon(Context context, android.content.ComponentName cn, android.graphics.Bitmap icon) {
        if (context == null || cn == null) return;
        ensureCustomIconAuthoritySynced(context);
        String shortKey = cn.flattenToShortString().replace('/', '_');
        String fullKey = cn.flattenToString().replace('/', '_');
        String pkgKey = cn.getPackageName();
        java.io.File dir = new java.io.File(context.getFilesDir(), "custom_icons");
        if (!dir.exists()) dir.mkdirs();
        java.io.File file = new java.io.File(dir, shortKey + ".png");
        java.io.File pkgFile = new java.io.File(dir, pkgKey + ".png");
        if (icon == null) {
            sCustomAppIconCache.remove(shortKey);
            sCustomAppIconCache.remove(fullKey);
            sCustomAppIconCache.remove(pkgKey);
            file.delete();
            pkgFile.delete();
        } else {
            sCustomAppIconCache.put(shortKey, icon);
            sCustomAppIconCache.put(fullKey, icon);
            sCustomAppIconCache.put(pkgKey, icon);
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(file)) {
                icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
            } catch (Exception ignored) {}
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(pkgFile)) {
                icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
            } catch (Exception ignored) {}
        }
        try {
            android.provider.Settings.Secure.putLong(
                    context.getContentResolver(), "diva_custom_app_icon_version", System.currentTimeMillis());
        } catch (Exception ignored) {}
    }

    public static android.graphics.Bitmap getCustomAppIcon(Context context, android.content.ComponentName cn) {
        if (context == null || cn == null) return null;
        ensureCustomIconAuthoritySynced(context);
        String shortKey = cn.flattenToShortString().replace('/', '_');
        android.graphics.Bitmap cached = sCustomAppIconCache.get(shortKey);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        String fullKey = cn.flattenToString().replace('/', '_');
        cached = sCustomAppIconCache.get(fullKey);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        String pkgKey = cn.getPackageName();
        cached = sCustomAppIconCache.get(pkgKey);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }

        java.io.File dir = new java.io.File(context.getFilesDir(), "custom_icons");
        java.io.File file = new java.io.File(dir, shortKey + ".png");
        if (!file.exists()) {
            file = new java.io.File(dir, fullKey + ".png");
        }
        if (!file.exists()) {
            file = new java.io.File(dir, pkgKey + ".png");
        }
        if (file.exists()) {
            try {
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bmp != null) {
                    sCustomAppIconCache.put(shortKey, bmp);
                    sCustomAppIconCache.put(fullKey, bmp);
                    sCustomAppIconCache.put(pkgKey, bmp);
                    return bmp;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static android.graphics.Bitmap getCustomAppIcon(Context context, String packageName) {
        if (context == null || packageName == null || packageName.trim().isEmpty()) return null;
        String key = packageName.trim();
        android.graphics.Bitmap cached = sCustomAppIconCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        java.io.File file = new java.io.File(new java.io.File(context.getFilesDir(), "custom_icons"),
                key + ".png");
        if (file.exists()) {
            try {
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bmp != null) {
                    sCustomAppIconCache.put(key, bmp);
                    return bmp;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static android.graphics.drawable.AdaptiveIconDrawable wrapToAdaptiveIcon(android.graphics.drawable.Drawable drawable) {
        if (drawable == null) return null;
        if (drawable instanceof android.graphics.drawable.AdaptiveIconDrawable) {
            return (android.graphics.drawable.AdaptiveIconDrawable) drawable;
        }
        float extraInset = (float) android.graphics.drawable.AdaptiveIconDrawable.getExtraInsetFraction();
        float viewportScale = 1f / (1f + 2f * extraInset);
        float w = drawable.getIntrinsicWidth();
        float h = drawable.getIntrinsicHeight();
        float scaleX = viewportScale;
        float scaleY = viewportScale;
        if (h > w && w > 0f) {
            scaleX *= w / h;
        } else if (w > h && h > 0f) {
            scaleY *= h / w;
        }
        float insetX = (1f - scaleX) / 2f;
        float insetY = (1f - scaleY) / 2f;
        android.graphics.drawable.InsetDrawable insetDrawable =
                new android.graphics.drawable.InsetDrawable(drawable, insetX, insetY, insetX, insetY);
        return new android.graphics.drawable.AdaptiveIconDrawable(
                new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT),
                insetDrawable);
    }

    public static void setPendingCustomIconComponent(Context context, android.content.ComponentName cn) {
        if (context == null) return;
        LauncherPrefs.getPrefs(context).edit().putString(
                "pending_custom_icon_component",
                cn != null ? cn.flattenToString() : null
        ).apply();
    }

    public static android.content.ComponentName getPendingCustomIconComponent(Context context) {
        if (context == null) return null;
        String flat = LauncherPrefs.getPrefs(context).getString("pending_custom_icon_component", null);
        return flat != null ? android.content.ComponentName.unflattenFromString(flat) : null;
    }

    public static boolean isNotificationDotCountEnabled(Context context) {
        if (context == null) return true;
        try {
            return LauncherPrefs.getPrefs(context).getBoolean("pref_notification_dot_count", true);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Gets default app label from PackageManager.
     */
    public static String getDefaultAppLabel(Context context, android.content.ComponentName cn) {
        if (context == null || cn == null) return "";
        try {
            android.content.pm.PackageManager pm = context.getPackageManager();
            android.content.pm.ActivityInfo ai = pm.getActivityInfo(cn, 0);
            return ai.loadLabel(pm).toString();
        } catch (Exception e) {
            return cn.getPackageName();
        }
    }

    public static final String KEY_TASKBAR_APPS_MODE = "pref_taskbar_apps_mode"; // "predicted", "dock", "custom", "hybrid"
    public static final String KEY_TASKBAR_CUSTOM_APPS = "pref_taskbar_custom_apps";
    public static final String KEY_TASKBAR_BUTTONS_POSITION = "pref_taskbar_buttons_position";
    public static final String KEY_TASKBAR_NUM_ICONS = "pref_taskbar_num_icons";
    public static final String KEY_TASKBAR_NUM_ICONS_LANDSCAPE = "pref_taskbar_num_icons_landscape";
    public static final String TASKBAR_POSITION_DEFAULT = "apps_left_buttons_right";
    public static final String TASKBAR_POSITION_INVERTED = "buttons_left_apps_right";

    public static int getTaskbarNumIcons(Context context) {
        if (context == null) return 3;
        try {
            return Integer.parseInt(LauncherPrefs.getPrefs(context).getString(KEY_TASKBAR_NUM_ICONS, "3"));
        } catch (Exception e) {
            try {
                return LauncherPrefs.getPrefs(context).getInt(KEY_TASKBAR_NUM_ICONS, 3);
            } catch (Exception e2) {
                return 3;
            }
        }
    }

    public static void setTaskbarNumIcons(Context context, int count) {
        if (context == null) return;
        LauncherPrefs.getPrefs(context).edit().putString(KEY_TASKBAR_NUM_ICONS, String.valueOf(count)).apply();
    }

    public static int getTaskbarNumIconsLandscape(Context context) {
        if (context == null) return 6;
        try {
            return Integer.parseInt(LauncherPrefs.getPrefs(context).getString(KEY_TASKBAR_NUM_ICONS_LANDSCAPE, "6"));
        } catch (Exception e) {
            try {
                return LauncherPrefs.getPrefs(context).getInt(KEY_TASKBAR_NUM_ICONS_LANDSCAPE, 6);
            } catch (Exception e2) {
                return 6;
            }
        }
    }

    public static void setTaskbarNumIconsLandscape(Context context, int count) {
        if (context == null) return;
        LauncherPrefs.getPrefs(context).edit().putString(KEY_TASKBAR_NUM_ICONS_LANDSCAPE, String.valueOf(count)).apply();
    }

    public static int getTaskbarNumIconsForOrientation(Context context, boolean isLandscape) {
        return isLandscape ? getTaskbarNumIconsLandscape(context) : getTaskbarNumIcons(context);
    }

    public static String getTaskbarButtonsPosition(Context context) {
        if (context == null) return TASKBAR_POSITION_DEFAULT;
        return LauncherPrefs.getPrefs(context).getString(KEY_TASKBAR_BUTTONS_POSITION, TASKBAR_POSITION_DEFAULT);
    }

    public static void setTaskbarButtonsPosition(Context context, String position) {
        if (context == null) return;
        LauncherPrefs.getPrefs(context).edit().putString(KEY_TASKBAR_BUTTONS_POSITION, position).apply();
    }

    public static boolean isTaskbarInverted(Context context) {
        return TASKBAR_POSITION_INVERTED.equals(getTaskbarButtonsPosition(context));
    }

    public static String getTaskbarAppsMode(Context context) {
        if (context == null) return "dock";
        return LauncherPrefs.getPrefs(context).getString(KEY_TASKBAR_APPS_MODE, "dock");
    }

    public static void setTaskbarAppsMode(Context context, String mode) {
        if (context == null) return;
        LauncherPrefs.getPrefs(context).edit().putString(KEY_TASKBAR_APPS_MODE, mode).apply();
    }

    public static java.util.Set<String> getTaskbarCustomApps(Context context) {
        if (context == null) return new java.util.HashSet<>();
        return new java.util.HashSet<>(LauncherPrefs.getPrefs(context).getStringSet(KEY_TASKBAR_CUSTOM_APPS, java.util.Collections.emptySet()));
    }

    public static void setTaskbarCustomApps(Context context, java.util.Set<String> apps) {
        if (context == null) return;
        LauncherPrefs.getPrefs(context).edit().putStringSet(KEY_TASKBAR_CUSTOM_APPS, apps).apply();
    }
}
