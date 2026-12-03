/*
 * Copyright (C) 2022 The Android Open Source Project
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

import static com.android.launcher3.Flags.enableExpandingPauseWorkButton;
import static com.android.launcher3.LauncherModel.useModelRepositoryBinding;
import static com.android.launcher3.allapps.ActivityAllAppsContainerView.AdapterHolder.MAIN;
import static com.android.launcher3.allapps.ActivityAllAppsContainerView.AdapterHolder.SEARCH;
import static com.android.launcher3.allapps.ActivityAllAppsContainerView.AdapterHolder.WORK;
import static com.android.launcher3.allapps.BaseAllAppsAdapter.VIEW_TYPE_PRIVATE_SPACE_HEADER;
import static com.android.launcher3.allapps.BaseAllAppsAdapter.VIEW_TYPE_WORK_DISABLED_CARD;
import static com.android.launcher3.allapps.BaseAllAppsAdapter.VIEW_TYPE_WORK_EDU_CARD;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ALLAPPS_COUNT;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ALLAPPS_TAP_ON_PERSONAL_TAB;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ALLAPPS_TAP_ON_WORK_TAB;
import static com.android.launcher3.util.ScrollableLayoutManager.PREDICTIVE_BACK_MIN_SCALE;
import static com.android.launcher3.views.RecyclerViewFastScroller.FastScrollerLocation.ALL_APPS_SCROLLER;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Path.Direction;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.Process;
import android.util.AttributeSet;
import android.util.Log;
import android.util.SparseArray;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.Px;
import androidx.annotation.VisibleForTesting;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.graphics.ColorUtils;
import androidx.core.util.Consumer;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.DeviceProfile;
import com.android.launcher3.DeviceProfile.OnDeviceProfileChangeListener;
import com.android.launcher3.DragSource;
import com.android.launcher3.DropTarget.DragObject;
import com.android.launcher3.Flags;
import com.android.launcher3.Insettable;
import com.android.launcher3.InsettableFrameLayout;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem;
import com.android.launcher3.allapps.search.AllAppsSearchUiDelegate;
import com.android.launcher3.allapps.search.SearchAdapterProvider;
import com.android.launcher3.config.FeatureFlags;
import com.android.launcher3.keyboard.FocusedItemDecorator;
import com.android.launcher3.keyboard.ViewGroupFocusHelper;
import com.android.launcher3.model.StringCache;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.repository.StringCacheRepository;
import com.android.launcher3.pm.UserCache;
import com.android.launcher3.recyclerview.AllAppsRecyclerViewPool;
import com.android.launcher3.util.ItemInfoMatcher;
import com.android.launcher3.util.Preconditions;
import com.android.launcher3.util.Themes;
import com.android.launcher3.util.ViewEx;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.BaseDragLayer;
import com.android.launcher3.views.RecyclerViewFastScroller;
import com.android.launcher3.views.ScrimView;
import com.android.launcher3.views.SpringRelativeLayout;
import com.android.launcher3.workprofile.PersonalWorkSlidingTabStrip;
import com.android.systemui.plugins.AllAppsRow;

import kotlin.Unit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * All apps container view with search support for use in a dragging activity.
 *
 * @param <T> Type of context inflating all apps.
 */
