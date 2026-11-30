/*
 * Copyright (C) 2026 Project Diva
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

package com.android.launcher3.allapps;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.PagedView;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.pageindicators.PageIndicatorDots;
import com.android.launcher3.touch.CustomActionsListener;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Samsung One UI-style horizontal paged app drawer container.
 */
public class AllAppsHorizontalPager extends PagedView<PageIndicatorDots> {

    private ActivityContext mActivityContext;
    private AlphabeticalAppsList mApps;
    private OnClickListener mIconClickListener;
    private OnLongClickListener mIconLongClickListener;
    @Nullable private CustomActionsListener mCustomActionsListener;
    private int mLastMeasuredWidth = 0;
    private int mLastMeasuredHeight = 0;

    public AllAppsHorizontalPager(Context context) {
        this(context, null);
    }

    public AllAppsHorizontalPager(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AllAppsHorizontalPager(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && ev.getY() < getPaddingTop()) {
            return false;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && ev.getY() < getPaddingTop()) {
            return false;
        }
        return super.onTouchEvent(ev);
    }

    public void setup(
            ActivityContext activityContext,
            AlphabeticalAppsList apps,
            OnClickListener clickListener,
            OnLongClickListener longClickListener,
            @Nullable CustomActionsListener customActionsListener,
            PageIndicatorDots pageIndicator) {
        mActivityContext = activityContext;
        mApps = apps;
        mIconClickListener = clickListener;
        mIconLongClickListener = longClickListener;
        mCustomActionsListener = customActionsListener;
        mPageIndicator = pageIndicator;
        rebuildPages();
    }

    public void rebuildPages() {
        if (mActivityContext == null || mApps == null) {
            return;
        }
        removeAllViews();

        List<AppInfo> appInfos = new ArrayList<>();
        for (BaseAllAppsAdapter.AdapterItem item : mApps.getAdapterItems()) {
            if (item != null && item.itemInfo instanceof AppInfo info) {
                appInfos.add(info);
            }
        }

        DeviceProfile dp = mActivityContext.getDeviceProfile();
        int cols = 4;
        int rows = 4;
        int perPage = cols * rows;
        int hPad = Utilities.dpToPx(8);
        int vPad = Utilities.dpToPx(12);

        LayoutInflater inflater = LayoutInflater.from(getContext());
        int iconLayout = dp.inv.enableTwoLinesInAllApps
                ? R.layout.all_apps_icon_twoline
                : R.layout.all_apps_icon;

        int total = appInfos.size();
        int pageCount = Math.max(1, (total + perPage - 1) / perPage);

        for (int p = 0; p < pageCount; p++) {
            LinearLayout page = new LinearLayout(getContext());
            page.setOrientation(LinearLayout.VERTICAL);
            page.setWeightSum(rows);
            page.setPadding(hPad, vPad, hPad, vPad);
            page.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            int start = p * perPage;
            int end = Math.min(total, start + perPage);

            for (int r = 0; r < rows; r++) {
                int rowStart = start + r * cols;
                LinearLayout rowLayout = new LinearLayout(getContext());
                rowLayout.setOrientation(LinearLayout.HORIZONTAL);
                rowLayout.setGravity(Gravity.CENTER_VERTICAL);
                rowLayout.setWeightSum(cols);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                page.addView(rowLayout, rowLp);

                if (rowStart >= end) {
                    continue;
                }
                for (int c = 0; c < cols; c++) {
                    int idx = rowStart + c;
                    if (idx < end) {
                        BubbleTextView icon = (BubbleTextView) inflater.inflate(
                                iconLayout, rowLayout, false);
                        icon.setLongPressTimeoutFactor(1f);
                        icon.setOnClickListener(mIconClickListener);
                        icon.setOnLongClickListener(mIconLongClickListener);
                        if (mCustomActionsListener != null) {
                            icon.setCustomActionsListener(mCustomActionsListener);
                        }
                        icon.applyFromApplicationInfo(appInfos.get(idx));
                        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                        cellLp.gravity = Gravity.CENTER;
                        rowLayout.addView(icon, cellLp);
                    } else {
                        android.view.View spacer = new android.view.View(getContext());
                        rowLayout.addView(spacer, new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    }
                }
            }
            addView(page);
        }

        if (mPageIndicator != null) {
            mPageIndicator.setMarkersCount(getChildCount());
            mPageIndicator.setActiveMarker(Math.min(getCurrentPage(), getChildCount() - 1));
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && (w != mLastMeasuredWidth || h != mLastMeasuredHeight)) {
            mLastMeasuredWidth = w;
            mLastMeasuredHeight = h;
            post(this::rebuildPages);
        }
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (mPageIndicator != null) {
            mPageIndicator.setScroll(getScrollX(), computeMaxScroll());
        }
    }

    @Override
    protected void notifyPageSwitchListener(int prevPage) {
        super.notifyPageSwitchListener(prevPage);
        if (mPageIndicator != null) {
            mPageIndicator.setActiveMarker(getCurrentPage());
        }
    }
}
