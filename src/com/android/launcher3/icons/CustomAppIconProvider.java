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

package com.android.launcher3.icons;

import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * Exposes user-customized per-app icon PNGs stored in {@code filesDir/custom_icons}
 * to privileged system components (such as SystemUI SplashscreenContentDrawer).
 */
public class CustomAppIconProvider extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode)
            throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new FileNotFoundException("Read-only provider");
        }
        Context context = getContext();
        if (context == null) {
            throw new FileNotFoundException("No context");
        }
        List<String> segments = uri.getPathSegments();
        if (segments == null || segments.isEmpty()) {
            throw new FileNotFoundException("Missing package/component");
        }
        String pkg = segments.get(0);
        String cls = segments.size() > 1 ? segments.get(1) : "";
        if (TextUtils.isEmpty(pkg)) {
            throw new FileNotFoundException("Empty package");
        }

        File dir = new File(context.getFilesDir(), "custom_icons");
        File target = null;
        if (!TextUtils.isEmpty(cls)) {
            ComponentName cn = new ComponentName(pkg, cls);
            File shortFile = new File(dir, cn.flattenToShortString().replace('/', '_') + ".png");
            File fullFile = new File(dir, cn.flattenToString().replace('/', '_') + ".png");
            if (shortFile.exists()) {
                target = shortFile;
            } else if (fullFile.exists()) {
                target = fullFile;
            }
        }
        if (target == null) {
            File pkgFile = new File(dir, pkg + ".png");
            if (pkgFile.exists()) {
                target = pkgFile;
            }
        }
        if (target == null || !target.exists()) {
            throw new FileNotFoundException("No custom icon for " + uri);
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
            @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return "image/png";
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection,
            @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
            @Nullable String[] selectionArgs) {
        return 0;
    }
}

