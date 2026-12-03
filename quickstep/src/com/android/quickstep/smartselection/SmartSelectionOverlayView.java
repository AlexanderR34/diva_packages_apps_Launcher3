/*
 * Copyright (C) 2026 The XPerience Project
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

package com.android.quickstep.smartselection;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.R;
import com.android.quickstep.views.RecentsView;
import com.android.quickstep.views.TaskContainer;

import java.util.ArrayList;
import java.util.List;

/**
 * Interactive visual overlay rendered on top of TaskThumbnailView for selecting,
 * copying, saving, and sharing detected text and image blocks.
 */
public class SmartSelectionOverlayView extends FrameLayout {

    private static final int TAG_OVERLAY_ID = 0x7f099999;

    private final Paint mHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mUnselectedBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSelectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final List<SmartSelectionEngine.SmartToken> mTokens = new ArrayList<>();
    private final List<SmartSelectionEngine.SmartToken> mSelectedTokens = new ArrayList<>();
    private float mDownX;
    private float mDownY;
    private int mDragStartTextIndex = -1;
    private boolean mIsDragSelecting = false;

    private LinearLayout mActionBar;
    private View mBtnCopy;
    private View mBtnSave;
    private View mBtnShare;
    private View mBtnSearch;

    private final RectF mTempRect = new RectF();
    private final Path mSpotlightPath = new Path();
    @Nullable private TaskContainer mContainer;

    public SmartSelectionOverlayView(@NonNull Context context) {
        this(context, null);
    }

