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
package com.android.launcher3.icons;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.text.TextUtils;
import android.util.ArrayMap;
import android.util.Log;
import android.util.Xml;

import com.android.launcher3.R;
import com.android.launcher3.config.FeatureFlags;
import com.android.launcher3.dagger.ApplicationContext;
import com.android.launcher3.dagger.LauncherAppSingleton;
import com.android.launcher3.graphics.ThemeManager;

import org.xmlpull.v1.XmlPullParser;

import java.io.InputStream;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import javax.inject.Inject;

/**
 * Extension of {@link IconProvider} with support for overriding theme icons and custom icon packs
 */
@LauncherAppSingleton
public class LauncherIconProvider extends IconProvider {

    private static final String TAG_ICON = "icon";
    private static final String ATTR_PACKAGE = "package";
    private static final String ATTR_DRAWABLE = "drawable";

    private static final String TAG = "LIconProvider";
    private static final Map<String, ThemeData> DISABLED_MAP = Collections.emptyMap();

    private Map<String, ThemeData> mThemedIconMap;

    protected final ThemeManager mThemeManager;

    private String mLoadedIconPack = null;
    private Context mPackContext = null;
    private Resources mIconPackResources = null;
    private final Map<String, String> mIconPackComponentMap = new HashMap<>();
    private final Map<String, String> mIconPackPackageMap = new HashMap<>();

    @Inject
    public LauncherIconProvider(
            @ApplicationContext Context context,
            ThemeManager themeManager) {
        super(context);
        mThemeManager = themeManager;
        mThemedIconMap = FeatureFlags.USE_LOCAL_ICON_OVERRIDES.get() ? null : DISABLED_MAP;
        updateSystemState();
    }

    @Override
    protected ThemeData getThemeDataForPackage(String packageName) {
        return getThemedIconMap().get(packageName);
    }

    private static final float PACK_ICON_SCALE = 1.55f;

    @Override
    public void updateSystemState() {
        super.updateSystemState();
        mLoadedIconPack = null;
        mPackContext = null;
        mIconPackResources = null;
        String themeCode = (mThemeManager != null && mThemeManager.getIconState() != null)
                ? mThemeManager.getIconState().getThemeCode() : "";
        boolean isCircle = (mThemeManager != null && mThemeManager.getIconState() != null)
                && mThemeManager.getIconState().isCircle();
        mSystemState = mSystemState.withTheme(
                themeCode + ",scaled_v1.55," + com.android.launcher3.Utilities.getCustomIconPack(mContext),
                isCircle);
    }

    @Override
    public Drawable getIcon(ComponentInfo info, int iconDpi) {
        String iconPack = com.android.launcher3.Utilities.getCustomIconPack(mContext);
        if (!TextUtils.isEmpty(iconPack)) {
            Drawable packIcon = loadIconFromPack(info, iconPack, iconDpi);
            if (packIcon != null) {
                return wrapPackIcon(packIcon);
            }
        }
        return super.getIcon(info, iconDpi);
    }

    @Override
    public Drawable getIcon(ApplicationInfo info, int iconDpi) {
        String iconPack = com.android.launcher3.Utilities.getCustomIconPack(mContext);
        if (!TextUtils.isEmpty(iconPack)) {
            Drawable packIcon = loadIconFromPack(info, iconPack, iconDpi);
            if (packIcon != null) {
                return wrapPackIcon(packIcon);
            }
        }
        return super.getIcon(info, iconDpi);
    }

    private Drawable wrapPackIcon(Drawable packIcon) {
        if (packIcon == null) return null;
        if (packIcon instanceof AdaptiveIconDrawable) {
            return packIcon;
        }
        Drawable scaledForeground = new ScaledPackIconDrawable(packIcon, PACK_ICON_SCALE);
        return new AdaptiveIconDrawable(new ColorDrawable(Color.TRANSPARENT), scaledForeground);
    }

    private static class ScaledPackIconDrawable extends Drawable implements Drawable.Callback {
        private final Drawable mDrawable;
        private final float mScale;

        public ScaledPackIconDrawable(Drawable drawable, float scale) {
            mDrawable = drawable;
            mScale = scale;
            if (mDrawable != null) {
                mDrawable.setCallback(this);
            }
        }

