/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.launcher3.smartspace;

import android.app.smartspace.SmartspaceAction;
import android.app.smartspace.SmartspaceConfig;
import android.app.smartspace.SmartspaceManager;
import android.app.smartspace.SmartspaceSession;
import android.app.smartspace.SmartspaceTarget;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.DateFormat;
import android.icu.text.DisplayContext;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.launcher3.R;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SmartspaceEnhancedView extends LinearLayout {

    private static final String TAG = "SmartspaceEnhancedView";

    private TextView mTitleView;
    private View mSubtitleContainer;
    private ImageView mSubtitleIcon;
    private TextView mSubtitleText;
    private LinearLayout mPageIndicator;

    private DateFormat mFormatter;
    private SmartspaceSession mSmartspaceSession;

    private final List<SmartspaceTarget> mEventTargets = new ArrayList<>();
    private SmartspaceTarget mWeatherTarget;
    private int mCurrentPageIndex = 0;

    private final BroadcastReceiver mTimeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateDateAndWeather();
        }
    };

    public SmartspaceEnhancedView(Context context) {
        this(context, null);
    }

    public SmartspaceEnhancedView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SmartspaceEnhancedView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mTitleView = findViewById(R.id.smartspace_title);
        mSubtitleContainer = findViewById(R.id.smartspace_subtitle_container);
        mSubtitleIcon = findViewById(R.id.smartspace_subtitle_icon);
        mSubtitleText = findViewById(R.id.smartspace_subtitle_text);
        mPageIndicator = findViewById(R.id.smartspace_page_indicator);

        setOnClickListener(v -> cycleNextPage());

        updateDateAndWeather();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_LOCALE_CHANGED);
        getContext().registerReceiver(mTimeReceiver, filter, Context.RECEIVER_EXPORTED);

        updateDateAndWeather();
        initSmartspaceSession();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        try {
            getContext().unregisterReceiver(mTimeReceiver);
        } catch (Exception ignored) {
        }

        if (mSmartspaceSession != null) {
            try {
                mSmartspaceSession.close();
            } catch (Exception ignored) {
            }
            mSmartspaceSession = null;
        }
    }

    private void updateDateAndWeather() {
        if (!mEventTargets.isEmpty() && mCurrentPageIndex > 0 && mCurrentPageIndex <= mEventTargets.size()) {
            displayEventTarget(mEventTargets.get(mCurrentPageIndex - 1));
            return;
        }

        if (mTitleView == null) return;
        try {
            mFormatter = DateFormat.getInstanceForSkeleton("EEEdMMM", Locale.getDefault());
            mFormatter.setContext(DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE);
            String dateStr = mFormatter.format(new Date());
            mTitleView.setText(dateStr);
            mTitleView.setOnClickListener(v -> openCalendar());
        } catch (Exception e) {
            Log.e(TAG, "Error formatting date", e);
        }

        if (mWeatherTarget != null && mWeatherTarget.getHeaderAction() != null) {
            SmartspaceAction header = mWeatherTarget.getHeaderAction();
            if (!TextUtils.isEmpty(header.getTitle())) {
                mSubtitleText.setText(header.getTitle());
            }
            if (mSubtitleIcon != null) {
                mSubtitleIcon.setImageTintList(null);
                if (header.getIcon() != null) {
                    Drawable icon = header.getIcon().loadDrawable(getContext());
                    if (icon != null) {
                        mSubtitleIcon.setImageDrawable(icon);
                    }
                }
                mSubtitleIcon.setVisibility(View.VISIBLE);
            }
            mSubtitleContainer.setOnClickListener(v -> launchAction(header, () -> openWeather()));
        } else {
            if (mSubtitleIcon != null) {
                mSubtitleIcon.setImageTintList(null);
            }
            mSubtitleContainer.setOnClickListener(v -> openWeather());
        }

        updateIndicators();
    }

    private void initSmartspaceSession() {
        try {
            SmartspaceManager sm = getContext().getSystemService(SmartspaceManager.class);
            if (sm != null) {
                SmartspaceConfig config = new SmartspaceConfig.Builder(getContext(), "home").build();
                mSmartspaceSession = sm.createSmartspaceSession(config);
                mSmartspaceSession.addOnTargetsAvailableListener(getContext().getMainExecutor(), this::onTargetsAvailable);
                mSmartspaceSession.requestSmartspaceUpdate();
            }
        } catch (Throwable t) {
            Log.d(TAG, "SmartspaceSession initialization skipped: " + t.getMessage());
        }
    }

    private void onTargetsAvailable(List<SmartspaceTarget> targets) {
        mEventTargets.clear();
        mWeatherTarget = null;

        if (targets != null) {
            for (SmartspaceTarget target : targets) {
                if (target == null) continue;
                if (target.getFeatureType() == SmartspaceTarget.FEATURE_WEATHER) {
                    mWeatherTarget = target;
                } else if (target.getHeaderAction() != null
                        && !TextUtils.isEmpty(target.getHeaderAction().getTitle())) {
                    mEventTargets.add(target);
                }
            }
        }

        if (!mEventTargets.isEmpty()) {
            mCurrentPageIndex = 1;
            displayEventTarget(mEventTargets.get(0));
        } else {
            mCurrentPageIndex = 0;
            updateDateAndWeather();
        }
    }

    private void displayEventTarget(SmartspaceTarget target) {
        if (target == null || target.getHeaderAction() == null) {
            updateDateAndWeather();
            return;
        }

        SmartspaceAction header = target.getHeaderAction();
        mTitleView.setText(header.getTitle());
        mTitleView.setOnClickListener(v -> launchAction(header, null));

        if (!TextUtils.isEmpty(header.getSubtitle())) {
            mSubtitleText.setText(header.getSubtitle());
            mSubtitleContainer.setVisibility(View.VISIBLE);
        } else {
            mSubtitleContainer.setVisibility(View.GONE);
        }

        if (header.getIcon() != null && mSubtitleIcon != null) {
            Drawable icon = header.getIcon().loadDrawable(getContext());
            if (icon != null) {
                mSubtitleIcon.setImageDrawable(icon);
                mSubtitleIcon.setVisibility(View.VISIBLE);
            }
        } else if (mSubtitleIcon != null) {
            mSubtitleIcon.setVisibility(View.GONE);
        }

        mSubtitleContainer.setOnClickListener(v -> launchAction(header, null));
        updateIndicators();
    }

    private void cycleNextPage() {
        int totalPages = 1 + mEventTargets.size();
        if (totalPages <= 1) return;

        mCurrentPageIndex = (mCurrentPageIndex + 1) % totalPages;
        if (mCurrentPageIndex == 0) {
            updateDateAndWeather();
        } else {
            displayEventTarget(mEventTargets.get(mCurrentPageIndex - 1));
        }
    }

    private void updateIndicators() {
        if (mPageIndicator == null) return;
        int totalPages = 1 + mEventTargets.size();
        if (totalPages <= 1) {
            mPageIndicator.setVisibility(View.GONE);
            return;
        }

        mPageIndicator.setVisibility(View.VISIBLE);
        mPageIndicator.removeAllViews();

        int density = (int) getResources().getDisplayMetrics().density;
        int dotSize = 6 * density;
        int dotMargin = 3 * density;

        for (int i = 0; i < totalPages; i++) {
            View dot = new View(getContext());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    i == mCurrentPageIndex ? dotSize * 2 : dotSize, dotSize);
            lp.setMargins(dotMargin, 0, dotMargin, 0);
            dot.setLayoutParams(lp);

            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.RECTANGLE);
            gd.setCornerRadius(dotSize / 2f);
            gd.setColor(i == mCurrentPageIndex ? Color.WHITE : 0x80FFFFFF);
            dot.setBackground(gd);

            final int page = i;
            dot.setOnClickListener(v -> {
                mCurrentPageIndex = page;
                if (mCurrentPageIndex == 0) {
                    updateDateAndWeather();
                } else {
                    displayEventTarget(mEventTargets.get(mCurrentPageIndex - 1));
                }
            });

            mPageIndicator.addView(dot);
        }
    }

    private void launchAction(SmartspaceAction action, Runnable fallback) {
        if (action != null) {
            try {
                if (action.getIntent() != null) {
                    getContext().startActivity(action.getIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                }
                if (action.getPendingIntent() != null) {
                    action.getPendingIntent().send();
                    return;
                }
            } catch (Exception e) {
                Log.w(TAG, "Error launching smartspace action", e);
            }
        }
        if (fallback != null) {
            fallback.run();
        }
    }

    private void openCalendar() {
        try {
            long millis = System.currentTimeMillis();
            Uri.Builder builder = CalendarContract.CONTENT_URI.buildUpon();
            builder.appendPath("time");
            ContentUris.appendId(builder, millis);
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setData(builder.build())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
        } catch (Exception e) {
            try {
                Intent intent = new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_APP_CALENDAR)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(intent);
            } catch (Exception e2) {
                try {
                    Intent intent = new Intent(AlarmClock.ACTION_SHOW_ALARMS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(intent);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void openWeather() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("dynact://velour/weather/ProxyActivity"));
            intent.setComponent(new ComponentName("com.google.android.googlequicksearchbox",
                    "com.google.android.apps.search.weather.WeatherExportedActivity"));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
        } catch (Exception e) {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setData(Uri.parse("https://www.google.com/search?q=weather"));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(intent);
            } catch (Exception ignored) {
            }
        }
    }
}