public class ActivityAllAppsContainerView<T extends Context & ActivityContext>
        extends SpringRelativeLayout implements DragSource, Insettable,
        OnDeviceProfileChangeListener, PersonalWorkSlidingTabStrip.OnActivePageChangedListener,
        ScrimView.ScrimDrawingController {


    private static final String TAG = "ActivityAllAppsContainerView";
    public static final float PULL_MULTIPLIER = .02f;
    public static final float FLING_VELOCITY_MULTIPLIER = 1200f;
    protected static final String BUNDLE_KEY_CURRENT_PAGE = "launcher.allapps.current_page";
    private static final long DEFAULT_SEARCH_TRANSITION_DURATION_MS = 300;
    // Render the header protection at all times to debug clipping issues.
    private static final boolean DEBUG_HEADER_PROTECTION = false;
    /** Context of an activity or window that is inflating this container. */

    protected final T mActivityContext;
    protected final List<AdapterHolder> mAH;
    protected final Predicate<ItemInfo> mPersonalMatcher = info ->
            ItemInfoMatcher.ofUserOrClone(getContext(), Process.myUserHandle()).test(info);
    protected WorkProfileManager mWorkManager;
    protected final PrivateProfileManager mPrivateProfileManager;
    protected final Point mFastScrollerOffset = new Point();
    protected final float mHeaderThreshold;
    protected final AllAppsSearchUiDelegate mSearchUiDelegate;

    // Used to animate Search results out and A-Z apps in, or vice-versa.
    private final SearchTransitionController mSearchTransitionController;
    private final Paint mHeaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect mInsets = new Rect();
    private final AllAppsStore mAllAppsStore;
    private final RecyclerView.OnScrollListener mScrollListener =
            new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    updateHeaderScroll(recyclerView.computeVerticalScrollOffset());
                }
            };
    private final Paint mNavBarScrimPaint;
    private final int mHeaderProtectionColor;
    private final int mPrivateSpaceBottomExtraSpace;
    private final Path mTmpPath = new Path();
    private final RectF mTmpRectF = new RectF();
    protected AllAppsPagedView mViewPager;
    protected FloatingHeaderView mHeader;
    protected final List<AllAppsRow> mAdditionalHeaderRows = new ArrayList<>();
    protected View mBottomSheetBackground;
    protected RecyclerViewFastScroller mFastScroller;
    private AllAppsHorizontalPager mHorizontalPager;
    private com.android.launcher3.pageindicators.PageIndicatorDots mHorizontalPageIndicator;
    private android.widget.LinearLayout mCategoryBarContainer;
    private int mSelectedCategory = 0;
    private int mSelectedColorBucket = HyperColorGroupHelper.COLOR_NONE;
    private android.widget.LinearLayout mColorBarContainer;
    private float mColorWaveProgress = 1f;
    private float mColorWaveCx = 0f;
    private float mColorWaveCy = 0f;
    private int mColorWaveColor = 0;
    private android.animation.ValueAnimator mColorWaveAnimator;
    private final Path mColorWaveClipPath = new Path();
    private final RectF mColorWaveRect = new RectF();
    private final Paint mColorWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final java.util.List<View> mColorDotViews = new java.util.ArrayList<>();
    private final java.util.Map<String, Integer> mAppCategoryCache = new java.util.HashMap<>();
    private final java.util.List<android.widget.TextView> mCategoryTabViews = new java.util.ArrayList<>();
    private final java.util.List<View> mCategoryIndicatorViews = new java.util.ArrayList<>();
    private ConstraintLayout mFastScrollLetterLayout;

    /**
     * View that defines the search box. Result is rendered inside {@link #mSearchRecyclerView}.
     */
    protected View mSearchContainer;
    protected SearchUiManager mSearchUiManager;
    protected boolean mUsingTabs;
    protected RecyclerViewFastScroller mTouchHandler;

    /** {@code true} when rendered view is in search state instead of the scroll state. */
    private boolean mIsSearching;
    private boolean mRebindAdaptersAfterSearchAnimation;
    private int mNavBarScrimHeight = 0;
    private SearchRecyclerView mSearchRecyclerView;
    protected SearchAdapterProvider<?> mMainAdapterProvider;
    private View mBottomSheetHandleArea;
    private boolean mHasWorkApps;
    private boolean mHasPrivateApps;
    private float[] mBottomSheetCornerRadii;
    private ScrimView mScrimView;
    private int mHeaderColor;
    private int mBottomSheetBackgroundColorBlurFallback;
    private int mBottomSheetBackgroundColorOverBlur;
    private int mTabsProtectionAlpha;
    @Nullable private AllAppsTransitionController mAllAppsTransitionController;

    public ActivityAllAppsContainerView(Context context) {
        this(context, null);
    }

    public ActivityAllAppsContainerView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ActivityAllAppsContainerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mActivityContext = ActivityContext.lookupContext(context);
        mAllAppsStore = mActivityContext.getActivityComponent().getAppsStore();

        mHeaderThreshold = getResources().getDimensionPixelSize(
                R.dimen.dynamic_grid_cell_border_spacing);
        mHeaderProtectionColor = Themes.getAttrColor(context, R.attr.allappsHeaderProtectionColor);

        mWorkManager = new WorkProfileManager(
                this,
                mActivityContext.getStatsLogManager(),
                UserCache.INSTANCE.get(mActivityContext));
        mPrivateProfileManager = new PrivateProfileManager(
                this,
                mActivityContext.getUiExecutor(),
                mActivityContext.getStatsLogManager(),
                UserCache.INSTANCE.get(mActivityContext));
        mPrivateSpaceBottomExtraSpace = context.getResources().getDimensionPixelSize(
                R.dimen.ps_extra_bottom_padding);
        mAH = Arrays.asList(null, null, null);
        mNavBarScrimPaint = new Paint();
        mNavBarScrimPaint.setColor(Themes.getNavBarScrimColor(mActivityContext));

        AllAppsStore.OnUpdateListener onAppsUpdated = this::onAppsUpdated;
        mAllAppsStore.addUpdateListener(onAppsUpdated);
        initProfileStatus();
        // This is a focus listener that proxies focus from a view into the list view.  This is to
        // work around the search box from getting first focus and showing the cursor.
        setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && getActiveRecyclerView() != null) {
                getActiveRecyclerView().requestFocus();
            }
        });
        mSearchUiDelegate = createSearchUiDelegate();
        initContent();

        mSearchTransitionController = new SearchTransitionController(this);
    }

    /** Creates the delegate for initializing search. */
    protected AllAppsSearchUiDelegate createSearchUiDelegate() {
        return new AllAppsSearchUiDelegate(this);
    }

    public AllAppsSearchUiDelegate getSearchUiDelegate() {
        return mSearchUiDelegate;
    }

    /**
     * Initializes the view hierarchy and internal variables. Any initialization which actually uses
     * these members should be done in {@link #onFinishInflate()}.
     * In terms of subclass initialization, the following would be parallel order for activity:
     *   initContent -> onPreCreate
     *   constructor/init -> onCreate
     *   onFinishInflate -> onPostCreate
     */
    protected void initContent() {
        mMainAdapterProvider = mSearchUiDelegate.createMainAdapterProvider();

        mAH.set(AdapterHolder.MAIN, new AdapterHolder(AdapterHolder.MAIN,
                new AlphabeticalAppsList(mActivityContext,
                        mAllAppsStore,
                        null,
                        mPrivateProfileManager)));
        mAH.set(AdapterHolder.WORK, new AdapterHolder(AdapterHolder.WORK,
                new AlphabeticalAppsList(mActivityContext, mAllAppsStore, mWorkManager, null)));
        mAH.set(SEARCH, new AdapterHolder(SEARCH,
                new AlphabeticalAppsList(mActivityContext, null, null, null)));

        getLayoutInflater().inflate(R.layout.all_apps_content, this);
        mHeader = findViewById(R.id.all_apps_header);
        mAdditionalHeaderRows.clear();
        mAdditionalHeaderRows.addAll(getAdditionalHeaderRows());
        mBottomSheetBackground = findViewById(R.id.bottom_sheet_background);
        mBottomSheetHandleArea = findViewById(R.id.bottom_sheet_handle_area);
        mSearchRecyclerView = findViewById(R.id.search_results_list_view);
        mFastScroller = findViewById(R.id.fast_scroller);
        mFastScroller.setPopupView(findViewById(R.id.fast_scroller_popup));
        mFastScrollLetterLayout = findViewById(R.id.scroll_letter_layout);
        setClipChildren(false);

        mSearchContainer = inflateSearchBar();
        if (mSearchContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mlp) {
            mOriginalSearchHeight = mlp.height;
        }
        boolean showSearch = Utilities.isShowAllAppsSearch(getContext());
        if (!showSearch) {
            mSearchContainer.setVisibility(View.GONE);
        }
        if (!mSearchUiDelegate.isSearchBarFloating()) {
            if (showSearch) {
                // Add the search box above everything else in this container (if the flag is enabled,
                // it's added to drag layer in onAttach instead).
                addView(mSearchContainer);
                // The search container is visually at the top of the all apps UI, and should thus be
                // focused by default. It's added to end of the children list, so it needs to be
                // explicitly marked as focused by default.
                mSearchContainer.setFocusedByDefault(true);
            }
        }
        mSearchUiManager = (SearchUiManager) mSearchContainer;
    }

    public List<AllAppsRow> getAdditionalHeaderRows() {
        return List.of();
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        mAH.get(SEARCH).setup(mSearchRecyclerView,
                /* Filter out A-Z apps */ itemInfo -> false);
        initCategoryBar();
        initColorBar();
        initHorizontalPagedViews();
        rebindAdapters(true /* force */);
        float cornerRadius = Themes.getDialogCornerRadius(getContext());
        mBottomSheetCornerRadii = new float[]{
                cornerRadius,
                cornerRadius, // Top left radius in px
                cornerRadius,
                cornerRadius, // Top right radius in px
                0,
                0, // Bottom right
                0,
                0 // Bottom left
        };

        int layerFg = getContext().getColor(R.color.blur_shade_panel_fg);
        int layerBg = getContext().getColor(R.color.blur_shade_panel_bg);
        mBottomSheetBackgroundColorOverBlur = ColorUtils.compositeColors(layerFg, layerBg);
        mBottomSheetBackgroundColorBlurFallback = getContext().getColor(
                Utilities.isDarkTheme(getContext()) ? android.R.color.system_accent2_800
                        : android.R.color.system_accent2_200);

        mSearchUiManager.initializeSearch(this);
        if (useModelRepositoryBinding()) {
            ViewEx.registerLifecycleTask(this,
                    () -> StringCacheRepository.getStringCache(getContext())
                            .forEach(mActivityContext.getUiExecutor(), c -> updateWorkUI()));
        }
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible) {
            setBackgroundColor(0x00000000);
            invalidateHeader();
        }
    }

    private int mOriginalSearchHeight = ViewGroup.LayoutParams.WRAP_CONTENT;

    private void updateAllAppsSearchVisibility() {
        if (mSearchContainer == null) {
            return;
        }
        boolean showSearch = Utilities.isShowAllAppsSearch(getContext());
        if (mSearchContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mlp) {
            mlp.height = mOriginalSearchHeight;
            mSearchContainer.setLayoutParams(mlp);
        }
        if (mSearchUiDelegate.isSearchBarFloating()) {
            if (showSearch) {
                if (mSearchContainer.getParent() != mActivityContext.getDragLayer()) {
                    if (mSearchContainer.getParent() instanceof ViewGroup oldParent) {
                        oldParent.removeView(mSearchContainer);
                    }
                    mActivityContext.getDragLayer().addView(mSearchContainer);
                    mSearchUiDelegate.onInitializeSearchBar();
                }
                mSearchContainer.setVisibility(View.VISIBLE);
            } else {
                mSearchContainer.setVisibility(View.GONE);
            }
        } else {
            if (showSearch) {
                if (mSearchContainer.getParent() != this) {
                    if (mSearchContainer.getParent() instanceof ViewGroup oldParent) {
                        oldParent.removeView(mSearchContainer);
                    }
                    addView(mSearchContainer);
                    mSearchUiDelegate.onInitializeSearchBar();
                }
                mSearchContainer.setVisibility(View.VISIBLE);
            } else {
                mSearchContainer.setVisibility(View.GONE);
            }
        }
        updateSearchBarLayout();
        setupHeader();
        updateHorizontalPagedMode();
    }

    private final com.android.launcher3.LauncherPrefChangeListener mOpacityChangeListener = key -> {
        if (com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_OPACITY.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_BG_MODE.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_TASKBAR_ALLAPPS_OPACITY.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_BLUR_INTENSITY.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_TASKBAR_ALLAPPS_BLUR_INTENSITY.equals(key)) {
            if (com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_BG_MODE.equals(key)) {
                setInsets(mInsets);
                updateCategoryBar();
            }
            invalidateHeader();
            if (mScrimView != null) {
                mScrimView.invalidate();
            }
            invalidate();
        } else if (com.android.launcher3.LauncherPrefs.KEY_SHOW_ALL_APPS_SEARCH.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_ALL_APPS_SEARCH_BOTTOM.equals(key)) {
            updateAllAppsSearchVisibility();
        } else if (com.android.launcher3.LauncherPrefs.KEY_DRAWER_PAGED.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_ALL_APPS_CATEGORIES.equals(key)
                || com.android.launcher3.LauncherPrefs.KEY_ALL_APPS_COLOR_FILTER.equals(key)) {
            updateHorizontalPagedMode();
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mSearchUiDelegate.isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())) {
            // Note: for Taskbar this is removed in TaskbarAllAppsController#cleanUpOverlay when the
            // panel is closed. Can't do so in onDetach because we are also a child of drag layer
            // so can't remove its views during that dispatch.
            if (mSearchContainer.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(mSearchContainer);
            }
            mActivityContext.getDragLayer().addView(mSearchContainer);
            mSearchUiDelegate.onInitializeSearchBar();
        }
        mActivityContext.addOnDeviceProfileChangeListener(this);
        com.android.launcher3.LauncherPrefs.get(getContext()).addListener(mOpacityChangeListener,
                com.android.launcher3.LauncherPrefs.ALLAPPS_OPACITY,
                com.android.launcher3.LauncherPrefs.ALLAPPS_BG_MODE,
                com.android.launcher3.LauncherPrefs.TASKBAR_ALLAPPS_OPACITY,
                com.android.launcher3.LauncherPrefs.ALLAPPS_BLUR_INTENSITY,
                com.android.launcher3.LauncherPrefs.TASKBAR_ALLAPPS_BLUR_INTENSITY,
                com.android.launcher3.LauncherPrefs.DRAWER_PAGED,
                com.android.launcher3.LauncherPrefs.ALL_APPS_CATEGORIES,
                com.android.launcher3.LauncherPrefs.ALL_APPS_COLOR_FILTER,
                com.android.launcher3.LauncherPrefs.ALL_APPS_SEARCH_BOTTOM,
                com.android.launcher3.LauncherPrefs.SHOW_ALL_APPS_SEARCH);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mActivityContext.removeOnDeviceProfileChangeListener(this);
        com.android.launcher3.LauncherPrefs.get(getContext()).removeListener(mOpacityChangeListener,
                com.android.launcher3.LauncherPrefs.ALLAPPS_OPACITY,
                com.android.launcher3.LauncherPrefs.ALLAPPS_BG_MODE,
                com.android.launcher3.LauncherPrefs.TASKBAR_ALLAPPS_OPACITY,
                com.android.launcher3.LauncherPrefs.ALLAPPS_BLUR_INTENSITY,
                com.android.launcher3.LauncherPrefs.TASKBAR_ALLAPPS_BLUR_INTENSITY,
                com.android.launcher3.LauncherPrefs.DRAWER_PAGED,
                com.android.launcher3.LauncherPrefs.ALL_APPS_CATEGORIES,
                com.android.launcher3.LauncherPrefs.ALL_APPS_COLOR_FILTER,
                com.android.launcher3.LauncherPrefs.ALL_APPS_SEARCH_BOTTOM,
                com.android.launcher3.LauncherPrefs.SHOW_ALL_APPS_SEARCH);
    }

    public SearchUiManager getSearchUiManager() {
        return mSearchUiManager;
    }

    public View getSearchView() {
        return mSearchContainer;
    }

    /** Invoke when the current search session is finished. */
    public void onClearSearchResult() {
        getMainAdapterProvider().clearHighlightedItem();
        animateToSearchState(false);
        rebindAdapters();
    }

    /**
     * Sets results list for search
     */
    public void setSearchResults(ArrayList<AdapterItem> results) {
        getMainAdapterProvider().clearHighlightedItem();
        if (getSearchResultList().setSearchResults(results)) {
            getSearchRecyclerView().onSearchResultsChanged();
        }
        if (results != null) {
            animateToSearchState(true);
        }
    }

    /**
     * Sets results list for search.
     *
     * @param searchResultCode indicates if the result is final or intermediate for a given query
     *                         since we can get search results from multiple sources.
     */
    public void setSearchResults(ArrayList<AdapterItem> results, int searchResultCode) {
        setSearchResults(results);
        mSearchUiDelegate.onSearchResultsChanged(results, searchResultCode);
    }

    private void animateToSearchState(boolean goingToSearch) {
        animateToSearchState(goingToSearch, DEFAULT_SEARCH_TRANSITION_DURATION_MS);
    }

    public void setAllAppsTransitionController(
            AllAppsTransitionController allAppsTransitionController) {
        mAllAppsTransitionController = allAppsTransitionController;
    }

    void animateToSearchState(boolean goingToSearch, long durationMs) {
        if (!mSearchTransitionController.isRunning() && goingToSearch == isSearching()) {
            return;
        }
        mFastScroller.setVisibility(goingToSearch ? INVISIBLE : VISIBLE);
        if (goingToSearch) {
            // Fade out the button to pause work apps.
            mWorkManager.onActivePageChanged(SEARCH);
        } else if (mAllAppsTransitionController != null) {
            // If exiting search, revert predictive back scale on all apps
            mAllAppsTransitionController.animateAllAppsToNoScale();
        }
        mSearchTransitionController.animateToState(goingToSearch, durationMs,
                /* onEndRunnable = */ () -> {
                    mIsSearching = goingToSearch;
                    updateSearchResultsVisibility();
                    int previousPage = getCurrentPage();
                    if (mRebindAdaptersAfterSearchAnimation) {
                        rebindAdapters(false);
                        mRebindAdaptersAfterSearchAnimation = false;
                    }

                    if (goingToSearch) {
                        mSearchUiDelegate.onAnimateToSearchStateCompleted();
                    } else {
                        setSearchResults(null);
                        if (mViewPager != null) {
                            mViewPager.setCurrentPage(previousPage);
                        }
                        onActivePageChanged(previousPage);
                    }
                });
    }

    public boolean shouldContainerScroll(MotionEvent ev) {
        BaseDragLayer dragLayer = mActivityContext.getDragLayer();
        // IF the MotionEvent is inside the search box or handle area, and the container keeps on
        // receiving touch input, container should move down.
        if (dragLayer.isEventOverView(mSearchContainer, ev)
                || dragLayer.isEventOverView(mBottomSheetHandleArea, ev)) {
            return true;
        }
        AllAppsRecyclerView rv = getActiveRecyclerView();
        if (rv == null) {
            return true;
        }
        if (rv.getScrollbar() != null
                && rv.getScrollbar().getThumbOffsetY() >= 0
                && dragLayer.isEventOverView(rv.getScrollbar(), ev)) {
            return false;
        }
        // Scroll if not within the container view (e.g. over large-screen scrim).
        if (!dragLayer.isEventOverView(getVisibleContainerView(), ev)) {
            return true;
        }
        return rv.shouldContainerScroll(ev, dragLayer);
    }

    /**
     * Resets the UI to be ready for fresh interactions in the future. Exits search and returns to
     * A-Z apps list.
     *
     * @param animate Whether to animate the header during the reset (e.g. switching profile tabs).
     * @param clearScrim Scrim gets set during AllAppsTransitionController and should only be
     *                  {@code true} if All Apps is not visible.
     */
    public void reset(boolean animate, boolean clearScrim) {
        reset(animate, true, clearScrim);
    }

    /**
     * Resets the UI to be ready for fresh interactions in the future.
     *
     * @param animate Whether to animate the header during the reset (e.g. switching profile tabs).
     * @param exitSearch Whether to force exit the search state and return to A-Z apps list.
     * @param clearScrim Whether to clear the all apps scrim.
     */
    public void reset(boolean animate, boolean exitSearch, boolean clearScrim) {
        // Scroll Main and Work RV to top. Search RV is done in `resetSearch`.
        for (int i = 0; i < mAH.size(); i++) {
            if (i != SEARCH && mAH.get(i).mRecyclerView != null) {
                mAH.get(i).mRecyclerView.scrollToTop();
            }
        }
        if (mHorizontalPager != null) {
            mHorizontalPager.snapToPageImmediately(0);
        }
        if (mTouchHandler != null) {
            mTouchHandler.endFastScrolling();
        }
        if (mHeader != null && mHeader.getVisibility() == VISIBLE) {
            mHeader.reset(animate);
        }
        // Reset the base recycler view after transitioning home.
        updateHeaderScroll(0);
        if (exitSearch) {
            // Reset the search bar and search RV after transitioning home.
            mActivityContext.getUiExecutor().getHandler().post(mSearchUiManager::resetSearch);
        }
        if (isSearching()) {
            mWorkManager.reset();
        }
        if (mScrimView != null && clearScrim) {
            mScrimView.setDrawingController(null);
        }
    }

    /**
     * Exits search and returns to A-Z apps list. Scroll to the private space header.
     */
    public void resetAndScrollToPrivateSpaceHeader() {
        // Animate to A-Z with 0 time to reset the animation with proper state management.
        // We can't rely on `animateToSearchState` with delay inside `resetSearch` because that will
        // conflict with following scrolling to bottom, so we need it with 0 time here.
        animateToSearchState(false, 0);

        mActivityContext.getUiExecutor().getHandler().post(() -> {
            // Reset the search bar after transitioning home.
            // When `resetSearch` is called after `animateToSearchState` is finished, the inside
            // `animateToSearchState` with delay is a just no-op and return early.
            mSearchUiManager.resetSearch();
            // Switch to the main tab
            switchToTab(ActivityAllAppsContainerView.AdapterHolder.MAIN);
            // Scroll to bottom
            if (mPrivateProfileManager != null) {
                mPrivateProfileManager.scrollForHeaderToBeVisibleInContainer(
                        getActiveAppsRecyclerView(),
                        getPersonalAppList().getAdapterItems(),
                        mPrivateProfileManager.getPsHeaderHeight(),
                        mActivityContext.getDeviceProfile().getAllAppsProfile().getCellHeightPx());
            }
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        mSearchUiManager.preDispatchKeyEvent(event);
        return super.dispatchKeyEvent(event);
    }

    public String getDescription() {
        if (!mUsingTabs && isSearching()) {
            return getContext().getString(R.string.all_apps_search_results);
        } else {
            StringCache cache = mActivityContext.getStringCache();
            if (mUsingTabs) {
                if (cache != null) {
                    return isPersonalTab()
                            ? cache.allAppsPersonalTabAccessibility
                            : cache.allAppsWorkTabAccessibility;
                } else {
                    return isPersonalTab()
                            ? getContext().getString(R.string.all_apps_button_personal_label)
                            : getContext().getString(R.string.all_apps_button_work_label);
                }
            }
            return getContext().getString(R.string.all_apps_button_label);
        }
    }

    public boolean isSearching() {
        return mIsSearching;
    }

    /**
     * @return {@code true} if back gesture should exit search rather than change launcher state.
      */
    public boolean shouldBackExitSearch() {
        return isSearching() || (mSearchUiManager != null && !mSearchUiManager.isSearchQueryEmpty())
                || (mSearchUiManager != null && mSearchUiManager.getEditText() != null && mSearchUiManager.getEditText().isFocused());
    }

    @Override
    public void onActivePageChanged(int currentActivePage) {
        if (mSearchTransitionController.isRunning()) {
            // Will be called at the end of the animation.
            return;
        }
        if (currentActivePage != SEARCH) {
            mActivityContext.hideKeyboard();
        }
        if (mAH.get(currentActivePage).mRecyclerView != null) {
            mAH.get(currentActivePage).mRecyclerView.bindFastScrollbar(mFastScroller,
                    ALL_APPS_SCROLLER);
        }
        // Header keeps track of active recycler view to properly render header protection.
        mHeader.setActiveRV(currentActivePage);
        reset(true /* animate */, !isSearching() /* exitSearch */, false /* clearScrim */);

        mWorkManager.onActivePageChanged(currentActivePage);
    }

    protected void rebindAdapters() {
        rebindAdapters(false /* force */);
    }

    protected void rebindAdapters(boolean force) {
        Log.d(TAG, "rebindAdapters: force: " + force);
        if (mSearchTransitionController.isRunning()) {
            mRebindAdaptersAfterSearchAnimation = true;
            return;
        }
        updateSearchResultsVisibility();

        boolean showTabs = shouldShowTabs();
        if (showTabs == mUsingTabs && !force) {
            Log.d(TAG, "rebindAdapters: Not needed.");
            return;
        }

        // replaceAppsRVcontainer() needs to use both mUsingTabs value to remove the old view AND
        // showTabs value to create new view. Hence the mUsingTabs new value assignment MUST happen
        // after this call.
        replaceAppsRVContainer(showTabs);
        mUsingTabs = showTabs;

        mAllAppsStore.unregisterIconContainer(mAH.get(AdapterHolder.MAIN).mRecyclerView);
        mAllAppsStore.unregisterIconContainer(mAH.get(AdapterHolder.WORK).mRecyclerView);
        mAllAppsStore.unregisterIconContainer(mAH.get(AdapterHolder.SEARCH).mRecyclerView);

        final AllAppsRecyclerView mainRecyclerView;
        final AllAppsRecyclerView workRecyclerView;
        if (mUsingTabs) {
            mainRecyclerView = (AllAppsRecyclerView) mViewPager.getChildAt(0);
            workRecyclerView = (AllAppsRecyclerView) mViewPager.getChildAt(1);
            mAH.get(AdapterHolder.MAIN).setup(mainRecyclerView, mPersonalMatcher);
            mAH.get(AdapterHolder.WORK).setup(workRecyclerView, mWorkManager.getItemInfoMatcher());
            workRecyclerView.setId(R.id.apps_list_view_work);
            if (enableExpandingPauseWorkButton()
                    || FeatureFlags.ENABLE_EXPANDING_PAUSE_WORK_BUTTON.get()) {
                mAH.get(AdapterHolder.WORK).mRecyclerView.addOnScrollListener(
                        mWorkManager.newScrollListener());
            }
            mViewPager.getPageIndicator().setActiveMarker(AdapterHolder.MAIN);
            findViewById(R.id.tab_personal)
                    .setOnClickListener((View view) -> {
                        Log.d(TAG, "rebindAdapters: " + "Clicked personal tab.");
                        if (mViewPager.snapToPage(AdapterHolder.MAIN)) {
                            mActivityContext.getStatsLogManager().logger()
                                    .log(LAUNCHER_ALLAPPS_TAP_ON_PERSONAL_TAB);
                        }
                    });
            findViewById(R.id.tab_work)
                    .setOnClickListener((View view) -> {
                        Log.d(TAG, "rebindAdapters: " + "Clicked work tab.");
                        if (mViewPager.snapToPage(AdapterHolder.WORK)) {
                            mActivityContext.getStatsLogManager().logger()
                                    .log(LAUNCHER_ALLAPPS_TAP_ON_WORK_TAB);
                        }
                    });
            setDeviceManagementResources();
            if (mHeader.isSetUp()) {
                onActivePageChanged(mViewPager.getNextPage());
            }
        } else {
            mainRecyclerView = findViewById(R.id.apps_list_view);
            workRecyclerView = null;
            mAH.get(AdapterHolder.MAIN).setup(mainRecyclerView, mPersonalMatcher);
            mAH.get(AdapterHolder.WORK).mRecyclerView = null;
        }
        setUpCustomRecyclerViewPool(
                mainRecyclerView,
                workRecyclerView,
                mActivityContext.getActivityComponent().getSharedAppsPool());
        setupHeader();

        if (isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())) {
            // Keep the scroller above the search bar.
            RelativeLayout.LayoutParams scrollerLayoutParams =
                    (LayoutParams) mFastScroller.getLayoutParams();
            scrollerLayoutParams.bottomMargin = mSearchContainer.getHeight()
                    + getResources().getDimensionPixelSize(
                            R.dimen.fastscroll_bottom_margin_floating_search);
        }

        mAllAppsStore.registerIconContainer(mAH.get(AdapterHolder.MAIN).mRecyclerView);
        mAllAppsStore.registerIconContainer(mAH.get(AdapterHolder.WORK).mRecyclerView);
        mAllAppsStore.registerIconContainer(mAH.get(AdapterHolder.SEARCH).mRecyclerView);
    }

    /**
     * Wire custom {@link RecyclerView.RecycledViewPool} to main and work
     * {@link AllAppsRecyclerView}.
     *
     * Also update max pool size. This is because all apps rv's hidden visibility is changed to
     * {@link View#GONE} from {@link View#INVISIBLE}, thus we cannot rely on layout pass to update
     * pool size.
     */
    private static void setUpCustomRecyclerViewPool(
            @NonNull AllAppsRecyclerView mainRecyclerView,
            @Nullable AllAppsRecyclerView workRecyclerView,
            @NonNull AllAppsRecyclerViewPool recycledViewPool) {
        mainRecyclerView.setRecycledViewPool(recycledViewPool);
        if (workRecyclerView != null) {
            workRecyclerView.setRecycledViewPool(recycledViewPool);
        }
        mainRecyclerView.updatePoolSize();
    }

    private void replaceAppsRVContainer(boolean showTabs) {
        Log.d(TAG, "replaceAppsRVContainer: showTabs: " + showTabs);
        for (int i = AdapterHolder.MAIN; i <= AdapterHolder.WORK; i++) {
            AdapterHolder adapterHolder = mAH.get(i);
            if (adapterHolder.mRecyclerView != null) {
                adapterHolder.mRecyclerView.setLayoutManager(null);
                adapterHolder.mRecyclerView.setAdapter(null);
            }
        }
        View oldView = getAppsRecyclerViewContainer();
        int index = indexOfChild(oldView);
        removeView(oldView);
        int layout = showTabs ? R.layout.all_apps_tabs : R.layout.all_apps_rv_layout;
        final View rvContainer = getLayoutInflater().inflate(layout, this, false);
        addView(rvContainer, index);
        if (showTabs) {
            mViewPager = (AllAppsPagedView) rvContainer;
            mViewPager.initParentViews(this);
            mViewPager.getPageIndicator().setOnActivePageChangedListener(this);
            mViewPager.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    @Px final int bottomOffsetPx =
                            (int) (ActivityAllAppsContainerView.this.getMeasuredHeight()
                                    * PREDICTIVE_BACK_MIN_SCALE);
                    outline.setRect(
                            0,
                            0,
                            view.getMeasuredWidth(),
                            view.getMeasuredHeight() + bottomOffsetPx);
                }
            });

            mWorkManager.reset();
            post(() -> mAH.get(AdapterHolder.WORK).applyPadding());
        } else {
            mWorkManager.detachWorkUtilityViews();
            mViewPager = null;
        }

        removeCustomRules(rvContainer);
        removeCustomRules(getSearchRecyclerView());
        if (isSearchBarFloating() || !Utilities.isShowAllAppsSearch(getContext())) {
            alignParentTop(rvContainer, showTabs);
            alignParentTop(getSearchRecyclerView(), /* tabs= */ false);
        } else {
            layoutBelowSearchContainer(rvContainer, showTabs);
            layoutBelowSearchContainer(getSearchRecyclerView(), /* tabs= */ false);
        }

        updateSearchResultsVisibility();
    }

    void setupHeader() {
        mAdditionalHeaderRows.forEach(row -> mHeader.onPluginDisconnected(row));

        mHeader.setVisibility(View.VISIBLE);
        boolean tabsHidden = !mUsingTabs;
        mHeader.setup(
                mAH.get(AdapterHolder.MAIN).mRecyclerView,
                mAH.get(AdapterHolder.WORK).mRecyclerView,
                (SearchRecyclerView) mAH.get(SEARCH).mRecyclerView,
                getCurrentPage(),
                tabsHidden);

        int padding = mHeader.getMaxTranslation();
        mAH.forEach(adapterHolder -> {
            adapterHolder.mPadding.top = padding;
            adapterHolder.applyPadding();
            if (adapterHolder.mRecyclerView != null) {
                adapterHolder.mRecyclerView.scrollToTop();
            }
        });
        syncHorizontalPagerTopPadding();
        mAdditionalHeaderRows.forEach(row -> mHeader.onPluginConnected(row, mActivityContext));

        removeCustomRules(mHeader);
        if (isSearchBarFloating() || !Utilities.isShowAllAppsSearch(getContext())) {
            alignParentTop(mHeader, false /* includeTabsMargin */);
        } else {
            layoutBelowSearchContainer(mHeader, false /* includeTabsMargin */);
        }
    }

    /**
     * Force header height update with an offset. Used by SearchView to
     * request {@link FloatingHeaderView} to update its maxTranslation for multiline search bar.
     */
    public void forceUpdateHeaderHeight(int offset) {
        mHeader.updateSearchBarOffset(offset);
    }

    @Override
    public void addChildrenForAccessibility(ArrayList<View> arrayList) {
        super.addChildrenForAccessibility(arrayList);
        if (!Flags.floatingSearchBar()) {
            // Searchbox container is visually at the top of the all apps UI but it's present in
            // end of the children list.
            // We need to move the searchbox to the top in a11y tree for a11y services to read the
            // all apps screen in same as visual order.
            arrayList.stream().filter(v -> v.getId() == R.id.search_container_all_apps)
                    .findFirst().ifPresent(v -> {
                        arrayList.remove(v);
                        arrayList.add(0, v);
                    });
        }
    }

    protected void updateHeaderScroll(int scrolledOffset) {
        float prog = Utilities.boundToRange((float) scrolledOffset / mHeaderThreshold, 0f, 1f);
        int headerColor = getHeaderColor(prog);
        int tabsAlpha = mHeader.getPeripheralProtectionHeight(/* expectedHeight */ false) == 0 ? 0
                : (int) (Utilities.boundToRange(
                        (scrolledOffset + mHeader.mSnappedScrolledY) / mHeaderThreshold, 0f, 1f)
                        * 255);
        if (headerColor != mHeaderColor || mTabsProtectionAlpha != tabsAlpha) {
            mHeaderColor = headerColor;
            mTabsProtectionAlpha = tabsAlpha;
            invalidateHeader();
        }
        if (mSearchUiManager.getEditText() == null) {
            return;
        }

        boolean bgVisible = mSearchUiManager.getBackgroundVisibility();
        if (scrolledOffset == 0 && !isSearching()) {
            bgVisible = true;
        } else if (scrolledOffset > mHeaderThreshold) {
            bgVisible = false;
        }
        mSearchUiManager.setBackgroundVisibility(bgVisible, 1 - prog);
    }

    protected int getHeaderColor(float blendRatio) {
        return isBackgroundBlurEnabled()
                ? ColorUtils.setAlphaComponent(mHeaderProtectionColor, (int) (blendRatio * 255))
                : ColorUtils.blendARGB(getBackgroundColor(), mHeaderProtectionColor, blendRatio);
    }

    public int getEffectiveOpacity() {
        if (mActivityContext instanceof com.android.launcher3.taskbar.overlay.TaskbarOverlayContext) {
            return Utilities.getTaskbarAllAppsOpacity(getContext());
        }
        return Utilities.getAllAppsOpacity(getContext());
    }

    public int getEffectiveBlurIntensity() {
        return getEffectiveOpacity();
    }

    int getBackgroundColor() {
        String bgMode = Utilities.getAllAppsBgMode(getContext());
        int opacity = getEffectiveOpacity();
        if ("blur".equals(bgMode)) {
            int frostAlpha = Math.round(opacity * 0.45f * 2.55f);
            return ColorUtils.setAlphaComponent(mBottomSheetBackgroundColorBlurFallback, frostAlpha);
        }
        int alpha = Math.round(opacity * 2.55f);
        if ("light".equals(bgMode)) {
            return ColorUtils.setAlphaComponent(Color.WHITE, alpha);
        }
        if ("dark".equals(bgMode)) {
            return ColorUtils.setAlphaComponent(Color.BLACK, alpha);
        }
        if (opacity >= 100) {
            return mBottomSheetBackgroundColorBlurFallback;
        }
        // Faux-blur frosted appearance: blend base theme surface with subtle frost tint
        int frostedBase = ColorUtils.blendARGB(mBottomSheetBackgroundColorBlurFallback,
                mBottomSheetBackgroundColorOverBlur, 0.35f);
        return ColorUtils.setAlphaComponent(frostedBase, alpha);
    }

    boolean isBackgroundBlurEnabled() {
        return false;
    }

    /**
     * @return true if the search bar is floating above this container (at the bottom of the screen)
     */
    public boolean isSearchBarFloating() {
        return mSearchUiDelegate.isSearchBarFloating()
                || Utilities.isAllAppsSearchBottom(getContext())
                || Utilities.isAllAppsCategoriesEnabled(getContext());
    }

    /**
     * Whether the <em>floating</em> search bar should appear as a small pill when not focused.
     * <p>
     * Note: This method mirrors one in LauncherState. For subclasses that use Launcher, it likely
     * makes sense to use that method to derive an appropriate value for the current/target state.
     */
    public boolean shouldFloatingSearchBarBePillWhenUnfocused() {
        return false;
    }

    /**
     * How far from the bottom of the screen the <em>floating</em> search bar should rest when the
     * IME is not present.
     * <p>
     * To hide offscreen, use a negative value.
     * <p>
     * Note: if the provided value is non-negative but less than the current bottom insets, the
     * insets will be applied. As such, you can use 0 to default to this.
     * <p>
     * Note: This method mirrors one in LauncherState. For subclasses that use Launcher, it likely
     * makes sense to use that method to derive an appropriate value for the current/target state.
     */
    public int getFloatingSearchBarRestingMarginBottom() {
        return 0;
    }

    /**
     * How far from the start of the screen the <em>floating</em> search bar should rest.
     * <p>
     * To use original margin, return a negative value.
     * <p>
     * Note: This method mirrors one in LauncherState. For subclasses that use Launcher, it likely
     * makes sense to use that method to derive an appropriate value for the current/target state.
     */
    public int getFloatingSearchBarRestingMarginStart() {
        DeviceProfile dp = mActivityContext.getDeviceProfile();
        return dp.getAllAppsProfile().getLeftRightMargin()
                + dp.getAllAppsIconStartMargin(mActivityContext);
    }

    /**
     * How far from the end of the screen the <em>floating</em> search bar should rest.
     * <p>
     * To use original margin, return a negative value.
     * <p>
     * Note: This method mirrors one in LauncherState. For subclasses that use Launcher, it likely
     * makes sense to use that method to derive an appropriate value for the current/target state.
     */
    public int getFloatingSearchBarRestingMarginEnd() {
        DeviceProfile dp = mActivityContext.getDeviceProfile();
        return dp.getAllAppsProfile().getLeftRightMargin()
                + dp.getAllAppsIconStartMargin(mActivityContext);
    }

    private void layoutBelowSearchContainer(View v, boolean includeTabsMargin) {
        if (!(v.getLayoutParams() instanceof RelativeLayout.LayoutParams)) {
            return;
        }

        RelativeLayout.LayoutParams layoutParams = (LayoutParams) v.getLayoutParams();
        layoutParams.addRule(RelativeLayout.ALIGN_TOP, R.id.search_container_all_apps);

        int topMargin = getContext().getResources().getDimensionPixelSize(
                R.dimen.all_apps_header_top_margin);
        if (includeTabsMargin) {
            topMargin += getContext().getResources().getDimensionPixelSize(
                    R.dimen.all_apps_header_pill_height);
        }
        layoutParams.topMargin = topMargin;
    }

    private void alignParentTop(View v, boolean includeTabsMargin) {
        if (!(v.getLayoutParams() instanceof RelativeLayout.LayoutParams)) {
            return;
        }

        RelativeLayout.LayoutParams layoutParams = (LayoutParams) v.getLayoutParams();
        layoutParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        layoutParams.topMargin =
                includeTabsMargin
                        ? getContext().getResources().getDimensionPixelSize(
                        R.dimen.all_apps_header_pill_height)
                        : 0;
    }

    private void removeCustomRules(View v) {
        if (!(v.getLayoutParams() instanceof RelativeLayout.LayoutParams)) {
            return;
        }

        RelativeLayout.LayoutParams layoutParams = (LayoutParams) v.getLayoutParams();
        layoutParams.removeRule(RelativeLayout.ABOVE);
        layoutParams.removeRule(RelativeLayout.ALIGN_TOP);
        layoutParams.removeRule(RelativeLayout.ALIGN_PARENT_TOP);
    }

    protected BaseAllAppsAdapter createAdapter(AlphabeticalAppsList appsList) {
        return new AllAppsGridAdapter(mActivityContext, getLayoutInflater(), appsList,
                mMainAdapterProvider);
    }

    public boolean isInAllApps() {
        // TODO: Make this abstract
        return true;
    }

    /**
     * Inflates the search bar
     */
    protected View inflateSearchBar() {
        return mSearchUiDelegate.inflateSearchBar();
    }

    /** The adapter provider for the main section. */
    public final SearchAdapterProvider<?> getMainAdapterProvider() {
        return mMainAdapterProvider;
    }

    @Override
    protected void dispatchRestoreInstanceState(SparseArray<Parcelable> sparseArray) {
        try {
            // Many slice view id is not properly assigned, and hence throws null
            // pointer exception in the underneath method. Catching the exception
            // simply doesn't restore these slice views. This doesn't have any
            // user visible effect because because we query them again.
            super.dispatchRestoreInstanceState(sparseArray);
        } catch (Exception e) {
            Log.e("AllAppsContainerView", "restoreInstanceState viewId = 0", e);
        }

        Bundle state = (Bundle) sparseArray.get(R.id.work_tab_state_id, null);
        if (state != null) {
            int currentPage = state.getInt(BUNDLE_KEY_CURRENT_PAGE, 0);
            if (currentPage == AdapterHolder.WORK && mViewPager != null) {
                mViewPager.setCurrentPage(currentPage);
                rebindAdapters();
            } else {
                reset(true, false /* clearScrim */);
            }
        }
    }

    @Override
    protected void dispatchSaveInstanceState(SparseArray<Parcelable> container) {
        super.dispatchSaveInstanceState(container);
        Bundle state = new Bundle();
        state.putInt(BUNDLE_KEY_CURRENT_PAGE, getCurrentPage());
        container.put(R.id.work_tab_state_id, state);
    }

    /** @deprecated Get it from {@link ActivityContext#getActivityComponent()} */
    @Deprecated
    public AllAppsStore getAppsStore() {
        return mAllAppsStore;
    }

    public WorkProfileManager getWorkManager() {
        return mWorkManager;
    }

    /** Returns whether Private Profile has been setup. */
    public boolean hasPrivateProfile() {
        return mHasPrivateApps;
    }

    @Override
    public void onDeviceProfileChanged(DeviceProfile dp) {
        for (AdapterHolder holder : mAH) {
            holder.mAdapter.setAppsPerRow(dp.getAllAppsProfile().getNumShownAllAppsColumns());
            holder.mAppsList.setNumAppsPerRowAllApps(
                    dp.getAllAppsProfile().getNumShownAllAppsColumns());
            if (holder.mRecyclerView != null) {
                // Remove all views and clear the pool, while keeping the data same. After this
                // call, all the viewHolders will be recreated.
                holder.mRecyclerView.swapAdapter(holder.mRecyclerView.getAdapter(), true);
                holder.mRecyclerView.getRecycledViewPool().clear();
            }
        }

        int navBarScrimColor = Themes.getNavBarScrimColor(mActivityContext);
        if (mNavBarScrimPaint.getColor() != navBarScrimColor) {
            mNavBarScrimPaint.setColor(navBarScrimColor);
            invalidate();
        }
    }

    @VisibleForTesting
    public void onAppsUpdated() {
        Log.d(TAG, "onAppsUpdated; number of apps: " + mAllAppsStore.getApps().length);
        initProfileStatus();
        if (!isSearching()) {
            rebindAdapters();
        }
        updateHorizontalPagedMode();
        if (mHasWorkApps) {
            mWorkManager.reset();
        }
        if (mHasPrivateApps) {
            mPrivateProfileManager.reset();
        }

        mActivityContext.getStatsLogManager().logger()
                .withCardinality(mAllAppsStore.getApps().length)
                .log(LAUNCHER_ALLAPPS_COUNT);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        // The AllAppsContainerView houses the QSB and is hence visible from the Workspace
        // Overview states. We shouldn't intercept for the scrubber in these cases.
        if (!isInAllApps()) {
            mTouchHandler = null;
            return false;
        }

        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            AllAppsRecyclerView rv = getActiveRecyclerView();
            if (rv != null && rv.getScrollbar() != null
                    && rv.getScrollbar().isHitInParent(ev.getX(), ev.getY(), mFastScrollerOffset)) {
                mTouchHandler = rv.getScrollbar();
            } else {
                mTouchHandler = null;
            }
        }
        if (mTouchHandler != null) {
            return mTouchHandler.handleTouchEvent(ev, mFastScrollerOffset);
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isInAllApps()) {
            return false;
        }

        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            AllAppsRecyclerView rv = getActiveRecyclerView();
            if (rv != null && rv.getScrollbar() != null
                    && rv.getScrollbar().isHitInParent(ev.getX(), ev.getY(), mFastScrollerOffset)) {
                mTouchHandler = rv.getScrollbar();
            } else {
                mTouchHandler = null;

            }
        }
        if (mTouchHandler != null) {
            mTouchHandler.handleTouchEvent(ev, mFastScrollerOffset);
            return true;
        }
        if (isSearching()
                && mActivityContext.getDragLayer().isEventOverView(getVisibleContainerView(), ev)) {
            // if in search state, consume touch event.
            return true;
        }
        return false;
    }

    /** The current active recycler view (A-Z list from one of the profiles, or search results). */
    public AllAppsRecyclerView getActiveRecyclerView() {
        if (isSearching()) {
            return getSearchRecyclerView();
        }
        return getActiveAppsRecyclerView();
    }

    /** Run some code on all the recycler views. */
    protected void forAllRecyclerViews(Consumer<AllAppsRecyclerView> consumer) {
        for (AdapterHolder holder : mAH) {
            if (holder.mRecyclerView == null) {
                continue;
            }
            consumer.accept(holder.mRecyclerView);
        }
    }

    /** The current focus change listener in the search container. */
    public OnFocusChangeListener getSearchFocusChangeListener() {
        return mAH.get(AdapterHolder.SEARCH).mOnFocusChangeListener;
    }

    /** The current apps recycler view in the container. */
    private AllAppsRecyclerView getActiveAppsRecyclerView() {
        if (!mUsingTabs || isPersonalTab()) {
            return mAH.get(AdapterHolder.MAIN).mRecyclerView;
        } else {
            return mAH.get(AdapterHolder.WORK).mRecyclerView;
        }
    }

    private void initProfileStatus() {
        mHasWorkApps = Stream.of(mAllAppsStore.getApps())
                .anyMatch(mWorkManager.getItemInfoMatcher());
        mHasPrivateApps = Stream.of(mAllAppsStore.getApps())
                .anyMatch(mPrivateProfileManager.getItemInfoMatcher());
    }

    /**
     * The container for A-Z apps (the ViewPager for main+work tabs, or main RV). This is currently
     * hidden while searching.
     */
    public ViewGroup getAppsRecyclerViewContainer() {
        return mViewPager != null ? mViewPager : findViewById(R.id.apps_list_view);
    }

    /** The RV for search results, which is hidden while A-Z apps are visible. */
    public SearchRecyclerView getSearchRecyclerView() {
        return mSearchRecyclerView;
    }

    protected boolean isPersonalTab() {
        return mViewPager == null || mViewPager.getNextPage() == 0;
    }

    /**
     * Switches the current page to the provided {@code tab} if tabs are supported, otherwise does
     * nothing.
     */
    public void switchToTab(int tab) {
        if (mUsingTabs) {
            mViewPager.setCurrentPage(tab);
        }
    }

    public LayoutInflater getLayoutInflater() {
        return mSearchUiDelegate.getLayoutInflater();
    }

    @Override
    public void onDropCompleted(View target, DragObject d, boolean success) {}

    @Override
    public void setInsets(Rect insets) {
        mInsets.set(insets);
        DeviceProfile grid = mActivityContext.getDeviceProfile();

        applyAdapterSideAndBottomPaddings(grid);

        MarginLayoutParams mlp = (MarginLayoutParams) getLayoutParams();
        // Ignore left/right insets on tablet because we are already centered in-screen.
        if (grid.getDeviceProperties().isLargeScreen()) {
            mlp.leftMargin = mlp.rightMargin = 0;
        } else {
            mlp.leftMargin = insets.left;
            mlp.rightMargin = insets.right;
        }
        setLayoutParams(mlp);

        boolean customBg = !"default".equals(Utilities.getAllAppsBgMode(getContext()));
        if (mBottomSheetHandleArea != null) {
            mBottomSheetHandleArea.setVisibility(customBg ? GONE : VISIBLE);
        }
        if (!grid.isVerticalBarLayout() || FeatureFlags.enableResponsiveWorkspace()) {
            boolean showCategories = Utilities.isAllAppsCategoriesEnabled(getContext()) && !isSearching();
            int topPadding = customBg
                    ? (showCategories ? 0 : insets.top + Utilities.dpToPx(6))
                    : grid.getAllAppsProfile().getPadding().top;
            setPadding(grid.getAllAppsProfile().getLeftRightMargin(), topPadding,
                    grid.getAllAppsProfile().getLeftRightMargin(), 0);
        }
        InsettableFrameLayout.dispatchInsets(this, insets);
        updateSearchBarLayout();
        updateHorizontalPageIndicatorMargin();
    }

    private void updateHorizontalPageIndicatorMargin() {
        if (mHorizontalPageIndicator == null) {
            return;
        }
        if (mHorizontalPageIndicator.getLayoutParams() instanceof LayoutParams indLp) {
            int extraBottom = (isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext()))
                    ? mActivityContext.getDeviceProfile().getHotseatProfile().getQsbHeight()
                            + Utilities.dpToPx(16)
                    : 0;
            int targetBottom = mInsets.bottom + Utilities.dpToPx(14) + extraBottom;
            if (indLp.bottomMargin != targetBottom) {
                indLp.bottomMargin = targetBottom;
                mHorizontalPageIndicator.setLayoutParams(indLp);
            }
        }
    }

    /**
     * Returns a padding in case a scrim is shown on the bottom of the view and a padding is needed.
     */
    protected int computeNavBarScrimHeight(WindowInsets insets) {
        return 0;
    }

    /**
     * Returns the current height of nav bar scrim
     */
    public int getNavBarScrimHeight() {
        return mNavBarScrimHeight;
    }

    @Override
    public WindowInsets dispatchApplyWindowInsets(WindowInsets insets) {
        mNavBarScrimHeight = computeNavBarScrimHeight(insets);
        applyAdapterSideAndBottomPaddings(mActivityContext.getDeviceProfile());
        if (mSearchContainer != null && mSearchContainer.getParent() == this) {
            if (isSearchBarFloating()) {
                int imeBottom = insets.isVisible(WindowInsets.Type.ime())
                        ? insets.getInsets(WindowInsets.Type.ime()).bottom : 0;
                mSearchContainer.setTranslationY(-Math.max(0, imeBottom - mInsets.bottom));
            } else {
                mSearchContainer.setTranslationY(0f);
            }
        }
        return super.dispatchApplyWindowInsets(insets);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);

        if (mNavBarScrimHeight > 0) {
            float left = (getWidth() - getWidth() / getScaleX()) / 2;
            float top = getHeight() / 2f + (getHeight() / 2f - mNavBarScrimHeight) / getScaleY();
            canvas.drawRect(left, top, getWidth() / getScaleX(),
                    top + mNavBarScrimHeight / getScaleY(), mNavBarScrimPaint);
        }
    }

    protected void updateSearchResultsVisibility() {
        if (isSearching()) {
            getSearchRecyclerView().setVisibility(VISIBLE);
            getAppsRecyclerViewContainer().setVisibility(GONE);
            mHeader.setVisibility(GONE);
        } else {
            getSearchRecyclerView().setVisibility(GONE);
            getAppsRecyclerViewContainer().setVisibility(VISIBLE);
            mHeader.setVisibility(VISIBLE);
        }
        if (mHeader.isSetUp()) {
            mHeader.setActiveRV(getCurrentPage());
        }
        updateHorizontalPagedMode();
    }

    private void initHorizontalPagedViews() {
        Context context = getContext();
        mHorizontalPageIndicator = new com.android.launcher3.pageindicators.PageIndicatorDots(context);
        mHorizontalPageIndicator.setId(View.generateViewId());
        int indicatorHeight = Utilities.dpToPx(24);
        LayoutParams indLp = new LayoutParams(
                LayoutParams.MATCH_PARENT, indicatorHeight);
        indLp.addRule(ALIGN_PARENT_BOTTOM);
        mHorizontalPageIndicator.setVisibility(GONE);
        addView(mHorizontalPageIndicator, indLp);
        updateHorizontalPageIndicatorMargin();

        mHorizontalPager = new AllAppsHorizontalPager(context);
        mHorizontalPager.setId(View.generateViewId());
        LayoutParams pagerLp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        pagerLp.addRule(ABOVE, mHorizontalPageIndicator.getId());
        if (mSearchContainer != null && !isSearchBarFloating()
                && mSearchContainer.getParent() == this && mSearchContainer.getId() != NO_ID) {
            pagerLp.addRule(BELOW, mSearchContainer.getId());
        }
        mHorizontalPager.setVisibility(GONE);
        int headerIdx = mHeader != null ? indexOfChild(mHeader) : -1;
        if (headerIdx >= 0) {
            addView(mHorizontalPager, headerIdx, pagerLp);
        } else {
            addView(mHorizontalPager, pagerLp);
        }
    }

    private void syncHorizontalPagerTopPadding() {
        if (mHorizontalPager == null) {
            return;
        }
        int topPad = 0;
        if (mHeader != null && mHeader.getVisibility() == VISIBLE) {
            topPad = mHeader.getMaxTranslation();
            if (mHorizontalPager.getLayoutParams() instanceof LayoutParams lp
                    && lp.getRule(BELOW) == 0) {
                topPad += Math.max(0, mHeader.getTop());
            }
        }
        if (mHorizontalPager.getPaddingTop() != topPad) {
            mHorizontalPager.setPadding(0, topPad, 0, 0);
            mHorizontalPager.rebuildPages();
        }
    }

    private void updateHorizontalPagedMode() {
        updateCategoryBar();
        if (mHorizontalPager == null || mHorizontalPageIndicator == null) {
            return;
        }
        boolean paged = Utilities.isDrawerPagedEnabled(getContext()) && !isSearching();
        View rvContainer = getAppsRecyclerViewContainer();
        if (paged) {
            if (rvContainer != null) {
                rvContainer.setVisibility(GONE);
            }
            if (mFastScroller != null) {
                mFastScroller.setVisibility(INVISIBLE);
            }
            if (mFastScrollLetterLayout != null) {
                mFastScrollLetterLayout.setVisibility(GONE);
            }
            mHorizontalPager.setVisibility(VISIBLE);
            mHorizontalPageIndicator.setVisibility(VISIBLE);
            syncHorizontalPagerTopPadding();
            AdapterHolder mainHolder = mAH.get(AdapterHolder.MAIN);
            if (mainHolder != null && mainHolder.mAppsList != null) {
                mHorizontalPager.setup(
                        mActivityContext,
                        mainHolder.mAppsList,
                        mActivityContext.getItemOnClickListener(),
                        mActivityContext.getAllAppsItemLongClickListener(),
                        mActivityContext.getAllAppsItemCustomActionsListener(),
                        mHorizontalPageIndicator);
            }
        } else {
            mHorizontalPager.setVisibility(GONE);
            mHorizontalPageIndicator.setVisibility(GONE);
            if (!isSearching()) {
                if (rvContainer != null) {
                    rvContainer.setVisibility(VISIBLE);
                }
                if (mFastScroller != null) {
                    mFastScroller.setVisibility(VISIBLE);
                }
            }
        }
    }

    private void initCategoryBar() {
        Context context = getContext();
        mCategoryBarContainer = new android.widget.LinearLayout(context);
        mCategoryBarContainer.setId(View.generateViewId());
        mCategoryBarContainer.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        mCategoryBarContainer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        mCategoryBarContainer.setPadding(
                Utilities.dpToPx(4), Utilities.dpToPx(4), Utilities.dpToPx(4), Utilities.dpToPx(4));
        mCategoryBarContainer.setBackground(null);
        mCategoryBarContainer.setElevation(0f);

        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(context);
        hsv.setHorizontalScrollBarEnabled(false);
        android.widget.LinearLayout.LayoutParams hsvLp =
                new android.widget.LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        android.widget.LinearLayout tabsRow = new android.widget.LinearLayout(context);
        tabsRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        tabsRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

        int[] catLabels = new int[] {
                R.string.all_apps_cat_all,
                R.string.all_apps_cat_communication,
                R.string.all_apps_cat_entertainment,
                R.string.all_apps_cat_games,
                R.string.all_apps_cat_photography,
                R.string.all_apps_cat_productivity,
                R.string.all_apps_cat_tools,
        };

        mCategoryTabViews.clear();
        mCategoryIndicatorViews.clear();
        for (int i = 0; i < catLabels.length; i++) {
            final int catIndex = i;
            android.widget.LinearLayout tabItem = new android.widget.LinearLayout(context);
            tabItem.setOrientation(android.widget.LinearLayout.VERTICAL);
            tabItem.setGravity(android.view.Gravity.CENTER);
            tabItem.setPadding(
                    Utilities.dpToPx(16), Utilities.dpToPx(8), Utilities.dpToPx(16), Utilities.dpToPx(8));

            android.widget.TextView tv = new android.widget.TextView(context);
            tv.setText(catLabels[i]);
            tv.setTextSize(14f);
            tv.setSingleLine(true);

            View indicator = new View(context);
            indicator.setVisibility(GONE);

            tabItem.addView(tv, new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            tabItem.addView(indicator, new android.widget.LinearLayout.LayoutParams(0, 0));
            tabItem.setOnClickListener(v -> {
                mSelectedCategory = catIndex;
                refreshCategoryTabsUi();
                applyCategoryFilter();
            });

            mCategoryTabViews.add(tv);
            mCategoryIndicatorViews.add(indicator);
            android.widget.LinearLayout.LayoutParams tabLp =
                    new android.widget.LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tabLp.setMargins(Utilities.dpToPx(4), 0, Utilities.dpToPx(4), 0);
            tabsRow.addView(tabItem, tabLp);
        }

        hsv.addView(tabsRow, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mCategoryBarContainer.addView(hsv, hsvLp);

        android.widget.ImageButton settingsBtn = new android.widget.ImageButton(context);
        settingsBtn.setImageResource(R.drawable.ic_setting);
        android.graphics.drawable.GradientDrawable settingsBg =
                new android.graphics.drawable.GradientDrawable();
        settingsBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        settingsBg.setColor(0xF5FFFFFF);
        settingsBtn.setBackground(settingsBg);
        settingsBtn.setColorFilter(0xFF1F2937);
        settingsBtn.setPadding(Utilities.dpToPx(8), Utilities.dpToPx(8), Utilities.dpToPx(8), Utilities.dpToPx(8));
        settingsBtn.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(
                    context, com.android.launcher3.settings.SettingsActivity.class);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        });
        android.widget.LinearLayout.LayoutParams settingsLp =
                new android.widget.LinearLayout.LayoutParams(
                        Utilities.dpToPx(38), Utilities.dpToPx(38));
        settingsLp.leftMargin = Utilities.dpToPx(8);
        mCategoryBarContainer.addView(settingsBtn, settingsLp);

        mCategoryBarContainer.setVisibility(GONE);
        LayoutParams barLp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        addView(mCategoryBarContainer, barLp);
        refreshCategoryTabsUi();
    }

    private void refreshCategoryTabsUi() {
        int activeColor = com.android.launcher3.util.Themes.getAttrColor(
                getContext(), android.R.attr.textColorPrimary);
        int inactiveColor = com.android.launcher3.util.Themes.getAttrColor(
                getContext(), android.R.attr.textColorSecondary);
        int accentColor = com.android.launcher3.util.Themes.getAttrColor(
                getContext(), android.R.attr.colorAccent);

        for (int i = 0; i < mCategoryTabViews.size(); i++) {
            boolean selected = (i == mSelectedCategory);
            android.widget.TextView tv = mCategoryTabViews.get(i);
            tv.setTextColor(selected ? android.graphics.Color.WHITE : 0xFF1F2937);
            tv.setTypeface(null, selected
                    ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            if (tv.getParent() instanceof View tabParent) {
                android.graphics.drawable.GradientDrawable pill =
                        new android.graphics.drawable.GradientDrawable();
                pill.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                pill.setCornerRadius(Utilities.dpToPx(20));
                pill.setColor(selected ? accentColor : 0xF5FFFFFF);
                tabParent.setBackground(pill);
            }
            View ind = mCategoryIndicatorViews.get(i);
            ind.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }
    }

    private void updateCategoryBar() {
        if (mCategoryBarContainer == null) {
            return;
        }
        boolean showCategories = Utilities.isAllAppsCategoriesEnabled(getContext()) && !isSearching();
        mCategoryBarContainer.setVisibility(showCategories ? VISIBLE : GONE);

        LayoutParams barLp = (LayoutParams) mCategoryBarContainer.getLayoutParams();
        barLp.removeRule(BELOW);
        barLp.removeRule(ALIGN_PARENT_TOP);
        int sideMargin = Utilities.dpToPx(12);
        barLp.leftMargin = sideMargin;
        barLp.rightMargin = sideMargin;
        barLp.bottomMargin = Utilities.dpToPx(6);
        if (!isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())
                && mSearchContainer != null && mSearchContainer.getParent() == this
                && mSearchContainer.getId() != NO_ID) {
            barLp.addRule(BELOW, mSearchContainer.getId());
            barLp.topMargin = Utilities.dpToPx(4);
        } else {
            barLp.addRule(ALIGN_PARENT_TOP);
            boolean customBg = !"default".equals(Utilities.getAllAppsBgMode(getContext()));
            barLp.topMargin = mInsets.top + Utilities.dpToPx(customBg ? 4 : 22);
        }
        mCategoryBarContainer.setLayoutParams(barLp);

        View rvContainer = getAppsRecyclerViewContainer();
        if (rvContainer != null && rvContainer.getLayoutParams() instanceof LayoutParams rvLp) {
            rvLp.removeRule(BELOW);
            rvLp.removeRule(ALIGN_PARENT_TOP);
            if (showCategories) {
                rvLp.addRule(BELOW, mCategoryBarContainer.getId());
            } else if (!isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())
                    && mSearchContainer != null && mSearchContainer.getParent() == this
                    && mSearchContainer.getId() != NO_ID) {
                rvLp.addRule(BELOW, mSearchContainer.getId());
            } else {
                rvLp.addRule(ALIGN_PARENT_TOP);
            }
            rvContainer.setLayoutParams(rvLp);
        }
        if (mHeader != null && mHeader.getLayoutParams() instanceof LayoutParams headerLp) {
            headerLp.removeRule(BELOW);
            headerLp.removeRule(ALIGN_PARENT_TOP);
            if (showCategories) {
                headerLp.addRule(BELOW, mCategoryBarContainer.getId());
            } else if (!isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())
                    && mSearchContainer != null && mSearchContainer.getParent() == this
                    && mSearchContainer.getId() != NO_ID) {
                headerLp.addRule(BELOW, mSearchContainer.getId());
            } else {
                headerLp.addRule(ALIGN_PARENT_TOP);
            }
            mHeader.setLayoutParams(headerLp);
        }
        if (mHorizontalPager != null && mHorizontalPager.getLayoutParams() instanceof LayoutParams pagerLp) {
            pagerLp.removeRule(BELOW);
            if (showCategories) {
                pagerLp.addRule(BELOW, mCategoryBarContainer.getId());
            } else if (!isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())
                    && mSearchContainer != null && mSearchContainer.getParent() == this
                    && mSearchContainer.getId() != NO_ID) {
                pagerLp.addRule(BELOW, mSearchContainer.getId());
            }
            mHorizontalPager.setLayoutParams(pagerLp);
        }
        applyCategoryFilter();
        updateColorBar();
        updateSearchBarLayout();
    }

    private void updateSearchBarLayout() {
        if (mSearchContainer == null || mSearchContainer.getParent() != this) {
            return;
        }
        if (!(mSearchContainer.getLayoutParams() instanceof LayoutParams searchLp)) {
            return;
        }
        searchLp.removeRule(ALIGN_PARENT_TOP);
        searchLp.removeRule(ALIGN_PARENT_BOTTOM);
        if (isSearchBarFloating()) {
            searchLp.addRule(ALIGN_PARENT_BOTTOM);
            int sideMargin = Utilities.dpToPx(16);
            searchLp.leftMargin = sideMargin;
            searchLp.rightMargin = sideMargin;
            searchLp.topMargin = 0;
            searchLp.bottomMargin = mInsets.bottom + Utilities.dpToPx(12);
            mSearchContainer.setElevation(Utilities.dpToPx(6));
            bringChildToFront(mSearchContainer);
        } else {
            searchLp.addRule(ALIGN_PARENT_TOP);
            int sideMargin = Utilities.dpToPx(16);
            searchLp.leftMargin = sideMargin;
            searchLp.rightMargin = sideMargin;
            searchLp.topMargin = mInsets.top;
            searchLp.bottomMargin = Utilities.dpToPx(8);
            mSearchContainer.setElevation(0f);
            mSearchContainer.setTranslationY(0f);
        }
        mSearchContainer.setLayoutParams(searchLp);
    }

    private void initColorBar() {
        Context context = getContext();
        mColorBarContainer = new android.widget.LinearLayout(context) {
            @Override
            protected void dispatchDraw(Canvas canvas) {
                if (mColorWaveProgress < 1f && getWidth() > 0 && getHeight() > 0) {
                    int save = canvas.save();
                    mColorWaveRect.set(0f, 0f, getWidth(), getHeight());
                    float corner = Utilities.dpToPx(24);
                    mColorWaveClipPath.reset();
                    mColorWaveClipPath.addRoundRect(
                            mColorWaveRect, corner, corner, Path.Direction.CW);
                    canvas.clipPath(mColorWaveClipPath);

                    float maxR = getWidth();
                    float r1 = Utilities.dpToPx(8) + mColorWaveProgress * maxR;
                    float fade = 1f - mColorWaveProgress;
                    mColorWavePaint.setStyle(Paint.Style.STROKE);
                    mColorWavePaint.setColor(mColorWaveColor);
                    mColorWavePaint.setAlpha((int) (145f * fade));
                    mColorWavePaint.setStrokeWidth(Utilities.dpToPx(10) * (0.4f + 0.6f * fade));
                    canvas.drawCircle(mColorWaveCx, mColorWaveCy, r1, mColorWavePaint);

                    mColorWavePaint.setAlpha((int) (75f * fade));
                    mColorWavePaint.setStrokeWidth(Utilities.dpToPx(5) * (0.4f + 0.6f * fade));
                    canvas.drawCircle(mColorWaveCx, mColorWaveCy, r1 * 0.68f, mColorWavePaint);
                    canvas.restoreToCount(save);
                }
                super.dispatchDraw(canvas);
            }
        };
        mColorBarContainer.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        mColorBarContainer.setGravity(android.view.Gravity.CENTER);
        mColorBarContainer.setClipChildren(false);
        mColorBarContainer.setClipToPadding(false);
        mColorBarContainer.setPadding(
                Utilities.dpToPx(14), Utilities.dpToPx(10), Utilities.dpToPx(14), Utilities.dpToPx(10));

        android.graphics.drawable.GradientDrawable pillBg =
                new android.graphics.drawable.GradientDrawable();
        pillBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(Utilities.dpToPx(24));
        pillBg.setColor(0xEBFFFFFF);
        mColorBarContainer.setBackground(pillBg);
        mColorBarContainer.setElevation(Utilities.dpToPx(4));

        mColorDotViews.clear();
        for (int i = 0; i < HyperColorGroupHelper.DOT_COLORS.length; i++) {
            final int bucket = i;
            View dot = new View(context);
            dot.setOnClickListener(v -> {
                mSelectedColorBucket = (mSelectedColorBucket == bucket)
                        ? HyperColorGroupHelper.COLOR_NONE
                        : bucket;
                triggerColorBarShockwave(
                        v.getLeft() + v.getWidth() * 0.5f,
                        v.getTop() + v.getHeight() * 0.5f,
                        HyperColorGroupHelper.DOT_COLORS[bucket]);
                refreshColorDotsUi();
                applyCategoryFilter();
            });
            mColorDotViews.add(dot);
            android.widget.LinearLayout.LayoutParams lp =
                    new android.widget.LinearLayout.LayoutParams(
                            Utilities.dpToPx(18), Utilities.dpToPx(18));
            lp.setMargins(Utilities.dpToPx(6), Utilities.dpToPx(2), Utilities.dpToPx(6), Utilities.dpToPx(2));
            mColorBarContainer.addView(dot, lp);
        }

        LayoutParams barLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        barLp.addRule(ALIGN_PARENT_BOTTOM);
        barLp.addRule(CENTER_HORIZONTAL);
        barLp.bottomMargin = Utilities.dpToPx(72);
        addView(mColorBarContainer, barLp);
        refreshColorDotsUi();
        updateColorBar();
    }

    private void triggerColorBarShockwave(float cx, float cy, int color) {
        if (mColorBarContainer == null) {
            return;
        }
        if (mColorWaveAnimator != null) {
            mColorWaveAnimator.cancel();
        }
        mColorWaveCx = cx;
        mColorWaveCy = cy;
        mColorWaveColor = color;
        mColorWaveProgress = 0f;
        mColorWaveAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
        mColorWaveAnimator.setDuration(420L);
        mColorWaveAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator());
        mColorWaveAnimator.addUpdateListener(anim -> {
            mColorWaveProgress = (float) anim.getAnimatedValue();
            if (mColorBarContainer != null) {
                mColorBarContainer.invalidate();
            }
        });
        mColorWaveAnimator.start();
    }

    private boolean isColorFilterBarVisible() {
        return Utilities.isAllAppsCategoriesEnabled(getContext())
                && Utilities.isAllAppsColorFilterEnabled(getContext())
                && !isSearching();
    }

    private void updateColorBar() {
        if (mColorBarContainer == null) {
            return;
        }
        boolean showColorBar = isColorFilterBarVisible();
        mColorBarContainer.setVisibility(showColorBar ? VISIBLE : GONE);
        if (!showColorBar && mSelectedColorBucket != HyperColorGroupHelper.COLOR_NONE) {
            mSelectedColorBucket = HyperColorGroupHelper.COLOR_NONE;
            refreshColorDotsUi();
        }
        applyAdapterSideAndBottomPaddings(mActivityContext.getDeviceProfile());
    }

    private void refreshColorDotsUi() {
        for (int i = 0; i < mColorDotViews.size(); i++) {
            boolean selected = (i == mSelectedColorBucket);
            android.graphics.drawable.GradientDrawable d =
                    new android.graphics.drawable.GradientDrawable();
            d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            d.setColor(HyperColorGroupHelper.DOT_COLORS[i]);
            if (selected) {
                d.setStroke(Utilities.dpToPx(2.5f), 0xFF1F2937);
            }
            mColorDotViews.get(i).setBackground(d);
            mColorDotViews.get(i).setScaleX(selected ? 1.25f : 1f);
            mColorDotViews.get(i).setScaleY(selected ? 1.25f : 1f);
        }
    }

    private void applyCategoryFilter() {
        AdapterHolder mainHolder = mAH.get(AdapterHolder.MAIN);
        if (mainHolder == null || mainHolder.mAppsList == null) {
            return;
        }
        boolean showCategories = Utilities.isAllAppsCategoriesEnabled(getContext()) && !isSearching();
        final int cat = showCategories ? mSelectedCategory : 0;
        final int colorBucket = isColorFilterBarVisible()
                ? mSelectedColorBucket
                : HyperColorGroupHelper.COLOR_NONE;

        if (cat == 0 && colorBucket == HyperColorGroupHelper.COLOR_NONE) {
            mainHolder.mAppsList.updateItemFilter(mPersonalMatcher);
        } else {
            mainHolder.mAppsList.updateItemFilter(info -> {
                if (!mPersonalMatcher.test(info)) return false;
                if (cat != 0 && !matchesAppCategory(info, cat)) return false;
                if (colorBucket != HyperColorGroupHelper.COLOR_NONE
                        && info instanceof com.android.launcher3.model.data.AppInfo appInfo) {
                    return HyperColorGroupHelper.getColorBucket(appInfo) == colorBucket;
                }
                return true;
            });
        }
        if (Utilities.isDrawerPagedEnabled(getContext()) && mHorizontalPager != null) {
            mHorizontalPager.rebuildPages();
            mHorizontalPager.snapToPageImmediately(0);
        } else if (mainHolder.mRecyclerView != null) {
            mainHolder.mRecyclerView.scrollToTop();
        }
    }

    private boolean matchesAppCategory(com.android.launcher3.model.data.ItemInfo info, int targetCat) {
        if (info == null || info.getTargetComponent() == null) {
            return false;
        }
        String pkg = info.getTargetComponent().getPackageName();
        Integer cached = mAppCategoryCache.get(pkg);
        if (cached == null) {
            int resolved = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED;
            try {
                resolved = getContext().getPackageManager().getApplicationInfo(pkg, 0).category;
            } catch (Exception ignored) {}
            cached = resolved;
            mAppCategoryCache.put(pkg, cached);
        }
        int appCat = cached;
        switch (targetCat) {
            case 1: // Communication
                return appCat == android.content.pm.ApplicationInfo.CATEGORY_SOCIAL;
            case 2: // Entertainment
                return appCat == android.content.pm.ApplicationInfo.CATEGORY_VIDEO
                        || appCat == android.content.pm.ApplicationInfo.CATEGORY_AUDIO
                        || appCat == android.content.pm.ApplicationInfo.CATEGORY_NEWS;
            case 3: // Games
                return appCat == android.content.pm.ApplicationInfo.CATEGORY_GAME;
            case 4: // Photography
                return appCat == android.content.pm.ApplicationInfo.CATEGORY_IMAGE;
            case 5: // Productivity
                return appCat == android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY
                        || appCat == android.content.pm.ApplicationInfo.CATEGORY_MAPS;
            case 6: // Tools (everything else)
                return appCat == android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED
                        || appCat == android.content.pm.ApplicationInfo.CATEGORY_ACCESSIBILITY;
            default:
                return true;
        }
    }

    private void applyAdapterSideAndBottomPaddings(DeviceProfile grid) {
        int extraColorBarSpace = isColorFilterBarVisible() ? Utilities.dpToPx(76) : 0;
        int bottomPadding = Math.max(mInsets.bottom, mNavBarScrimHeight) + extraColorBarSpace;
        mAH.forEach(adapterHolder -> {
            adapterHolder.mPadding.bottom = bottomPadding;
            adapterHolder.mPadding.left = grid.getAllAppsProfile().getPadding().left;
            adapterHolder.mPadding.right = grid.getAllAppsProfile().getPadding().right;
            adapterHolder.applyPadding();
        });
    }

    private void setDeviceManagementResources() {
        StringCache cache = mActivityContext.getStringCache();
        if (cache != null) {
            Button personalTab = findViewById(R.id.tab_personal);
            personalTab.setText(cache.allAppsPersonalTab);

            Button workTab = findViewById(R.id.tab_work);
            workTab.setText(cache.allAppsWorkTab);
        }
    }

    /**
     * Returns true if the container has work apps.
     */
    public boolean shouldShowTabs() {
        return mHasWorkApps;
    }

    // Used by tests only
    private boolean isDescendantViewVisible(int viewId) {
        final View view = findViewById(viewId);
        if (view == null) return false;

        if (!view.isShown()) return false;

        return view.getGlobalVisibleRect(new Rect());
    }

    /** Called in Launcher#bindStringCache() to update the UI when cache is updated. */
    public Unit updateWorkUI() {
        setDeviceManagementResources();
        if (mWorkManager.getWorkUtilityView() != null) {
            mWorkManager.getWorkUtilityView().updateStringFromCache();
        }
        inflateWorkCardsIfNeeded();
        return Unit.INSTANCE;
    }

    private void inflateWorkCardsIfNeeded() {
        AllAppsRecyclerView workRV = mAH.get(AdapterHolder.WORK).mRecyclerView;
        if (workRV != null) {
            for (int i = 0; i < workRV.getChildCount(); i++) {
                View currentView  = workRV.getChildAt(i);
                int currentItemViewType = workRV.getChildViewHolder(currentView).getItemViewType();
                if (currentItemViewType == VIEW_TYPE_WORK_EDU_CARD) {
                    ((WorkEduCard) currentView).updateStringFromCache();
                } else if (currentItemViewType == VIEW_TYPE_WORK_DISABLED_CARD) {
                    ((WorkPausedCard) currentView).updateStringFromCache();
                }
            }
        }
    }

    @VisibleForTesting
    public void setWorkManager(WorkProfileManager workManager) {
        mWorkManager = workManager;
    }

    @VisibleForTesting
    public boolean isPersonalTabVisible() {
        return isDescendantViewVisible(R.id.tab_personal);
    }

    @VisibleForTesting
    public boolean isWorkTabVisible() {
        return isDescendantViewVisible(R.id.tab_work);
    }

    public AlphabeticalAppsList getSearchResultList() {
        return mAH.get(SEARCH).mAppsList;
    }

    public AlphabeticalAppsList getPersonalAppList() {
        return mAH.get(MAIN).mAppsList;
    }

    public AlphabeticalAppsList getWorkAppList() {
        return mAH.get(WORK).mAppsList;
    }

    public FloatingHeaderView getFloatingHeaderView() {
        return mHeader;
    }

    @VisibleForTesting
    public View getContentView() {
        return isSearching() ? getSearchRecyclerView() : getAppsRecyclerViewContainer();
    }

    /** The current page visible in all apps. */
    public int getCurrentPage() {
        return isSearching()
                ? SEARCH
                : mViewPager == null ? AdapterHolder.MAIN : mViewPager.getNextPage();
    }

    public PrivateProfileManager getPrivateProfileManager() {
        return mPrivateProfileManager;
    }

    /**
     * Adds an update listener to animator that adds springs to the animation.
     */
    public void addSpringFromFlingUpdateListener(ValueAnimator animator,
            float velocity /* release velocity */,
            float progress /* portion of the distance to travel*/) {
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator animator) {
                float distance = (1 - progress) * getHeight(); // px
                float settleVelocity = Math.min(0, distance
                        / (AllAppsTransitionController.INTERP_COEFF * animator.getDuration())
                        + velocity);
                absorbSwipeUpVelocity(Math.max(1000, Math.abs(
                        Math.round(settleVelocity * FLING_VELOCITY_MULTIPLIER))));
            }
        });
    }

    /** Invoked when the container is pulled. */
    public void onPull(float deltaDistance, float displacement) {
        absorbPullDeltaDistance(PULL_MULTIPLIER * deltaDistance, PULL_MULTIPLIER * displacement);
        // Current motion spec is to actually push and not pull
        // on this surface. However, until EdgeEffect.onPush (b/190612804) is
        // implemented at view level, we will simply pull
    }

    @Override
    public void getDrawingRect(Rect outRect) {
        super.getDrawingRect(outRect);
        outRect.offset(0, (int) getTranslationY());
    }

    @Override
    public void setTranslationY(float translationY) {
        super.setTranslationY(translationY);
        invalidateHeader();
    }

    @Override
    public void setScaleY(float scaleY) {
        super.setScaleY(scaleY);
        if (mNavBarScrimHeight > 0) {
            // Call invalidate to prevent navbar scrim from scaling. The navbar scrim is drawn
            // directly onto the canvas. To prevent it from being scaled with the canvas, there's a
            // counter scale applied in dispatchDraw.
            invalidate(20, getHeight() - mNavBarScrimHeight, getWidth(), getHeight());
        }
    }

    /**
     * Set {@link Animator.AnimatorListener} on {@link #mAllAppsTransitionController} to observe
     * animation of backing out of all apps search view to all apps view.
     */
    public void setAllAppsSearchBackAnimatorListener(Animator.AnimatorListener listener) {
        Preconditions.assertNotNull(mAllAppsTransitionController);
        if (mAllAppsTransitionController == null) {
            return;
        }
        mAllAppsTransitionController.setAllAppsSearchBackAnimationListener(listener);
    }

    public void setScrimView(ScrimView scrimView) {
        mScrimView = scrimView;
    }

    @Override
    public void drawOnScrimWithScaleAndBottomOffset(
            Canvas canvas, float scale, @Px int bottomOffsetPx) {
        final View panel = mBottomSheetBackground;
        final float translationY = ((View) panel.getParent()).getTranslationY();

        final float horizontalScaleOffset = (1 - scale) * panel.getWidth() / 2;
        final float verticalScaleOffset = (1 - scale) * (panel.getHeight() - getHeight() / 2);
        // Left and right insets can be applied to this container, as well as the panel.
        float left = getLeft() + panel.getLeft();
        float right = left + panel.getWidth();

        final float topNoScale = panel.getTop() + translationY;
        final float topWithScale = topNoScale + verticalScaleOffset;
        final float leftWithScale = left + horizontalScaleOffset;
        final float rightWithScale = right - horizontalScaleOffset;
        final float bottomWithOffset = panel.getBottom() + bottomOffsetPx;
        // Draw full background panel if presenting on a sheet.
        int backgroundColor = getBackgroundColor();
        float backgroundAlpha = Color.alpha(backgroundColor) / 255.0f;
        mHeaderPaint.setColor(backgroundColor);
        mHeaderPaint.setAlpha((int) (backgroundAlpha * 255));

        if (!"default".equals(Utilities.getAllAppsBgMode(getContext()))) {
            mTmpRectF.set(0f, Math.max(0f, translationY), canvas.getWidth(), bottomWithOffset);
            mTmpPath.reset();
            mTmpPath.addRect(mTmpRectF, Direction.CW);
            canvas.drawPath(mTmpPath, mHeaderPaint);
            return;
        }

        mTmpRectF.set(
                leftWithScale,
                topWithScale,
                rightWithScale,
                bottomWithOffset);
        mTmpPath.reset();
        mTmpPath.addRoundRect(mTmpRectF, mBottomSheetCornerRadii, Direction.CW);
        canvas.drawPath(mTmpPath, mHeaderPaint);

        // TODO (b/414671116): Apply header protection whenever search bar is focused.
        // applyHeaderProtection(canvas, scale, backgroundAlpha, topNoScale, topWithScale,
        //         leftWithScale, rightWithScale);
    }

    private void applyHeaderProtection(Canvas canvas, float scale, float backgroundAlpha,
            float topNoScale, float topWithScale, float leftWithScale, float rightWithScale) {
        if (DEBUG_HEADER_PROTECTION) {
            mHeaderPaint.setColor(Color.MAGENTA);
            mHeaderPaint.setAlpha(255);
        } else {
            mHeaderPaint.setColor(mHeaderColor);
            mHeaderPaint.setAlpha((int) (getAlpha() * Color.alpha(mHeaderColor)));
        }

        // If header is not visible or only differs from the background with alpha, don't draw it.
        int headerWithoutAlpha = ColorUtils.setAlphaComponent(mHeaderPaint.getColor(), 0);
        int backgroundWithoutAlpha = ColorUtils.setAlphaComponent(getBackgroundColor(), 0);
        if (headerWithoutAlpha == backgroundWithoutAlpha || mHeaderPaint.getColor() == 0) {
            return;
        }

        mHeaderPaint.setAlpha((int) (mHeaderPaint.getAlpha() * backgroundAlpha));

        // Draw header on background panel
        final float headerBottomNoScale =
                getHeaderBottom() + getVisibleContainerView().getPaddingTop();
        final float headerHeightNoScale = headerBottomNoScale - topNoScale;
        final float headerBottomWithScaleOnTablet = topWithScale + headerHeightNoScale * scale;
        final FloatingHeaderView headerView = getFloatingHeaderView();
        // Start adding header protection if search bar or tabs will attach to the top.
        if (!isSearchBarFloating() || mUsingTabs) {
            mTmpRectF.set(
                    leftWithScale,
                    topWithScale,
                    rightWithScale,
                    headerBottomWithScaleOnTablet);
            mTmpPath.reset();
            mTmpPath.addRoundRect(mTmpRectF, mBottomSheetCornerRadii, Direction.CW);
            canvas.drawPath(mTmpPath, mHeaderPaint);
        }

        // If tab exist (such as work profile), extend header with tab height
        final int tabsHeight = headerView.getPeripheralProtectionHeight(/* expectedHeight */ false);
        if (mTabsProtectionAlpha > 0 && tabsHeight != 0) {
            if (DEBUG_HEADER_PROTECTION) {
                mHeaderPaint.setColor(Color.BLUE);
                mHeaderPaint.setAlpha(255);
            } else {
                mHeaderPaint.setAlpha((int) (getAlpha() * mTabsProtectionAlpha * backgroundAlpha));
            }

            final float tabTopWithScale = headerBottomWithScaleOnTablet;
            final float tabBottomWithScale = tabTopWithScale + tabsHeight * scale;

            canvas.drawRect(
                    leftWithScale,
                    tabTopWithScale,
                    rightWithScale,
                    tabBottomWithScale,
                    mHeaderPaint);
        }
    }

    /**
     * The height of the header protection as if the user scrolled down the app list.
     */
    float getHeaderProtectionHeight() {
        float headerBottom = getHeaderBottom() - getTranslationY();
        if (mUsingTabs) {
            return headerBottom + mHeader.getPeripheralProtectionHeight(/* expectedHeight */ true);
        } else {
            return headerBottom;
        }
    }

    ConstraintLayout getFastScrollerLetterList() {
        return mFastScrollLetterLayout;
    }

    /**
     * redraws header protection
     */
    public void invalidateHeader() {
        if (mScrimView != null) {
            mScrimView.invalidate();
        }
    }

    /** Returns the position of the bottom edge of the header */
    public int getHeaderBottom() {
        int bottom = (int) getTranslationY() + mHeader.getClipTop();
        if (isSearchBarFloating()) {
            return bottom + mBottomSheetBackground.getTop();
        }
        return bottom + mHeader.getTop();
    }

    boolean isUsingTabs() {
        return mUsingTabs;
    }

    /**
     * Returns a view that denotes the visible part of all apps container view.
     */
    public View getVisibleContainerView() {
        return mBottomSheetBackground;
    }

    protected void onInitializeRecyclerView(RecyclerView rv) {
        rv.addOnScrollListener(mScrollListener);
        mSearchUiDelegate.onInitializeRecyclerView(rv);
    }

    /** Returns the instance of @{code SearchTransitionController}. */
    public SearchTransitionController getSearchTransitionController() {
        return mSearchTransitionController;
    }

    /** Holds a {@link BaseAllAppsAdapter} and related fields. */
    public class AdapterHolder {
        public static final int MAIN = 0;
        public static final int WORK = 1;
        public static final int SEARCH = 2;

        private final int mType;
        public final BaseAllAppsAdapter mAdapter;
        final RecyclerView.LayoutManager mLayoutManager;
        final AlphabeticalAppsList mAppsList;
        final Rect mPadding = new Rect();
        AllAppsRecyclerView mRecyclerView;
        private OnFocusChangeListener mOnFocusChangeListener;

        AdapterHolder(int type, AlphabeticalAppsList appsList) {
            mType = type;
            mAppsList = appsList;
            mAdapter = createAdapter(mAppsList);
            mAppsList.setAdapter(mAdapter);
            mLayoutManager = mAdapter.getLayoutManager();
        }

        void setup(@NonNull View rv, @Nullable Predicate<ItemInfo> matcher) {
            mAppsList.updateItemFilter(matcher);
            mRecyclerView = (AllAppsRecyclerView) rv;
            mRecyclerView.bindFastScrollbar(mFastScroller, ALL_APPS_SCROLLER);
            mRecyclerView.setEdgeEffectFactory(createEdgeEffectFactory());
            mRecyclerView.setApps(mAppsList);
            mRecyclerView.setLayoutManager(mLayoutManager);
            mRecyclerView.setAdapter(mAdapter);
            mRecyclerView.setHasFixedSize(true);
            // No animations will occur when changes occur to the items in this RecyclerView.
            mRecyclerView.setItemAnimator(null);
            onInitializeRecyclerView(mRecyclerView);
            // Use ViewGroupFocusHelper for SearchRecyclerView to draw focus outline for the
            // buttons in the view (e.g. query builder button and setting button)
            FocusedItemDecorator focusedItemDecorator = isSearch() ? new FocusedItemDecorator(
                    new ViewGroupFocusHelper(mRecyclerView)) : new FocusedItemDecorator(
                    mRecyclerView);
            mRecyclerView.addItemDecoration(focusedItemDecorator);
            mOnFocusChangeListener = focusedItemDecorator.getFocusListener();
            mAdapter.setIconFocusListener(mOnFocusChangeListener);
            applyPadding();
        }

        void applyPadding() {
            if (mRecyclerView != null) {
                int bottomOffset = 0;
                if (isWork() && mWorkManager.getWorkUtilityView() != null) {
                    bottomOffset =
                            mInsets.bottom + mWorkManager.getWorkUtilityView().getTotalHeight();
                } else if (isMain() && mPrivateProfileManager != null) {
                    Optional<AdapterItem> privateSpaceHeaderItem = mAppsList.getAdapterItems()
                            .stream()
                            .filter(item -> item.viewType == VIEW_TYPE_PRIVATE_SPACE_HEADER)
                            .findFirst();
                    if (privateSpaceHeaderItem.isPresent()) {
                        bottomOffset = mPrivateSpaceBottomExtraSpace;
                    }
                }
                if (isSearchBarFloating() && Utilities.isShowAllAppsSearch(getContext())) {
                    bottomOffset += mSearchContainer.getHeight() + Utilities.dpToPx(20);
                }
                mRecyclerView.setPadding(mPadding.left, mPadding.top, mPadding.right,
                        mPadding.bottom + bottomOffset);
            }
        }

        private boolean isWork() {
            return mType == WORK;
        }

        private boolean isSearch() {
            return mType == SEARCH;
        }

        private boolean isMain() {
            return mType == MAIN;
        }
    }
}
