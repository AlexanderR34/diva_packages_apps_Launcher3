/*
 * Copyright (C) 2015 The Android Open Source Project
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

package com.android.launcher3.settings;

import static android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED;

import static androidx.preference.PreferenceFragmentCompat.ARG_PREFERENCE_ROOT;

import static com.android.launcher3.BuildConfig.IS_STUDIO_BUILD;
import static com.android.launcher3.InvariantDeviceProfile.TYPE_MULTI_DISPLAY;
import static com.android.launcher3.InvariantDeviceProfile.TYPE_TABLET;
import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.view.WindowCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.preference.Preference;
import com.android.launcher3.LauncherPrefs;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceFragmentCompat.OnPreferenceStartFragmentCallback;
import androidx.preference.PreferenceFragmentCompat.OnPreferenceStartScreenCallback;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceGroup.PreferencePositionCallback;
import androidx.preference.PreferenceScreen;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.BuildConfig;
import com.android.launcher3.InvariantDeviceProfile;
import com.android.launcher3.LauncherFiles;
import com.android.launcher3.R;
import com.android.launcher3.display.DisplayController;
import com.android.launcher3.display.LauncherDisplayInfo;
import com.android.launcher3.util.SafeCloseable;
import com.android.launcher3.util.SettingsCache;

/**
 * Settings activity for Launcher.
 */
