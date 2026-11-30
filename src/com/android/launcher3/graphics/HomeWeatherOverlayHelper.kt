package com.android.launcher3.graphics

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.android.launcher3.InsettableFrameLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.statemanager.StateManager
import com.android.systemui.clocks.compose.WeatherParticlesGpuLayer

/**
 * Renders the lockscreen's GPU weather effects behind the Home Screen icons
 * when enabled via the "Clima" toggle in DivaLockscreenPicker's Home tab.
 */
object HomeWeatherOverlayHelper {
    private const val KEY_HOME_WEATHER = "aosp_lock_home_weather"
    private const val KEY_LOCK_PARTICLES = "aosp_lock_particles"
    private const val KEY_LOCK_PARTICLES_INTENSITY = "aosp_lock_particles_intensity"
    private const val KEY_CLOCK_MONET = "aosp_lock_clock_monet"
    private const val KEY_CLOCK_COLOR_ARGB = "aosp_lock_clock_color_argb"
    private const val KEY_AUTO_RESOLVED_MODE = "aosp_lock_auto_resolved_mode"
    private const val KEY_MULTIPACK_URIS = "aosp_lock_multipack_uris"
    private const val KEY_MULTIPACK_TARGET = "aosp_lock_multipack_target"
    private const val KEY_MULTIPACK_INTERVAL_SEC = "aosp_lock_multipack_interval_sec"
    private const val KEY_HOME_MULTIPACK_INDEX = "aosp_home_multipack_index"

    private var isShadeOpen by mutableStateOf(false)
    private var isScreenInteractive by mutableStateOf(true)

    @JvmStatic
    fun setShadeExpanded(expanded: Boolean) {
        isShadeOpen = expanded
    }

    private fun decodeMultipackUris(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) add(s)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun readAccentColor(cr: android.content.ContentResolver): Color {
        val monet = Settings.Secure.getInt(cr, KEY_CLOCK_MONET, 1) == 1
        return if (monet) Color.White else Color(Settings.Secure.getInt(cr, KEY_CLOCK_COLOR_ARGB, -1))
    }