        @Override
        public void draw(Canvas canvas) {
            if (mDrawable == null) return;
            Rect bounds = getBounds();
            int count = canvas.save();
            canvas.scale(mScale, mScale, bounds.exactCenterX(), bounds.exactCenterY());
            mDrawable.draw(canvas);
            canvas.restoreToCount(count);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            if (mDrawable != null) {
                mDrawable.setBounds(bounds);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            if (mDrawable != null) {
                mDrawable.setAlpha(alpha);
            }
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            if (mDrawable != null) {
                mDrawable.setColorFilter(colorFilter);
            }
        }

        @Override
        public int getOpacity() {
            return mDrawable != null ? mDrawable.getOpacity() : PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return mDrawable != null ? Math.round(mDrawable.getIntrinsicWidth() * mScale) : -1;
        }

        @Override
        public int getIntrinsicHeight() {
            return mDrawable != null ? Math.round(mDrawable.getIntrinsicHeight() * mScale) : -1;
        }

        @Override
        public Drawable mutate() {
            if (mDrawable != null) {
                mDrawable.mutate();
            }
            return this;
        }

        @Override
        public boolean isStateful() {
            return mDrawable != null && mDrawable.isStateful();
        }

        @Override
        protected boolean onStateChange(int[] state) {
            if (mDrawable != null && mDrawable.isStateful()) {
                boolean changed = mDrawable.setState(state);
                if (changed) {
                    invalidateSelf();
                }
                return changed;
            }
            return false;
        }

        @Override
        public void invalidateDrawable(Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(Drawable who, Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(Drawable who, Runnable what) {
            unscheduleSelf(what);
        }
    }

    private synchronized void loadIconPackIfNeeded(String iconPack) {
        if (TextUtils.equals(iconPack, mLoadedIconPack) && mIconPackResources != null) {
            return;
        }
        mIconPackComponentMap.clear();
        mIconPackPackageMap.clear();
        mIconPackResources = null;
        mPackContext = null;
        mLoadedIconPack = iconPack;

        if (TextUtils.isEmpty(iconPack)) {
            return;
        }

        try {
            try {
                mPackContext = mContext.createPackageContext(iconPack, Context.CONTEXT_IGNORE_SECURITY);
                mIconPackResources = mPackContext.getResources();
            } catch (Exception ignored) {}

            if (mIconPackResources == null) {
                PackageManager pm = mContext.getPackageManager();
                mIconPackResources = pm.getResourcesForApplication(iconPack);
            }

            XmlPullParser parser = null;

            // 1. Try mPackContext assets
            if (mPackContext != null) {
                try {
                    InputStream is = mPackContext.getAssets().open("appfilter.xml");
                    XmlPullParser p = Xml.newPullParser();
                    p.setInput(is, "UTF-8");
                    parser = p;
                } catch (Exception ignored) {}
            }

            // 2. Try mIconPackResources assets
            if (parser == null && mIconPackResources != null) {
                try {
                    InputStream is = mIconPackResources.getAssets().open("appfilter.xml");
                    XmlPullParser p = Xml.newPullParser();
                    p.setInput(is, "UTF-8");
                    parser = p;
                } catch (Exception ignored) {}
            }

            // 3. Check res/xml/appfilter.xml
            if (parser == null && mIconPackResources != null) {
                int resId = mIconPackResources.getIdentifier("appfilter", "xml", iconPack);
                if (resId != 0) {
                    try {
                        parser = mIconPackResources.getXml(resId);
                    } catch (Exception ignored) {}
                }
            }

            // 4. Check res/raw/appfilter
            if (parser == null && mIconPackResources != null) {
                int rawId = mIconPackResources.getIdentifier("appfilter", "raw", iconPack);
                if (rawId != 0) {
                    try {
                        InputStream is = mIconPackResources.openRawResource(rawId);
                        XmlPullParser p = Xml.newPullParser();
                        p.setInput(is, "UTF-8");
                        parser = p;
                    } catch (Exception ignored) {}
                }
            }

            if (parser != null) {
                int eventType = parser.getEventType();
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        String tagName = parser.getName();
                        if ("item".equalsIgnoreCase(tagName)) {
                            String component = null;
                            String drawable = null;

                            for (int i = 0; i < parser.getAttributeCount(); i++) {
                                String attrName = parser.getAttributeName(i);
                                if ("component".equalsIgnoreCase(attrName)) {
                                    component = parser.getAttributeValue(i);
                                } else if ("drawable".equalsIgnoreCase(attrName)) {
                                    drawable = parser.getAttributeValue(i);
                                }
                            }
                            if (component == null) {
                                component = parser.getAttributeValue(null, "component");
                            }
                            if (drawable == null) {
                                drawable = parser.getAttributeValue(null, "drawable");
                            }

                            if (!TextUtils.isEmpty(component) && !TextUtils.isEmpty(drawable)) {
                                drawable = sanitizeDrawableName(drawable);
                                String clean = component;
                                int start = clean.indexOf('{');
                                if (start >= 0) clean = clean.substring(start + 1);
                                int end = clean.indexOf('}');
                                if (end >= 0) clean = clean.substring(0, end);
                                clean = clean.trim().toLowerCase(java.util.Locale.ROOT);

                                int slash = clean.indexOf('/');
                                if (slash > 0) {
                                    String pkg = clean.substring(0, slash).trim();
                                    String cls = clean.substring(slash + 1).trim();
                                    if (cls.startsWith(".")) cls = pkg + cls;
                                    mIconPackComponentMap.put(pkg + "/" + cls, drawable);
                                    int dot = cls.lastIndexOf('.');
                                    if (dot >= 0) {
                                        mIconPackComponentMap.put(pkg + "/" + cls.substring(dot + 1), drawable);
                                    }
                                    if (!mIconPackPackageMap.containsKey(pkg)) {
                                        mIconPackPackageMap.put(pkg, drawable);
                                    }
                                } else if (!clean.isEmpty()) {
                                    mIconPackPackageMap.put(clean, drawable);
                                }
                            }
                        } else if ("calendar".equalsIgnoreCase(tagName)) {
                            String component = null;
                            String prefix = null;
                            for (int i = 0; i < parser.getAttributeCount(); i++) {
                                String attrName = parser.getAttributeName(i);
                                if ("component".equalsIgnoreCase(attrName)) {
                                    component = parser.getAttributeValue(i);
                                } else if ("prefix".equalsIgnoreCase(attrName)) {
                                    prefix = parser.getAttributeValue(i);
                                }
                            }
                            if (component == null) component = parser.getAttributeValue(null, "component");
                            if (prefix == null) prefix = parser.getAttributeValue(null, "prefix");

                            if (!TextUtils.isEmpty(component) && !TextUtils.isEmpty(prefix)) {
                                int day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
                                String drawable = sanitizeDrawableName(prefix + day);
                                String clean = component;
                                int start = clean.indexOf('{');
                                if (start >= 0) clean = clean.substring(start + 1);
                                int end = clean.indexOf('}');
                                if (end >= 0) clean = clean.substring(0, end);
                                clean = clean.trim().toLowerCase(java.util.Locale.ROOT);

                                int slash = clean.indexOf('/');
                                if (slash > 0) {
                                    String pkg = clean.substring(0, slash).trim();
                                    String cls = clean.substring(slash + 1).trim();
                                    if (cls.startsWith(".")) cls = pkg + cls;
                                    mIconPackComponentMap.put(pkg + "/" + cls, drawable);
                                    mIconPackPackageMap.put(pkg, drawable);
                                }
                            }
                        }
                    }
                    eventType = parser.next();
                }
            }
            Log.i(TAG, "Loaded icon pack " + iconPack + ": " + mIconPackComponentMap.size()
                    + " components, " + mIconPackPackageMap.size() + " packages");
        } catch (Exception e) {
            Log.e(TAG, "Error initializing icon pack: " + iconPack, e);
        }
    }

