package com.android.launcher3.folder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.android.launcher3.Utilities;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders HyperOS-style expanded folder layouts (3x1, 1x3, 2x2, 3x3, 4x2, 4x3)
 * and tracks hit targets for direct app launches.
 */
public class HyperFolderRenderer {

    public static class HitTarget {
        public final RectF bounds;
        public final WorkspaceItemInfo item;

        public HitTarget(RectF bounds, WorkspaceItemInfo item) {
            this.bounds = bounds;
            this.item = item;
        }
    }

    private final Paint mBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mCardRect = new RectF();
    private final List<HitTarget> mHitTargets = new ArrayList<>();

    public HyperFolderRenderer() {
        mBgPaint.setStyle(Paint.Style.FILL);
        mBgPaint.setColor(0x55222430);
        mStrokePaint.setStyle(Paint.Style.STROKE);
        mStrokePaint.setColor(0x2EFFFFFF);
        mStrokePaint.setStrokeWidth(Utilities.dpToPx(1));
    }

    public void draw(Canvas canvas, View host, FolderInfo info) {
        mHitTargets.clear();
        if (info == null) return;

        int layout = info.getFolderLayout();
        if (layout == FolderInfo.LAYOUT_1X1) return;

        int w = host.getWidth();
        int h = host.getHeight();
        int pad = Utilities.dpToPx(6);
        mCardRect.set(pad, pad, w - pad, h - pad);
        float radius = Utilities.dpToPx(22);

        canvas.drawRoundRect(mCardRect, radius, radius, mBgPaint);
        canvas.drawRoundRect(mCardRect, radius, radius, mStrokePaint);

        int cols;
        int rows;
        switch (layout) {
            case FolderInfo.LAYOUT_3X1 -> { cols = 3; rows = 1; }
            case FolderInfo.LAYOUT_1X3 -> { cols = 1; rows = 3; }
            case FolderInfo.LAYOUT_2X2 -> { cols = 2; rows = 2; }
            case FolderInfo.LAYOUT_3X3 -> { cols = 3; rows = 3; }
            case FolderInfo.LAYOUT_4X2 -> { cols = 4; rows = 2; }
            case FolderInfo.LAYOUT_4X3 -> { cols = 4; rows = 3; }
            default -> { cols = 2; rows = 2; }
        }

        ArrayList<WorkspaceItemInfo> apps = info.getAppContents();
        if (apps.isEmpty()) return;

        int totalSlots = cols * rows;
        boolean hasOverflow = apps.size() > totalSlots;
        int largeSlots = hasOverflow ? totalSlots - 1 : Math.min(apps.size(), totalSlots);

        float innerPad = Utilities.dpToPx(10);
        float availW = mCardRect.width() - innerPad * 2;
        float availH = mCardRect.height() - innerPad * 2;
        float cellW = availW / cols;
        float cellH = availH / rows;
        float iconSize = Math.min(cellW, cellH) * 0.72f;

        Context ctx = host.getContext();
        for (int i = 0; i < largeSlots; i++) {
            int col = i % cols;
            int row = i / cols;
            float cx = mCardRect.left + innerPad + col * cellW + cellW / 2f;
            float cy = mCardRect.top + innerPad + row * cellH + cellH / 2f;
            WorkspaceItemInfo item = apps.get(i);
            Drawable d = item.newIcon(ctx);
            if (d != null) {
                int left = Math.round(cx - iconSize / 2f);
                int top = Math.round(cy - iconSize / 2f);
                int right = Math.round(cx + iconSize / 2f);
                int bottom = Math.round(cy + iconSize / 2f);
                d.setBounds(left, top, right, bottom);
                d.draw(canvas);
                mHitTargets.add(new HitTarget(new RectF(left, top, right, bottom), item));
            }
        }

        if (hasOverflow) {
            int lastIdx = totalSlots - 1;
            int col = lastIdx % cols;
            int row = lastIdx / cols;
            float cx = mCardRect.left + innerPad + col * cellW + cellW / 2f;
            float cy = mCardRect.top + innerPad + row * cellH + cellH / 2f;
            float miniSize = iconSize * 0.42f;
            float miniGap = iconSize * 0.08f;
            int miniCount = Math.min(4, apps.size() - largeSlots);
            for (int m = 0; m < miniCount; m++) {
                int mc = m % 2;
                int mr = m / 2;
                float mx = cx + (mc == 0 ? -(miniSize / 2f + miniGap / 2f) : (miniSize / 2f + miniGap / 2f));
                float my = cy + (mr == 0 ? -(miniSize / 2f + miniGap / 2f) : (miniSize / 2f + miniGap / 2f));
                Drawable d = apps.get(largeSlots + m).newIcon(ctx);
                if (d != null) {
                    d.setBounds(
                            Math.round(mx - miniSize / 2f),
                            Math.round(my - miniSize / 2f),
                            Math.round(mx + miniSize / 2f),
                            Math.round(my + miniSize / 2f));
                    d.draw(canvas);
                }
            }
        }
    }

    public boolean handleTap(float x, float y, View host, ActivityContext activity) {
        for (HitTarget target : mHitTargets) {
            if (target.bounds.contains(x, y)) {
                activity.startActivitySafely(host, target.item.getIntent(), target.item);
                return true;
            }
        }
        return false;
    }
}
