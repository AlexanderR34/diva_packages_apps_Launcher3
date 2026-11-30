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
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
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
    private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSelectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final List<SmartSelectionEngine.SmartToken> mTokens = new ArrayList<>();
    @Nullable private SmartSelectionEngine.SmartToken mSelectedToken = null;

    private LinearLayout mActionBar;
    private Button mBtnCopy;
    private Button mBtnSave;
    private Button mBtnShare;
    private Button mBtnSearch;

    private final RectF mTempRect = new RectF();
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

        // Soft translucent white pill for unselected selectable blocks (like Pixel Launcher)
        mHighlightPaint.setStyle(Paint.Style.FILL);
        mHighlightPaint.setColor(Color.argb(36, 255, 255, 255));

        // Border only for selected token using native Monet accent
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(3f);
        mBorderPaint.setColor(Color.argb(210, r, g, b));

        // Selected token highlight using native Monet accent
        mSelectedPaint.setStyle(Paint.Style.FILL);
        mSelectedPaint.setColor(Color.argb(96, r, g, b));

        setupActionToolbar();
    }

    private void setupActionToolbar() {
        mActionBar = new LinearLayout(getContext());
        mActionBar.setOrientation(LinearLayout.HORIZONTAL);
        mActionBar.setGravity(Gravity.CENTER);
        mActionBar.setElevation(16f);

        // Dark rounded blur pill background
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(32f);
        pillBg.setColor(Color.parseColor("#EE222428"));
        pillBg.setStroke(2, Color.parseColor("#44FFFFFF"));
        mActionBar.setBackground(pillBg);
        mActionBar.setPadding(24, 12, 24, 12);
        mActionBar.setVisibility(View.GONE);

        int btnPaddingH = 20;
        int btnPaddingV = 10;

        mBtnCopy = createActionButton("Copiar", () -> {
            if (mSelectedToken != null) {
                String copyText = mSelectedToken.text != null ? mSelectedToken.text : "Texto seleccionado";
                SmartSelectionEngine.getInstance(getContext()).copyText(copyText);
                dismiss();
            }
        });

        mBtnSave = createActionButton("Guardar", () -> {
            if (mSelectedToken != null && mSelectedToken.croppedBitmap != null) {
                SmartSelectionEngine.getInstance(getContext()).saveImage(mSelectedToken.croppedBitmap);
                dismiss();
            }
        });

        mBtnShare = createActionButton("Compartir", () -> {
            if (mSelectedToken != null) {
                if (mSelectedToken.type == SmartSelectionEngine.SmartToken.TYPE_IMAGE && mSelectedToken.croppedBitmap != null) {
                    SmartSelectionEngine.getInstance(getContext()).shareImage(mSelectedToken.croppedBitmap);
                } else {
                    String shareText = mSelectedToken.text != null ? mSelectedToken.text : "Texto seleccionado";
                    SmartSelectionEngine.getInstance(getContext()).shareText(shareText);
                }
                dismiss();
            }
        });

        mBtnSearch = createActionButton("Buscar", () -> {
            if (mSelectedToken != null) {
                SmartSelectionEngine.getInstance(getContext()).searchWithLensOrWeb(
                        mSelectedToken.croppedBitmap, mSelectedToken.text);
                dismiss();
            }
        });

        mActionBar.addView(mBtnCopy);
        mActionBar.addView(mBtnSave);
        mActionBar.addView(mBtnShare);
        mActionBar.addView(mBtnSearch);

        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = 48;
        addView(mActionBar, lp);
    }

    private Button createActionButton(String label, Runnable action) {
        Button btn = new Button(getContext());
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13f);
        btn.setAllCaps(false);
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setPadding(18, 8, 18, 8);
        btn.setOnClickListener(v -> action.run());
        return btn;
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
            }
        });
    }

    public static void dismissForContainer(@NonNull TaskContainer container) {
        View existing = container.getTaskContentView().findViewById(TAG_OVERLAY_ID);
        if (existing instanceof SmartSelectionOverlayView) {
            ((SmartSelectionOverlayView) existing).dismiss();
        }
    }

    public void dismiss() {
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

        // Subtle dark backdrop scrim for focused contrast
        canvas.drawColor(Color.parseColor("#26000000"));

        for (SmartSelectionEngine.SmartToken token : mTokens) {
            mTempRect.set(
                    token.normalizedBounds.left * w,
                    token.normalizedBounds.top * h,
                    token.normalizedBounds.right * w,
                    token.normalizedBounds.bottom * h
            );

            boolean isSelected = (token == mSelectedToken);

            if (token.type == SmartSelectionEngine.SmartToken.TYPE_TEXT) {
                float rx = 12f;
                float ry = 12f;
                canvas.drawRoundRect(mTempRect, rx, ry, isSelected ? mSelectedPaint : mHighlightPaint);
                if (isSelected) {
                    canvas.drawRoundRect(mTempRect, rx, ry, mBorderPaint);
                }
            } else if (token.type == SmartSelectionEngine.SmartToken.TYPE_IMAGE) {
                float rx = 20f;
                float ry = 20f;
                canvas.drawRoundRect(mTempRect, rx, ry, isSelected ? mSelectedPaint : mHighlightPaint);
                if (isSelected) {
                    canvas.drawRoundRect(mTempRect, rx, ry, mBorderPaint);
                }
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float x = event.getX();
            float y = event.getY();
            int w = getWidth();
            int h = getHeight();

            SmartSelectionEngine.SmartToken hitToken = null;
            if (w > 0 && h > 0) {
                for (SmartSelectionEngine.SmartToken token : mTokens) {
                    mTempRect.set(
                            token.normalizedBounds.left * w,
                            token.normalizedBounds.top * h,
                            token.normalizedBounds.right * w,
                            token.normalizedBounds.bottom * h
                    );
                    if (mTempRect.contains(x, y)) {
                        hitToken = token;
                        break;
                    }
                }
            }

            if (hitToken != null) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                mSelectedToken = hitToken;
                updateActionBar();
                invalidate();
            } else {
                // Tapped empty space -> dismiss selection mode
                dismiss();
            }
            return true;
        }
        return true;
    }

    private void updateActionBar() {
        if (mSelectedToken == null) {
            mActionBar.setVisibility(View.GONE);
            return;
        }

        if (mSelectedToken.type == SmartSelectionEngine.SmartToken.TYPE_IMAGE) {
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
