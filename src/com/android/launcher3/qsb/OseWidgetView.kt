/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.launcher3.qsb

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process.myUserHandle
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import com.android.launcher3.BubbleTextView
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.allapps.AllAppsStore
import com.android.launcher3.dagger.LauncherComponentProvider.appComponent
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.popup.PopupContainer
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.RunnableList
import com.android.launcher3.util.SafeCloseable
import com.android.launcher3.util.ViewEx.registerLifecycleTask
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.widget.LauncherAppWidgetHostView

/**
 * Renders the On-device search engine's widget [RemoteViews] based on [AppWidgetProviderInfo] by
 * listening to OSE changes through [OseWidgetManager]
 */
class OseWidgetView
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0) :
    LauncherAppWidgetHostView(context) {

    private val oseWidgetManager = context.appComponent.oseWidgetManager
    @VisibleForTesting var closeActions = RunnableList()
    private val activityContext: ActivityContext = ActivityContext.lookupContext(context)

    internal var autoUpdateTag = true
    private var pillBackgroundDrawable: android.graphics.drawable.GradientDrawable? = null
    private val qsbOpacityListener = com.android.launcher3.LauncherPrefs.LauncherPrefChangeListener {
        updatePillBackgroundOpacity()
    }

    private fun updatePillBackgroundOpacity() {
        val bgOpacity = try {
            com.android.launcher3.LauncherPrefs.get(context).get(
                com.android.launcher3.LauncherPrefs.QSB_BG_OPACITY
            ).coerceIn(0, 100)
        } catch (e: Exception) {
            100
        }
        val baseColor = context.getColor(R.color.materialColorSurfaceContainerHigh)
        val alpha = (bgOpacity * 255 / 100).coerceIn(0, 255)
        val bgColor = (baseColor and 0x00FFFFFF) or (alpha shl 24)
        pillBackgroundDrawable?.setColor(bgColor)
        background?.alpha = alpha
    }

    init {
        activityContext.appWidgetHolder?.onViewCreationCallback?.accept(this)
        setOnLongClickListener {
            PopupContainer.showForMenuItems(
                activityContext,
                this,
                activityContext.activityComponent.getOseWidgetOptionsProvider().getOptionItems(),
            ) != null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        com.android.launcher3.LauncherPrefs.get(context).addListener(
            qsbOpacityListener,
            com.android.launcher3.LauncherPrefs.QSB_BG_OPACITY
        )
        updatePillBackgroundOpacity()
        attachedToWindow()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        com.android.launcher3.LauncherPrefs.get(context).removeListener(
            qsbOpacityListener,
            com.android.launcher3.LauncherPrefs.QSB_BG_OPACITY
        )
    }

    @VisibleForTesting
    fun attachedToWindow() {
        closeActions.executeAllAndClear()

        // We use INVALID_APPWIDGET_ID because appWidgetId is not tracked in OseWidgetView. Instead
        // it is managed by OseWidgetManager and QsbAppWidgetHost.
        closeActions.add(
            oseWidgetManager.providerInfo.forEach(activityContext.uiExecutor) {
                setAppWidget(INVALID_APPWIDGET_ID, it)
                // We will get valid updateAppWidget remoteview call from OseWidgetManager again.
                // This is only for resetting the remoteviews using a broken remote view.
                updateAppWidget(RemoteViews(context.packageName, 0))
                if (autoUpdateTag) tag = getTagInfo(it)
                Log.i(TAG, "setAppWidget providerInfo=$it")
            }::close
        )
        closeActions.add(
            oseWidgetManager.views.forEach(activityContext.uiExecutor) {
                updateAppWidget(it)
                Log.i(TAG, "updateAppWidget view=$it")
            }::close
        )
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        detachedFromWindow()
    }

    @VisibleForTesting
    fun detachedFromWindow() {
        closeActions.executeAllAndClear()
    }

    override fun shouldDelayChildPressedState(): Boolean {
        // Delay the ripple effect on the widget view when swiping up from home screen
        // to go to all apps.
        return true
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    override fun getErrorView(): View {
        val density = context.resources.displayMetrics.density
        val iconTint = context.getColor(R.color.materialColorOnSurface)
        val pill = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            val padH = (16 * density).toInt()
            setPadding(padH, 0, padH, 0)
            val bgOpacity = try {
                com.android.launcher3.LauncherPrefs.get(context).get(
                    com.android.launcher3.LauncherPrefs.QSB_BG_OPACITY
                ).coerceIn(0, 100)
            } catch (e: Exception) {
                100
            }
            val baseColor = context.getColor(R.color.materialColorSurfaceContainerHigh)
            val alpha = (bgOpacity * 255 / 100).coerceIn(0, 255)
            val bgColor = (baseColor and 0x00FFFFFF) or (alpha shl 24)
            val gd = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 28 * density
                setColor(bgColor)
            }
            pillBackgroundDrawable = gd
            background = gd
            elevation = 2 * density
        }

        val superGIcon = android.widget.ImageView(context).apply {
            val size = (24 * density).toInt()
            layoutParams = android.widget.LinearLayout.LayoutParams(size, size)
            setImageDrawable(context.getDrawable(R.drawable.ic_pixel_super_g))
        }
        pill.addView(superGIcon)

        val spacer = View(context).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(0, 1, 1f)
        }
        pill.addView(spacer)

        fun createActionIcon(drawableRes: Int, marginStartDp: Int, onClick: () -> Unit): View {
            return android.widget.ImageView(context).apply {
                val size = (32 * density).toInt()
                val pad = (5 * density).toInt()
                layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
                    marginStart = (marginStartDp * density).toInt()
                }
                setPadding(pad, pad, pad, pad)
                setImageDrawable(
                    context.getDrawable(drawableRes)?.mutate()?.apply {
                        setTint(iconTint)
                    }
                )
                setOnClickListener { onClick() }
            }
        }

        val launchGoogleSearch = {
            try {
                val googleIntent = Intent("android.search.action.GLOBAL_SEARCH").apply {
                    setPackage("com.google.android.googlequicksearchbox")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(googleIntent)
                } catch (_: Exception) {
                    val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        context.startActivity(searchIntent)
                    } catch (_: Exception) {
                        val webIntent = Intent(Intent.ACTION_VIEW, "https://www.google.com".toUri()).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(webIntent)
                    }
                }
            } catch (_: Exception) {}
        }

        val launchVoiceSearch = {
            try {
                val voiceIntent = Intent(android.speech.RecognizerIntent.ACTION_WEB_SEARCH).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(voiceIntent)
            } catch (_: Exception) {
                launchGoogleSearch()
            }
        }

        val launchGoogleLens = {
            try {
                val lensIntent = Intent(Intent.ACTION_VIEW, "googleapp://lens".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(lensIntent)
            } catch (_: Exception) {
                try {
                    val marketIntent = context.packageManager.getLaunchIntentForPackage("com.google.ar.lens")
                    if (marketIntent != null) {
                        marketIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(marketIntent)
                    } else {
                        launchGoogleSearch()
                    }
                } catch (_: Exception) {
                    launchGoogleSearch()
                }
            }
        }

        pill.addView(createActionIcon(R.drawable.ic_pixel_ai_search, 4, launchGoogleSearch))
        pill.addView(createActionIcon(R.drawable.ic_pixel_mic, 10, launchVoiceSearch))
        pill.addView(createActionIcon(R.drawable.ic_pixel_lens, 10, launchGoogleLens))

        pill.setOnClickListener { launchGoogleSearch() }
        return pill
    }

    fun View.setOnClickIntent(intent: Intent) = setOnClickListener {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (intent.action == Intent.ACTION_VIEW) {
            // Browser Intent and set the default browser package.
            val resolveInfo =
                runCatching {
                        context.packageManager.resolveActivity(
                            intent,
                            PackageManager.MATCH_DEFAULT_ONLY,
                        )
                    }
                    .getOrNull()
            resolveInfo?.activityInfo?.packageName.apply { intent.setPackage(this) }
        }
        activityContext.startActivitySafely(
            this@OseWidgetView,
            intent,
            this@OseWidgetView.tag as? ItemInfo,
        )
    }

    private class QsbItemInfo : ItemInfo() {

        override fun getStableId() = STABLE_ID
    }

    companion object {
        private const val TAG = "OseWidgetView"

        private val STABLE_ID = Object()

        private fun getTagInfo(provider: AppWidgetProviderInfo?): ItemInfo {
            val info =
                provider?.let { LauncherAppWidgetInfo(INVALID_APPWIDGET_ID, it.provider) }
                    ?: QsbItemInfo()
            info.id = R.id.search_container_hotseat
            info.container = Favorites.CONTAINER_HOTSEAT
            return info
        }
    }
}
