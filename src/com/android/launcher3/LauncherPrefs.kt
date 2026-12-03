/*
 * Copyright (C) 2023 The Android Open Source Project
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
package com.android.launcher3

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import com.android.launcher3.GridType.Companion.GRID_TYPE_ANY
import com.android.launcher3.InvariantDeviceProfile.GRID_NAME_PREFS_KEY
import com.android.launcher3.InvariantDeviceProfile.NON_FIXED_LANDSCAPE_GRID_NAME_PREFS_KEY
import com.android.launcher3.LauncherFiles.DEVICE_PREFERENCES_KEY
import com.android.launcher3.LauncherFiles.SHARED_PREFERENCES_KEY
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.model.DeviceGridState
import com.android.launcher3.pm.InstallSessionHelper
import com.android.launcher3.popup.ui.ExpandedSection
import com.android.launcher3.provider.RestoreDbTask
import com.android.launcher3.provider.RestoreDbTask.Companion.FIRST_LOAD_AFTER_RESTORE_KEY
import com.android.launcher3.settings.SettingsActivity
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DefaultsValueProvider
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Manages Launcher [SharedPreferences] through [Item] instances.
 *
 * TODO(b/262721340): Replace all direct SharedPreference refs with LauncherPrefs / Item methods.
 */
@LauncherAppSingleton
open class LauncherPrefs
@Inject
constructor(@ApplicationContext private val encryptedContext: Context) {

    private val deviceProtectedSharedPrefs: SharedPreferences by lazy {
        encryptedContext
            .createDeviceProtectedStorageContext()
            .getSharedPreferences(BOOT_AWARE_PREFS_KEY, MODE_PRIVATE)
    }

    protected open fun getSharedPrefs(item: Item): SharedPreferences =
        item.run {
            if (encryptionType == EncryptionType.DEVICE_PROTECTED) deviceProtectedSharedPrefs
            else encryptedContext.getSharedPreferences(sharedPrefFile, MODE_PRIVATE)
        }

    @Deprecated("Don't use shared preferences directly. Use other LauncherPref methods.")
    val backedUpPrefs: SharedPreferences
        get() = getSharedPrefs(GRID_NAME)

    @Deprecated("Don't use shared preferences directly. Use other LauncherPref methods.")
    val devicePrefs: SharedPreferences
        get() = getSharedPrefs(IS_FIRST_LOAD_AFTER_RESTORE)

    /** Returns the value with type [T] for [item]. */
    fun <T> get(item: ContextualItem<T>): T =
        getInner(item, item.defaultValueFromContext(encryptedContext))

    /** Returns the value with type [T] for [item]. */
    fun <T> get(item: ConstantItem<T>): T = getInner(item, item.defaultValue)

    /**
     * Retrieves the value for an [Item] from [SharedPreferences]. It handles method typing via the
     * default value type, and will throw an error if the type of the item provided is not a
     * `String`, `Boolean`, `Float`, `Int`, `Long`, or `Set<String>`.
     */
    @Suppress("IMPLICIT_CAST_TO_ANY", "UNCHECKED_CAST")
    private fun <T> getInner(item: Item, default: T): T {
        val sp = getSharedPrefs(item)
        return when {
            item.type == String::class.java -> sp.getString(item.sharedPrefKey, default as? String)
            item.type == Boolean::class.java || item.type == java.lang.Boolean::class.java ->
                sp.getBoolean(item.sharedPrefKey, default as Boolean)
            item.type == Int::class.java || item.type == java.lang.Integer::class.java ->
                sp.getInt(item.sharedPrefKey, default as Int)
            item.type == Float::class.java || item.type == java.lang.Float::class.java ->
                sp.getFloat(item.sharedPrefKey, default as Float)
            item.type == Long::class.java || item.type == java.lang.Long::class.java ->
                sp.getLong(item.sharedPrefKey, default as Long)
            Set::class.java.isAssignableFrom(item.type) ->
                sp.getStringSet(item.sharedPrefKey, default as? Set<String>)
            item.type.isEnum -> {
                val name = sp.getString(item.sharedPrefKey, (default as Enum<*>).name)
                item.type.enumConstants?.find { (it as Enum<*>).name == name } ?: default
            }
            else ->
                throw IllegalArgumentException(
                    "item type: ${item.type}" + " is not compatible with sharedPref methods"
                )
        }
            as T
    }

    /**
     * Stores each of the values provided in `SharedPreferences` according to the configuration
     * contained within the associated items provided. Internally, it uses apply, so the caller
     * cannot assume that the values that have been put are immediately available for use.
     *
     * The forEach loop is necessary here since there is 1 `SharedPreference.Editor` returned from
     * prepareToPutValue(itemsToValues) for every distinct `SharedPreferences` file present in the
     * provided item configurations.
     */
    fun put(vararg itemsToValues: Pair<Item, Any>): Unit =
        prepareToPutValues(itemsToValues).forEach { it.apply() }

    /** See referenced `put` method above. */
    fun <T : Any> put(item: Item, value: T): Unit = put(item.to(value))

    /**
     * Synchronously stores all the values provided according to their associated Item
     * configuration.
     */
    fun putSync(vararg itemsToValues: Pair<Item, Any>): Unit =
        prepareToPutValues(itemsToValues).forEach { it.commit() }

    /**
     * Updates the values stored in `SharedPreferences` for each corresponding Item-value pair. If
     * the item is boot aware, this method updates both the boot aware and the encrypted files. This
     * is done because: 1) It allows for easy roll-back if the data is already in encrypted prefs
     * and we need to turn off the boot aware data feature & 2) It simplifies Backup/Restore, which
     * already points to encrypted storage.
     *
     * Returns a list of editors with all transactions added so that the caller can determine to use
     * .apply() or .commit()
     */
    private fun prepareToPutValues(
        updates: Array<out Pair<Item, Any>>
    ): List<SharedPreferences.Editor> {
        val updatesPerPrefFile = updates.groupBy { getSharedPrefs(it.first) }.toMap()

        return updatesPerPrefFile.map { (sharedPref, itemList) ->
            sharedPref.edit().apply { itemList.forEach { (item, value) -> putValue(item, value) } }
        }
    }

    /**
     * Handles adding values to `SharedPreferences` regardless of type. This method is especially
     * helpful for updating `SharedPreferences` values for `List<<Item>Any>` that have multiple
     * types of Item values.
     */
    @Suppress("UNCHECKED_CAST")
    internal fun SharedPreferences.Editor.putValue(
        item: Item,
        value: Any?,
    ): SharedPreferences.Editor =
        when {
            item.type == String::class.java -> putString(item.sharedPrefKey, value as? String)
            item.type == Boolean::class.java || item.type == java.lang.Boolean::class.java ->
                putBoolean(item.sharedPrefKey, value as Boolean)
            item.type == Int::class.java || item.type == java.lang.Integer::class.java ->
                putInt(item.sharedPrefKey, value as Int)
            item.type == Float::class.java || item.type == java.lang.Float::class.java ->
                putFloat(item.sharedPrefKey, value as Float)
            item.type == Long::class.java || item.type == java.lang.Long::class.java ->
                putLong(item.sharedPrefKey, value as Long)
            Set::class.java.isAssignableFrom(item.type) ->
                putStringSet(item.sharedPrefKey, value as? Set<String>)
            item.type.isEnum -> putString(item.sharedPrefKey, (value as Enum<*>).name)
            else ->
                throw IllegalArgumentException(
                    "item type: ${item.type} is not compatible with sharedPref methods"
                )
        }

    /**
     * After calling this method, the listener will be notified of any future updates to the
     * `SharedPreferences` files associated with the provided list of items. The listener will need
     * to filter update notifications so they don't activate for non-relevant updates.
     */
    fun addListener(listener: LauncherPrefChangeListener, vararg items: Item) {
        items
            .map { getSharedPrefs(it) }
            .distinct()
            .forEach { it.registerOnSharedPreferenceChangeListener(listener) }
    }

    /**
     * Stops the listener from getting notified of any more updates to any of the
     * `SharedPreferences` files associated with any of the provided list of [Item].
     */
    fun removeListener(listener: LauncherPrefChangeListener, vararg items: Item) {
        // If a listener is not registered to a SharedPreference, unregistering it does nothing
        items
            .map { getSharedPrefs(it) }
            .distinct()
            .forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /**
     * Checks if all the provided [Item] have values stored in their corresponding
     * `SharedPreferences` files.
     */
    fun has(vararg items: Item): Boolean {
        items
            .groupBy { getSharedPrefs(it) }
            .forEach { (prefs, itemsSublist) ->
                if (!itemsSublist.none { !prefs.contains(it.sharedPrefKey) }) return false
            }
        return true
    }

    /**
     * Asynchronously removes the [Item]'s value from its corresponding `SharedPreferences` file.
     */
    fun remove(vararg items: Item) = prepareToRemove(items).forEach { it.apply() }

    /** Synchronously removes the [Item]'s value from its corresponding `SharedPreferences` file. */
    fun removeSync(vararg items: Item) = prepareToRemove(items).forEach { it.commit() }

    /**
     * Removes the key value pairs stored in `SharedPreferences` for each corresponding Item. If the
     * item is boot aware, this method removes the data from both the boot aware and encrypted
     * files.
     *
     * @return a list of editors with all transactions added so that the caller can determine to use
     *   .apply() or .commit()
     */
    private fun prepareToRemove(items: Array<out Item>): List<SharedPreferences.Editor> {
        val itemsPerFile = items.groupBy { getSharedPrefs(it) }.toMap()

        return itemsPerFile.map { (prefs, items) ->
            prefs.edit().also { editor ->
                items.forEach { item -> editor.remove(item.sharedPrefKey) }
            }
        }
    }

    companion object {
        @VisibleForTesting const val BOOT_AWARE_PREFS_KEY = "boot_aware_prefs"

        const val COMPOSITION_TRACING_PREF_KEY = "pref_enableCompositionTracing"

        @JvmField val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getLauncherPrefs)

        @JvmStatic fun get(context: Context): LauncherPrefs = INSTANCE.get(context)

        const val TASKBAR_PINNING_KEY = "TASKBAR_PINNING_KEY"
        const val TASKBAR_PINNING_DESKTOP_MODE_KEY = "TASKBAR_PINNING_DESKTOP_MODE_KEY"

        const val ENABLE_TWO_LINE_TOGGLE_KEY: String = "pref_enable_two_line_toggle"

        const val ENABLE_SMARTSPACE_KEY: String = "pref_enable_smartspace"

        @JvmField
        val ENABLE_SMARTSPACE = backedUpItem(ENABLE_SMARTSPACE_KEY, true)

        @JvmField
        val ENABLE_TWOLINE_ALLAPPS_TOGGLE =
            backedUpItem(ENABLE_TWO_LINE_TOGGLE_KEY, Boolean::class.java) { context ->
                DefaultsValueProvider.get(context).enableTwoLineToggle
            }

        @JvmField
        val PROMISE_ICON_IDS = nonRestorableItem(InstallSessionHelper.PROMISE_ICON_IDS, "")
        @JvmField val WORK_EDU_STEP = backedUpItem("showed_work_profile_edu", 0)
        @JvmField
        val WORKSPACE_SIZE =
            backedUpItem(DeviceGridState.KEY_WORKSPACE_SIZE, "", EncryptionType.ENCRYPTED)
        @JvmField
        val HOTSEAT_COUNT =
            backedUpItem(DeviceGridState.KEY_HOTSEAT_COUNT, -1, EncryptionType.ENCRYPTED)
        @JvmField
        val TASKBAR_PINNING =
            backedUpItem(TASKBAR_PINNING_KEY, false, EncryptionType.DEVICE_PROTECTED)
        @JvmField
        val TASKBAR_PINNING_IN_DESKTOP_MODE =
            backedUpItem(TASKBAR_PINNING_DESKTOP_MODE_KEY, true, EncryptionType.DEVICE_PROTECTED)

        @JvmField
        val DEVICE_TYPE =
            backedUpItem(
                DeviceGridState.KEY_DEVICE_TYPE,
                InvariantDeviceProfile.TYPE_PHONE,
                EncryptionType.ENCRYPTED,
            )
        @JvmField
        val DB_FILE = backedUpItem(DeviceGridState.KEY_DB_FILE, "", EncryptionType.ENCRYPTED)
        @JvmField
        val GRID_TYPE =
            backedUpItem(DeviceGridState.KEY_GRID_TYPE, GRID_TYPE_ANY, EncryptionType.ENCRYPTED)
        @JvmField
        val RESTORE_DEVICE =
            backedUpItem(
                RestoreDbTask.RESTORED_DEVICE_TYPE,
                InvariantDeviceProfile.TYPE_PHONE,
                EncryptionType.ENCRYPTED,
            )
        @JvmField
        val NO_DB_FILES_RESTORED =
            nonRestorableItem("no_db_files_restored", false, EncryptionType.DEVICE_PROTECTED)
        @JvmField
        val IS_FIRST_LOAD_AFTER_RESTORE =
            nonRestorableItem(FIRST_LOAD_AFTER_RESTORE_KEY, false, EncryptionType.ENCRYPTED)
        @JvmField val APP_WIDGET_IDS = backedUpItem(RestoreDbTask.APPWIDGET_IDS, "")
        @JvmField val OLD_APP_WIDGET_IDS = backedUpItem(RestoreDbTask.APPWIDGET_OLD_IDS, "")

        @JvmField
        val GRID_NAME =
            ConstantItem(
                GRID_NAME_PREFS_KEY,
                isBackedUp = true,
                defaultValue = null,
                encryptionType = EncryptionType.ENCRYPTED,
                type = String::class.java,
            )

        @JvmField val ENABLE_COMPOSITION_TRACING = backedUpItem(COMPOSITION_TRACING_PREF_KEY, false)

        @JvmField
        val FIXED_LANDSCAPE_MODE = backedUpItem(SettingsActivity.FIXED_LANDSCAPE_MODE, false)

        const val KEY_FORCE_TASKBAR: String = "pref_force_taskbar"

        @JvmField
        val FORCE_TASKBAR = backedUpItem(KEY_FORCE_TASKBAR, false)

        const val KEY_RECENTS_MEM_INFO: String = "pref_recents_mem_info"

        @JvmField
        val RECENTS_MEM_INFO = backedUpItem(KEY_RECENTS_MEM_INFO, false)

        const val KEY_HOTSEAT_COLUMNS: String = "pref_hotseat_columns"

        @JvmField
        val HOTSEAT_COLUMNS = backedUpItem(KEY_HOTSEAT_COLUMNS, "0")

        const val KEY_ENABLE_RECENTS_BLUR_APPS: String = "pref_enable_recents_blur_apps"

        @JvmField
        val ENABLE_RECENTS_BLUR_APPS = backedUpItem(KEY_ENABLE_RECENTS_BLUR_APPS, false)

        const val KEY_BLURRED_APP_PACKAGES: String = "pref_blurred_app_packages"

        @JvmField
        val BLURRED_APP_PACKAGES = backedUpItem(KEY_BLURRED_APP_PACKAGES, java.util.Collections.emptySet<String>())

        const val KEY_RECENTS_BLUR_INTENSITY: String = "pref_recents_blur_intensity"

        @JvmField
        val RECENTS_BLUR_INTENSITY = backedUpItem(KEY_RECENTS_BLUR_INTENSITY, 35)

        const val KEY_BLURRED_APP_SHOW_PRIVACY_ICON: String = "pref_blurred_app_show_privacy_icon"

        @JvmField
        val BLURRED_APP_SHOW_PRIVACY_ICON = backedUpItem(KEY_BLURRED_APP_SHOW_PRIVACY_ICON, true)

        const val KEY_BLURRED_APP_PRIVACY_TEXT: String = "pref_blurred_app_privacy_text"

        @JvmField
        val BLURRED_APP_PRIVACY_TEXT = backedUpItem(KEY_BLURRED_APP_PRIVACY_TEXT, "")

        const val KEY_RECENTS_CLEAR_ALL_ACTION: String = "pref_recents_clear_all_action"

        @JvmField
        val RECENTS_CLEAR_ALL_ACTION = backedUpItem(KEY_RECENTS_CLEAR_ALL_ACTION, false)

        const val KEY_LOCK_DESKTOP: String = "pref_lock_desktop"

        @JvmField
        val LOCK_DESKTOP = backedUpItem(KEY_LOCK_DESKTOP, false)

        const val KEY_DESKTOP_ROWS: String = "pref_desktop_rows"

        @JvmField
        val DESKTOP_ROWS = backedUpItem(KEY_DESKTOP_ROWS, "0")

        const val KEY_DESKTOP_COLUMNS: String = "pref_desktop_columns"

        @JvmField
        val DESKTOP_COLUMNS = backedUpItem(KEY_DESKTOP_COLUMNS, "0")

        const val KEY_DRAWER_COLUMNS: String = "pref_drawer_columns"

        @JvmField
        val DRAWER_COLUMNS = backedUpItem(KEY_DRAWER_COLUMNS, "0")

        const val KEY_DRAWER_PAGED: String = "pref_drawer_paged"

        @JvmField
        val DRAWER_PAGED = backedUpItem(KEY_DRAWER_PAGED, false)

        const val KEY_ALL_APPS_CATEGORIES: String = "pref_all_apps_categories"

        @JvmField
        val ALL_APPS_CATEGORIES = backedUpItem(KEY_ALL_APPS_CATEGORIES, false)

        const val KEY_ALL_APPS_COLOR_FILTER: String = "pref_all_apps_color_filter"

        @JvmField
        val ALL_APPS_COLOR_FILTER = backedUpItem(KEY_ALL_APPS_COLOR_FILTER, true)

        const val KEY_HIDDEN_APP_PACKAGES: String = "pref_hidden_app_packages"

        @JvmField
        val HIDDEN_APP_PACKAGES = backedUpItem(KEY_HIDDEN_APP_PACKAGES, java.util.Collections.emptySet<String>())

        const val KEY_APP_LOCK_PACKAGES: String = "pref_app_lock_packages"

        @JvmField
        val APP_LOCK_PACKAGES = backedUpItem(KEY_APP_LOCK_PACKAGES, java.util.Collections.emptySet<String>())

        const val KEY_APP_LOCK_TIMEOUT: String = "pref_app_lock_timeout"

        @JvmField
        val APP_LOCK_TIMEOUT = backedUpItem(KEY_APP_LOCK_TIMEOUT, "0")

        const val KEY_APP_LOCK_CUSTOM_TEXT: String = "pref_app_lock_custom_text"

        @JvmField
        val APP_LOCK_CUSTOM_TEXT = backedUpItem(KEY_APP_LOCK_CUSTOM_TEXT, "")

        const val KEY_APP_LOCK_BACKGROUND_PATH: String = "pref_app_lock_background_path"

        @JvmField
        val APP_LOCK_BACKGROUND_PATH = backedUpItem(KEY_APP_LOCK_BACKGROUND_PATH, "")

        const val KEY_APP_LOCK_BG_BLUR_INTENSITY: String = "pref_app_lock_bg_blur_intensity"

        @JvmField
        val APP_LOCK_BG_BLUR_INTENSITY = backedUpItem(KEY_APP_LOCK_BG_BLUR_INTENSITY, 0)

        const val KEY_PRIVACY_BACKGROUND_PATH: String = "pref_privacy_background_path"

        @JvmField
        val PRIVACY_BACKGROUND_PATH = backedUpItem(KEY_PRIVACY_BACKGROUND_PATH, "")

        const val KEY_RECENTS_POPUP_MODE: String = "pref_recents_popup_mode"

        @JvmField
        val RECENTS_POPUP_MODE = backedUpItem(KEY_RECENTS_POPUP_MODE, "bubble")

        const val KEY_ICON_PACK: String = "pref_icon_pack"

        @JvmField
        val ICON_PACK = backedUpItem(KEY_ICON_PACK, "")

        const val KEY_FOLDER_SHAPE: String = "folder_shape_model"

        @JvmField
        val FOLDER_SHAPE = backedUpItem(KEY_FOLDER_SHAPE, "")

        const val KEY_SWIPE_DOWN_ACTION: String = "pref_swipe_down_action"

        @JvmField
        val SWIPE_DOWN_ACTION = backedUpItem(KEY_SWIPE_DOWN_ACTION, "0")

        const val KEY_FORCE_MONOCHROME_ICONS: String = "pref_force_monochrome_icons"

        @JvmField
        val FORCE_MONOCHROME_ICONS = backedUpItem(KEY_FORCE_MONOCHROME_ICONS, false)

        const val KEY_ICON_SIZE_SCALE: String = "pref_icon_size_scale"

        @JvmField
        val ICON_SIZE_SCALE = backedUpItem(KEY_ICON_SIZE_SCALE, 100)

        const val KEY_SHOW_DOCK_SEARCH: String = "pref_show_dock_search"

        @JvmField
        val SHOW_DOCK_SEARCH = backedUpItem(KEY_SHOW_DOCK_SEARCH, true)

        const val KEY_SHOW_ALL_APPS_SEARCH: String = "pref_show_all_apps_search"

        @JvmField
        val SHOW_ALL_APPS_SEARCH = backedUpItem(KEY_SHOW_ALL_APPS_SEARCH, false)

        const val KEY_ALL_APPS_SEARCH_BOTTOM: String = "pref_all_apps_search_bottom"

        @JvmField
        val ALL_APPS_SEARCH_BOTTOM = backedUpItem(KEY_ALL_APPS_SEARCH_BOTTOM, false)

        const val KEY_ANIMATION_SPEED: String = "pref_animation_speed"

        @JvmField
        val ANIMATION_SPEED = backedUpItem(KEY_ANIMATION_SPEED, "1")

        @JvmField
        val WORKSPACE_ITEMS_LABEL_HIDDEN = backedUpItem("pref_workspace_items_label_hidden", false)

        const val KEY_ALLAPPS_ITEMS_LABEL_HIDDEN: String = "pref_allapps_items_label_hidden"

        @JvmField
        val ALLAPPS_ITEMS_LABEL_HIDDEN = backedUpItem(KEY_ALLAPPS_ITEMS_LABEL_HIDDEN, false)

        const val KEY_BLUR_INTENSITY: String = "pref_blur_intensity"

        @JvmField
        val BLUR_INTENSITY = backedUpItem(KEY_BLUR_INTENSITY, 100)

        const val KEY_ALLAPPS_OPACITY: String = "pref_allapps_opacity"

        @JvmField
        val ALLAPPS_OPACITY = backedUpItem(KEY_ALLAPPS_OPACITY, 70)

        const val KEY_ALLAPPS_BG_MODE: String = "pref_allapps_bg_mode"

        @JvmField
        val ALLAPPS_BG_MODE = backedUpItem(KEY_ALLAPPS_BG_MODE, "default")

        const val KEY_ALLAPPS_BLUR_INTENSITY: String = "pref_allapps_blur_intensity"

        @JvmField
        val ALLAPPS_BLUR_INTENSITY = backedUpItem(KEY_ALLAPPS_BLUR_INTENSITY, 100)

        const val KEY_TASKBAR_ALLAPPS_OPACITY: String = "pref_taskbar_allapps_opacity"

        @JvmField
        val TASKBAR_ALLAPPS_OPACITY = backedUpItem(KEY_TASKBAR_ALLAPPS_OPACITY, 70)

        const val KEY_TASKBAR_BG_OPACITY: String = "pref_taskbar_bg_opacity"

        @JvmField
        val TASKBAR_BG_OPACITY = backedUpItem(KEY_TASKBAR_BG_OPACITY, 100)

        const val KEY_TASKBAR_ALLAPPS_BLUR_INTENSITY: String = "pref_taskbar_allapps_blur_intensity"

        @JvmField
        val TASKBAR_ALLAPPS_BLUR_INTENSITY = backedUpItem(KEY_TASKBAR_ALLAPPS_BLUR_INTENSITY, 100)

        const val KEY_RECENTS_BACKGROUND_BLUR_INTENSITY: String = "pref_recents_background_blur_intensity"

        @JvmField
        val RECENTS_BACKGROUND_BLUR_INTENSITY = backedUpItem(KEY_RECENTS_BACKGROUND_BLUR_INTENSITY, 100)

        const val KEY_DOCK_BLUR_INTENSITY: String = "pref_dock_blur_intensity"

        @JvmField
        val DOCK_BLUR_INTENSITY = backedUpItem(KEY_DOCK_BLUR_INTENSITY, 0)

        const val KEY_DOUBLE_TAP_TO_SLEEP: String = "pref_double_tap_to_sleep"

        @JvmField
        val DOUBLE_TAP_TO_SLEEP = backedUpItem(KEY_DOUBLE_TAP_TO_SLEEP, true)

        const val KEY_RECENTS_STYLE: String = "pref_recents_style"

        @JvmField
        val RECENTS_STYLE = backedUpItem(KEY_RECENTS_STYLE, "0")

        const val KEY_WORKSPACE_PAGE_TRANSITION: String = "pref_workspace_page_transition"

        @JvmField
        val WORKSPACE_PAGE_TRANSITION = backedUpItem(KEY_WORKSPACE_PAGE_TRANSITION, "0")


        const val KEY_HOTSEAT_PREDICTIONS: String = "pref_hotseat_predictions"

        @JvmField
        val HOTSEAT_PREDICTIONS = backedUpItem(KEY_HOTSEAT_PREDICTIONS, true)

        const val KEY_ALL_APPS_PREDICTIONS: String = "pref_all_apps_predictions"

        @JvmField
        val ALL_APPS_PREDICTIONS = backedUpItem(KEY_ALL_APPS_PREDICTIONS, true)

        const val KEY_ENABLE_MINUS_ONE: String = "pref_enable_minus_one"

        @JvmField
        val ENABLE_MINUS_ONE = backedUpItem(KEY_ENABLE_MINUS_ONE, false)

        @JvmField
        val EXPANDED_POPUP_MENU_SECTION =
            backedUpItem("pref_expanded_popup_menu", ExpandedSection.SYSTEM)

        @JvmField
        val NON_FIXED_LANDSCAPE_GRID_NAME =
            ConstantItem(
                NON_FIXED_LANDSCAPE_GRID_NAME_PREFS_KEY,
                isBackedUp = true,
                defaultValue = null,
                encryptionType = EncryptionType.ENCRYPTED,
                type = String::class.java,
            )

        // Preferences for widget configurations
        @JvmField
        val RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN =
            backedUpItem("launcher.reconfigurable_widget_education_tip_seen", false)

        // Preferences for Launcher statistics
        /* Format: a string converted from List<Long>. Sorted descendingly (latest to earliest). */
        @JvmField
        val ALL_APPS_TIP_SHOWN_TIMESTAMPS =
            backedUpItem("launcher.all_apps_tip_shown_timestamps", "")

        @JvmField val ALL_APPS_OPEN_UP_COUNT = backedUpItem("launcher.all_apps_open_up_count", 0)

        @JvmField val INITIAL_TIMESTAMP = backedUpItem("launcher.initial_timestamp", 0L)

        @JvmField val SELECT_TIP_SEEN = backedUpItem("launcher.select_tip_seen", false)

        @JvmStatic
        fun <T> backedUpItem(
            sharedPrefKey: String,
            defaultValue: T,
            encryptionType: EncryptionType = EncryptionType.ENCRYPTED,
        ): ConstantItem<T> =
            ConstantItem(sharedPrefKey, isBackedUp = true, defaultValue, encryptionType)

        @JvmStatic
        fun <T> backedUpItem(
            sharedPrefKey: String,
            type: Class<out T>,
            encryptionType: EncryptionType = EncryptionType.ENCRYPTED,
            defaultValueFromContext: (c: Context) -> T,
        ): ContextualItem<T> =
            ContextualItem(
                sharedPrefKey,
                isBackedUp = true,
                defaultValueFromContext,
                encryptionType,
                type,
            )

        @JvmStatic
        fun <T> nonRestorableItem(
            sharedPrefKey: String,
            defaultValue: T,
            encryptionType: EncryptionType = EncryptionType.ENCRYPTED,
        ): ConstantItem<T> =
            ConstantItem(sharedPrefKey, isBackedUp = false, defaultValue, encryptionType)

        @Deprecated("Don't use shared preferences directly. Use other LauncherPref methods.")
        @JvmStatic
        fun getPrefs(context: Context) = INSTANCE[context].backedUpPrefs
    }
}

