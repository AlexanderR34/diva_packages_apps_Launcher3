/*
 * Copyright (C) 2017 The Android Open Source Project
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
package com.android.launcher3.allapps.search;

import static android.view.View.MeasureSpec.EXACTLY;
import static android.view.View.MeasureSpec.getSize;
import static android.view.View.MeasureSpec.makeMeasureSpec;

import static com.android.launcher3.icons.IconNormalizer.ICON_VISIBLE_AREA_FACTOR;

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.Selection;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.method.TextKeyListener;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroup.MarginLayoutParams;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.android.launcher3.DeviceProfile;
import com.android.launcher3.ExtendedEditText;
import com.android.launcher3.Insettable;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.allapps.AllAppsStore;
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem;
import com.android.launcher3.allapps.SearchUiManager;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.search.SearchCallback;
import com.android.launcher3.search.StringMatcherUtility;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pixel Launcher style All-apps search UI with Google 'G', matched apps prediction line,
 * and interactive segmented web search suggestion cards.
 */
public class AppsSearchContainerLayout extends ExtendedEditText
        implements SearchUiManager, SearchCallback<AdapterItem>,
        AllAppsStore.OnUpdateListener, Insettable {

    private static final String PREF_RECENT_SEARCHES = "pixel_allapps_recent_searches";

    private final ActivityContext mLauncher;
    private final AllAppsSearchBarController mSearchBarController;
    private final SpannableStringBuilder mSearchQueryBuilder;

    private ActivityAllAppsContainerView<?> mAppsView;

    // The amount of pixels to shift down and overlap with the rest of the content.
    private final int mContentOverlap;

    private final Drawable mSuperGDrawable;
    private final Drawable mPillBackground;
    private final CharSequence mDefaultHint;

    private LinearLayout mPixelSearchOverlay;
    private LinearLayout mAppsRowContainer;
    private LinearLayout mCardsContainer;

    private boolean mIsSearchActive = false;

    public boolean isSearchActive() {
        return mIsSearchActive || isFocused() || (getEditableText() != null && getEditableText().length() > 0)
                || isPixelSearchOverlayVisible();
    }

    public void exitSearchMode() {
        mIsSearchActive = false;
        setText("");
        clearFocus();
        hideKeyboard();
        hidePixelSearchOverlay();
        if (mAppsView != null) {
            if (mAppsView.getFloatingHeaderView() != null) {
                mAppsView.getFloatingHeaderView().setVisibility(VISIBLE);
            }
            if (mAppsView.getAppsRecyclerViewContainer() != null) {
                mAppsView.getAppsRecyclerViewContainer().setVisibility(VISIBLE);
            }
            if (mAppsView.getActiveRecyclerView() != null) {
                mAppsView.getActiveRecyclerView().setAlpha(1f);
            }
        }
    }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
            if (isSearchActive()) {
                exitSearchMode();
                return true;
            }
        }
        return super.onKeyPreIme(keyCode, event);
    }

    private static final java.util.concurrent.ExecutorService sSuggestExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private String mLastQuery = "";

    public AppsSearchContainerLayout(Context context) {
        this(context, null);
    }

    public AppsSearchContainerLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AppsSearchContainerLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        mLauncher = ActivityContext.lookupContext(context);
        mSearchBarController = new AllAppsSearchBarController();

        mSearchQueryBuilder = new SpannableStringBuilder();
        Selection.setSelection(mSearchQueryBuilder, 0);

        mDefaultHint = getHint() != null && getHint().length() > 0 ? getHint() : "Buscar apps...";
        setHint(mDefaultHint);

        mPillBackground = getBackground();
        mSuperGDrawable = context.getDrawable(R.drawable.ic_pixel_super_g);

        mContentOverlap =
                getResources().getDimensionPixelSize(R.dimen.all_apps_search_bar_content_overlap);

        addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (isFocused() || mIsSearchActive) {
                    updatePixelSearchOverlay(s != null ? s.toString().trim() : "");
                }
            }
        });
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        setHint(mDefaultHint);
        String q = getEditableText() != null ? getEditableText().toString().trim() : "";
        if (focused) {
            mIsSearchActive = true;
            updatePixelSearchOverlay(q);
        } else {
            if (q.isEmpty() && !mIsSearchActive) {
                setBackground(mPillBackground);
                hidePixelSearchOverlay();
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        int scrollX = getScrollX();
        int height = getHeight();

        if (mSuperGDrawable != null) {
            int gSize = Math.round(22f * density);
            int gLeft = scrollX + Math.round(16f * density);
            int gTop = (height - gSize) / 2;
            mSuperGDrawable.setBounds(gLeft, gTop, gLeft + gSize, gTop + gSize);
            mSuperGDrawable.draw(canvas);
        }
    }

    private void performWebSearch(String query) {
        String trimmed = query != null ? query.trim() : "";
        if (!trimmed.isEmpty()) {
            saveRecentSearch(trimmed);
            if (isFocused()) {
                updatePixelSearchOverlay(trimmed);
            }
        }
        try {
            if (trimmed.isEmpty()) {
                Intent googleIntent = new Intent("android.search.action.GLOBAL_SEARCH");
                googleIntent.setPackage("com.google.android.googlequicksearchbox");
                googleIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(googleIntent);
                return;
            }
            Intent intent = new Intent(Intent.ACTION_WEB_SEARCH);
            intent.putExtra(SearchManager.QUERY, trimmed);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
        } catch (Exception e) {
            try {
                String url = trimmed.isEmpty()
                        ? "https://www.google.com"
                        : "https://www.google.com/search?q=" + Uri.encode(trimmed);
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(intent);
            } catch (Exception ignored) {}
        }
    }

    private void performUrlSearch(String query, String urlPrefix) {
        String trimmed = query != null ? query.trim() : "";
        if (!trimmed.isEmpty()) {
            saveRecentSearch(trimmed);
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse(urlPrefix + Uri.encode(trimmed)));
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
        } catch (Exception e) {
            performWebSearch(trimmed);
        }
    }

    private List<String> getRecentSearches() {
        SharedPreferences prefs = LauncherPrefs.getPrefs(getContext());
        String raw = prefs.getString(PREF_RECENT_SEARCHES, null);
        List<String> list = new ArrayList<>();
        if (raw == null) {
            list.add("xperience project");
            list.add("gemini 18 months link");
            list.add("gmail");
            return list;
        }
        if (!raw.isEmpty()) {
            for (String item : raw.split("\n")) {
                String t = item.trim();
                if (!t.isEmpty() && !list.contains(t)) {
                    list.add(t);
                }
            }
        }
        return list;
    }

    private void saveRecentSearch(String query) {
        if (query == null || query.trim().isEmpty()) return;
        String clean = query.trim().replace("\n", " ");
        List<String> current = getRecentSearches();
        current.remove(clean);
        current.add(0, clean);
        while (current.size() > 5) {
            current.remove(current.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < current.size(); i++) {
            if (i > 0) sb.append("\n");
            sb.append(current.get(i));
        }
        LauncherPrefs.getPrefs(getContext()).edit()
                .putString(PREF_RECENT_SEARCHES, sb.toString()).apply();
    }

    private void ensurePixelSearchOverlay() {
        if (mPixelSearchOverlay != null || mAppsView == null) return;
        Context context = getContext();
        float density = getResources().getDisplayMetrics().density;

        mPixelSearchOverlay = new LinearLayout(context);
        mPixelSearchOverlay.setOrientation(LinearLayout.VERTICAL);
        mPixelSearchOverlay.setClickable(true);
        mPixelSearchOverlay.setFocusable(true);
        mPixelSearchOverlay.setOnTouchListener((v, e) -> true);

        int bgColor = Themes.getAttrColor(context, R.attr.popupColorPrimary);
        int solidBg = Color.rgb(Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor));
        mPixelSearchOverlay.setBackgroundColor(solidBg);

        int sidePad = Math.round(16f * density);
        mPixelSearchOverlay.setPadding(sidePad, Math.round(8f * density), sidePad, Math.round(16f * density));
        mPixelSearchOverlay.setVisibility(GONE);
        mPixelSearchOverlay.setElevation(16f * density);

        // Top row of predicted/matched local apps
        mAppsRowContainer = new LinearLayout(context);
        mAppsRowContainer.setOrientation(LinearLayout.HORIZONTAL);
        mAppsRowContainer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams appsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        appsLp.bottomMargin = Math.round(10f * density);
        mAppsRowContainer.setLayoutParams(appsLp);
        mAppsRowContainer.setVisibility(GONE);

        mCardsContainer = new LinearLayout(context);
        mCardsContainer.setOrientation(LinearLayout.VERTICAL);

        // Bottom info + gear row matching Pixel Launcher screenshot
        LinearLayout footerRow = new LinearLayout(context);
        footerRow.setOrientation(LinearLayout.HORIZONTAL);
        footerRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = Math.round(12f * density);
        footerRow.setLayoutParams(footerLp);

        int iconColor = context.getColor(R.color.materialColorOnSurfaceVariant);
        int btnSize = Math.round(32f * density);
        int btnPad = Math.round(5f * density);

        ImageView infoBtn = new ImageView(context);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(btnSize, btnSize);
        infoLp.setMarginEnd(Math.round(12f * density));
        infoBtn.setLayoutParams(infoLp);
        infoBtn.setPadding(btnPad, btnPad, btnPad, btnPad);
        Drawable infoDr = context.getDrawable(R.drawable.ic_info_no_shadow);
        if (infoDr != null) {
            infoDr = infoDr.mutate();
            infoDr.setTint(iconColor);
            infoBtn.setImageDrawable(infoDr);
        }
        infoBtn.setOnClickListener(v ->
                Toast.makeText(context, "Sugerencias de búsqueda de Diva Launcher",
                        Toast.LENGTH_SHORT).show());
        footerRow.addView(infoBtn);

        ImageView gearBtn = new ImageView(context);
        gearBtn.setLayoutParams(new LinearLayout.LayoutParams(btnSize, btnSize));
        gearBtn.setPadding(btnPad, btnPad, btnPad, btnPad);
        Drawable gearDr = context.getDrawable(R.drawable.ic_setting);
        if (gearDr != null) {
            gearDr = gearDr.mutate();
            gearDr.setTint(iconColor);
            gearBtn.setImageDrawable(gearDr);
        }
        gearBtn.setOnClickListener(v -> {
            LauncherPrefs.getPrefs(context).edit()
                    .putString(PREF_RECENT_SEARCHES, "").apply();
            updatePixelSearchOverlay(
                    getEditableText() != null ? getEditableText().toString().trim() : "");
            Toast.makeText(context, "Historial de búsqueda borrado", Toast.LENGTH_SHORT).show();
        });
        footerRow.addView(gearBtn);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        LinearLayout scrollContent = new LinearLayout(context);
        scrollContent.setOrientation(LinearLayout.VERTICAL);
        scrollContent.addView(mAppsRowContainer);
        scrollContent.addView(mCardsContainer);
        scrollContent.addView(footerRow);
        scrollView.addView(scrollContent, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mPixelSearchOverlay.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        android.widget.RelativeLayout.LayoutParams overlayLp =
                new android.widget.RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
        overlayLp.topMargin = Math.round(100f * density);
        mAppsView.addView(mPixelSearchOverlay, overlayLp);
    }

    private void renderMatchedApps(String query) {
        if (mAppsRowContainer == null) return;
        mAppsRowContainer.removeAllViews();
        if (mAppsView == null || mAppsView.getAppsStore() == null) {
            mAppsRowContainer.setVisibility(GONE);
            return;
        }

        Context context = getContext();
        float density = getResources().getDisplayMetrics().density;
        AppInfo[] allApps = mAppsView.getAppsStore().getApps();
        if (allApps == null || allApps.length == 0) {
            mAppsRowContainer.setVisibility(GONE);
            return;
        }

        List<AppInfo> matched = new ArrayList<>();
        if (TextUtils.isEmpty(query)) {
            // Show top 5 predicted/suggested apps when query is empty!
            for (AppInfo info : allApps) {
                if (info != null && info.title != null) {
                    matched.add(info);
                    if (matched.size() >= 5) break;
                }
            }
        } else {
            String qLower = query.toLowerCase().trim();
            StringMatcherUtility.StringMatcher matcher =
                    StringMatcherUtility.StringMatcher.getInstance();
            for (AppInfo info : allApps) {
                if (info != null && info.title != null) {
                    if (StringMatcherUtility.matches(qLower, info.title.toString(), matcher)) {
                        matched.add(info);
                        if (matched.size() >= 5) break;
                    }
                }
            }
        }

        if (matched.isEmpty()) {
            mAppsRowContainer.setVisibility(GONE);
            return;
        }

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setColor(Themes.getAttrColor(context, R.attr.popupColorPrimary));
        cardBg.setCornerRadius(24f * density);
        mAppsRowContainer.setBackground(cardBg);
        int padH = Math.round(10f * density);
        int padV = Math.round(12f * density);
        mAppsRowContainer.setPadding(padH, padV, padH, padV);

        int textColor = Themes.getAttrColor(context, android.R.attr.textColorPrimary);
        int iconSize = Math.round(44f * density);

        for (final AppInfo info : matched) {
            LinearLayout item = new LinearLayout(context);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            item.setLayoutParams(itemLp);

            ImageView iconView = new ImageView(context);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
            iconView.setLayoutParams(iconLp);
            iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Drawable appIcon = info.newIcon(context);
            iconView.setImageDrawable(appIcon);
            item.addView(iconView);

            TextView titleView = new TextView(context);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.topMargin = Math.round(4f * density);
            titleView.setLayoutParams(titleLp);
            titleView.setText(info.title);
            titleView.setTextColor(textColor);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(Gravity.CENTER);
            item.addView(titleView);

            item.setOnClickListener(v -> {
                Intent intent = info.getIntent();
                if (intent != null) {
                    mLauncher.startActivitySafely(v, intent, info);
                }
            });

            mAppsRowContainer.addView(item);
        }

        mAppsRowContainer.setVisibility(VISIBLE);
    }

    private void updatePixelSearchOverlay(String query) {
        if (mAppsView == null) return;
        ensurePixelSearchOverlay();
        if (mPixelSearchOverlay == null || mCardsContainer == null) return;

        Context context = getContext();
        float density = getResources().getDisplayMetrics().density;
        mCardsContainer.removeAllViews();

        mLastQuery = query;
        renderMatchedApps(query);

        List<SearchCardItem> cardItems = new ArrayList<>();
        if (query.isEmpty()) {
            for (String recent : getRecentSearches()) {
                cardItems.add(new SearchCardItem(
                        recent, R.drawable.ic_pixel_history_clock, recent,
                        () -> performWebSearch(recent)));
            }
            renderCardItems(cardItems);
        } else {
            // Immediate cards (recent matches + direct google search)
            for (String recent : getRecentSearches()) {
                if (recent.toLowerCase().contains(query.toLowerCase())) {
                    cardItems.add(new SearchCardItem(
                            recent, R.drawable.ic_pixel_history_clock, recent,
                            () -> performWebSearch(recent)));
                }
            }
            cardItems.add(new SearchCardItem(
                    "Buscar \"" + query + "\" en Google",
                    R.drawable.ic_pixel_super_g,
                    query,
                    () -> performWebSearch(query)));
            cardItems.add(new SearchCardItem(
                    "Buscar \"" + query + "\" en YouTube",
                    R.drawable.ic_allapps_search,
                    query,
                    () -> performUrlSearch(query, "https://www.youtube.com/results?search_query=")));
            cardItems.add(new SearchCardItem(
                    "Buscar \"" + query + "\" en Play Store",
                    R.drawable.ic_allapps_search,
                    query,
                    () -> performUrlSearch(query, "market://search?q=")));
            renderCardItems(cardItems);

            // Fetch live predictive suggestions from Google Suggest API
            final String currentQ = query;
            sSuggestExecutor.execute(() -> {
                try {
                    String enc = java.net.URLEncoder.encode(currentQ, "UTF-8");
                    java.net.URL url = new java.net.URL(
                            "https://suggestqueries.google.com/complete/search?client=firefox&q=" + enc);
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(3000);
                    conn.setReadTimeout(3000);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)");
                    if (conn.getResponseCode() == 200) {
                        java.io.BufferedReader reader = new java.io.BufferedReader(
                                new java.io.InputStreamReader(conn.getInputStream()));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) {
                            sb.append(line);
                        }
                        reader.close();
                        org.json.JSONArray rootArray = new org.json.JSONArray(sb.toString());
                        if (rootArray.length() > 1) {
                            org.json.JSONArray suggestions = rootArray.getJSONArray(1);
                            final List<SearchCardItem> dynamicItems = new ArrayList<>();
                            for (int i = 0; i < Math.min(suggestions.length(), 6); i++) {
                                String s = suggestions.getString(i);
                                dynamicItems.add(new SearchCardItem(
                                        s, R.drawable.ic_allapps_search, s,
                                        () -> performWebSearch(s)));
                            }
                            dynamicItems.add(new SearchCardItem(
                                    "Buscar \"" + currentQ + "\" en Google",
                                    R.drawable.ic_pixel_super_g,
                                    currentQ,
                                    () -> performWebSearch(currentQ)));

                            post(() -> {
                                if (currentQ.equals(mLastQuery)) {
                                    renderMatchedApps(currentQ);
                                    renderCardItems(dynamicItems);
                                }
                            });
                        }
                    }
                    conn.disconnect();
                } catch (Exception e) {
                    android.util.Log.d("AppsSearch", "Suggest error: " + e.getMessage());
                }
            });
        }
    }

    private void renderCardItems(List<SearchCardItem> cardItems) {
        if (mCardsContainer == null) return;
        Context context = getContext();
        float density = getResources().getDisplayMetrics().density;
        mCardsContainer.removeAllViews();

        float rOuter = 24f * density;
        float rInner = 4f * density;
        int cardBgColor = Themes.getAttrColor(context, R.attr.popupColorPrimary);
        int textColor = Themes.getAttrColor(context, android.R.attr.textColorPrimary);
        int gapPx = Math.round(2f * density);

        int total = cardItems.size();
        for (int i = 0; i < total; i++) {
            final SearchCardItem item = cardItems.get(i);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int padH = Math.round(16f * density);
            int padV = Math.round(14f * density);
            row.setPadding(padH, padV, padH, padV);

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(cardBgColor);
            float tl = (i == 0) ? rOuter : rInner;
            float tr = tl;
            float bl = (i == total - 1) ? rOuter : rInner;
            float br = bl;
            bg.setCornerRadii(new float[]{tl, tr, tl, tr, br, br, bl, bl});
            row.setBackground(bg);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < total - 1) {
                rowLp.bottomMargin = gapPx;
            }
            row.setLayoutParams(rowLp);

            // Left circular icon badge
            FrameLayout badge = new FrameLayout(context);
            int badgeSize = Math.round(32f * density);
            badge.setLayoutParams(new LinearLayout.LayoutParams(badgeSize, badgeSize));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setShape(GradientDrawable.OVAL);
            badgeBg.setColor(0xFF0E0F0C);
            badge.setBackground(badgeBg);

            ImageView leftIcon = new ImageView(context);
            int iconSize = Math.round(18f * density);
            FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                    iconSize, iconSize, Gravity.CENTER);
            leftIcon.setLayoutParams(iconLp);
            Drawable d = context.getDrawable(item.iconRes);
            if (d != null) {
                d = d.mutate();
                if (item.iconRes != R.drawable.ic_pixel_super_g) {
                    d.setTint(textColor);
                }
                leftIcon.setImageDrawable(d);
            }
            badge.addView(leftIcon);
            row.addView(badge);

            // Middle label
            TextView tv = new TextView(context);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tvLp.setMarginStart(Math.round(16f * density));
            tvLp.setMarginEnd(Math.round(12f * density));
            tv.setLayoutParams(tvLp);
            tv.setText(item.title);
            tv.setTextColor(textColor);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            tv.setSingleLine(true);
            row.addView(tv);

            // Right diagonal arrow button
            ImageView arrow = new ImageView(context);
            int arrowSize = Math.round(28f * density);
            int arrowPad = Math.round(4f * density);
            arrow.setLayoutParams(new LinearLayout.LayoutParams(arrowSize, arrowSize));
            arrow.setPadding(arrowPad, arrowPad, arrowPad, arrowPad);
            Drawable arrowDr = context.getDrawable(R.drawable.ic_pixel_arrow_insert);
            if (arrowDr != null) {
                arrowDr = arrowDr.mutate();
                arrowDr.setTint(textColor);
                arrow.setImageDrawable(arrowDr);
            }
            arrow.setOnClickListener(v -> {
                setText(item.fillQuery);
                setSelection(item.fillQuery.length());
            });
            row.addView(arrow);

            row.setOnClickListener(v -> item.onClick.run());
            mCardsContainer.addView(row);
        }

        // Position overlay cleanly directly below search bar
        android.widget.RelativeLayout.LayoutParams overlayLp =
                (android.widget.RelativeLayout.LayoutParams) mPixelSearchOverlay.getLayoutParams();
        int topOffset;
        if (mAppsView != null) {
            int[] pos = new int[2];
            getLocationInWindow(pos);
            int[] appsPos = new int[2];
            mAppsView.getLocationInWindow(appsPos);
            int searchBarBottomInApps = (pos[1] - appsPos[1]) + getHeight();
            topOffset = searchBarBottomInApps + Math.round(8f * density);
        } else {
            topOffset = getBottom() + Math.round(8f * density);
        }
        overlayLp.topMargin = topOffset;
        overlayLp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        mPixelSearchOverlay.setLayoutParams(overlayLp);

        boolean hasApps = mAppsRowContainer != null && mAppsRowContainer.getVisibility() == VISIBLE;
        boolean showOverlay = (total > 0 || hasApps || isSearchActive());
        mPixelSearchOverlay.setVisibility(showOverlay ? VISIBLE : GONE);
        if (showOverlay) {
            mPixelSearchOverlay.bringToFront();
            if (mAppsView != null) {
                if (mAppsView.getFloatingHeaderView() != null) {
                    mAppsView.getFloatingHeaderView().setVisibility(GONE);
                }
                if (mAppsView.getAppsRecyclerViewContainer() != null) {
                    mAppsView.getAppsRecyclerViewContainer().setVisibility(GONE);
                }
            }
        } else {
            if (mAppsView != null) {
                if (mAppsView.getFloatingHeaderView() != null) {
                    mAppsView.getFloatingHeaderView().setVisibility(VISIBLE);
                }
                if (mAppsView.getAppsRecyclerViewContainer() != null) {
                    mAppsView.getAppsRecyclerViewContainer().setVisibility(VISIBLE);
                }
            }
        }

        if (mAppsView != null && mAppsView.getActiveRecyclerView() != null) {
            mAppsView.getActiveRecyclerView().setAlpha(1f);
        }
    }

    public boolean isPixelSearchOverlayVisible() {
        return mPixelSearchOverlay != null && mPixelSearchOverlay.getVisibility() == VISIBLE;
    }

    public void hidePixelSearchOverlay() {
        if (mPixelSearchOverlay != null) {
            mPixelSearchOverlay.setVisibility(GONE);
        }
        if (mAppsRowContainer != null) {
            mAppsRowContainer.removeAllViews();
            mAppsRowContainer.setVisibility(GONE);
        }
        if (mAppsView != null) {
            if (mAppsView.getFloatingHeaderView() != null) {
                mAppsView.getFloatingHeaderView().setVisibility(VISIBLE);
            }
            if (mAppsView.getAppsRecyclerViewContainer() != null) {
                mAppsView.getAppsRecyclerViewContainer().setVisibility(VISIBLE);
            }
            if (mAppsView.getActiveRecyclerView() != null) {
                mAppsView.getActiveRecyclerView().setAlpha(1f);
            }
        }
    }

    private static class SearchCardItem {
        final String title;
        final int iconRes;
        final String fillQuery;
        final Runnable onClick;

        SearchCardItem(String title, int iconRes, String fillQuery, Runnable onClick) {
            this.title = title;
            this.iconRes = iconRes;
            this.fillQuery = fillQuery;
            this.onClick = onClick;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mAppsView.getAppsStore().addUpdateListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mAppsView.getAppsStore().removeUpdateListener(this);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int myRequestedWidth = getSize(widthMeasureSpec);
        int parentWidth = myRequestedWidth;
        if (mAppsView != null && mAppsView.getWidth() > 0) {
            parentWidth = mAppsView.getWidth();
        }
        float density = getResources().getDisplayMetrics().density;
        int marginH = Math.round(16f * density);
        int myWidth = parentWidth - (marginH * 2);
        if (myWidth <= 0) {
            myWidth = myRequestedWidth;
        }
        super.onMeasure(makeMeasureSpec(myWidth, EXACTLY), heightMeasureSpec);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);

        View parent = (View) getParent();
        if (parent != null) {
            int availableWidth = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            int myWidth = right - left;
            int expectedLeft = parent.getPaddingLeft() + (availableWidth - myWidth) / 2;
            int shift = expectedLeft - left;
            setTranslationX(shift);
        }
    }

    @Override
    public void initializeSearch(ActivityAllAppsContainerView<?> appsView) {
        mAppsView = appsView;
        mSearchBarController.initialize(
                new DefaultAppSearchAlgorithm(getContext(), mLauncher.getUiExecutor(), true),
                this, mLauncher, this);
        setOnEditorActionListener((v, actionId, event) -> {
            String query = Utilities.trim(getEditableText().toString());
            if (!query.isEmpty()) {
                saveRecentSearch(query);
                updatePixelSearchOverlay(query);
                hideKeyboard();
                return true;
            }
            return false;
        });
    }

    @Override
    public void onAppsUpdated() {
        mSearchBarController.refreshSearchResult();
    }

    @Override
    public void resetSearch() {
        mSearchBarController.reset();
        setHint("");
        setBackground(mPillBackground);
        exitSearchMode();
    }

    @Override
    public boolean isSearchQueryEmpty() {
        String query = Utilities.trim(getEditableText().toString());
        return query.isEmpty();
    }

    @Override
    public void preDispatchKeyEvent(KeyEvent event) {
        // Determine if the key event was actual text, if so, focus the search bar and then dispatch
        // the key normally so that it can process this key event
        if (!mSearchBarController.isSearchFieldFocused() &&
                event.getAction() == KeyEvent.ACTION_DOWN) {
            final int unicodeChar = event.getUnicodeChar();
            final boolean isKeyNotWhitespace = unicodeChar > 0 &&
                    !Character.isWhitespace(unicodeChar) && !Character.isSpaceChar(unicodeChar);
            if (isKeyNotWhitespace) {
                boolean gotKey = TextKeyListener.getInstance().onKeyDown(this, mSearchQueryBuilder,
                        event.getKeyCode(), event);
                if (gotKey && mSearchQueryBuilder.length() > 0) {
                    mSearchBarController.focusSearchField();
                }
            }
        }
    }

    @Override
    public void onSearchResult(String query, ArrayList<AdapterItem> items) {
        if (items != null) {
            mAppsView.setSearchResults(items);
            if (isFocused()) {
                updatePixelSearchOverlay(query != null ? query.trim() : "");
            }
        }
    }

    @Override
    public void clearSearchResult() {
        // Clear the search query
        mSearchQueryBuilder.clear();
        mSearchQueryBuilder.clearSpans();
        Selection.setSelection(mSearchQueryBuilder, 0);
        mAppsView.onClearSearchResult();
        if (isFocused()) {
            updatePixelSearchOverlay("");
        } else {
            hidePixelSearchOverlay();
        }
    }

    @Override
    public void setInsets(Rect insets) {
        MarginLayoutParams mlp = (MarginLayoutParams) getLayoutParams();
        mlp.topMargin = insets.top;
        requestLayout();
    }

    @Override
    public ExtendedEditText getEditText() {
        return this;
    }
}
