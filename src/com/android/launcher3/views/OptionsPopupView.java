/*
 * Copyright (C) 2018 The Android Open Source Project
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
package com.android.launcher3.views;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.ArrayMap;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnLongClickListener;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.android.launcher3.R;
import com.android.launcher3.logging.StatsLogManager.EventEnum;
import com.android.launcher3.popup.ArrowPopup;
import com.android.launcher3.shortcuts.DeepShortcutView;

import java.util.List;

/**
 * Popup shown on long pressing an empty space in launcher
 *
 * @param <T> The context showing this popup.
 */
public class OptionsPopupView<T extends Context & ActivityContext> extends ArrowPopup<T>
        implements OnClickListener, OnLongClickListener {

    private final ArrayMap<View, OptionItem> mItemMap = new ArrayMap<>();
    private RectF mTargetRect;
    private boolean mShouldAddArrow;

    public OptionsPopupView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public OptionsPopupView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setTargetRect(RectF targetRect) {
        mTargetRect = targetRect;
    }

    @Override
    public void onClick(View view) {
        handleViewClick(view);
    }

    @Override
    public boolean onLongClick(View view) {
        return handleViewClick(view);
    }

    private boolean handleViewClick(View view) {
        OptionItem item = mItemMap.get(view);
        if (item == null) {
            return false;
        }
        if (item.eventId.getId() > 0) {
            mActivityContext.getStatsLogManager().logger().log(item.eventId);
        }
        if (item.clickListener.onLongClick(view)) {
            close(true);
            return true;
        }
        return false;
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() != MotionEvent.ACTION_DOWN) {
            return false;
        }
        if (getPopupContainer().isEventOverView(this, ev)) {
            return false;
        }
        close(true);
        return true;
    }

    @Override
    protected boolean isOfType(int type) {
        return (type & TYPE_OPTIONS_POPUP) != 0;
    }

    public void setShouldAddArrow(boolean shouldAddArrow) {
        mShouldAddArrow = shouldAddArrow;
    }

    @Override
    protected boolean shouldAddArrow() {
        return mShouldAddArrow;
    }

    @Override
    protected void getTargetObjectLocation(Rect outPos) {
        mTargetRect.roundOut(outPos);
    }

    @Override
    public void assignMarginsAndBackgrounds(ViewGroup viewGroup) {
        assignMarginsAndBackgrounds(viewGroup, mColors[0]);
    }

    @Override
    protected void assignMarginsAndBackgrounds(ViewGroup viewGroup, int backgroundColor) {
        int bgColor = backgroundColor != android.graphics.Color.TRANSPARENT
                ? backgroundColor : mColors[0];
        float density = getResources().getDisplayMetrics().density;
        float rOuter = 28f * density;
        float rInner = 4f * density;
        int gapPx = Math.max(Math.round(2f * density), mChildContainerMargin);

        View switcher = findViewById(R.id.wallpaper_carousel_scroll);
        java.util.List<View> shortcuts = new java.util.ArrayList<>();
        for (int i = 0; i < viewGroup.getChildCount(); i++) {
            View child = viewGroup.getChildAt(i);
            if (child.getVisibility() == VISIBLE && child instanceof DeepShortcutView) {
                shortcuts.add(child);
            }
        }

        if (switcher != null && switcher.getVisibility() == VISIBLE) {
            android.graphics.drawable.GradientDrawable topCardBg =
                    new android.graphics.drawable.GradientDrawable();
            topCardBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            topCardBg.setColor(bgColor);
            topCardBg.setCornerRadii(new float[]{
                    rOuter, rOuter, rOuter, rOuter, 0f, 0f, 0f, 0f
            });
            switcher.setBackground(topCardBg);
            MarginLayoutParams sMlp = (MarginLayoutParams) switcher.getLayoutParams();
            sMlp.bottomMargin = 0;
        }

        for (int i = 0; i < shortcuts.size(); i++) {
            View child = shortcuts.get(i);
            android.graphics.drawable.GradientDrawable gd =
                    new android.graphics.drawable.GradientDrawable();
            gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            gd.setColor(bgColor);

            float tl = (i == 0 && (switcher == null || switcher.getVisibility() != VISIBLE))
                    ? rOuter : (i == 0 ? 0f : rInner);
            float tr = tl;
            float bl = (i == shortcuts.size() - 1) ? rOuter : rInner;
            float br = bl;
            gd.setCornerRadii(new float[]{tl, tr, tl, tr, br, br, bl, bl});
            child.setBackground(gd);

            MarginLayoutParams mlp = (MarginLayoutParams) child.getLayoutParams();
            mlp.bottomMargin = (i < shortcuts.size() - 1) ? gapPx : 0;
        }
        measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
    }

    @Override
    protected void orientAboutObject() {
        super.orientAboutObject();
        // Center horizontally on screen like Pixel Launcher
        View parent = getPopupContainer();
        if (parent != null && parent.getWidth() > 0 && getMeasuredWidth() > 0) {
            setX((parent.getWidth() - getMeasuredWidth()) * 0.5f);
        }
    }

    public static void showNoReturn(
            ActivityContext activityContext,
            RectF targetRect,
            List<OptionItem> items,
            boolean shouldAddArrow) {
        show(activityContext, targetRect, items, shouldAddArrow);
    }

    public static <T extends Context & ActivityContext> OptionsPopupView<T> show(
            ActivityContext activityContext,
            RectF targetRect,
            List<OptionItem> items,
            boolean shouldAddArrow) {
        int pixelWidth = 0;
        if (activityContext != null) {
            Context ctx = activityContext.asContext();
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            int desiredW = Math.round(304f * ctx.getResources().getDisplayMetrics().density);
            pixelWidth = Math.min(desiredW, screenW - Math.round(32f * ctx.getResources().getDisplayMetrics().density));
        }
        return show(activityContext, targetRect, items, false /* shouldAddArrow */, pixelWidth);
    }

    @Nullable
    private static <T extends Context & ActivityContext> OptionsPopupView<T> show(
            @Nullable ActivityContext activityContext,
            RectF targetRect,
            List<OptionItem> items,
            boolean shouldAddArrow,
            int width) {
        if (activityContext == null) {
            return null;
        }
        OptionsPopupView<T> popup = (OptionsPopupView<T>) activityContext.getLayoutInflater()
                .inflate(R.layout.longpress_options_menu, activityContext.getDragLayer(), false);
        popup.mTargetRect = targetRect;
        popup.setShouldAddArrow(shouldAddArrow);

        // Add Wallpaper Quick Switcher at top of long-press menu
        popup.addWallpaperQuickSwitcher(activityContext);

        for (OptionItem item : items) {
            DeepShortcutView view = popup.inflateAndAdd(R.layout.system_shortcut, popup);
            if (width > 0) {
                view.getLayoutParams().width = width;
            }
            view.getIconView().setBackgroundDrawable(item.icon);
            view.getBubbleText().setText(item.label);
            view.setOnClickListener(popup);
            view.setOnLongClickListener(popup);
            popup.mItemMap.put(view, item);
        }

        popup.show();
        return popup;
    }

    private void addWallpaperQuickSwitcher(ActivityContext activityContext) {
        Context context = getContext();
        if (context == null) return;
        try {
            View switcher = activityContext.getLayoutInflater().inflate(
                    R.layout.wallpaper_quick_switcher, this, false);
            android.widget.LinearLayout container = switcher.findViewById(R.id.wallpaper_carousel_container);
            if (container == null) return;

            float density = context.getResources().getDisplayMetrics().density;
            int desiredW = Math.min(
                    Math.round(304f * density),
                    context.getResources().getDisplayMetrics().widthPixels - Math.round(32f * density));
            switcher.setLayoutParams(new android.widget.LinearLayout.LayoutParams(desiredW, ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(switcher);

            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(context);
            Drawable currentDrawable = null;
            try {
                currentDrawable = wm.getDrawable();
            } catch (Exception ignored) {}
            if (currentDrawable == null) {
                try {
                    currentDrawable = wm.getFastDrawable();
                } catch (Exception ignored) {}
            }
            if (currentDrawable == null) {
                try {
                    currentDrawable = wm.getBuiltInDrawable(132, 236, true, 0.5f, 0.5f);
                } catch (Exception ignored) {}
            }

            android.graphics.Bitmap currentBmp = null;
            if (currentDrawable != null) {
                currentBmp = drawableToBitmap(currentDrawable, 132, 236);
            }

            java.io.File dir = new java.io.File(context.getFilesDir(), "recent_wallpapers");
            if (!dir.exists()) dir.mkdirs();

            if (currentBmp != null) {
                saveRecentWallpaper(dir, currentBmp);
            }

            final java.util.List<android.graphics.Bitmap> wallpapers =
                    loadRecentWallpapers(context, dir, currentBmp);

            int firstCardW = Math.round(92f * density);
            int otherCardW = Math.round(54f * density);
            int cardH = Math.round(118f * density);

            for (int i = 0; i < wallpapers.size(); i++) {
                final int index = i;
                final android.graphics.Bitmap bmp = wallpapers.get(i);
                if (bmp == null) continue;

                View card = activityContext.getLayoutInflater().inflate(
                        R.layout.wallpaper_card_item, container, false);
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
                lp.width = (index == 0) ? firstCardW : otherCardW;
                lp.height = cardH;
                if (index == wallpapers.size() - 1) {
                    lp.setMarginEnd(0);
                }
                card.setLayoutParams(lp);

                android.widget.ImageView thumbnail = card.findViewById(R.id.wallpaper_thumbnail);
                android.widget.ImageView checkBadge = card.findViewById(R.id.wallpaper_check_badge);

                thumbnail.setImageBitmap(bmp);
                if (index == 0) {
                    checkBadge.setVisibility(VISIBLE);
                }

                card.setOnClickListener(v -> {
                    if (index == 0) {
                        return;
                    }
                    applyWallpaperWithSmoothTransition(activityContext, bmp);
                    close(true);
                });
                container.addView(card);
            }
        } catch (Exception e) {
            android.util.Log.e("OptionsPopupView", "Failed to add wallpaper quick switcher", e);
        }
    }

    private static android.graphics.Bitmap drawableToBitmap(Drawable drawable, int w, int h) {
        if (drawable == null) return null;
        try {
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
            drawable.setBounds(0, 0, w, h);
            drawable.draw(canvas);
            return bitmap;
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveRecentWallpaper(java.io.File dir, android.graphics.Bitmap currentBmp) {
        if (currentBmp == null) return;
        try {
            java.io.File f0 = new java.io.File(dir, "wp_0.png");
            if (f0.exists() && f0.length() > 0) {
                android.graphics.Bitmap oldBmp = android.graphics.BitmapFactory.decodeFile(f0.getAbsolutePath());
                if (oldBmp != null) {
                    if (isBitmapDifferent(oldBmp, currentBmp)) {
                        for (int i = 2; i >= 0; i--) {
                            java.io.File src = new java.io.File(dir, "wp_" + i + ".png");
                            java.io.File dst = new java.io.File(dir, "wp_" + (i + 1) + ".png");
                            if (src.exists()) {
                                src.renameTo(dst);
                            }
                        }
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f0)) {
                            currentBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, out);
                        }
                    }
                    return;
                }
            }
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f0)) {
                currentBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, out);
            }
        } catch (Exception ignored) {}
    }

    private static boolean isBitmapDifferent(android.graphics.Bitmap b1, android.graphics.Bitmap b2) {
        if (b1 == null || b2 == null) return true;
        if (b1.getWidth() != b2.getWidth() || b1.getHeight() != b2.getHeight()) return true;
        int w = b1.getWidth();
        int h = b1.getHeight();
        int[] samples1 = {
                b1.getPixel(w / 4, h / 4), b1.getPixel(w / 2, h / 2), b1.getPixel(3 * w / 4, 3 * h / 4),
                b1.getPixel(w / 4, 3 * h / 4), b1.getPixel(3 * w / 4, h / 4)
        };
        int[] samples2 = {
                b2.getPixel(w / 4, h / 4), b2.getPixel(w / 2, h / 2), b2.getPixel(3 * w / 4, 3 * h / 4),
                b2.getPixel(w / 4, 3 * h / 4), b2.getPixel(3 * w / 4, h / 4)
        };
        for (int i = 0; i < samples1.length; i++) {
            if (samples1[i] != samples2[i]) return true;
        }
        return false;
    }

    private static java.util.List<android.graphics.Bitmap> loadRecentWallpapers(
            Context context, java.io.File dir, android.graphics.Bitmap currentBmp) {
        java.util.List<android.graphics.Bitmap> list = new java.util.ArrayList<>();
        if (currentBmp != null) {
            list.add(currentBmp);
        }
        for (int i = 1; i <= 3; i++) {
            java.io.File f = new java.io.File(dir, "wp_" + i + ".png");
            if (f.exists()) {
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) list.add(b);
            }
        }
        if (list.size() < 4) {
            loadDeviceWallpapers(list, 4 - list.size());
        }
        int[][] fallbackPalettes = {
                {0xFF3E4C36, 0xFFD9E7CB},
                {0xFF28354A, 0xFFD5E3FF},
                {0xFF4A2F35, 0xFFFFD9DE},
                {0xFF3F384C, 0xFFE9DDFF}
        };
        int pIdx = 0;
        while (list.size() < 4) {
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    132, 236, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bmp);
            int[] pal = fallbackPalettes[pIdx % fallbackPalettes.length];
            pIdx++;
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setShader(new android.graphics.LinearGradient(
                    0f, 0f, 132f, 236f, pal[0], pal[1], android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0f, 0f, 132f, 236f, p);
            list.add(bmp);
        }
        return list;
    }

    private static void loadDeviceWallpapers(java.util.List<android.graphics.Bitmap> list, int maxToLoad) {
        String[] dirs = {
                "/system/etc/wallpapers",
                "/product/media/wallpaper",
                "/vendor/media/wallpaper"
        };
        int count = 0;
        for (String dirPath : dirs) {
            java.io.File d = new java.io.File(dirPath);
            if (d.exists() && d.isDirectory()) {
                java.io.File[] files = d.listFiles();
                if (files != null) {
                    for (java.io.File file : files) {
                        if (file.getName().endsWith(".jpg") || file.getName().endsWith(".png")) {
                            try {
                                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
                                if (b != null) {
                                    android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(b, 132, 236, true);
                                    list.add(scaled);
                                    count++;
                                    if (count >= maxToLoad) return;
                                }
                            } catch (Exception ignored) {}
                        }
                    }
                }
            }
        }
    }

    private static void applyWallpaperWithSmoothTransition(
            ActivityContext activityContext, android.graphics.Bitmap bmp) {
        try {
            Context context = activityContext.asContext();
            ViewGroup root = activityContext.getDragLayer();
            if (root != null) {
                android.widget.ImageView overlay = new android.widget.ImageView(context);
                overlay.setImageBitmap(bmp);
                overlay.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                overlay.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                overlay.setAlpha(0f);
                root.addView(overlay, 0);

                overlay.animate()
                        .alpha(1f)
                        .setDuration(450)
                        .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                        .withEndAction(() -> {
                            com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR.execute(() -> {
                                try {
                                    android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(context);
                                    wm.setBitmap(bmp, null, false, android.app.WallpaperManager.FLAG_SYSTEM);
                                } catch (Exception ignored) {}
                            });
                            overlay.postDelayed(() -> {
                                overlay.animate().alpha(0f).setDuration(400).withEndAction(() -> {
                                    root.removeView(overlay);
                                }).start();
                            }, 1200);
                        })
                        .start();
            }
        } catch (Exception ignored) {}
    }

    public static class OptionItem {

        // Used to create AccessibilityNodeInfo in AccessibilityActionsView.java.
        public final int labelRes;

        public final CharSequence label;
        public final Drawable icon;
        public final EventEnum eventId;
        public final OnLongClickListener clickListener;

        public OptionItem(Context context, int labelRes, int iconRes, EventEnum eventId,
                OnLongClickListener clickListener) {
            this.labelRes = labelRes;
            this.label = context.getText(labelRes);
            this.icon = ContextCompat.getDrawable(context, iconRes);
            this.eventId = eventId;
            this.clickListener = clickListener;
        }

        public OptionItem(CharSequence label, Drawable icon, EventEnum eventId,
                OnLongClickListener clickListener) {
            this.labelRes = 0;
            this.label = label;
            this.icon = icon;
            this.eventId = eventId;
            this.clickListener = clickListener;
        }
    }
}