abstract class Item {
    abstract val sharedPrefKey: String
    abstract val isBackedUp: Boolean
    abstract val type: Class<*>
    abstract val encryptionType: EncryptionType
    val sharedPrefFile: String
        get() = if (isBackedUp) SHARED_PREFERENCES_KEY else DEVICE_PREFERENCES_KEY

    fun <T> to(value: T): Pair<Item, T> = Pair(this, value)
}

data class ConstantItem<T>(
    override val sharedPrefKey: String,
    override val isBackedUp: Boolean,
    val defaultValue: T,
    override val encryptionType: EncryptionType,
    // The default value can be null. If so, the type needs to be explicitly stated, or else NPE
    override val type: Class<out T> = defaultValue!!::class.java,
) : Item() {

    fun get(c: Context): T = LauncherPrefs.get(c).get(this)
}

data class ContextualItem<T>(
    override val sharedPrefKey: String,
    override val isBackedUp: Boolean,
    private val defaultSupplier: (c: Context) -> T,
    override val encryptionType: EncryptionType,
    override val type: Class<out T>,
) : Item() {
    private var default: T? = null

    fun defaultValueFromContext(context: Context): T {
        if (default == null) {
            default = defaultSupplier(context)
        }
        return default!!
    }

    fun get(c: Context): T = LauncherPrefs.get(c).get(this)
}

enum class EncryptionType {
    ENCRYPTED,
    DEVICE_PROTECTED,
}

/**
 * LauncherPrefs which delegates all lookup to [prefs] but uses the real prefs for initial values
 */
class ProxyPrefs(context: Context, private val prefs: SharedPreferences) : LauncherPrefs(context) {

    private val copiedPrefs = ConcurrentHashMap<SharedPreferences, Boolean>()

    override fun getSharedPrefs(item: Item): SharedPreferences {
        val originalPrefs = super.getSharedPrefs(item)
        // Copy all existing values, when the pref is accessed for the first time
        copiedPrefs.computeIfAbsent(originalPrefs) { op ->
            val editor = prefs.edit()
            op.all.forEach { (key, value) ->
                if (value != null) {
                    editor.putValue(backedUpItem(key, value), value)
                }
            }
            editor.commit()
        }
        return prefs
    }
}