public class SettingsActivity extends FragmentActivity
        implements OnPreferenceStartFragmentCallback, OnPreferenceStartScreenCallback {

    public static final String FIXED_LANDSCAPE_MODE = "pref_fixed_landscape_mode";

    private static final String NOTIFICATION_DOTS_PREFERENCE_KEY = "pref_icon_badging";

    public static final String EXTRA_FRAGMENT_ARGS = ":settings:fragment_args";

    // Intent extra to indicate the pref-key to highlighted when opening the settings activity
    public static final String EXTRA_FRAGMENT_HIGHLIGHT_KEY = ":settings:fragment_args_key";
    // Intent extra to indicate the pref-key of the root screen when opening the settings activity
    public static final String EXTRA_FRAGMENT_ROOT_KEY = ARG_PREFERENCE_ROOT;

    private static final int DELAY_HIGHLIGHT_DURATION_MILLIS = 600;
    public static final String SAVE_HIGHLIGHTED_KEY = "android:preference_highlighted";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.settings_activity);

        setActionBar(findViewById(R.id.action_bar));
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        Intent intent = getIntent();
        if (intent.hasExtra(EXTRA_FRAGMENT_ROOT_KEY) || intent.hasExtra(EXTRA_FRAGMENT_ARGS)
                || intent.hasExtra(EXTRA_FRAGMENT_HIGHLIGHT_KEY)) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }

        if (savedInstanceState == null) {
            Bundle args = intent.getBundleExtra(EXTRA_FRAGMENT_ARGS);
            if (args == null) {
                args = new Bundle();
            }

            String highlight = intent.getStringExtra(EXTRA_FRAGMENT_HIGHLIGHT_KEY);
            if (!TextUtils.isEmpty(highlight)) {
                args.putString(EXTRA_FRAGMENT_HIGHLIGHT_KEY, highlight);
            }
            String root = intent.getStringExtra(EXTRA_FRAGMENT_ROOT_KEY);
            if (!TextUtils.isEmpty(root)) {
                args.putString(EXTRA_FRAGMENT_ROOT_KEY, root);
            }

            final FragmentManager fm = getSupportFragmentManager();
            final Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(),
                    getString(R.string.settings_fragment_name));
            f.setArguments(args);
            // Display the fragment as the main content.
            fm.beginTransaction().replace(R.id.content_frame, f).commit();
        }
    }

    private boolean startPreference(String fragment, Bundle args, String key) {
        if (getSupportFragmentManager().isStateSaved()) {
            // Sometimes onClick can come after onPause because of being posted on the handler.
            // Skip starting new preferences in that case.
            return false;
        }
        final FragmentManager fm = getSupportFragmentManager();
        final Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(), fragment);
        if (f instanceof DialogFragment) {
            f.setArguments(args);
            ((DialogFragment) f).show(fm, key);
        } else {
            startActivity(new Intent(this, SettingsActivity.class)
                    .putExtra(EXTRA_FRAGMENT_ARGS, args));
        }
        return true;
    }

    @Override
    public boolean onPreferenceStartFragment(
            PreferenceFragmentCompat preferenceFragment, Preference pref) {
        return startPreference(pref.getFragment(), pref.getExtras(), pref.getKey());
    }

    @Override
    public boolean onPreferenceStartScreen(PreferenceFragmentCompat caller, PreferenceScreen pref) {
        Bundle args = new Bundle();
        args.putString(ARG_PREFERENCE_ROOT, pref.getKey());
        return startPreference(getString(R.string.settings_fragment_name), args, pref.getKey());
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * This fragment shows the launcher preferences.
     */
    public static class LauncherSettingsFragment extends PreferenceFragmentCompat {

        private @Nullable SafeCloseable mSettingCacheSafeCloseable;

        private boolean mRestartOnResume = false;

        private String mHighLightKey;

        private boolean mPreferenceHighlighted = false;

        @Override
        public View onCreateView(
                android.view.LayoutInflater inflater,
                @Nullable android.view.ViewGroup container,
                @Nullable Bundle savedInstanceState) {
            View superView = super.onCreateView(inflater, container, savedInstanceState);
            Bundle args = getArguments();
            String rootKey = args == null ? null : args.getString(EXTRA_FRAGMENT_ROOT_KEY);
            return LauncherSettingsComposeRenderer.wrapPreferenceView(
                    this, superView, rootKey == null);
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            final Bundle args = getArguments();
            mHighLightKey = args == null ? null : args.getString(EXTRA_FRAGMENT_HIGHLIGHT_KEY);

            if (savedInstanceState != null) {
                mPreferenceHighlighted = savedInstanceState.getBoolean(SAVE_HIGHLIGHTED_KEY);
            }

            getPreferenceManager().setSharedPreferencesName(LauncherFiles.SHARED_PREFERENCES_KEY);
            if ("pref_blur_apps_screen".equals(rootKey)) {
                PreferenceScreen subScreen = getPreferenceManager().createPreferenceScreen(
                        requireContext());
                subScreen.setTitle(R.string.blur_apps_select_title);
                setPreferenceScreen(subScreen);
                populateBlurAppsScreen(subScreen);
                if (getActivity() != null) {
                    getActivity().setTitle(R.string.blur_apps_select_title);
                }
                return;
            } else if ("pref_hidden_apps_screen".equals(rootKey)) {
                PreferenceScreen subScreen = getPreferenceManager().createPreferenceScreen(
                        requireContext());
                subScreen.setTitle(R.string.hidden_apps_title);
                setPreferenceScreen(subScreen);
                populateHiddenAppsScreen(subScreen);
                if (getActivity() != null) {
                    getActivity().setTitle(R.string.hidden_apps_title);
                }
                return;
            } else if ("pref_app_lock_screen".equals(rootKey)) {
                PreferenceScreen subScreen = getPreferenceManager().createPreferenceScreen(
                        requireContext());
                subScreen.setTitle(R.string.app_lock_title);
                setPreferenceScreen(subScreen);
                populateAppLockScreen(subScreen);
                if (getActivity() != null) {
                    getActivity().setTitle(R.string.app_lock_title);
                }
                return;
            } else if ("pref_icon_pack_screen".equals(rootKey)) {
                PreferenceScreen subScreen = getPreferenceManager().createPreferenceScreen(
                        requireContext());
                subScreen.setTitle(R.string.icon_pack_title);
                setPreferenceScreen(subScreen);
                populateIconPackScreen(subScreen);
                if (getActivity() != null) {
                    getActivity().setTitle(R.string.icon_pack_title);
                }
                return;
            } else if ("pref_taskbar_screen".equals(rootKey)) {
                PreferenceScreen subScreen = getPreferenceManager().createPreferenceScreen(
                        requireContext());
                subScreen.setTitle(R.string.taskbar_customization_title);
                setPreferenceScreen(subScreen);
                populateTaskbarScreen(subScreen);
                if (getActivity() != null) {
                    getActivity().setTitle(R.string.taskbar_customization_title);
                }
                return;
            }

            setPreferencesFromResource(R.xml.launcher_preferences, rootKey);

            androidx.preference.SwitchPreference navHandleCirclePref =
                    findPreference("pref_nav_handle_circle_search");
            if (navHandleCirclePref != null) {
                final String searchKey = "search_all_entrypoints_enabled";
                boolean enabled = android.provider.Settings.Secure.getInt(
                        requireContext().getContentResolver(),
                        searchKey, 1) == 1;
                navHandleCirclePref.setChecked(enabled);
                navHandleCirclePref.setSummary(enabled ? "Rodea para buscar" : "Ninguno");
                navHandleCirclePref.setOnPreferenceChangeListener((pref, newValue) -> {
                    boolean val = Boolean.TRUE.equals(newValue);
                    android.provider.Settings.Secure.putInt(
                            requireContext().getContentResolver(),
                            searchKey, val ? 1 : 0);
                    pref.setSummary(val ? "Rodea para buscar" : "Ninguno");
                    return true;
                });
            }

            PreferenceScreen screen = getPreferenceScreen();
            String[] customSubScreens = new String[] {
                "pref_blur_apps_screen",
                "pref_hidden_apps_screen",
                "pref_app_lock_screen",
                "pref_icon_pack_screen",
                "pref_taskbar_screen"
            };
            for (String subKey : customSubScreens) {
                Preference subPref = screen.findPreference(subKey);
                if (subPref != null) {
                    subPref.setOnPreferenceClickListener(p -> {
                        if (getActivity() != null) {
                            Bundle subArgs = new Bundle();
                            subArgs.putString(ARG_PREFERENCE_ROOT, subKey);
                            startActivity(new Intent(getActivity(), SettingsActivity.class)
                                    .putExtra(EXTRA_FRAGMENT_ARGS, subArgs)
                                    .putExtra(EXTRA_FRAGMENT_ROOT_KEY, subKey));
                        }
                        return true;
                    });
                }
            }
            initPreferenceGroup(screen);

            // If the target preference is not in the current preference screen, find the parent
            // preference screen that contains the target preference and set it as the preference
            // screen.
            if (mHighLightKey != null
                    && !isKeyInPreferenceGroup(mHighLightKey, screen)) {
                final PreferenceScreen parentPreferenceScreen =
                        findParentPreference(screen, mHighLightKey);
                if (parentPreferenceScreen != null && getActivity() != null) {
                    if (!TextUtils.isEmpty(parentPreferenceScreen.getTitle())) {
                        getActivity().setTitle(parentPreferenceScreen.getTitle());
                    }
                    setPreferenceScreen(parentPreferenceScreen);
                    return;
                }
            }

            if (getActivity() != null && !TextUtils.isEmpty(getPreferenceScreen().getTitle())) {
                getActivity().setTitle(getPreferenceScreen().getTitle());
            }
        }

        @Override
        public void onDisplayPreferenceDialog(Preference preference) {
            if (preference instanceof androidx.preference.ListPreference) {
                androidx.preference.ListPreference listPref =
                        (androidx.preference.ListPreference) preference;
                CharSequence[] entries = listPref.getEntries();
                CharSequence[] entryValues = listPref.getEntryValues();
                if (entries != null && entryValues != null && getContext() != null) {
                    int checkedIndex = listPref.findIndexOfValue(listPref.getValue());
                    new android.app.AlertDialog.Builder(getContext())
                            .setTitle(listPref.getDialogTitle() != null
                                    ? listPref.getDialogTitle() : listPref.getTitle())
                            .setSingleChoiceItems(entries, checkedIndex, (dialog, which) -> {
                                if (which >= 0 && which < entryValues.length) {
                                    String value = entryValues[which].toString();
                                    if (listPref.callChangeListener(value)) {
                                        listPref.setValue(value);
                                    }
                                }
                                dialog.dismiss();
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return;
                }
            }
            super.onDisplayPreferenceDialog(preference);
        }

        private void populateBlurAppsScreen(PreferenceScreen screen) {
            android.content.Context context = getContext();
            if (context == null || screen == null) return;
            screen.removeAll();

            // Settings Category (Slider, Switch, Custom Text)
            androidx.preference.PreferenceCategory settingsCategory =
                    new androidx.preference.PreferenceCategory(context);
            settingsCategory.setTitle(R.string.recents_blur_settings_category_title);
            screen.addPreference(settingsCategory);

            androidx.preference.SeekBarPreference blurSeekBar =
                    new androidx.preference.SeekBarPreference(context);
            blurSeekBar.setKey(LauncherPrefs.KEY_RECENTS_BLUR_INTENSITY);
            blurSeekBar.setTitle(R.string.recents_blur_intensity_title);
            boolean hasCustomBg = com.android.launcher3.Utilities.getPrivacyBackgroundPath(context) != null;
            blurSeekBar.setMin(hasCustomBg ? 0 : 10);
            blurSeekBar.setMax(100);
            blurSeekBar.setSeekBarIncrement(5);
            int currentBlur = com.android.launcher3.Utilities.getRecentsBlurIntensity(context);
            if (!hasCustomBg && currentBlur < 10) {
                currentBlur = 10;
                com.android.launcher3.Utilities.setRecentsBlurIntensity(context, 10);
            }
            blurSeekBar.setValue(currentBlur);
            blurSeekBar.setShowSeekBarValue(true);
            blurSeekBar.setPersistent(false);
            blurSeekBar.setOnPreferenceChangeListener((preference, newValue) -> {
                int val = (Integer) newValue;
                boolean hasBg = com.android.launcher3.Utilities.getPrivacyBackgroundPath(context) != null;
                if (!hasBg && val < 10) {
                    val = 10;
                    blurSeekBar.setValue(10);
                }
                com.android.launcher3.Utilities.setRecentsBlurIntensity(context, val);
                return true;
            });
            settingsCategory.addPreference(blurSeekBar);

            androidx.preference.SwitchPreference showIconPref =
                    new androidx.preference.SwitchPreference(context);
            showIconPref.setKey(LauncherPrefs.KEY_BLURRED_APP_SHOW_PRIVACY_ICON);
            showIconPref.setTitle(R.string.recents_blur_show_privacy_icon_title);
            showIconPref.setSummary(R.string.recents_blur_show_privacy_icon_summary);
            showIconPref.setChecked(com.android.launcher3.Utilities.shouldShowBlurredAppPrivacyIcon(context));
            showIconPref.setPersistent(false);
            settingsCategory.addPreference(showIconPref);

            androidx.preference.Preference textPref =
                    new androidx.preference.Preference(context);
            textPref.setKey(LauncherPrefs.KEY_BLURRED_APP_PRIVACY_TEXT);
            textPref.setTitle(R.string.recents_blur_custom_text_title);
            textPref.setSummary(com.android.launcher3.Utilities.getBlurredAppPrivacyText(context));
            textPref.setEnabled(showIconPref.isChecked());
            textPref.setOnPreferenceClickListener(pref -> {
                final android.widget.EditText editText = new android.widget.EditText(context);
                String currentText = com.android.launcher3.Utilities.getBlurredAppPrivacyText(context);
                editText.setText(currentText);
                editText.setSelection(editText.getText().length());
                editText.setSingleLine(true);

                int paddingPx = (int) (20 * context.getResources().getDisplayMetrics().density);
                android.widget.FrameLayout container = new android.widget.FrameLayout(context);
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = paddingPx;
                lp.rightMargin = paddingPx;
                lp.topMargin = paddingPx / 2;
                lp.bottomMargin = paddingPx / 2;
                editText.setLayoutParams(lp);
                container.addView(editText);

                new android.app.AlertDialog.Builder(context)
                        .setTitle(R.string.recents_blur_dialog_title)
                        .setView(container)
                        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                            String newText = editText.getText().toString().trim();
                            if (newText.isEmpty()) {
                                newText = context.getString(R.string.privacy_active_default_text);
                            }
                            com.android.launcher3.Utilities.setBlurredAppPrivacyText(context, newText);
                            textPref.setSummary(newText);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .setNeutralButton(R.string.reset_to_default, (dialog, which) -> {
                            String defaultText = context.getString(R.string.privacy_active_default_text);
                            com.android.launcher3.Utilities.setBlurredAppPrivacyText(context, defaultText);
                            textPref.setSummary(defaultText);
                        })
                        .show();
                return true;
            });
            settingsCategory.addPreference(textPref);

            // Custom Privacy Screen Background preference
            androidx.preference.Preference bgPref = new androidx.preference.Preference(context);
            bgPref.setKey("pref_privacy_custom_bg");
            bgPref.setTitle(R.string.privacy_custom_bg_title);
            String currentBg = com.android.launcher3.Utilities.getPrivacyBackgroundPath(context);
            bgPref.setSummary(currentBg != null ? context.getString(R.string.privacy_custom_bg_custom_summary)
                    : context.getString(R.string.privacy_custom_bg_default_summary));
            bgPref.setOnPreferenceClickListener(pref -> {
                String bg = com.android.launcher3.Utilities.getPrivacyBackgroundPath(context);
                if (bg != null) {
                    new android.app.AlertDialog.Builder(context)
                            .setTitle(R.string.privacy_custom_bg_title)
                            .setItems(new CharSequence[] {
                                    context.getString(R.string.privacy_select_bg_button),
                                    context.getString(R.string.reset_to_default)
                            }, (dialog, which) -> {
                                if (which == 0) {
                                    launchPrivacyBgPicker();
                                } else {
                                    com.android.launcher3.Utilities.setPrivacyBackgroundPath(context, null);
                                    bgPref.setSummary(R.string.privacy_custom_bg_default_summary);
                                    blurSeekBar.setMin(10);
                                    if (blurSeekBar.getValue() < 10) {
                                        blurSeekBar.setValue(10);
                                        com.android.launcher3.Utilities.setRecentsBlurIntensity(context, 10);
                                    }
                                    android.widget.Toast.makeText(context,
                                            R.string.privacy_bg_reset,
                                            android.widget.Toast.LENGTH_SHORT).show();
                                }
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                } else {
                    launchPrivacyBgPicker();
                }
                return true;
            });
            settingsCategory.addPreference(bgPref);

            showIconPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean checked = (Boolean) newValue;
                com.android.launcher3.Utilities.setShowBlurredAppPrivacyIcon(context, checked);
                textPref.setEnabled(checked);
                return true;
            });

            // Apps Category
            androidx.preference.PreferenceCategory appsCategory =
                    new androidx.preference.PreferenceCategory(context);
            appsCategory.setTitle(R.string.recents_blur_apps_category_title);
            screen.addPreference(appsCategory);

            android.content.pm.PackageManager pm = context.getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            apps.sort(new android.content.pm.ResolveInfo.DisplayNameComparator(pm));
            java.util.Set<String> blurredPackages = com.android.launcher3.Utilities.getBlurredAppPackages(context);
            java.util.Set<String> added = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo app : apps) {
                if (app.activityInfo == null || app.activityInfo.packageName == null) continue;
                String pkg = app.activityInfo.packageName;
                if (pkg.equals(context.getPackageName()) || added.contains(pkg)) {
                    continue;
                }
                added.add(pkg);
                androidx.preference.SwitchPreference switchPref = new androidx.preference.SwitchPreference(context);
                switchPref.setKey("blur_app_" + pkg);
                switchPref.setTitle(app.loadLabel(pm));
                switchPref.setSummary(pkg);
                try {
                    switchPref.setIcon(app.loadIcon(pm));
                } catch (Exception ignored) {}
                switchPref.setPersistent(false);
                switchPref.setChecked(blurredPackages.contains(pkg));
                switchPref.setOnPreferenceChangeListener((p, newValue) -> {
                    boolean checked = (Boolean) newValue;
                    com.android.launcher3.Utilities.setPackageBlurredInRecents(context, pkg, checked);
                    return true;
                });
                appsCategory.addPreference(switchPref);
            }
        }

        private void populateHiddenAppsScreen(PreferenceScreen screen) {
            android.content.Context context = getContext();
            if (context == null || screen == null) return;
            screen.removeAll();
            android.content.pm.PackageManager pm = context.getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            apps.sort(new android.content.pm.ResolveInfo.DisplayNameComparator(pm));
            java.util.Set<String> hiddenPackages = com.android.launcher3.Utilities.getHiddenAppPackages(context);
            java.util.Set<String> added = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo app : apps) {
                if (app.activityInfo == null || app.activityInfo.packageName == null) continue;
                String pkg = app.activityInfo.packageName;
                if (pkg.equals(context.getPackageName()) || added.contains(pkg)) {
                    continue;
                }
                added.add(pkg);
                androidx.preference.SwitchPreference switchPref = new androidx.preference.SwitchPreference(context);
                switchPref.setKey("hide_app_" + pkg);
                switchPref.setTitle(app.loadLabel(pm));
                switchPref.setSummary(pkg);
                try {
                    switchPref.setIcon(app.loadIcon(pm));
                } catch (Exception ignored) {}
                switchPref.setPersistent(false);
                switchPref.setChecked(hiddenPackages.contains(pkg));
                switchPref.setOnPreferenceChangeListener((p, newValue) -> {
                    boolean checked = (Boolean) newValue;
                    com.android.launcher3.Utilities.setAppHidden(context, pkg, checked);
                    try {
                        com.android.launcher3.LauncherAppState.getInstance(context).getModel().forceReload("hidden_apps");
                    } catch (Exception ignored) {}
                    return true;
                });
                screen.addPreference(switchPref);
            }
        }

        private static final int REQUEST_CODE_APP_LOCK_BG = 2001;
        private static final int REQUEST_CODE_PRIVACY_BG = 2002;

        private void launchAppLockBgPicker() {
            Intent intent = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
            intent.setType("image/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivityForResult(intent, REQUEST_CODE_APP_LOCK_BG);
            } catch (Exception e) {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.setType("image/*");
                fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivityForResult(fallback, REQUEST_CODE_APP_LOCK_BG);
                } catch (Exception ignored) {}
            }
        }

        private void launchPrivacyBgPicker() {
            Intent intent = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
            intent.setType("image/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivityForResult(intent, REQUEST_CODE_PRIVACY_BG);
            } catch (Exception e) {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.setType("image/*");
                fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivityForResult(fallback, REQUEST_CODE_PRIVACY_BG);
                } catch (Exception ignored) {}
            }
        }

        @Override
        public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            if ((requestCode == REQUEST_CODE_APP_LOCK_BG || requestCode == REQUEST_CODE_PRIVACY_BG)
                    && resultCode == Activity.RESULT_OK && data != null) {
                Uri uri = data.getData();
                if (uri == null && data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    uri = data.getClipData().getItemAt(0).getUri();
                }
                if (uri != null) {
                    final Context context = getContext();
                    if (context == null) return;
                    try {
                        context.getContentResolver().takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {}
                    byte[] bytes = null;
                    try (java.io.InputStream is = context.getContentResolver().openInputStream(uri)) {
                        if (is != null) {
                            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                            byte[] dataBuffer = new byte[16384];
                            int nRead;
                            while ((nRead = is.read(dataBuffer, 0, dataBuffer.length)) != -1) {
                                buffer.write(dataBuffer, 0, nRead);
                            }
                            buffer.flush();
                            bytes = buffer.toByteArray();
                        }
                    } catch (Exception e) {
                        android.util.Log.e("LauncherSettings", "Error reading image URI", e);
                    }
                    if (bytes != null && bytes.length > 0) {
                        final byte[] imgBytes = bytes;
                        final boolean isPrivacyBg = (requestCode == REQUEST_CODE_PRIVACY_BG);
                        new Thread(() -> {
                            try {
                                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(
                                        imgBytes, 0, imgBytes.length);
                                if (bitmap != null) {
                                    String fileName = isPrivacyBg ? "privacy_bg.jpg" : "app_lock_bg.jpg";
                                    java.io.File targetFile = new java.io.File(context.getFilesDir(), fileName);
                                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(targetFile)) {
                                        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos);
                                        fos.flush();
                                    }
                                    targetFile.setReadable(true, false);
                                    String savedPath = targetFile.getAbsolutePath();
                                    if (isPrivacyBg) {
                                        com.android.launcher3.Utilities.setPrivacyBackgroundPath(context, savedPath);
                                    } else {
                                        com.android.launcher3.Utilities.setAppLockBackgroundPath(context, savedPath);
                                    }
                                    if (getActivity() != null) {
                                        getActivity().runOnUiThread(() -> {
                                            if (isPrivacyBg) {
                                                Preference p = findPreference("pref_privacy_custom_bg");
                                                if (p != null) {
                                                    p.setSummary(R.string.privacy_custom_bg_custom_summary);
                                                }
                                                androidx.preference.SeekBarPreference blurSeekBar =
                                                        findPreference(LauncherPrefs.KEY_RECENTS_BLUR_INTENSITY);
                                                if (blurSeekBar != null) {
                                                    blurSeekBar.setMin(0);
                                                }
                                                android.widget.Toast.makeText(context,
                                                        R.string.privacy_bg_saved,
                                                        android.widget.Toast.LENGTH_SHORT).show();
                                            } else {
                                                Preference p = findPreference("pref_app_lock_custom_bg");
                                                if (p != null) {
                                                    p.setSummary(R.string.app_lock_custom_bg_custom_summary);
                                                }
                                                android.widget.Toast.makeText(context,
                                                        R.string.app_lock_bg_saved,
                                                        android.widget.Toast.LENGTH_SHORT).show();
                                            }
                                        });
                                    }
                                }
                            } catch (Exception e) {
                                android.util.Log.e("LauncherSettings", "Error saving bg image", e);
                            }
                        }).start();
                    }
                }
            }
        }

        private void populateAppLockScreen(PreferenceScreen screen) {
            android.content.Context context = getContext();
            if (context == null || screen == null) return;
            screen.removeAll();

            // Re-lock timeout selector at the top
            androidx.preference.ListPreference timeoutPref = new androidx.preference.ListPreference(context);
            timeoutPref.setKey("pref_app_lock_timeout");
            timeoutPref.setTitle("Bloquear aplicación");
            timeoutPref.setDialogTitle("Bloquear aplicación");
            timeoutPref.setEntries(new CharSequence[] {
                    "Inmediatamente al salir",
                    "1 minuto después de salir",
                    "5 minutos después de salir",
                    "10 minutos después de salir",
                    "Hasta bloquear pantalla o cerrar app"
            });
            timeoutPref.setEntryValues(new CharSequence[] {
                    "0",
                    "60000",
                    "300000",
                    "600000",
                    "-1"
            });
            String currentVal = String.valueOf(com.android.launcher3.Utilities.getAppLockTimeout(context));
            timeoutPref.setValue(currentVal);
            timeoutPref.setSummary("%s");
            timeoutPref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.LauncherPrefs.get(context).put(
                        com.android.launcher3.LauncherPrefs.APP_LOCK_TIMEOUT, (String) newVal);
                return true;
            });
            screen.addPreference(timeoutPref);

            // Customization category
            androidx.preference.PreferenceCategory customCategory =
                    new androidx.preference.PreferenceCategory(context);
            customCategory.setTitle(R.string.app_lock_customization_category_title);
            screen.addPreference(customCategory);

            // Custom lock screen text preference
            androidx.preference.Preference textPref = new androidx.preference.Preference(context);
            textPref.setKey("pref_app_lock_custom_text");
            textPref.setTitle(R.string.app_lock_custom_text_title);
            String currentText = com.android.launcher3.Utilities.getAppLockCustomText(context);
            textPref.setSummary(currentText != null ? currentText
                    : context.getString(R.string.app_lock_custom_text_default_summary));
            textPref.setOnPreferenceClickListener(pref -> {
                final android.widget.EditText editText = new android.widget.EditText(context);
                String current = com.android.launcher3.Utilities.getAppLockCustomText(context);
                if (current != null) {
                    editText.setText(current);
                    editText.setSelection(editText.getText().length());
                }
                editText.setHint(R.string.app_lock_custom_text_hint);
                editText.setSingleLine(true);

                int paddingPx = (int) (20 * context.getResources().getDisplayMetrics().density);
                android.widget.FrameLayout container = new android.widget.FrameLayout(context);
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = paddingPx;
                lp.rightMargin = paddingPx;
                lp.topMargin = paddingPx / 2;
                lp.bottomMargin = paddingPx / 2;
                editText.setLayoutParams(lp);
                container.addView(editText);

                new android.app.AlertDialog.Builder(context)
                        .setTitle(R.string.app_lock_custom_text_dialog_title)
                        .setView(container)
                        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                            String newText = editText.getText().toString().trim();
                            com.android.launcher3.Utilities.setAppLockCustomText(context, newText);
                            textPref.setSummary(!newText.isEmpty() ? newText
                                    : context.getString(R.string.app_lock_custom_text_default_summary));
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .setNeutralButton(R.string.reset_to_default, (dialog, which) -> {
                            com.android.launcher3.Utilities.setAppLockCustomText(context, null);
                            textPref.setSummary(R.string.app_lock_custom_text_default_summary);
                        })
                        .show();
                return true;
            });
            customCategory.addPreference(textPref);

            // Custom lock screen background preference
            androidx.preference.Preference bgPref = new androidx.preference.Preference(context);
            bgPref.setKey("pref_app_lock_custom_bg");
            bgPref.setTitle(R.string.app_lock_custom_bg_title);
            String currentBg = com.android.launcher3.Utilities.getAppLockBackgroundPath(context);
            bgPref.setSummary(currentBg != null ? context.getString(R.string.app_lock_custom_bg_custom_summary)
                    : context.getString(R.string.app_lock_custom_bg_default_summary));
            bgPref.setOnPreferenceClickListener(pref -> {
                String bg = com.android.launcher3.Utilities.getAppLockBackgroundPath(context);
                if (bg != null) {
                    new android.app.AlertDialog.Builder(context)
                            .setTitle(R.string.app_lock_custom_bg_title)
                            .setItems(new CharSequence[] {
                                    context.getString(R.string.app_lock_select_bg_button),
                                    context.getString(R.string.reset_to_default)
                            }, (dialog, which) -> {
                                if (which == 0) {
                                    launchAppLockBgPicker();
                                } else {
                                    com.android.launcher3.Utilities.setAppLockBackgroundPath(context, null);
                                    bgPref.setSummary(R.string.app_lock_custom_bg_default_summary);
                                    android.widget.Toast.makeText(context,
                                            R.string.app_lock_bg_reset,
                                            android.widget.Toast.LENGTH_SHORT).show();
                                }
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                } else {
                    launchAppLockBgPicker();
                }
                return true;
            });
            customCategory.addPreference(bgPref);

            // Blur custom lock screen background seekbar preference
            androidx.preference.SeekBarPreference blurSeekBar =
                    new androidx.preference.SeekBarPreference(context);
            blurSeekBar.setKey("pref_app_lock_bg_blur_intensity");
            blurSeekBar.setTitle(R.string.app_lock_bg_blur_title);
            blurSeekBar.setSummary(R.string.app_lock_bg_blur_summary);
            blurSeekBar.setMin(0);
            blurSeekBar.setMax(100);
            blurSeekBar.setSeekBarIncrement(5);
            blurSeekBar.setValue(com.android.launcher3.Utilities.getAppLockBackgroundBlurRadius(context));
            blurSeekBar.setShowSeekBarValue(true);
            blurSeekBar.setPersistent(false);
            blurSeekBar.setOnPreferenceChangeListener((preference, newValue) -> {
                int val = (Integer) newValue;
                com.android.launcher3.Utilities.setAppLockBackgroundBlurRadius(context, val);
                return true;
            });
            customCategory.addPreference(blurSeekBar);

            androidx.preference.PreferenceCategory category = new androidx.preference.PreferenceCategory(context);
            category.setTitle("Aplicaciones protegidas");
            screen.addPreference(category);

            android.content.pm.PackageManager pm = context.getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            apps.sort(new android.content.pm.ResolveInfo.DisplayNameComparator(pm));
            java.util.Set<String> lockedPackages = com.android.launcher3.Utilities.getAppLockPackages(context);
            java.util.Set<String> added = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo app : apps) {
                if (app.activityInfo == null || app.activityInfo.packageName == null) continue;
                String pkg = app.activityInfo.packageName;
                if (pkg.equals(context.getPackageName()) || added.contains(pkg)) {
                    continue;
                }
                added.add(pkg);
                androidx.preference.SwitchPreference switchPref = new androidx.preference.SwitchPreference(context);
                switchPref.setKey("lock_app_" + pkg);
                switchPref.setTitle(app.loadLabel(pm));
                switchPref.setSummary(pkg);
                try {
                    switchPref.setIcon(app.loadIcon(pm));
                } catch (Exception ignored) {}
                switchPref.setPersistent(false);
                switchPref.setChecked(lockedPackages.contains(pkg));
                switchPref.setOnPreferenceChangeListener((p, newValue) -> {
                    boolean checked = (Boolean) newValue;
                    com.android.launcher3.Utilities.setAppLocked(context, pkg, checked);
                    return true;
                });
                screen.addPreference(switchPref);
            }
        }

        private void populateIconPackScreen(PreferenceScreen screen) {
            android.content.Context context = getContext();
            if (context == null || screen == null) return;
            screen.removeAll();
            android.content.pm.PackageManager pm = context.getPackageManager();

            String currentPack = com.android.launcher3.Utilities.getCustomIconPack(context);

            androidx.preference.Preference defaultPref = new androidx.preference.Preference(context);
            defaultPref.setKey("icon_pack_default");
            defaultPref.setTitle(R.string.icon_pack_default);
            defaultPref.setSummary(TextUtils.isEmpty(currentPack) ? R.string.icon_pack_selected : R.string.icon_pack_default_summary);
            defaultPref.setOnPreferenceClickListener(p -> {
                com.android.launcher3.Utilities.setCustomIconPack(context, "");
                try {
                    com.android.launcher3.LauncherAppState appState = com.android.launcher3.LauncherAppState.getInstance(context);
                    appState.getIconProvider().updateSystemState();
                    com.android.launcher3.icons.LauncherIcons.clearPool(context);
                    com.android.launcher3.util.Executors.MODEL_EXECUTOR.execute(() -> {
                        try {
                            appState.getIconCache().clearDbAndMemoryCache();
                        } catch (Throwable ignored) {}
                        com.android.launcher3.util.Executors.MAIN_EXECUTOR.execute(() -> {
                            try {
                                appState.getModel().forceReload("icon_pack");
                            } catch (Throwable ignored) {}
                        });
                    });
                } catch (Throwable ignored) {}
                populateIconPackScreen(screen);
                return true;
            });
            screen.addPreference(defaultPref);

            java.util.Set<String> iconPackIntents = new java.util.HashSet<>(java.util.Arrays.asList(
                    "org.adw.launcher.THEMES",
                    "com.novalauncher.THEME",
                    "com.teslacoilsw.launcher.THEME",
                    "com.gau.go.launcherex.theme",
                    "com.anddoes.launcher.THEME",
                    "com.fede.launcher.THEME_ICONPACK",
                    "com.dlto.atom.launcher.THEME"
            ));
            java.util.Map<String, android.content.pm.ResolveInfo> packMap = new java.util.HashMap<>();
            for (String action : iconPackIntents) {
                Intent intent = new Intent(action);
                for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(intent, 0)) {
                    if (ri.activityInfo != null && !TextUtils.isEmpty(ri.activityInfo.packageName)) {
                        packMap.put(ri.activityInfo.packageName, ri);
                    }
                }
            }

            for (android.content.pm.ResolveInfo ri : packMap.values()) {
                String pkg = ri.activityInfo.packageName;
                androidx.preference.Preference packPref = new androidx.preference.Preference(context);
                packPref.setKey("icon_pack_" + pkg);
                packPref.setTitle(ri.loadLabel(pm));
                packPref.setSummary(pkg.equals(currentPack) ? context.getString(R.string.icon_pack_selected) : pkg);
                try {
                    packPref.setIcon(ri.loadIcon(pm));
                } catch (Exception ignored) {}
                packPref.setOnPreferenceClickListener(p -> {
                    com.android.launcher3.Utilities.setCustomIconPack(context, pkg);
                    try {
                        com.android.launcher3.LauncherAppState appState = com.android.launcher3.LauncherAppState.getInstance(context);
                        appState.getIconProvider().updateSystemState();
                        com.android.launcher3.icons.LauncherIcons.clearPool(context);
                        com.android.launcher3.util.Executors.MODEL_EXECUTOR.execute(() -> {
                            try {
                                appState.getIconCache().clearDbAndMemoryCache();
                            } catch (Throwable ignored) {}
                            com.android.launcher3.util.Executors.MAIN_EXECUTOR.execute(() -> {
                                try {
                                    appState.getModel().forceReload("icon_pack");
                                } catch (Throwable ignored) {}
                            });
                        });
                    } catch (Throwable ignored) {}
                    populateIconPackScreen(screen);
                    return true;
                });
                screen.addPreference(packPref);
            }
        }

        private void populateTaskbarScreen(PreferenceScreen screen) {
            android.content.Context context = getContext();
            if (context == null || screen == null) return;
            screen.removeAll();

            // 1. Taskbar mode selector
            androidx.preference.ListPreference modePref = new androidx.preference.ListPreference(context);
            modePref.setKey(com.android.launcher3.Utilities.KEY_TASKBAR_APPS_MODE);
            modePref.setTitle(R.string.taskbar_mode_title);
            modePref.setDialogTitle(R.string.taskbar_mode_title);
            modePref.setEntries(new CharSequence[] {
                    getString(R.string.taskbar_mode_predicted),
                    getString(R.string.taskbar_mode_dock),
                    getString(R.string.taskbar_mode_custom),
                    getString(R.string.taskbar_mode_hybrid)
            });
            modePref.setEntryValues(new CharSequence[] {
                    "predicted",
                    "dock",
                    "custom",
                    "hybrid"
            });
            String currentMode = com.android.launcher3.Utilities.getTaskbarAppsMode(context);
            modePref.setValue(currentMode);
            modePref.setSummary("%s");
            modePref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.Utilities.setTaskbarAppsMode(context, (String) newVal);
                populateTaskbarScreen(screen);
                return true;
            });
            screen.addPreference(modePref);

            // 2. Phone taskbar buttons & apps position selector
            androidx.preference.ListPreference posPref = new androidx.preference.ListPreference(context);
            posPref.setKey(com.android.launcher3.Utilities.KEY_TASKBAR_BUTTONS_POSITION);
            posPref.setTitle(R.string.taskbar_position_title);
            posPref.setDialogTitle(R.string.taskbar_position_title);
            posPref.setEntries(new CharSequence[] {
                    getString(R.string.taskbar_position_default),
                    getString(R.string.taskbar_position_inverted)
            });
            posPref.setEntryValues(new CharSequence[] {
                    com.android.launcher3.Utilities.TASKBAR_POSITION_DEFAULT,
                    com.android.launcher3.Utilities.TASKBAR_POSITION_INVERTED
            });
            posPref.setValue(com.android.launcher3.Utilities.getTaskbarButtonsPosition(context));
            posPref.setSummary("%s");
            posPref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.Utilities.setTaskbarButtonsPosition(context, (String) newVal);
                populateTaskbarScreen(screen);
                return true;
            });
            screen.addPreference(posPref);

            // 3. Taskbar number of app icons selector (0 to 3)
            androidx.preference.ListPreference numIconsPref = new androidx.preference.ListPreference(context);
            numIconsPref.setKey(com.android.launcher3.Utilities.KEY_TASKBAR_NUM_ICONS);
            numIconsPref.setTitle(R.string.taskbar_num_icons_title);
            numIconsPref.setDialogTitle(R.string.taskbar_num_icons_title);
            numIconsPref.setEntries(new CharSequence[] {
                    getString(R.string.taskbar_num_icons_0),
                    getString(R.string.taskbar_num_icons_1),
                    getString(R.string.taskbar_num_icons_2),
                    getString(R.string.taskbar_num_icons_3)
            });
            numIconsPref.setEntryValues(new CharSequence[] {
                    "0",
                    "1",
                    "2",
                    "3"
            });
            int currentNumIcons = com.android.launcher3.Utilities.getTaskbarNumIcons(context);
            numIconsPref.setValue(String.valueOf(currentNumIcons));
            numIconsPref.setSummary("%s");
            numIconsPref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.Utilities.setTaskbarNumIcons(context, Integer.parseInt((String) newVal));
                populateTaskbarScreen(screen);
                return true;
            });
            screen.addPreference(numIconsPref);

            // 4. Taskbar number of app icons selector - Landscape (0 to 7)
            androidx.preference.ListPreference numIconsLandPref = new androidx.preference.ListPreference(context);
            numIconsLandPref.setKey(com.android.launcher3.Utilities.KEY_TASKBAR_NUM_ICONS_LANDSCAPE);
            numIconsLandPref.setTitle(R.string.taskbar_num_icons_landscape_title);
            numIconsLandPref.setDialogTitle(R.string.taskbar_num_icons_landscape_title);
            numIconsLandPref.setEntries(new CharSequence[] {
                    getString(R.string.taskbar_num_icons_0),
                    getString(R.string.taskbar_num_icons_1),
                    getString(R.string.taskbar_num_icons_2),
                    getString(R.string.taskbar_num_icons_3),
                    getString(R.string.taskbar_num_icons_4),
                    getString(R.string.taskbar_num_icons_5),
                    getString(R.string.taskbar_num_icons_6),
                    getString(R.string.taskbar_num_icons_7)
            });
            numIconsLandPref.setEntryValues(new CharSequence[] {
                    "0",
                    "1",
                    "2",
                    "3",
                    "4",
                    "5",
                    "6",
                    "7"
            });
            int currentNumIconsLand = com.android.launcher3.Utilities.getTaskbarNumIconsLandscape(context);
            numIconsLandPref.setValue(String.valueOf(currentNumIconsLand));
            numIconsLandPref.setSummary("%s");
            numIconsLandPref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.Utilities.setTaskbarNumIconsLandscape(context, Integer.parseInt((String) newVal));
                populateTaskbarScreen(screen);
                return true;
            });
            screen.addPreference(numIconsLandPref);

            // 5. Taskbar all apps drawer opacity slider (0 to 100)
            androidx.preference.SeekBarPreference taskbarOpacityPref =
                    new androidx.preference.SeekBarPreference(context);
            taskbarOpacityPref.setKey(com.android.launcher3.LauncherPrefs.KEY_TASKBAR_ALLAPPS_OPACITY);
            taskbarOpacityPref.setTitle(R.string.taskbar_allapps_opacity_title);
            taskbarOpacityPref.setSummary(R.string.taskbar_allapps_opacity_summary);
            taskbarOpacityPref.setMin(0);
            taskbarOpacityPref.setMax(100);
            taskbarOpacityPref.setValue(com.android.launcher3.Utilities.getTaskbarAllAppsOpacity(context));
            taskbarOpacityPref.setShowSeekBarValue(true);
            taskbarOpacityPref.setUpdatesContinuously(true);
            taskbarOpacityPref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.LauncherPrefs.get(context).put(
                        com.android.launcher3.LauncherPrefs.TASKBAR_ALLAPPS_OPACITY,
                        (Integer) newVal);
                return true;
            });
            screen.addPreference(taskbarOpacityPref);

            // 6. Taskbar background opacity slider (0 to 100)
            androidx.preference.SeekBarPreference taskbarBgOpacityPref =
                    new androidx.preference.SeekBarPreference(context);
            taskbarBgOpacityPref.setKey(com.android.launcher3.LauncherPrefs.KEY_TASKBAR_BG_OPACITY);
            taskbarBgOpacityPref.setTitle(R.string.taskbar_bg_opacity_title);
            taskbarBgOpacityPref.setSummary(R.string.taskbar_bg_opacity_summary);
            taskbarBgOpacityPref.setMin(0);
            taskbarBgOpacityPref.setMax(100);
            taskbarBgOpacityPref.setValue(com.android.launcher3.LauncherPrefs.get(context).get(
                    com.android.launcher3.LauncherPrefs.TASKBAR_BG_OPACITY));
            taskbarBgOpacityPref.setShowSeekBarValue(true);
            taskbarBgOpacityPref.setUpdatesContinuously(true);
            taskbarBgOpacityPref.setOnPreferenceChangeListener((p, newVal) -> {
                com.android.launcher3.LauncherPrefs.get(context).put(
                        com.android.launcher3.LauncherPrefs.TASKBAR_BG_OPACITY,
                        (Integer) newVal);
                return true;
            });
            screen.addPreference(taskbarBgOpacityPref);

            // 2. Custom pinned apps category (only for custom and hybrid modes)
            if ("custom".equals(currentMode) || "hybrid".equals(currentMode)) {
                androidx.preference.PreferenceCategory cat = new androidx.preference.PreferenceCategory(context);
                cat.setTitle(R.string.taskbar_pinned_category);
                cat.setSummary(R.string.taskbar_pinned_summary);
                screen.addPreference(cat);

                android.content.pm.PackageManager pm = context.getPackageManager();
                Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
                apps.sort(new android.content.pm.ResolveInfo.DisplayNameComparator(pm));

                java.util.Set<String> customApps = com.android.launcher3.Utilities.getTaskbarCustomApps(context);
                for (android.content.pm.ResolveInfo ri : apps) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (context.getPackageName().equals(pkg)) continue;

                    androidx.preference.SwitchPreference switchPref =
                            new androidx.preference.SwitchPreference(context);
                    switchPref.setTitle(ri.loadLabel(pm));
                    switchPref.setSummary(pkg);
                    switchPref.setIcon(ri.loadIcon(pm));
                    switchPref.setChecked(customApps.contains(pkg) || customApps.contains(ri.activityInfo.name));
                    switchPref.setOnPreferenceChangeListener((p, newVal) -> {
                        boolean checked = (Boolean) newVal;
                        java.util.Set<String> updated = com.android.launcher3.Utilities.getTaskbarCustomApps(context);
                        if (checked) {
                            updated.add(pkg);
                        } else {
                            updated.remove(pkg);
                            updated.remove(ri.activityInfo.name);
                        }
                        com.android.launcher3.Utilities.setTaskbarCustomApps(context, updated);
                        return true;
                    });
                    cat.addPreference(switchPref);
                }
            }
        }

        private boolean isKeyInPreferenceGroup(String targetKey, PreferenceGroup parent) {
            for (int i = 0; i < parent.getPreferenceCount(); i++) {
                Preference pref = parent.getPreference(i);
                if (pref.getKey() != null && pref.getKey().equals(targetKey)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Finds the parent preference screen for the given target key.
         *
         * @param parent    the parent preference screen
         * @param targetKey the key of the preference to find
         * @return the parent preference screen that contains the target preference
         */
        @Nullable
        private PreferenceScreen findParentPreference(PreferenceScreen parent, String targetKey) {
            for (int i = 0; i < parent.getPreferenceCount(); i++) {
                Preference pref = parent.getPreference(i);
                if (pref instanceof PreferenceScreen) {
                    PreferenceScreen foundKey = findParentPreference((PreferenceScreen) pref,
                            targetKey);
                    if (foundKey != null) {
                        return foundKey;
                    }
                } else if (pref.getKey() != null && pref.getKey().equals(targetKey)) {
                    return parent;
                }
            }
            return null;
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            View listView = getListView();
            final int bottomPadding = listView.getPaddingBottom();
            listView.setOnApplyWindowInsetsListener((v, insets) -> {
                v.setPadding(
                        v.getPaddingLeft(),
                        v.getPaddingTop(),
                        v.getPaddingRight(),
                        bottomPadding + insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            });

            // Overriding Text Direction in the Androidx preference library to support RTL
            view.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        }



        @Override
        public void onSaveInstanceState(Bundle outState) {
            super.onSaveInstanceState(outState);
            outState.putBoolean(SAVE_HIGHLIGHTED_KEY, mPreferenceHighlighted);
        }

        private void initPreferenceGroup(androidx.preference.PreferenceGroup group) {
            for (int i = group.getPreferenceCount() - 1; i >= 0; i--) {
                Preference preference = group.getPreference(i);
                if (!initPreference(preference)) {
                    group.removePreference(preference);
                } else if (preference instanceof androidx.preference.PreferenceGroup) {
                    initPreferenceGroup((androidx.preference.PreferenceGroup) preference);
                }
            }
        }

        /**
         * Initializes a preference. This is called for every preference. Returning false here
         * will remove that preference from the list.
         */
        protected boolean initPreference(Preference preference) {
            LauncherDisplayInfo info = DisplayController.INSTANCE.get(getContext()).getInfo();
            switch (preference.getKey()) {
                case NOTIFICATION_DOTS_PREFERENCE_KEY:
                    return BuildConfig.NOTIFICATION_DOTS_ENABLED;
                case "pref_ios_gesture_pill":
                    if (preference instanceof androidx.preference.TwoStatePreference) {
                        final android.content.ContentResolver cr = getContext().getContentResolver();
                        int val = android.provider.Settings.Secure.getInt(
                                cr, "gesture_navbar_ios_immersive", -1);
                        if (val < 0) {
                            val = android.provider.Settings.System.getInt(
                                    cr, "gesture_navbar_ios_immersive", 0);
                        }
                        ((androidx.preference.TwoStatePreference) preference).setChecked(val == 1);
                        preference.setOnPreferenceChangeListener((pref, newValue) -> {
                            boolean enabled = (Boolean) newValue;
                            android.provider.Settings.Secure.putInt(
                                    cr, "gesture_navbar_ios_immersive", enabled ? 1 : 0);
                            return true;
                        });
                    }
                    return true;
                case com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_BG_MODE:
                    updateAllAppsBgSummary(preference);
                    preference.setOnPreferenceClickListener(pref -> {
                        getContext().startActivity(new android.content.Intent(
                                getContext(), AllAppsBackgroundActivity.class));
                        return true;
                    });
                    return true;
                case com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_OPACITY:
                    if (preference instanceof androidx.preference.SeekBarPreference) {
                        ((androidx.preference.SeekBarPreference) preference).setValue(
                                com.android.launcher3.Utilities.getAllAppsOpacity(getContext()));
                        preference.setOnPreferenceChangeListener((pref, newValue) -> {
                            com.android.launcher3.LauncherPrefs.get(getContext()).put(
                                    com.android.launcher3.LauncherPrefs.ALLAPPS_OPACITY,
                                    (Integer) newValue);
                            return true;
                        });
                    }
                    return true;
                case "nav_button_long_press_recents":
                    setupNavQuickActionPref(preference, "nav_button_long_press_recents", "none");
                    return true;
                case "nav_button_long_press_home":
                    setupNavQuickActionPref(preference, "nav_button_long_press_home", "assist");
                    return true;
                case "nav_button_long_press_back":
                    setupNavQuickActionPref(preference, "nav_button_long_press_back", "none");
                    return true;
                case "pref_navbar_zero_inset":
                    if (preference instanceof androidx.preference.TwoStatePreference) {
                        final android.content.ContentResolver cr = getContext().getContentResolver();
                        ((androidx.preference.TwoStatePreference) preference).setChecked(
                                android.provider.Settings.Secure.getInt(
                                        cr, "navbar_zero_inset", 0) == 1);
                        preference.setOnPreferenceChangeListener((pref, newValue) -> {
                            boolean enabled = (Boolean) newValue;
                            android.provider.Settings.Secure.putInt(
                                    cr, "navbar_zero_inset", enabled ? 1 : 0);
                            return true;
                        });
                    }
                    return true;
                case LauncherPrefs.ENABLE_SMARTSPACE_KEY:
                    preference.setOnPreferenceChangeListener((pref, newValue) -> {
                        boolean enabled = (boolean) newValue;
                        LauncherPrefs.get(getContext()).put(LauncherPrefs.ENABLE_SMARTSPACE, enabled);
                        try {
                            com.android.launcher3.LauncherAppState.getInstance(getContext())
                                    .getModel().forceReload("smartspace_toggled");
                        } catch (Exception ignored) {}
                        return true;
                    });
                    return true;
                case LauncherPrefs.KEY_ENABLE_MINUS_ONE:
                    return false;
                case FIXED_LANDSCAPE_MODE:
                    if ((InvariantDeviceProfile.INSTANCE.get(getContext()).deviceType
                                    == TYPE_MULTI_DISPLAY)
                            || (InvariantDeviceProfile.INSTANCE.get(getContext()).deviceType
                                    == TYPE_TABLET)) {
                        return false;
                    }
                    // When the setting changes rotate the screen accordingly to showcase the result
                    // of the setting
                    preference.setOnPreferenceChangeListener(
                            (pref, newValue) -> {
                                getActivity().setRequestedOrientation(
                                        (boolean) newValue
                                                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                                : ActivityInfo.SCREEN_ORIENTATION_USER
                                );
                                return true;
                            }
                    );
                    return !info.isLargeScreen(info.realBounds);
            }
            return true;
        }

        @Override
        public void onResume() {
            super.onResume();

            if (isAdded() && !mPreferenceHighlighted) {
                PreferenceHighlighter highlighter = createHighlighter();
                if (highlighter != null) {
                    getView().postDelayed(highlighter, DELAY_HIGHLIGHT_DURATION_MILLIS);
                    mPreferenceHighlighted = true;
                }
            }

            Preference bgPref = findPreference(com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_BG_MODE);
            if (bgPref != null) {
                updateAllAppsBgSummary(bgPref);
            }
            Preference opPref = findPreference(com.android.launcher3.LauncherPrefs.KEY_ALLAPPS_OPACITY);
            if (opPref instanceof androidx.preference.SeekBarPreference seekPref && getContext() != null) {
                seekPref.setValue(com.android.launcher3.Utilities.getAllAppsOpacity(getContext()));
            }

            if (mRestartOnResume) {
                recreateActivityNow();
            }
        }

        private void setupNavQuickActionPref(Preference preference, String key, String defaultVal) {
            if (!(preference instanceof androidx.preference.ListPreference listPref) || getContext() == null) {
                return;
            }
            final String[] entries = {
                    "Ninguno",
                    "Rodea para buscar",
                    "Abrir cámara",
                    "Tomar una captura de pantalla",
                    "Captura de pantalla parcial",
                    "Ejecutar el asistente digital",
                    "Cerrar aplicación actual",
                    "Encender linterna",
                    "Apagar pantalla"
            };
            final String[] values = {
                    "none",
                    "circle_to_search",
                    "camera",
                    "screenshot",
                    "partial_screenshot",
                    "assist",
                    "kill_app",
                    "torch",
                    "power_off"
            };
            listPref.setEntries(entries);
            listPref.setEntryValues(values);
            final android.content.ContentResolver cr = getContext().getContentResolver();
            String current = android.provider.Settings.Secure.getString(cr, key);
            if (current == null || current.isEmpty()) current = defaultVal;
            listPref.setValue(current);
            int idx = listPref.findIndexOfValue(current);
            listPref.setSummary(idx >= 0 ? entries[idx] : entries[0]);
            listPref.setOnPreferenceChangeListener((p, newVal) -> {
                String val = (String) newVal;
                android.provider.Settings.Secure.putString(cr, key, val);
                int newIdx = listPref.findIndexOfValue(val);
                listPref.setSummary(newIdx >= 0 ? entries[newIdx] : entries[0]);
                return true;
            });
        }

        private void updateAllAppsBgSummary(Preference preference) {
            if (preference == null || getContext() == null) return;
            String mode = com.android.launcher3.Utilities.getAllAppsBgMode(getContext());
            int opacity = com.android.launcher3.Utilities.getAllAppsOpacity(getContext());
            String label = switch (mode) {
                case "light" -> "Claro (" + opacity + "%)";
                case "dark" -> "Oscuro (" + opacity + "%)";
                case "blur" -> "Desenfoque";
                default -> "Nativo (" + opacity + "%)";
            };
            preference.setSummary(label);
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            if (mSettingCacheSafeCloseable != null) {
                mSettingCacheSafeCloseable.close();
                mSettingCacheSafeCloseable = null;
            }
        }

        /**
         * Tries to recreate the preference
         */
        protected void tryRecreateActivity() {
            if (isResumed()) {
                recreateActivityNow();
            } else {
                mRestartOnResume = true;
            }
        }

        private void recreateActivityNow() {
            Activity activity = getActivity();
            if (activity != null) {
                activity.recreate();
            }
        }

        private PreferenceHighlighter createHighlighter() {
            if (TextUtils.isEmpty(mHighLightKey)) {
                return null;
            }

            PreferenceScreen screen = getPreferenceScreen();
            if (screen == null) {
                return null;
            }

            RecyclerView list = getListView();
            PreferencePositionCallback callback = (PreferencePositionCallback) list.getAdapter();
            int position = callback.getPreferenceAdapterPosition(mHighLightKey);
            return position >= 0 ? new PreferenceHighlighter(
                    list, position, screen.findPreference(mHighLightKey))
                    : null;
        }
    }
}
