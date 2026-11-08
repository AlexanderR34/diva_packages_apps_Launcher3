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
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.Selection;
import android.text.SpannableStringBuilder;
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
import com.android.launcher3.search.SearchCallback;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pixel Launcher style All-apps search UI with Google 'G', Mic, Lens, and interactive
 * segmented search history & web search suggestion cards.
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
    private final Drawable mMicDrawable;
    private final Drawable mLensDrawable;
    private final Drawable mSparkleDrawable;
    private final Drawable mPillBackground;
    private final CharSequence mDefaultHint;

    private LinearLayout mPixelSearchOverlay;
    private LinearLayout mCardsContainer;

    private static final java.util.concurrent.ExecutorService sSuggestExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private String mLastQuery = "";
    private android.speech.SpeechRecognizer mSpeechRecognizer;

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
        int iconTint = context.getColor(R.color.materialColorOnSurface);
        mSuperGDrawable = context.getDrawable(R.drawable.ic_pixel_super_g);
        mSparkleDrawable = context.getDrawable(R.drawable.ic_pixel_ai_search);
        if (mSparkleDrawable != null) {
            mSparkleDrawable.mutate().setTint(iconTint);
        }
        mMicDrawable = context.getDrawable(R.drawable.ic_pixel_mic);
        if (mMicDrawable != null) {
            mMicDrawable.mutate().setTint(iconTint);
        }
        mLensDrawable = context.getDrawable(R.drawable.ic_pixel_lens);
        if (mLensDrawable != null) {
            mLensDrawable.mutate().setTint(iconTint);
        }

        mContentOverlap =
                getResources().getDimensionPixelSize(R.dimen.all_apps_search_bar_content_overlap);

        addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (isFocused()) {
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
            updatePixelSearchOverlay(q);
        } else {
            if (q.isEmpty()) {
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
        int width = getWidth();
        int height = getHeight();

        if (mSuperGDrawable != null) {
            int gSize = Math.round(22f * density);
            int gLeft = scrollX + Math.round(16f * density);
            int gTop = (height - gSize) / 2;
            mSuperGDrawable.setBounds(gLeft, gTop, gLeft + gSize, gTop + gSize);
            mSuperGDrawable.draw(canvas);
        }

        int iconSize = Math.round(22f * density);
        int iconSize = Math.round(20f * density);
        int iconTop = (height - iconSize) / 2;
        if (mLensDrawable != null) {
            int lensLeft = scrollX + width - Math.round(34f * density);
            mLensDrawable.setBounds(lensLeft, iconTop, lensLeft + iconSize, iconTop + iconSize);
            mLensDrawable.draw(canvas);
        }
        if (mMicDrawable != null) {
            int micLeft = scrollX + width - Math.round(72f * density);
            int micLeft = scrollX + width - Math.round(68f * density);
            mMicDrawable.setBounds(micLeft, iconTop, micLeft + iconSize, iconTop + iconSize);
            mMicDrawable.draw(canvas);
        }
        if (mLensDrawable != null) {
            int lensLeft = scrollX + width - Math.round(36f * density);
            mLensDrawable.setBounds(lensLeft, iconTop, lensLeft + iconSize, iconTop + iconSize);
            mLensDrawable.draw(canvas);
        if (mSparkleDrawable != null) {
            int spLeft = scrollX + width - Math.round(102f * density);
            mSparkleDrawable.setBounds(spLeft, iconTop, spLeft + iconSize, iconTop + iconSize);
            mSparkleDrawable.draw(canvas);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float density = getResources().getDisplayMetrics().density;
            float x = event.getX();
            int width = getWidth();
            if (x >= width - 44f * density) {
            if (x >= width - 38f * density) {
                launchGoogleLens();
                return true;
            } else if (x >= width - 82f * density) {
            } else if (x >= width - 72f * density) {
                launchVoiceSearch();
                return true;
            } else if (x >= width - 108f * density) {
                launchAiSearch();
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    private void launchAiSearch() {
        try {
            Intent googleIntent = new Intent("android.search.action.GLOBAL_SEARCH");
            googleIntent.setPackage("com.google.android.googlequicksearchbox");
            googleIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(googleIntent);
        } catch (Exception e) {
            performWebSearch("");
        }
    }

    private void launchVoiceSearch() {
        Context ctx = getContext();
        try {
            if (android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)) {
                if (mSpeechRecognizer != null) {
                    try { mSpeechRecognizer.destroy(); } catch (Exception ignored) {}
                }
                mSpeechRecognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(ctx);
                Intent sttIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                sttIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                sttIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                mSpeechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
                    @Override public void onReadyForSpeech(android.os.Bundle params) {
                        setHint("Escuchando...");
                    }
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {}
                    @Override public void onError(int error) {
                        setHint(mDefaultHint);
                    }
                    @Override public void onResults(android.os.Bundle results) {
                        setHint(mDefaultHint);
                        ArrayList<String> matches = results.getStringArrayList(
                                android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            setText(matches.get(0));
                            setSelection(matches.get(0).length());
                        }
                    }
                    @Override public void onPartialResults(android.os.Bundle partialResults) {
                        ArrayList<String> matches = partialResults.getStringArrayList(
                                android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            setText(matches.get(0));
                            setSelection(matches.get(0).length());
                        }
                    }
                    @Override public void onEvent(int eventType, android.os.Bundle params) {}
                });
                mSpeechRecognizer.startListening(sttIntent);
                return;
            }
        } catch (Exception ignored) {}

        try {
            Intent voiceIntent = new Intent(RecognizerIntent.ACTION_WEB_SEARCH);
            voiceIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH);
            voiceIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(voiceIntent);
            ctx.startActivity(voiceIntent);
        } catch (Exception e) {
            performWebSearch("");
        }
    }

    private void launchGoogleLens() {
        try {
            Intent lensIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens"));
            lensIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(lensIntent);
        } catch (Exception e) {
            try {
                Intent marketIntent = getContext().getPackageManager()
                        .getLaunchIntentForPackage("com.google.ar.lens");
                if (marketIntent != null) {
                    marketIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(marketIntent);
                } else {
                    performWebSearch("");
                }
            } catch (Exception ignored) {}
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
        int sidePad = Math.round(16f * density);
        mPixelSearchOverlay.setPadding(sidePad, 0, sidePad, Math.round(16f * density));
        mPixelSearchOverlay.setVisibility(GONE);
        mPixelSearchOverlay.setElevation(8f * density);

        mCardsContainer = new LinearLayout(context);
        mCardsContainer.setOrientation(LinearLayout.VERTICAL);
        mPixelSearchOverlay.addView(mCardsContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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

        mPixelSearchOverlay.addView(footerRow);

        android.widget.RelativeLayout.LayoutParams overlayLp =
                new android.widget.RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        overlayLp.topMargin = Math.round(218f * density);
        mAppsView.addView(mPixelSearchOverlay, overlayLp);
    }

    private void updatePixelSearchOverlay(String query) {
        if (mAppsView == null) return;
        ensurePixelSearchOverlay();
        if (mPixelSearchOverlay == null || mCardsContainer == null) return;

        Context context = getContext();
        float density = getResources().getDisplayMetrics().density;
        mCardsContainer.removeAllViews();

        mLastQuery = query;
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

        // Position overlay cleanly below search bar or predictions
        android.widget.RelativeLayout.LayoutParams overlayLp =
                (android.widget.RelativeLayout.LayoutParams) mPixelSearchOverlay.getLayoutParams();
        boolean queryEmpty = mLastQuery == null || mLastQuery.isEmpty();
        int topOffset;
        if (queryEmpty) {
            topOffset = getBottom() + Math.round(116f * density);
        } else {
            topOffset = getBottom() + Math.round(10f * density);
        }
        overlayLp.topMargin = topOffset;
        mPixelSearchOverlay.setLayoutParams(overlayLp);
        mPixelSearchOverlay.setVisibility(total > 0 ? VISIBLE : GONE);
        mPixelSearchOverlay.bringToFront();

        // When focused with empty query, hide main A-Z recycler below the top prediction row
        // so it looks clean like Pixel Launcher screenshot 2
        if (mAppsView.getActiveRecyclerView() != null && query.isEmpty()) {
            mAppsView.getActiveRecyclerView().setAlpha(0.12f);
        } else if (mAppsView.getActiveRecyclerView() != null) {
            mAppsView.getActiveRecyclerView().setAlpha(1f);
        }
    }

    private void hidePixelSearchOverlay() {
        if (mPixelSearchOverlay != null) {
            mPixelSearchOverlay.setVisibility(GONE);
        }
        if (mAppsView != null && mAppsView.getActiveRecyclerView() != null) {
            mAppsView.getActiveRecyclerView().setAlpha(1f);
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
        hidePixelSearchOverlay();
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