    public SmartSelectionOverlayView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);

        android.util.TypedValue tv = new android.util.TypedValue();
        int accentColor = Color.parseColor("#8AB4F8");
        if (getContext().getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true)) {
            accentColor = tv.data;
        }
        int r = Color.red(accentColor);
        int g = Color.green(accentColor);
        int b = Color.blue(accentColor);

        // Keep unselected tokens crystal clear (spotlighted); subtle border marks selectable bounds
        mHighlightPaint.setStyle(Paint.Style.FILL);
        mHighlightPaint.setColor(Color.argb(16, 255, 255, 255));

        mUnselectedBorderPaint.setStyle(Paint.Style.STROKE);
        mUnselectedBorderPaint.setStrokeWidth(2f);
        mUnselectedBorderPaint.setColor(Color.argb(115, 255, 255, 255));

        // Border only for selected token using native Monet accent
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(3.5f);
        mBorderPaint.setColor(Color.argb(230, r, g, b));

        // Selected token highlight using native Monet accent
        mSelectedPaint.setStyle(Paint.Style.FILL);
        mSelectedPaint.setColor(Color.argb(96, r, g, b));

        setupActionToolbar();
    }

    private int dp(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private int resolveDynamicColor(int resId, int fallback) {
        try {
            return getContext().getColor(resId);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private void setupActionToolbar() {
        mActionBar = new LinearLayout(getContext());
        mActionBar.setOrientation(LinearLayout.HORIZONTAL);
        mActionBar.setGravity(Gravity.CENTER);
        mActionBar.setClipChildren(false);
        mActionBar.setClipToPadding(false);
        mActionBar.setPadding(dp(8), dp(4), dp(8), dp(4));
        mActionBar.setVisibility(View.GONE);

        int surfaceColor = resolveDynamicColor(
                android.R.color.system_neutral1_900, Color.parseColor("#1E1F22"));
        int outlineColor = resolveDynamicColor(
                android.R.color.system_neutral2_600, Color.parseColor("#5C5F66"));
        int chipColor = Color.argb(238, Color.red(surfaceColor), Color.green(surfaceColor), Color.blue(surfaceColor));
        int chipOutline = Color.argb(110, Color.red(outlineColor), Color.green(outlineColor), Color.blue(outlineColor));
        int onSurfaceColor = resolveDynamicColor(
                android.R.color.system_neutral1_50, Color.WHITE);
        int accentContainer = resolveDynamicColor(
                android.R.color.system_accent1_200, Color.parseColor("#A8C7FA"));
        int onAccentContainer = resolveDynamicColor(
                android.R.color.system_accent1_900, Color.parseColor("#062E6F"));

        mBtnCopy = createM3ActionChip("Copiar", android.R.drawable.ic_menu_edit, accentContainer, onAccentContainer, 0, () -> {
            final List<SmartSelectionEngine.SmartToken> selected = new ArrayList<>(mSelectedTokens);
            if (!selected.isEmpty()) {
                SmartSelectionEngine.getInstance(getContext()).ensureTokensText(selected, () -> {
                    String combined = buildCombinedText(selected);
                    if (!combined.isEmpty()) {
                        SmartSelectionEngine.getInstance(getContext()).copyText(combined);
                    }
                    dismiss();
                });
            }
        });

        mBtnSave = createM3ActionChip("Guardar", android.R.drawable.ic_menu_save, accentContainer, onAccentContainer, 0, () -> {
            SmartSelectionEngine.SmartToken img = getSingleSelectedImage();
            if (img != null && img.croppedBitmap != null) {
                SmartSelectionEngine.getInstance(getContext()).saveImage(img.croppedBitmap);
                dismiss();
            }
        });

        mBtnShare = createM3ActionChip("Compartir", android.R.drawable.ic_menu_share, chipColor, onSurfaceColor, chipOutline, () -> {
            final List<SmartSelectionEngine.SmartToken> selected = new ArrayList<>(mSelectedTokens);
            if (!selected.isEmpty()) {
                SmartSelectionEngine.SmartToken img = getSingleSelectedImage();
                if (img != null && img.croppedBitmap != null) {
                    SmartSelectionEngine.getInstance(getContext()).shareImage(img.croppedBitmap);
                    dismiss();
                } else {
                    SmartSelectionEngine.getInstance(getContext()).ensureTokensText(selected, () -> {
                        String combined = buildCombinedText(selected);
                        if (!combined.isEmpty()) {
                            SmartSelectionEngine.getInstance(getContext()).shareText(combined);
                        }
                        dismiss();
                    });
                }
            }
        });

        mBtnSearch = createM3ActionChip("Buscar", android.R.drawable.ic_menu_search, chipColor, onSurfaceColor, chipOutline, () -> {
            final List<SmartSelectionEngine.SmartToken> selected = new ArrayList<>(mSelectedTokens);
            if (!selected.isEmpty()) {
                SmartSelectionEngine.SmartToken img = getSingleSelectedImage();
                if (img != null) {
                    SmartSelectionEngine.getInstance(getContext()).searchWithLensOrWeb(
                            img.croppedBitmap, null);
                    dismiss();
                } else {
                    SmartSelectionEngine.getInstance(getContext()).ensureTokensText(selected, () -> {
                        String combined = buildCombinedText(selected);
                        SmartSelectionEngine.getInstance(getContext()).searchWithLensOrWeb(null, combined);
                        dismiss();
                    });
                }
            }
        });

        mActionBar.addView(mBtnCopy);
        mActionBar.addView(mBtnSave);
        mActionBar.addView(mBtnShare);
        mActionBar.addView(mBtnSearch);
    }

    private void attachActionBarBelowCard(@NonNull TaskContainer container) {
        if (mActionBar.getParent() instanceof ViewGroup) {
            ((ViewGroup) mActionBar.getParent()).removeView(mActionBar);
        }
        ViewGroup host = null;
        View root = container.getTaskView().getRootView();
        if (root != null) {
            View content = root.findViewById(android.R.id.content);
            if (content instanceof ViewGroup) {
                host = (ViewGroup) content;
            }
        }
        if (host != null) {
            LayoutParams lp = new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.bottomMargin = dp(112);
            host.addView(mActionBar, lp);
        } else {
            LayoutParams lp = new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.bottomMargin = dp(16);
            addView(mActionBar, lp);
        }
    }

    private View createM3ActionChip(String label, int iconResId, int bgColor, int fgColor, int strokeColor, Runnable action) {
        LinearLayout chip = new LinearLayout(getContext());
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setElevation(dp(6));

        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(22));
        shape.setColor(bgColor);
        if (strokeColor != 0) {
            shape.setStroke(dp(1), strokeColor);
        }

        int rippleColor = Color.argb(48, Color.red(fgColor), Color.green(fgColor), Color.blue(fgColor));
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null));
        chip.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.setMargins(dp(5), 0, dp(5), 0);
        chip.setLayoutParams(chipLp);

        Drawable icon = getContext().getDrawable(iconResId);
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(fgColor);
            int iconSize = dp(16);
            android.widget.ImageView iv = new android.widget.ImageView(getContext());
            iv.setImageDrawable(icon);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(iconSize, iconSize);
            ivLp.setMarginEnd(dp(6));
            chip.addView(iv, ivLp);
        }

        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextColor(fgColor);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setSingleLine(true);
        chip.addView(tv);

        chip.setOnClickListener(v -> action.run());
        return chip;
    }

    public static void attachAndShow(@NonNull TaskContainer container) {
        View existing = container.getTaskContentView().findViewById(TAG_OVERLAY_ID);
        if (existing != null) {
            existing.animate().cancel();
            container.getTaskContentView().removeView(existing);
        }

        Context context = container.getTaskView().getContext();
        SmartSelectionOverlayView overlay = new SmartSelectionOverlayView(context);
        overlay.setId(TAG_OVERLAY_ID);
        overlay.mContainer = container;

        ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        container.getTaskContentView().addView(overlay, lp);
        overlay.attachActionBarBelowCard(container);

        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(220).start();

        // Feed snapshot to SmartSelectionEngine
        Bitmap snapshot = container.getThumbnail();
        SmartSelectionEngine.getInstance(context).analyzeSnapshot(snapshot, tokens -> {
            if (overlay.isAttachedToWindow()) {
                overlay.mTokens.clear();
                overlay.mTokens.addAll(tokens);
                overlay.invalidate();
                overlay.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                if (tokens.isEmpty()) {
                    android.widget.Toast.makeText(
                            context,
                            "No se detectó texto ni imágenes seleccionables",
                            android.widget.Toast.LENGTH_SHORT
                    ).show();
                }
            }
        });
    }

    public static void dismissForContainer(@NonNull TaskContainer container) {
        View existing = container.getTaskContentView().findViewById(TAG_OVERLAY_ID);
        if (existing instanceof SmartSelectionOverlayView) {
            ((SmartSelectionOverlayView) existing).dismiss();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mActionBar != null && mActionBar.getParent() instanceof ViewGroup) {
            ((ViewGroup) mActionBar.getParent()).removeView(mActionBar);
        }
    }

    public void dismiss() {
        if (mActionBar != null) {
            mActionBar.setVisibility(View.GONE);
            if (mActionBar.getParent() instanceof ViewGroup) {
                ((ViewGroup) mActionBar.getParent()).removeView(mActionBar);
            }
        }
        animate().alpha(0f).setDuration(180).setListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (getParent() instanceof ViewGroup) {
                    ((ViewGroup) getParent()).removeView(SmartSelectionOverlayView.this);
                }
                if (mContainer != null) {
                    RecentsView recentsView = mContainer.getTaskView().getRecentsView();
                    if (recentsView != null) {
                        recentsView.setModalStateEnabled(
                                android.app.ActivityTaskManager.INVALID_TASK_ID, true);
                    }
                }
            }
        }).start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Dim everything EXCEPT the selectable text/image regions (spotlight effect)
        canvas.save();
        if (!mTokens.isEmpty()) {
            mSpotlightPath.reset();
            for (SmartSelectionEngine.SmartToken token : mTokens) {
                mTempRect.set(
                        token.normalizedBounds.left * w,
                        token.normalizedBounds.top * h,
                        token.normalizedBounds.right * w,
                        token.normalizedBounds.bottom * h
                );
                float r = (token.type == SmartSelectionEngine.SmartToken.TYPE_IMAGE) ? dp(14) : dp(8);
                mSpotlightPath.addRoundRect(mTempRect, r, r, Path.Direction.CW);
            }
            canvas.clipOutPath(mSpotlightPath);
        }
        canvas.drawColor(Color.argb(132, 0, 0, 0));
        canvas.restore();

        for (SmartSelectionEngine.SmartToken token : mTokens) {
            if (!mSelectedTokens.contains(token)) continue;
            mTempRect.set(
                    token.normalizedBounds.left * w,
                    token.normalizedBounds.top * h,
                    token.normalizedBounds.right * w,
                    token.normalizedBounds.bottom * h
            );

            float r = (token.type == SmartSelectionEngine.SmartToken.TYPE_IMAGE) ? dp(14) : dp(8);
            canvas.drawRoundRect(mTempRect, r, r, mSelectedPaint);
            canvas.drawRoundRect(mTempRect, r, r, mBorderPaint);
        }
    }

    @Nullable
    private SmartSelectionEngine.SmartToken getSingleSelectedImage() {
        if (mSelectedTokens.size() == 1
                && mSelectedTokens.get(0).type == SmartSelectionEngine.SmartToken.TYPE_IMAGE) {
            return mSelectedTokens.get(0);
        }
        return null;
    }

    private String buildCombinedText(List<SmartSelectionEngine.SmartToken> tokens) {
        StringBuilder sb = new StringBuilder();
        for (SmartSelectionEngine.SmartToken t : tokens) {
            if (t.type == SmartSelectionEngine.SmartToken.TYPE_TEXT && t.text != null && !t.text.trim().isEmpty()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(t.text.trim());
            }
        }
        return sb.toString();
    }

    private int findTextTokenIndexAt(float x, float y, int w, int h, boolean nearestFallback) {
        if (w <= 0 || h <= 0) return -1;
        int bestIdx = -1;
        float bestDistSq = Float.MAX_VALUE;
        for (int i = 0; i < mTokens.size(); i++) {
            SmartSelectionEngine.SmartToken token = mTokens.get(i);
            if (token.type != SmartSelectionEngine.SmartToken.TYPE_TEXT) continue;
            float l = token.normalizedBounds.left * w;
            float t = token.normalizedBounds.top * h;
            float r = token.normalizedBounds.right * w;
            float b = token.normalizedBounds.bottom * h;
            if (x >= l && x <= r && y >= t && y <= b) {
                return i;
            }
            if (nearestFallback) {
                float dx = x < l ? (l - x) : (x > r ? (x - r) : 0f);
                float dy = y < t ? (t - y) : (y > b ? (y - b) : 0f);
                float dSq = dx * dx + dy * dy;
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    bestIdx = i;
                }
            }
        }
        return nearestFallback && bestDistSq <= dp(56) * dp(56) ? bestIdx : -1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int w = getWidth();
        int h = getHeight();
        float x = event.getX();
        float y = event.getY();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                mDownX = x;
                mDownY = y;
                mIsDragSelecting = false;
                mDragStartTextIndex = findTextTokenIndexAt(x, y, w, h, true);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (!mIsDragSelecting) {
                    float dx = x - mDownX;
                    float dy = y - mDownY;
                    if (mDragStartTextIndex != -1 && (dx * dx + dy * dy) > slop * slop) {
                        mIsDragSelecting = true;
                        performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                    }
                }
                if (mIsDragSelecting && mDragStartTextIndex != -1) {
                    int endIdx = findTextTokenIndexAt(x, y, w, h, true);
                    if (endIdx != -1) {
                        int from = Math.min(mDragStartTextIndex, endIdx);
                        int to = Math.max(mDragStartTextIndex, endIdx);
                        mSelectedTokens.clear();
                        for (int i = from; i <= to; i++) {
                            SmartSelectionEngine.SmartToken tok = mTokens.get(i);
                            if (tok.type == SmartSelectionEngine.SmartToken.TYPE_TEXT) {
                                mSelectedTokens.add(tok);
                            }
                        }
                        invalidate();
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (mIsDragSelecting && !mSelectedTokens.isEmpty()) {
                    mIsDragSelecting = false;
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    updateActionBar();
                    invalidate();
                    return true;
                }
                mIsDragSelecting = false;

                SmartSelectionEngine.SmartToken hitToken = null;
                if (w > 0 && h > 0) {
                    // Prefer text tokens (more specific) over larger image blocks when overlapping
                    for (SmartSelectionEngine.SmartToken token : mTokens) {
                        mTempRect.set(
                                token.normalizedBounds.left * w,
                                token.normalizedBounds.top * h,
                                token.normalizedBounds.right * w,
                                token.normalizedBounds.bottom * h
                        );
                        if (mTempRect.contains(x, y)) {
                            if (hitToken == null || (hitToken.type == SmartSelectionEngine.SmartToken.TYPE_IMAGE
                                    && token.type == SmartSelectionEngine.SmartToken.TYPE_TEXT)) {
                                hitToken = token;
                            }
                        }
                    }
                }

                if (hitToken != null) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    mSelectedTokens.clear();
                    mSelectedTokens.add(hitToken);
                    updateActionBar();
                    invalidate();
                } else {
                    // Tapped empty space -> dismiss selection mode
                    dismiss();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                mIsDragSelecting = false;
                return true;
            }
        }
        return true;
    }

    private void updateActionBar() {
        if (mSelectedTokens.isEmpty()) {
            mActionBar.setVisibility(View.GONE);
            return;
        }

        if (getSingleSelectedImage() != null) {
            mBtnCopy.setVisibility(View.GONE);
            mBtnSave.setVisibility(View.VISIBLE);
            mBtnShare.setVisibility(View.VISIBLE);
            mBtnSearch.setVisibility(View.VISIBLE);
        } else {
            mBtnCopy.setVisibility(View.VISIBLE);
            mBtnSave.setVisibility(View.GONE);
            mBtnShare.setVisibility(View.VISIBLE);
            mBtnSearch.setVisibility(View.VISIBLE);
        }

        mActionBar.setVisibility(View.VISIBLE);
        mActionBar.setAlpha(0f);
        mActionBar.animate().alpha(1f).setDuration(160).start();
    }
}
