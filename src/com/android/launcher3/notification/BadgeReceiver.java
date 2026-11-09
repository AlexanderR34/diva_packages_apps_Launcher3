/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.launcher3.notification;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.os.UserHandle;
import android.text.TextUtils;
import android.util.Log;

import com.android.launcher3.dot.DotInfo;
import com.android.launcher3.dagger.LauncherComponentProvider;
import com.android.launcher3.util.PackageUserKey;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BroadcastReceiver for standard third-party launcher badge broadcasts
 * (e.g. BADGE_COUNT_UPDATE from Telegram, AyuGram, WhatsApp, Samsung, Sony, Huawei).
 */
public class BadgeReceiver extends BroadcastReceiver {
    private static final String TAG = "BadgeReceiver";

    private static final Map<String, Integer> sReportedCounts = new ConcurrentHashMap<>();

    public static int getReportedBadgeCount(String packageName, int userId) {
        if (packageName == null) return 0;
        Integer count = sReportedCounts.get(packageName + "#" + userId);
        return count != null ? count : 0;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        String action = intent.getAction();
        String packageName = null;
        int count = 0;

        if ("android.intent.action.BADGE_COUNT_UPDATE".equals(action)) {
            packageName = intent.getStringExtra("badge_count_package_name");
            if (intent.hasExtra("badge_count")) {
                Object extra = intent.getExtras() != null ? intent.getExtras().get("badge_count") : null;
                if (extra instanceof Integer) {
                    count = (Integer) extra;
                } else if (extra instanceof String) {
                    try { count = Integer.parseInt((String) extra); } catch (Exception ignored) {}
                }
            }
        } else if ("com.sonyericsson.home.action.UPDATE_BADGE".equals(action)) {
            packageName = intent.getStringExtra("com.sonyericsson.home.intent.extra.badge.PACKAGE_NAME");
            boolean show = intent.getBooleanExtra("com.sonyericsson.home.intent.extra.badge.SHOW_MESSAGE", true);
            if (show) {
                Object extra = intent.getExtras() != null ? intent.getExtras().get("com.sonyericsson.home.intent.extra.badge.MESSAGE") : null;
                if (extra instanceof Integer) {
                    count = (Integer) extra;
                } else if (extra instanceof String) {
                    try { count = Integer.parseInt((String) extra); } catch (Exception ignored) {}
                }
            } else {
                count = 0;
            }
        } else if ("launcher.action.CHANGE_APPLICATION_NOTIFICATION_NUM".equals(action)) {
            packageName = intent.getStringExtra("packageName");
            count = intent.getIntExtra("notificationNum", 0);
        } else if ("com.htc.launcher.action.UPDATE_SHORTCUT".equals(action)) {
            packageName = intent.getStringExtra("packagename");
            count = intent.getIntExtra("count", 0);
        } else if ("com.huawei.android.launcher.action.CHANGE_BADGE".equals(action)) {
            packageName = intent.getStringExtra("package");
            count = intent.getIntExtra("badgenumber", 0);
        }

        if (TextUtils.isEmpty(packageName)) return;

        UserHandle myUser = Process.myUserHandle();
        int userId = myUser.getIdentifier();
        sReportedCounts.put(packageName + "#" + userId, count);

        try {
            NotificationRepository repo = LauncherComponentProvider.get(context).getNotificationRepository();
            Map<PackageUserKey, DotInfo> currentMap = new HashMap<>(repo.getPackageUserToDotInfos());
            PackageUserKey key = new PackageUserKey(packageName, myUser);
            DotInfo dotInfo = currentMap.get(key);

            if (count > 0) {
                if (dotInfo == null) {
                    dotInfo = new DotInfo();
                    currentMap.put(key, dotInfo);
                }
                dotInfo.setReportedBadgeCount(count);
                if (dotInfo.getNotificationKeys().isEmpty()) {
                    dotInfo.addOrUpdateNotificationKey(new NotificationKeyData("synthetic:" + packageName, null, count, new String[0], false));
                }
            } else {
                if (dotInfo != null) {
                    dotInfo.setReportedBadgeCount(0);
                    dotInfo.getNotificationKeys().removeIf(k -> k.notificationKey != null && k.notificationKey.startsWith("synthetic:"));
                    if (dotInfo.getNotificationKeys().isEmpty()) {
                        currentMap.remove(key);
                    }
                }
            }
            repo.dispatchUpdate(currentMap, key::equals);
        } catch (Throwable t) {
            Log.e(TAG, "Error updating reported badge count", t);
        }
    }
}
