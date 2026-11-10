/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.quickstep.task.thumbnail

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.ShapeDrawable
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.core.view.isInvisible
import com.android.launcher3.LauncherAnimUtils.VIEW_ALPHA
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.util.MultiPropertyFactory
import com.android.launcher3.util.ViewPool
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.AppLocked
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.BackgroundOnly
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.LiveTile
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.Snapshot
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.SnapshotSplash
import com.android.quickstep.task.thumbnail.TaskThumbnailUiState.Uninitialized
import com.android.quickstep.views.FixedSizeImageView

class TaskThumbnailView : FrameLayout, ViewPool.Reusable {
    private val scrimView: View by lazy { findViewById(R.id.task_thumbnail_scrim) }
    private val liveTileView: LiveTileView by lazy { findViewById(R.id.task_thumbnail_live_tile) }
    private val thumbnailView: FixedSizeImageView by lazy { findViewById(R.id.task_thumbnail) }
    private val splashBackground: View by lazy { findViewById(R.id.splash_background) }
    private val splashIcon: FixedSizeImageView by lazy { findViewById(R.id.splash_icon) }
    private val appLockContainer: View by lazy { findViewById(R.id.app_lock_container) }
    private val appLockIcon: ImageView by lazy { findViewById(R.id.app_lock_icon) }
    private val appLockText: android.widget.TextView by lazy { findViewById(R.id.app_lock_text) }
    private val appLockBackground: ImageView by lazy { findViewById(R.id.app_lock_background) }
    private val appLockBackgroundDim: View by lazy { findViewById(R.id.app_lock_background_dim) }
    private val privacyBackground: ImageView by lazy { findViewById(R.id.privacy_background) }
    private val privacyBackgroundDim: View by lazy { findViewById(R.id.privacy_background_dim) }
    private var currentPrivacyBitmap: android.graphics.Bitmap? = null
    private var lastPrivacyBlurRadius = -1f
    private val privacyOverlayContainer: View by lazy { findViewById(R.id.privacy_overlay_container) }
    private val privacyOverlayText: android.widget.TextView by lazy { findViewById(R.id.privacy_overlay_text) }
    private val dimAlpha: MultiPropertyFactory<View> by lazy {
        MultiPropertyFactory(scrimView, VIEW_ALPHA, ScrimViewAlpha.entries.size, ::maxOf)
    }
    private val outlinePath = Path()
    private var onSizeChanged: ((width: Int, height: Int) -> Unit)? = null

    private var uiState: TaskThumbnailUiState = Uninitialized

    /**
     * Sets the outline bounds of the view. Default to use view's bound as outline when set to null.
     */
    var outlineBounds: Rect? = null
        set(value) {
            field = value
            invalidateOutline()
        }

    private val bounds = Rect()

    var cornerRadius: Float = 0f
        set(value) {
            field = value
            invalidateOutline()
        }

    var parentScaleX = 1f
        set(value) {
            field = value
            // Splash icon, app lock container, and privacy container should ignore scale on TTV
            splashIcon.scaleX = 1 / value
            appLockContainer.scaleX = 1 / value
            privacyOverlayContainer.scaleX = 1 / value
            invalidateOutline()
        }

    var parentScaleY = 1f
        set(value) {
            field = value
            // Splash icon, app lock container, and privacy container should ignore scale on TTV
            splashIcon.scaleY = 1 / value
            appLockContainer.scaleY = 1 / value
            privacyOverlayContainer.scaleY = 1 / value
            invalidateOutline()
        }