    @JvmStatic
    fun attach(launcher: Launcher) {
        val rootView = launcher.rootView ?: return
        val cr = launcher.contentResolver
        var enabled by mutableStateOf(Settings.Secure.getInt(cr, KEY_HOME_WEATHER, 0) == 1)
        var mode by mutableStateOf(Settings.Secure.getString(cr, KEY_LOCK_PARTICLES) ?: "NONE")
        var intensity by mutableFloatStateOf(
            Settings.Secure.getFloat(cr, KEY_LOCK_PARTICLES_INTENSITY, 0.75f).coerceIn(0.2f, 1.5f)
        )
        var accentColor by mutableStateOf(readAccentColor(cr))
        var syncedAutoMode by mutableStateOf(Settings.Secure.getString(cr, KEY_AUTO_RESOLVED_MODE) ?: "")
        var multipackUris by mutableStateOf(decodeMultipackUris(Settings.Secure.getString(cr, KEY_MULTIPACK_URIS)))
        var multipackTarget by mutableStateOf(Settings.Secure.getString(cr, KEY_MULTIPACK_TARGET) ?: "LOCK")
        var multipackIntervalSec by mutableIntStateOf(
            Settings.Secure.getInt(cr, KEY_MULTIPACK_INTERVAL_SEC, 0).coerceAtLeast(0)
        )
        var isResumed by mutableStateOf(true)
        var hasWindowFocus by mutableStateOf(rootView.hasWindowFocus())
        var isNormalState by mutableStateOf(launcher.stateManager.state == LauncherState.NORMAL)
        var isInTransition by mutableStateOf(false)
        fun isWeatherVisibleState(state: LauncherState): Boolean {
            return state == LauncherState.NORMAL ||
                state == LauncherState.ALL_APPS ||
                state == LauncherState.OVERVIEW
        }
        var isHomeVisible by mutableStateOf(isWeatherVisibleState(launcher.stateManager.state))

        val composeView = ComposeView(launcher).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setContent {
                val homeMultipackActive = multipackUris.isNotEmpty() &&
                    (multipackTarget == "HOME" || multipackTarget == "BOTH")
                var homeIdx by remember(multipackUris) {
                    mutableIntStateOf(
                        if (multipackUris.isEmpty()) 0
                        else Settings.Secure.getInt(cr, KEY_HOME_MULTIPACK_INDEX, 0)
                            .coerceIn(0, multipackUris.size - 1)
                    )
                }
                var homeWallBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

                LaunchedEffect(homeMultipackActive, multipackUris, homeIdx) {
                    if (!homeMultipackActive || multipackUris.isEmpty()) {
                        homeWallBitmap = null
                        return@LaunchedEffect
                    }
                    val idx = homeIdx.coerceIn(0, multipackUris.size - 1)
                    homeWallBitmap = withContext(Dispatchers.IO) {
                        runCatching {
                            cr.openInputStream(Uri.parse(multipackUris[idx]))?.use { s ->
                                BitmapFactory.decodeStream(s)?.asImageBitmap()
                            }
                        }.getOrNull()
                    }
                }

                // Timed automatic rotation on Home (smooth Crossfade, zero Monet freeze)
                LaunchedEffect(homeMultipackActive, multipackUris, multipackIntervalSec, isResumed, isHomeVisible) {
                    if (!homeMultipackActive || multipackUris.size <= 1 || multipackIntervalSec <= 0) {
                        return@LaunchedEffect
                    }
                    while (true) {
                        delay(multipackIntervalSec * 1000L)
                        if (isResumed && isHomeVisible) {
                            val nextIdx = (homeIdx + 1) % multipackUris.size
                            homeIdx = nextIdx
                            runCatching { Settings.Secure.putInt(cr, KEY_HOME_MULTIPACK_INDEX, nextIdx) }
                        }
                    }
                }

                // Screen-off rotation on Home when interval == 0
                DisposableEffect(launcher, homeMultipackActive, multipackUris, multipackIntervalSec) {
                    if (!homeMultipackActive || multipackUris.size <= 1 || multipackIntervalSec > 0) {
                        onDispose { }
                    } else {
                        val receiver = object : BroadcastReceiver() {
                            override fun onReceive(ctx: Context, intent: Intent) {
                                if (intent.action != Intent.ACTION_SCREEN_OFF) return
                                val nextIdx = (homeIdx + 1) % multipackUris.size
                                homeIdx = nextIdx
                                runCatching { Settings.Secure.putInt(cr, KEY_HOME_MULTIPACK_INDEX, nextIdx) }
                            }
                        }
                        launcher.registerReceiver(
                            receiver,
                            IntentFilter(Intent.ACTION_SCREEN_OFF),
                            Context.RECEIVER_NOT_EXPORTED
                        )
                        onDispose { runCatching { launcher.unregisterReceiver(receiver) } }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (homeMultipackActive) {
                        Crossfade(
                            targetState = homeWallBitmap,
                            animationSpec = tween(durationMillis = 750),
                            label = "homeMultipackFade"
                        ) { bmp ->
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    val weatherActive = enabled && mode != "NONE"
                    if (weatherActive) {
                        val effectiveMode = if (mode == "AUTO" && syncedAutoMode.isNotBlank()) syncedAutoMode else mode
                        // Render at 0.4x resolution (16% GPU pixels) locked to VSync (up to 120fps) for smooth, cool Home
                        WeatherParticlesGpuLayer(
                            mode = effectiveMode,
                            intensity = intensity,
                            alpha = if (isHomeVisible) 1f else 0f,
                            accentColor = accentColor,
                            animate = isResumed && isNormalState && !isInTransition && hasWindowFocus && !isShadeOpen && isScreenInteractive,
                            frameDelayMs = 32L,
                        )
                    }
                }
            }
        }
        fun hasAnyOverlay(): Boolean {
            val homeMp = multipackUris.isNotEmpty() && (multipackTarget == "HOME" || multipackTarget == "BOTH")
            val weather = enabled && mode != "NONE"
            return (homeMp || weather) && isHomeVisible && isResumed
        }

        composeView.visibility = if (hasAnyOverlay()) View.VISIBLE else View.GONE
        rootView.addView(
            composeView,
            0,
            InsettableFrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ).apply {
                ignoreInsets = true
            },
        )

        fun refreshVisibility() {
            composeView.visibility = if (hasAnyOverlay()) View.VISIBLE else View.GONE
        }

        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = Settings.Secure.getInt(cr, KEY_HOME_WEATHER, 0) == 1
                mode = Settings.Secure.getString(cr, KEY_LOCK_PARTICLES) ?: "NONE"
                intensity = Settings.Secure.getFloat(cr, KEY_LOCK_PARTICLES_INTENSITY, 0.75f).coerceIn(0.2f, 1.5f)
                accentColor = readAccentColor(cr)
                syncedAutoMode = Settings.Secure.getString(cr, KEY_AUTO_RESOLVED_MODE) ?: ""
                multipackUris = decodeMultipackUris(Settings.Secure.getString(cr, KEY_MULTIPACK_URIS))
                multipackTarget = Settings.Secure.getString(cr, KEY_MULTIPACK_TARGET) ?: "LOCK"
                multipackIntervalSec = Settings.Secure.getInt(cr, KEY_MULTIPACK_INTERVAL_SEC, 0).coerceAtLeast(0)
                refreshVisibility()
            }
        }
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_HOME_WEATHER), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_LOCK_PARTICLES), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_LOCK_PARTICLES_INTENSITY), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_CLOCK_MONET), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_CLOCK_COLOR_ARGB), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_AUTO_RESOLVED_MODE), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_MULTIPACK_URIS), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_MULTIPACK_TARGET), false, observer)
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_MULTIPACK_INTERVAL_SEC), false, observer)

        val stateListener = object : StateManager.StateListener<LauncherState> {
            override fun onStateTransitionStart(toState: LauncherState) {
                isInTransition = true
                isNormalState = toState == LauncherState.NORMAL
                if (isWeatherVisibleState(toState)) {
                    isHomeVisible = true
                    refreshVisibility()
                }
            }

            override fun onStateTransitionComplete(finalState: LauncherState) {
                isInTransition = false
                isNormalState = finalState == LauncherState.NORMAL
                isHomeVisible = isWeatherVisibleState(finalState)
                refreshVisibility()
            }
        }
        launcher.stateManager.addStateListener(stateListener)

        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            hasWindowFocus = hasFocus
        }
        rootView.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                isScreenInteractive = intent.action != Intent.ACTION_SCREEN_OFF
            }
        }
        runCatching {
            launcher.registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                },
                Context.RECEIVER_NOT_EXPORTED,
            )
        }

        launcher.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    refreshVisibility()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    refreshVisibility()
                }
                Lifecycle.Event.ON_DESTROY -> {
                    runCatching { cr.unregisterContentObserver(observer) }
                    runCatching { launcher.unregisterReceiver(screenReceiver) }
                    runCatching { rootView.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener) }
                    launcher.stateManager.removeStateListener(stateListener)
                }
                else -> {}
            }
        })
    }
}