    private String sanitizeDrawableName(String name) {
        if (name == null) return null;
        name = name.trim();
        if (name.startsWith("@drawable/")) {
            name = name.substring(10);
        } else if (name.startsWith("@mipmap/")) {
            name = name.substring(8);
        } else if (name.startsWith("@")) {
            name = name.substring(1);
            if (TextUtils.isDigitsOnly(name) && mIconPackResources != null) {
                try {
                    int id = Integer.parseInt(name);
                    String entry = mIconPackResources.getResourceEntryName(id);
                    if (entry != null) return entry.toLowerCase(java.util.Locale.ROOT);
                } catch (Exception ignored) {}
            }
        }
        if (name.contains(".")) {
            name = name.substring(0, name.lastIndexOf('.'));
        }
        return name.toLowerCase(java.util.Locale.ROOT);
    }

    private Drawable loadIconFromPack(ComponentInfo info, String iconPack, int iconDpi) {
        if (info == null || TextUtils.isEmpty(info.packageName)) return null;
        loadIconPackIfNeeded(iconPack);
        if (mIconPackResources == null) return null;

        String pkgLower = info.packageName.toLowerCase(java.util.Locale.ROOT);
        String drawableName = null;

        if (info.name != null) {
            String fullKey = pkgLower + "/" + info.name.toLowerCase(java.util.Locale.ROOT);
            drawableName = mIconPackComponentMap.get(fullKey);
            if (drawableName == null) {
                int dot = info.name.lastIndexOf('.');
                if (dot >= 0) {
                    drawableName = mIconPackComponentMap.get(pkgLower + "/" + info.name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        if (drawableName == null) {
            drawableName = mIconPackPackageMap.get(pkgLower);
        }
        if (drawableName == null) {
            drawableName = pkgLower.replace('.', '_');
        }

        drawableName = sanitizeDrawableName(drawableName);
        if (TextUtils.isEmpty(drawableName)) return null;

        try {
            int resId = 0;
            if (TextUtils.isDigitsOnly(drawableName)) {
                try {
                    resId = Integer.parseInt(drawableName);
                } catch (Exception ignored) {}
            }
            if (resId == 0) {
                resId = mIconPackResources.getIdentifier(drawableName, "drawable", iconPack);
            }
            if (resId == 0) {
                resId = mIconPackResources.getIdentifier(drawableName, "mipmap", iconPack);
            }
            if (resId != 0) {
                if (mPackContext != null) {
                    try {
                        return mPackContext.getDrawable(resId);
                    } catch (Exception ignored) {}
                }
                try {
                    return mIconPackResources.getDrawableForDensity(resId, iconDpi, null);
                } catch (Exception e) {
                    return mIconPackResources.getDrawable(resId, null);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private Drawable loadIconFromPack(ApplicationInfo info, String iconPack, int iconDpi) {
        if (info == null || TextUtils.isEmpty(info.packageName)) return null;
        loadIconPackIfNeeded(iconPack);
        if (mIconPackResources == null) return null;

        String pkgLower = info.packageName.toLowerCase(java.util.Locale.ROOT);
        String drawableName = mIconPackPackageMap.get(pkgLower);
        if (drawableName == null) {
            drawableName = pkgLower.replace('.', '_');
        }

        drawableName = sanitizeDrawableName(drawableName);
        if (TextUtils.isEmpty(drawableName)) return null;

        try {
            int resId = 0;
            if (TextUtils.isDigitsOnly(drawableName)) {
                try {
                    resId = Integer.parseInt(drawableName);
                } catch (Exception ignored) {}
            }
            if (resId == 0) {
                resId = mIconPackResources.getIdentifier(drawableName, "drawable", iconPack);
            }
            if (resId == 0) {
                resId = mIconPackResources.getIdentifier(drawableName, "mipmap", iconPack);
            }
            if (resId != 0) {
                if (mPackContext != null) {
                    try {
                        return mPackContext.getDrawable(resId);
                    } catch (Exception ignored) {}
                }
                try {
                    return mIconPackResources.getDrawableForDensity(resId, iconDpi, null);
                } catch (Exception e) {
                    return mIconPackResources.getDrawable(resId, null);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private Map<String, ThemeData> getThemedIconMap() {
        if (mThemedIconMap != null) {
            return mThemedIconMap;
        }
        ArrayMap<String, ThemeData> map = new ArrayMap<>();
        Resources res = mContext.getResources();
        try (XmlResourceParser parser = res.getXml(R.xml.grayscale_icon_map)) {
            final int depth = parser.getDepth();
            int type;
            while ((type = parser.next()) != XmlPullParser.START_TAG
                    && type != XmlPullParser.END_DOCUMENT);

            while (((type = parser.next()) != XmlPullParser.END_TAG
                    || parser.getDepth() > depth) && type != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                if (TAG_ICON.equals(parser.getName())) {
                    String pkg = parser.getAttributeValue(null, ATTR_PACKAGE);
                    int iconId = parser.getAttributeResourceValue(null, ATTR_DRAWABLE, 0);
                    if (iconId != 0 && !TextUtils.isEmpty(pkg)) {
                        map.put(pkg, new ThemeData(res, iconId));
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Unable to parse icon map", e);
        }
        mThemedIconMap = map;
        return mThemedIconMap;
    }
}