    constructor(context: Context) : super(context)

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    constructor(
        context: Context,
        attrs: AttributeSet?,
        defStyleAttr: Int,
    ) : super(context, attrs, defStyleAttr)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        clipToOutline = true
        outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val outlineRect = outlineBounds ?: bounds
                    outlinePath.apply {
                        rewind()
                        addRoundRect(
                            outlineRect.left.toFloat(),
                            outlineRect.top.toFloat(),
                            outlineRect.right.toFloat(),
                            outlineRect.bottom.toFloat(),
                            cornerRadius / scaleX / parentScaleX,
                            cornerRadius / scaleY / parentScaleY,
                            Path.Direction.CW,
                        )
                    }
                    outline.setPath(outlinePath)
                }
            }
    }

    override fun onRecycle() {
        uiState = Uninitialized
        outlineBounds = null
        resetViews()
    }

    fun setState(state: TaskThumbnailUiState, taskId: Int? = null) {
        if (uiState == state) return
        logDebug("taskId: $taskId - uiState changed from: $uiState to: $state")
        uiState = state
        resetViews()
        when (state) {
            is Uninitialized -> {}
            is LiveTile -> drawLiveWindow()
            is SnapshotSplash -> drawSnapshotSplash(state)
            is BackgroundOnly -> drawBackground(state.backgroundColor)
            is AppLocked -> drawAppLocked(state.backgroundColor)
        }
    }

    /**
     * Updates the alpha of the dim layer on top of this view. If dimAlpha is 0, no dimming is
     * applied; if dimAlpha is 1, the thumbnail will be the extracted background color.
     *
     * @param tintAmount The amount of alpha that will be applied to the dim layer.
     */
    fun updateTintAmount(tintAmount: Float) {
        dimAlpha[ScrimViewAlpha.TintAmount.ordinal].value = tintAmount
    }

    fun updateMenuOpenProgress(progress: Float) {
        dimAlpha[ScrimViewAlpha.MenuProgress.ordinal].value = progress * MAX_SCRIM_ALPHA
    }

    fun updateSplashAlpha(value: Float) {
        splashBackground.alpha = value
        splashIcon.alpha = value
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        onSizeChanged?.invoke(width, height)
        bounds.set(0, 0, w, h)
        invalidateOutline()
    }

    private fun resetViews() {
        liveTileView.isInvisible = true
        liveTileView.setRenderEffect(null)
        thumbnailView.isInvisible = true
        thumbnailView.setImageBitmap(null)
        thumbnailView.setRenderEffect(null)
        splashBackground.alpha = 0f
        splashBackground.setBackgroundColor(Color.TRANSPARENT)
        splashIcon.alpha = 0f
        splashIcon.setImageDrawable(null)
        appLockContainer.isInvisible = true
        appLockBackground.isInvisible = true
        appLockBackground.setImageBitmap(null)
        appLockBackground.setRenderEffect(null)
        appLockBackgroundDim.isInvisible = true
        privacyBackground.isInvisible = true
        privacyBackground.setImageBitmap(null)
        privacyBackground.setRenderEffect(null)
        privacyBackgroundDim.isInvisible = true
        privacyBackground.alpha = 0f
        privacyBackgroundDim.alpha = 0f
        currentPrivacyBitmap = null
        lastPrivacyBlurRadius = -1f
        privacyOverlayContainer.isInvisible = true
        privacyOverlayContainer.alpha = 0f
        scrimView.alpha = 0f
        alpha = 1.0f
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun setBlurRenderEffect(effect: android.graphics.RenderEffect?) {
        thumbnailView.setRenderEffect(effect)
        liveTileView.setRenderEffect(effect)
    }

    fun showPrivacyBackground(bmp: android.graphics.Bitmap?, blurRadius: Float) {
        if (bmp != null) {
            if (currentPrivacyBitmap != bmp) {
                currentPrivacyBitmap = bmp
                privacyBackground.setImageBitmap(bmp)
            }
            if (blurRadius >= 1f) {
                if (Math.abs(blurRadius - lastPrivacyBlurRadius) >= 0.5f) {
                    lastPrivacyBlurRadius = blurRadius
                    privacyBackground.setRenderEffect(
                        RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)
                    )
                }
            } else {
                if (lastPrivacyBlurRadius != 0f) {
                    lastPrivacyBlurRadius = 0f
                    privacyBackground.setRenderEffect(null)
                }
            }
            privacyBackground.isInvisible = false
            privacyBackgroundDim.isInvisible = false
        } else {
            hidePrivacyBackground()
        }
    }

    fun setPrivacyBackgroundAlpha(alpha: Float) {
        privacyBackground.alpha = alpha
        privacyBackgroundDim.alpha = alpha
    }

    fun hidePrivacyBackground() {
        privacyBackground.isInvisible = true
        privacyBackground.setImageBitmap(null)
        privacyBackground.setRenderEffect(null)
        privacyBackgroundDim.isInvisible = true
        privacyBackground.alpha = 0f
        privacyBackgroundDim.alpha = 0f
        currentPrivacyBitmap = null
        lastPrivacyBlurRadius = -1f
    }

    fun showPrivacyOverlay(text: String?) {
        if (!text.isNullOrEmpty()) {
            privacyOverlayText.text = text
        }
        privacyOverlayContainer.isInvisible = false
    }

    fun setPrivacyOverlayAlpha(alpha: Float) {
        privacyOverlayContainer.alpha = alpha
    }

    fun hidePrivacyOverlay() {
        privacyOverlayContainer.isInvisible = true
        privacyOverlayContainer.alpha = 0f
    }

    private fun drawBackground(@ColorInt background: Int) {
        setBackgroundColor(background)
    }

    private fun drawLiveWindow() {
        liveTileView.isInvisible = false
    }

    private fun drawAppLocked(@ColorInt background: Int) {
        val isDark = Utilities.isDarkTheme(context)
        val customText = Utilities.getAppLockCustomText(context)
        if (!customText.isNullOrEmpty()) {
            appLockText.text = customText
        } else {
            appLockText.setText(R.string.app_locked_card_title)
        }

        val bmp = Utilities.getAppLockBackgroundBitmap(context)
        if (bmp != null) {
            appLockBackground.setImageBitmap(bmp)
            val blurRadius = Utilities.getAppLockBackgroundBlurRadius(context)
            if (blurRadius > 0) {
                appLockBackground.setRenderEffect(
                    RenderEffect.createBlurEffect(blurRadius.toFloat(), blurRadius.toFloat(), Shader.TileMode.CLAMP)
                )
            } else {
                appLockBackground.setRenderEffect(null)
            }
            appLockBackground.isInvisible = false
            appLockBackgroundDim.isInvisible = false
            appLockContainer.setBackgroundColor(Color.TRANSPARENT)
            drawBackground(Color.TRANSPARENT)

            // On custom image + dark dim overlay, text is always white with shadow for maximum contrast
            appLockText.setTextColor(Color.WHITE)
            appLockText.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())
        } else {
            appLockBackground.isInvisible = true
            appLockBackground.setImageBitmap(null)
            appLockBackground.setRenderEffect(null)
            appLockBackgroundDim.isInvisible = true

            // Adaptive card background: Dark in dark mode, light in light mode
            val resolvedBg = if (isDark) {
                context.getColor(R.color.overview_foreground_scrim_color)
            } else {
                Color.WHITE
            }
            drawBackground(resolvedBg)
            appLockContainer.setBackgroundColor(resolvedBg)

            // Adaptive text color: White in dark mode, dark gray/black in light mode
            if (isDark) {
                appLockText.setTextColor(Color.WHITE)
                appLockText.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())
            } else {
                appLockText.setTextColor(Color.parseColor("#1C1B1F"))
                appLockText.setShadowLayer(0f, 0f, 0f, 0)
            }
        }
        appLockContainer.isInvisible = false
    }

    private fun drawSnapshotSplash(snapshotSplash: SnapshotSplash) {
        drawSnapshot(snapshotSplash.snapshot)

        splashBackground.setBackgroundColor(snapshotSplash.snapshot.backgroundColor)
        val icon = snapshotSplash.splash?.constantState?.newDrawable()?.mutate() ?: ShapeDrawable()
        splashIcon.setImageDrawable(icon)
    }

    private fun drawSnapshot(snapshot: Snapshot) {
        // Always draw the background since the snapshots might be translucent or partially empty
        // E.g. reparented tasks from drag-to-dismiss split screen.
        drawBackground(snapshot.backgroundColor)
        thumbnailView.setImageBitmap(snapshot.bitmap)
        thumbnailView.isInvisible = false
    }

    fun setImageMatrix(matrix: Matrix) {
        if (uiState is SnapshotSplash) {
            thumbnailView.imageMatrix = matrix
        }
    }

    private fun logDebug(message: String) {
        Log.d(TAG, "[TaskThumbnailView@${Integer.toHexString(hashCode())}] $message")
    }

    private companion object {
        const val TAG = "TaskThumbnailView"
        private const val MAX_SCRIM_ALPHA = 0.4f

        enum class ScrimViewAlpha {
            MenuProgress,
            TintAmount,
        }
    }
}
