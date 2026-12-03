package com.android.launcher3.settings;

import android.app.Activity;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;

/**
 * Material 3 Expressive App Drawer background selector ("Nativo", "Claro", "Oscuro", "Desenfoque")
 * with live wallpaper preview and opacity slider.
 */
public class AllAppsBackgroundActivity extends Activity {

    private static final String[] MODES = {"default", "light", "dark", "blur"};
    private static final String[] MODE_LABELS = {"Nativo", "Claro", "Oscuro", "Desenfoque"};

    private static final int[] ICON_COLORS = {
            0xFF34D399, 0xFFF8FAFC, 0xFFF472B6, 0xFFFB923C,
            0xFFE2E8F0, 0xFF22C55E, 0xFFFACC15, 0xFF60A5FA,
            0xFF3B82F6, 0xFFF87171, 0xFF334155, 0xFFF1F5F9
    };

    private String mSelectedMode;
    private int mOpacity;

    private ImageView mPreviewWallpaper;
    private View mPreviewOverlay;
    private TextView mOpacityTitle;
    private TextView mOpacityPercent;
    private final FrameLayout[] mCardFrames = new FrameLayout[MODES.length];
    private final TextView[] mCardLabels = new TextView[MODES.length];

    private int mSurfaceBg = 0xFF111318;
    private int mCardBg = 0xFF1E2026;
    private int mAccentColor = 0xFFD0BCFF;
    private int mOnAccentColor = 0xFF1D1B20;
    private int mAccentSecondary = 0xFF4F378B;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setDecorFitsSystemWindows(false);

