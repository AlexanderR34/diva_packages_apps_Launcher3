/*
 * Copyright (C) 2026 Project Diva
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

package com.android.launcher3.settings

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import androidx.preference.SeekBarPreference
import androidx.preference.TwoStatePreference
import com.android.launcher3.LauncherFiles
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Slider as MiuixSlider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDarkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLightColorScheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils

private val LocalLauncherUseMiuix = compositionLocalOf { true }

object LauncherSettingsComposeRenderer {

    private const val KEY_USE_MIUIX = "diva_launcher_use_miuix"
    private const val KEY_MIUIX_MONET = "diva_launcher_miuix_monet"

    @JvmStatic
    fun wrapPreferenceView(
        fragment: PreferenceFragmentCompat,
        superView: View,
        isRootScreen: Boolean,
    ): View {
        val context = fragment.requireContext()
        superView.visibility = View.GONE

        val composeView = ComposeView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val prefs = remember {
                    context.getSharedPreferences(
                        LauncherFiles.SHARED_PREFERENCES_KEY,
                        Context.MODE_PRIVATE,
                    )
                }
                var useMiuix by remember { mutableStateOf(prefs.getBoolean(KEY_USE_MIUIX, true)) }
                var useMiuixMonet by remember {
                    mutableStateOf(
                        prefs.getBoolean(
                            KEY_MIUIX_MONET,
                            android.provider.Settings.Secure.getInt(
                                context.contentResolver,
                                "diva_settings_miuix_monet",
                                0
                            ) == 1
                        )
                    )
                }
                var refreshTick by remember { mutableIntStateOf(0) }

                DisposableEffect(prefs) {
                    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                        when (key) {
                            KEY_USE_MIUIX -> useMiuix = prefs.getBoolean(KEY_USE_MIUIX, true)
                            KEY_MIUIX_MONET ->
                                useMiuixMonet = prefs.getBoolean(KEY_MIUIX_MONET, false)
                        }
                        refreshTick++
                    }
                    prefs.registerOnSharedPreferenceChangeListener(listener)
                    val secureObserver = object : android.database.ContentObserver(
                        android.os.Handler(android.os.Looper.getMainLooper())
                    ) {
                        override fun onChange(selfChange: Boolean) {
                            val globalEnabled = android.provider.Settings.Secure.getInt(
                                context.contentResolver,
                                "diva_settings_miuix_monet",
                                0
                            ) == 1
                            useMiuixMonet = globalEnabled
                            prefs.edit().putBoolean(KEY_MIUIX_MONET, globalEnabled).apply()
                            refreshTick++
                        }
                    }
                    runCatching {
                        context.contentResolver.registerContentObserver(
                            android.provider.Settings.Secure.getUriFor("diva_settings_miuix_monet"),
                            false,
                            secureObserver
                        )
                    }
                    onDispose {
                        prefs.unregisterOnSharedPreferenceChangeListener(listener)
                        runCatching { context.contentResolver.unregisterContentObserver(secureObserver) }
                    }
                }

                // Refresh shortly after launch so async submenus (icon pack, app lock, hidden apps)
                // reflect dynamically added preferences.
                LaunchedEffect(Unit) {
                    delay(180)
                    refreshTick++
                    delay(400)
                    refreshTick++
                }

                val isDark = isSystemInDarkTheme()
                val onToggleUseMiuix: (Boolean) -> Unit = { enabled ->
                    useMiuix = enabled
                    prefs.edit().putBoolean(KEY_USE_MIUIX, enabled).apply()
                }
                val onToggleMiuixMonet: (Boolean) -> Unit = { enabled ->
                    useMiuixMonet = enabled
                    prefs.edit().putBoolean(KEY_MIUIX_MONET, enabled).apply()
                }

                CompositionLocalProvider(LocalLauncherUseMiuix provides useMiuix) {
                    if (useMiuix) {
                        val baseColors =
                            if (isDark) miuixDarkColorScheme() else miuixLightColorScheme()
                        val colors = if (useMiuixMonet) {
                            val monet = if (isDark) {
                                dynamicDarkColorScheme(context)
                            } else {
                                dynamicLightColorScheme(context)
                            }
                            baseColors.copy(
                                primary = monet.primary,
                                onPrimary = monet.onPrimary,
                                primaryVariant = monet.primaryContainer,
                                onPrimaryVariant = monet.onPrimaryContainer,
                                primaryContainer = monet.primaryContainer,
                                onPrimaryContainer = monet.onPrimaryContainer,
                                secondary = monet.secondary,
                                onSecondary = monet.onSecondary,
                                secondaryVariant = monet.secondaryContainer,
                                onSecondaryVariant = monet.onSecondaryContainer,
                                secondaryContainer = monet.secondaryContainer,
                                onSecondaryContainer = monet.onSecondaryContainer,
                                tertiaryContainer = monet.tertiaryContainer,
                                onTertiaryContainer = monet.onTertiaryContainer,
                                background = monet.background,
                                onBackground = monet.onBackground,
                                onBackgroundVariant = monet.onSurfaceVariant,
                                surface = monet.surfaceContainerLow,
                                onSurface = monet.onSurface,
                                surfaceVariant = monet.surfaceContainer,
                                onSurfaceSecondary = monet.onSurfaceVariant,
                                onSurfaceVariantSummary = monet.onSurfaceVariant,
                                outline = monet.outline,
                                dividerLine = monet.outlineVariant,
                                surfaceContainer = monet.surfaceContainer,
                                onSurfaceContainer = monet.onSurface,
                                surfaceContainerHigh = monet.surfaceContainerHigh,
                                onSurfaceContainerHigh = monet.onSurface,
                                surfaceContainerHighest = monet.surfaceContainerHighest,
                                onSurfaceContainerHighest = monet.onSurface,
                            )
                        } else {
                            baseColors
                        }
                        MiuixTheme(colors = colors) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                LauncherPreferenceScreenContent(
                                    screen = fragment.preferenceScreen,
                                    isRootScreen = isRootScreen,
                                    useMiuix = true,
                                    onToggleUseMiuix = onToggleUseMiuix,
                                    useMiuixMonet = useMiuixMonet,
                                    onToggleMiuixMonet = onToggleMiuixMonet,
                                    refreshTick = refreshTick,
                                    onRefresh = { refreshTick++ },
                                )
                                MiuixPopupUtils.MiuixPopupHost()
                            }
                        }
                    } else {
                        val m3Colors = if (isDark) {
                            dynamicDarkColorScheme(context)
                        } else {
                            dynamicLightColorScheme(context)
                        }
                        MaterialTheme(colorScheme = m3Colors) {
                            LauncherPreferenceScreenContent(
                                screen = fragment.preferenceScreen,
                                isRootScreen = isRootScreen,
                                useMiuix = false,
                                onToggleUseMiuix = onToggleUseMiuix,
                                useMiuixMonet = useMiuixMonet,
                                onToggleMiuixMonet = onToggleMiuixMonet,
                                refreshTick = refreshTick,
                                onRefresh = { refreshTick++ },
                            )
                        }
                    }
                }
            }
        }

        return FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(superView)
            addView(composeView)
        }
    }
}

@Composable
private fun LauncherPreferenceScreenContent(
    screen: PreferenceScreen?,
    isRootScreen: Boolean,
    useMiuix: Boolean,
    onToggleUseMiuix: (Boolean) -> Unit,
    useMiuixMonet: Boolean,
    onToggleMiuixMonet: (Boolean) -> Unit,
    refreshTick: Int,
    onRefresh: () -> Unit,
) {
    val bgColor = if (useMiuix) {
        MiuixTheme.colorScheme.background
    } else {
        MaterialTheme.colorScheme.background
    }

    @Suppress("UNUSED_EXPRESSION")
    refreshTick

    val entries = remember(screen, refreshTick) {
        buildList {
            if (screen != null) {
                val uncategorized = mutableListOf<Preference>()
                for (i in 0 until screen.preferenceCount) {
                    val pref = screen.getPreference(i)
                    if (!pref.isVisible) continue
                    if (pref is PreferenceCategory) {
                        if (uncategorized.isNotEmpty()) {
                            add(null to uncategorized.toList())
                            uncategorized.clear()
                        }
                        val children = mutableListOf<Preference>()
                        for (j in 0 until pref.preferenceCount) {
                            val child = pref.getPreference(j)
                            if (child.isVisible) children.add(child)
                        }
                        if (children.isNotEmpty()) {
                            add((pref.title?.toString()) to children)
                        }
                    } else {
                        uncategorized.add(pref)
                    }
                }
                if (uncategorized.isNotEmpty()) {
                    add(null to uncategorized.toList())
                }
            }
        }
    }

    val nestedScrollInterop = rememberNestedScrollInteropConnection()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .nestedScroll(nestedScrollInterop)
            .navigationBarsPadding(),
        contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 48.dp),
    ) {
        if (isRootScreen) {
            item {
                LauncherSectionContainer {
                    LauncherSwitchRow(
                        checked = useMiuix,
                        onCheckedChange = onToggleUseMiuix,
                        title = "Diseño Miuix (HyperOS)",
                        summary = if (useMiuix) {
                            "Activo: estilo Miuix (desactiva para Material Design 3)"
                        } else {
                            "Activo: Material Design 3 (activa para estilo Miuix)"
                        },
                    )
                    if (useMiuix) {
                        LauncherSwitchRow(
                            checked = useMiuixMonet,
                            onCheckedChange = onToggleMiuixMonet,
                            title = "Miuix adaptable a Monet",
                            summary = "Adapta fondos, tarjetas y acentos de Miuix al tema Monet del sistema",
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }

        items(entries.size) { idx ->
            val (categoryTitle, prefs) = entries[idx]
            if (!categoryTitle.isNullOrEmpty()) {
                LauncherSectionTitle(categoryTitle)
            }
            LauncherSectionContainer {
                prefs.forEach { pref ->
                    RenderPreferenceItem(pref = pref, onRefresh = onRefresh)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RenderPreferenceItem(
    pref: Preference,
    onRefresh: () -> Unit,
) {
    when (pref) {
        is TwoStatePreference -> {
            var checked by remember(pref, pref.isChecked) { mutableStateOf(pref.isChecked) }
            LauncherSwitchRow(
                checked = checked,
                onCheckedChange = { newVal ->
                    pref.performClick()
                    checked = pref.isChecked
                    onRefresh()
                },
                title = pref.title?.toString().orEmpty(),
                summary = pref.summary?.toString(),
                enabled = pref.isEnabled,
            )
        }
        is SeekBarPreference -> {
            var sliderVal by remember(pref, pref.value) { mutableFloatStateOf(pref.value.toFloat()) }
            val min = pref.min.toFloat()
            val max = pref.max.toFloat().coerceAtLeast(min + 1f)
            LauncherSliderRow(
                title = pref.title?.toString().orEmpty(),
                summary = pref.summary?.toString(),
                value = sliderVal,
                min = min,
                max = max,
                onValueChange = { v ->
                    sliderVal = v
                    val intVal = kotlin.math.round(v).toInt()
                    if (pref.callChangeListener(intVal)) {
                        pref.value = intVal
                        onRefresh()
                    }
                },
            )
        }
        is ListPreference -> {
            val entries = pref.entries?.map { it.toString() }.orEmpty()
            val entryValues = pref.entryValues?.map { it.toString() }.orEmpty()
            var selectedIdx by remember(pref, pref.value) {
                mutableIntStateOf(pref.findIndexOfValue(pref.value).coerceAtLeast(0))
            }
            LauncherDropdownRow(
                title = pref.title?.toString().orEmpty(),
                entries = entries,
                selectedIndex = selectedIdx,
                onSelectedIndex = { newIdx ->
                    if (newIdx in entryValues.indices) {
                        val newVal = entryValues[newIdx]
                        if (pref.callChangeListener(newVal)) {
                            pref.value = newVal
                            selectedIdx = newIdx
                            onRefresh()
                        }
                    }
                },
            )
        }
        else -> {
            LauncherArrowRow(
                title = pref.title?.toString().orEmpty(),
                summary = pref.summary?.toString(),
                enabled = pref.isEnabled,
                onClick = {
                    pref.performClick()
                    onRefresh()
                },
            )
        }
    }
}

@Composable
private fun LauncherSectionTitle(title: String) {
    if (LocalLauncherUseMiuix.current) {
        SmallTitle(text = title)
    } else {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 6.dp, top = 4.dp),
        )
    }
}

@Composable
private fun LauncherSectionContainer(content: @Composable ColumnScope.() -> Unit) {
    if (LocalLauncherUseMiuix.current) {
        Card(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun LauncherSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
) {
    if (LocalLauncherUseMiuix.current) {
        SuperSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            title = title,
            summary = summary,
            enabled = enabled,
        )
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { onCheckedChange(!checked) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!summary.isNullOrEmpty()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun LauncherArrowRow(
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    if (LocalLauncherUseMiuix.current) {
        SuperArrow(
            title = title,
            summary = summary,
            enabled = enabled,
            onClick = onClick,
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!summary.isNullOrEmpty()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LauncherSliderRow(
    title: String,
    summary: String?,
    value: Float,
    min: Float,
    max: Float,
    onValueChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (LocalLauncherUseMiuix.current) {
                MiuixText(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                MiuixText(
                    text = "${kotlin.math.round(value).toInt()}",
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            } else {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${kotlin.math.round(value).toInt()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (!summary.isNullOrEmpty()) {
            Spacer(modifier = Modifier.height(2.dp))
            if (LocalLauncherUseMiuix.current) {
                MiuixText(
                    text = summary,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            } else {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        val fraction = ((value - min) / (max - min).coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (LocalLauncherUseMiuix.current) {
            MiuixSlider(
                progress = fraction,
                onProgressChange = { f -> onValueChange(min + f * (max - min)) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Slider(
                value = value.coerceIn(min, max),
                onValueChange = onValueChange,
                valueRange = min..max,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LauncherDropdownRow(
    title: String,
    entries: List<String>,
    selectedIndex: Int,
    onSelectedIndex: (Int) -> Unit,
) {
    if (entries.isEmpty()) {
        LauncherArrowRow(title = title, summary = null, onClick = {})
        return
    }
    val safeIndex = selectedIndex.coerceIn(0, entries.lastIndex)
    if (LocalLauncherUseMiuix.current) {
        var expanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxWidth()) {
            SuperArrow(
                title = title,
                summary = entries[safeIndex],
                onClick = { expanded = true },
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = MiuixTheme.colorScheme.surface,
            ) {
                entries.forEachIndexed { idx, label ->
                    val isSelected = idx == safeIndex
                    DropdownMenuItem(
                        text = {
                            MiuixText(
                                text = label,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) {
                                    MiuixTheme.colorScheme.primary
                                } else {
                                    MiuixTheme.colorScheme.onSurface
                                },
                            )
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MiuixTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            expanded = false
                            onSelectedIndex(idx)
                        },
                    )
                }
            }
        }
    } else {
        var expanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = entries[safeIndex],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                entries.forEachIndexed { idx, label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            expanded = false
                            onSelectedIndex(idx)
                        },
                    )
                }
            }
        }
    }
}