        mSelectedMode = Utilities.getAllAppsBgMode(this);
        mOpacity = Utilities.getAllAppsOpacity(this);
        resolveMonetColors();

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);

        Drawable wallDrawable = loadWallpaperPreview();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(mSurfaceBg);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(
                    dp(20) + sys.left,
                    dp(12) + sys.top,
                    dp(20) + sys.right,
                    dp(16) + sys.bottom);
            return insets;
        });

        // Top app bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, dp(4), 0, dp(4));

        FrameLayout backContainer = new FrameLayout(this);
        backContainer.setBackground(createCircleRipple());
        backContainer.setOnClickListener(v -> finish());
        ImageView backIcon = new ImageView(this);
        backIcon.setImageDrawable(createBackArrowDrawable());
        FrameLayout.LayoutParams backIconLp = new FrameLayout.LayoutParams(dp(22), dp(22));
        backIconLp.gravity = Gravity.CENTER;
        backContainer.addView(backIcon, backIconLp);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        backLp.rightMargin = dp(8);
        topBar.addView(backContainer, backLp);

        TextView title = new TextView(this);
        title.setText(R.string.allapps_bg_mode_title);
        title.setTextColor(0xFFF3F4F6);
        title.setTextSize(21f);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        topBar.addView(title);

        root.addView(topBar);

        // Live phone preview
        FrameLayout previewWrapper = new FrameLayout(this);
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        wrapLp.topMargin = dp(12);
        wrapLp.bottomMargin = dp(16);

        FrameLayout phoneCard = new FrameLayout(this);
        GradientDrawable phoneBg = new GradientDrawable();
        phoneBg.setColor(mCardBg);
        phoneBg.setCornerRadius(dp(28));
        phoneCard.setBackground(phoneBg);
        phoneCard.setClipToOutline(true);
        phoneCard.setElevation(dp(8));

        GradientDrawable phoneBorder = new GradientDrawable();
        phoneBorder.setColor(Color.TRANSPARENT);
        phoneBorder.setCornerRadius(dp(28));
        phoneBorder.setStroke(dp(1.5f), 0x33FFFFFF);
        phoneCard.setForeground(phoneBorder);

        mPreviewWallpaper = new ImageView(this);
        mPreviewWallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mPreviewWallpaper.setImageDrawable(wallDrawable);
        phoneCard.addView(mPreviewWallpaper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mPreviewOverlay = new View(this);
        phoneCard.addView(mPreviewOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Simulated drawer content inside preview
        LinearLayout previewContent = new LinearLayout(this);
        previewContent.setOrientation(LinearLayout.VERTICAL);
        previewContent.setGravity(Gravity.CENTER_HORIZONTAL);
        previewContent.setPadding(dp(14), dp(18), dp(14), dp(14));

        // Pill search bar
        View searchBar = new View(this);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setColor(0x40FFFFFF);
        searchBg.setCornerRadius(dp(12));
        searchBar.setBackground(searchBg);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(22));
        searchLp.bottomMargin = dp(16);
        previewContent.addView(searchBar, searchLp);

        GridLayout iconGrid = new GridLayout(this);
        iconGrid.setColumnCount(4);
        iconGrid.setRowCount(3);
        for (int i = 0; i < ICON_COLORS.length; i++) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);

            View icon = new View(this);
            GradientDrawable iconBg = new GradientDrawable();
            iconBg.setColor(ICON_COLORS[i]);
            iconBg.setCornerRadius(dp(14));
            icon.setBackground(iconBg);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            cell.addView(icon, iconLp);

            View labelBar = new View(this);
            GradientDrawable lblBg = new GradientDrawable();
            lblBg.setColor(0x66FFFFFF);
            lblBg.setCornerRadius(dp(2));
            labelBar.setBackground(lblBg);
            LinearLayout.LayoutParams lblBarLp = new LinearLayout.LayoutParams(dp(20), dp(3.5f));
            lblBarLp.topMargin = dp(4);
            cell.addView(labelBar, lblBarLp);

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            glp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            glp.setMargins(dp(5), dp(5), dp(5), dp(7));
            iconGrid.addView(cell, glp);
        }
        previewContent.addView(iconGrid);
        phoneCard.addView(previewContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams phoneLp = new FrameLayout.LayoutParams(dp(190), dp(320));
        phoneLp.gravity = Gravity.CENTER;
        previewWrapper.addView(phoneCard, phoneLp);
        root.addView(previewWrapper, wrapLp);

        // Mode selector card (4 modes)
        LinearLayout selectorBox = new LinearLayout(this);
        selectorBox.setOrientation(LinearLayout.HORIZONTAL);
        selectorBox.setPadding(dp(10), dp(14), dp(10), dp(12));
        GradientDrawable selectorBg = new GradientDrawable();
        selectorBg.setColor(mCardBg);
        selectorBg.setCornerRadius(dp(24));
        selectorBox.setBackground(selectorBg);

        for (int i = 0; i < MODES.length; i++) {
            final int idx = i;
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setOnClickListener(v -> {
                mSelectedMode = MODES[idx];
                refreshUi();
            });

            FrameLayout card = new FrameLayout(this);
            card.setClipToOutline(true);

            GradientDrawable cardShape = new GradientDrawable();
            cardShape.setCornerRadius(dp(14));
            card.setBackground(cardShape);

            if ("blur".equals(MODES[i])) {
                ImageView blurThumb = new ImageView(this);
                blurThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                if (wallDrawable.getConstantState() != null) {
                    blurThumb.setImageDrawable(wallDrawable.getConstantState().newDrawable().mutate());
                } else {
                    blurThumb.setImageDrawable(createMonetWallpaperFallback());
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    blurThumb.setRenderEffect(
                            RenderEffect.createBlurEffect(16f, 16f, Shader.TileMode.CLAMP));
                }
                card.addView(blurThumb, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                View frost = new View(this);
                frost.setBackgroundColor(0x28FFFFFF);
                card.addView(frost, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            } else {
                View inner = new View(this);
                GradientDrawable innerBg = new GradientDrawable();
                innerBg.setCornerRadius(dp(14));
                if ("default".equals(MODES[i])) {
                    innerBg.setColors(new int[]{0xFF323642, 0xFF1F222A});
                } else if ("light".equals(MODES[i])) {
                    innerBg.setColor(0xFFF8FAFC);
                } else {
                    innerBg.setColor(0xFF090A0D);
                }
                inner.setBackground(innerBg);
                card.addView(inner, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }

            mCardFrames[i] = card;
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
            cardLp.setMargins(dp(5), 0, dp(5), dp(8));
            col.addView(card, cardLp);

            TextView lbl = new TextView(this);
            lbl.setText(MODE_LABELS[i]);
            lbl.setTextSize(12.5f);
            lbl.setGravity(Gravity.CENTER);
            lbl.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            mCardLabels[i] = lbl;
            col.addView(lbl);

            selectorBox.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        LinearLayout.LayoutParams selLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        selLp.bottomMargin = dp(14);
        root.addView(selectorBox, selLp);

        // Opacity card (header + modern slider)
        LinearLayout opacityCard = new LinearLayout(this);
        opacityCard.setOrientation(LinearLayout.VERTICAL);
        opacityCard.setPadding(dp(18), dp(14), dp(18), dp(16));
        GradientDrawable opBg = new GradientDrawable();
        opBg.setColor(mCardBg);
        opBg.setCornerRadius(dp(24));
        opacityCard.setBackground(opBg);

        LinearLayout opHeader = new LinearLayout(this);
        opHeader.setOrientation(LinearLayout.HORIZONTAL);
        opHeader.setGravity(Gravity.CENTER_VERTICAL);

        mOpacityTitle = new TextView(this);
        mOpacityTitle.setTextColor(0xFFE5E7EB);
        mOpacityTitle.setTextSize(14f);
        mOpacityTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        opHeader.addView(mOpacityTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mOpacityPercent = new TextView(this);
        mOpacityPercent.setTextColor(mOnAccentColor);
        mOpacityPercent.setTextSize(12.5f);
        mOpacityPercent.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        mOpacityPercent.setPadding(dp(10), dp(3), dp(10), dp(3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(mAccentColor);
        badgeBg.setCornerRadius(dp(12));
        mOpacityPercent.setBackground(badgeBg);
        opHeader.addView(mOpacityPercent);

        LinearLayout.LayoutParams hdrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdrLp.bottomMargin = dp(12);
        opacityCard.addView(opHeader, hdrLp);

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(100);
        seekBar.setProgress(mOpacity);
        seekBar.setSplitTrack(false);
        seekBar.setPadding(dp(4), dp(6), dp(4), dp(6));
        seekBar.setProgressDrawable(createSliderTrackDrawable());
        seekBar.setThumb(createSliderThumbDrawable());
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                mOpacity = progress;
                refreshUi();
            }

            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        opacityCard.addView(seekBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams opLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        opLp.bottomMargin = dp(16);
        root.addView(opacityCard, opLp);

        // Apply pill button
        TextView applyBtn = new TextView(this);
        applyBtn.setText("Aplicar");
        applyBtn.setGravity(Gravity.CENTER);
        applyBtn.setTextColor(mOnAccentColor);
        applyBtn.setTextSize(16f);
        applyBtn.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(mAccentColor);
        btnBg.setCornerRadius(dp(26));
        applyBtn.setBackground(btnBg);
        applyBtn.setOnClickListener(v -> {
            LauncherPrefs.get(this).put(LauncherPrefs.ALLAPPS_BG_MODE, mSelectedMode);
            LauncherPrefs.get(this).put(LauncherPrefs.ALLAPPS_OPACITY, mOpacity);
            finish();
        });
        root.addView(applyBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        setContentView(root);
        refreshUi();
    }

    private void resolveMonetColors() {
        try {
            mSurfaceBg = ColorUtils.blendARGB(
                    getColor(android.R.color.system_neutral1_900),
                    getColor(android.R.color.system_neutral1_1000),
                    0.5f);
            mCardBg = getColor(android.R.color.system_neutral1_900);
            mAccentColor = getColor(android.R.color.system_accent1_200);
            mAccentSecondary = getColor(android.R.color.system_accent2_700);
            mOnAccentColor = ColorUtils.calculateLuminance(mAccentColor) > 0.45
                    ? 0xFF14161A
                    : Color.WHITE;
        } catch (Throwable ignored) {
            android.util.TypedValue tv = new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true)) {
                mAccentColor = tv.data;
                mOnAccentColor = ColorUtils.calculateLuminance(mAccentColor) > 0.45
                        ? 0xFF14161A
                        : Color.WHITE;
            }
        }
    }

    private Drawable loadWallpaperPreview() {
        try {
            WallpaperManager wm = WallpaperManager.getInstance(this);
            WallpaperInfo info = wm.getWallpaperInfo();
            if (info != null) {
                Drawable thumb = info.loadThumbnail(getPackageManager());
                if (thumb != null) return thumb;
            }
            Drawable d = wm.getDrawable(WallpaperManager.FLAG_SYSTEM);
            if (d != null) return d;
            Drawable fast = wm.peekFastDrawable();
            if (fast != null) return fast;
        } catch (Throwable ignored) {}
        return createMonetWallpaperFallback();
    }

    private Drawable createMonetWallpaperFallback() {
        return new Drawable() {
            private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                int w = getBounds().width();
                int h = getBounds().height();
                if (w <= 0 || h <= 0) return;

                mPaint.setShader(null);
                mPaint.setColor(ColorUtils.blendARGB(mAccentSecondary, 0xFF12151C, 0.35f));
                canvas.drawRect(0, 0, w, h, mPaint);

                mPaint.setShader(new RadialGradient(
                        w * 0.25f, h * 0.28f, w * 0.75f,
                        ColorUtils.setAlphaComponent(mAccentColor, 200),
                        Color.TRANSPARENT, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, mPaint);

                mPaint.setShader(new RadialGradient(
                        w * 0.8f, h * 0.75f, w * 0.8f,
                        ColorUtils.setAlphaComponent(0xFF38BDF8, 170),
                        Color.TRANSPARENT, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, mPaint);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter colorFilter) {}
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        };
    }

    private Drawable createBackArrowDrawable() {
        return new Drawable() {
            private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path mPath = new Path();

            {
                mPaint.setColor(0xFFF3F4F6);
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setStrokeWidth(dp(2.2f));
                mPaint.setStrokeCap(Paint.Cap.ROUND);
                mPaint.setStrokeJoin(Paint.Join.ROUND);
            }

            @Override
            public void draw(Canvas canvas) {
                float w = getBounds().width();
                float h = getBounds().height();
                mPath.reset();
                mPath.moveTo(w * 0.62f, h * 0.18f);
                mPath.lineTo(w * 0.28f, h * 0.50f);
                mPath.lineTo(w * 0.62f, h * 0.82f);
                canvas.drawPath(mPath, mPaint);
            }

            @Override public void setAlpha(int alpha) { mPaint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { mPaint.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    private Drawable createCircleRipple() {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(0x14FFFFFF);
        return shape;
    }

    private Drawable createSliderTrackDrawable() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2D313B);
        bg.setCornerRadius(dp(4));
        bg.setSize(-1, dp(8));

        GradientDrawable progress = new GradientDrawable();
        progress.setColor(mAccentColor);
        progress.setCornerRadius(dp(4));
        progress.setSize(-1, dp(8));

        ClipDrawable clip = new ClipDrawable(progress, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layer = new LayerDrawable(new Drawable[]{bg, clip});
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    private Drawable createSliderThumbDrawable() {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.RECTANGLE);
        thumb.setSize(dp(6), dp(22));
        thumb.setCornerRadius(dp(3));
        thumb.setColor(mAccentColor);
        thumb.setStroke(dp(1.5f), mSurfaceBg);
        return thumb;
    }

    private void refreshUi() {
        boolean isBlur = "blur".equals(mSelectedMode);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            mPreviewWallpaper.setRenderEffect(
                    isBlur ? RenderEffect.createBlurEffect(28f, 28f, Shader.TileMode.CLAMP) : null);
        }

        int alpha = Math.round(mOpacity * 2.55f);
        int overlayColor;
        if (isBlur) {
            int frostAlpha = Math.round(mOpacity * 0.45f * 2.55f);
            overlayColor = ColorUtils.setAlphaComponent(0xFF1A1C22, frostAlpha);
        } else if ("light".equals(mSelectedMode)) {
            overlayColor = ColorUtils.setAlphaComponent(Color.WHITE, alpha);
        } else if ("dark".equals(mSelectedMode)) {
            overlayColor = ColorUtils.setAlphaComponent(Color.BLACK, alpha);
        } else {
            overlayColor = ColorUtils.setAlphaComponent(0xFF1F2128, alpha);
        }
        mPreviewOverlay.setBackgroundColor(overlayColor);

        for (int i = 0; i < MODES.length; i++) {
            boolean sel = MODES[i].equals(mSelectedMode);
            GradientDrawable border = new GradientDrawable();
            border.setColor(Color.TRANSPARENT);
            border.setCornerRadius(dp(14));
            if (sel) {
                border.setStroke(dp(2.5f), mAccentColor);
            } else {
                border.setStroke(dp(1f), 0x26FFFFFF);
            }
            mCardFrames[i].setForeground(border);
            mCardLabels[i].setTextColor(sel ? mAccentColor : 0xB3FFFFFF);
        }

        mOpacityTitle.setText(isBlur ? "Tinte sobre desenfoque" : "Opacidad del fondo");
        mOpacityPercent.setText(mOpacity + "%");
    }

    private int dp(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
