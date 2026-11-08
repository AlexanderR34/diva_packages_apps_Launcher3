/*
 * Copyright (C) 2017 The Android Open Source Project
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

import android.app.Notification;
import android.app.Person;
import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.launcher3.Utilities;

import java.util.ArrayList;

/**
 * The key data associated with the notification, used to determine what to include
 * in dots and stub popup views before they are populated.
 */
public class NotificationKeyData {
    public final String notificationKey;
    public final String shortcutId;
    @NonNull
    public final String[] personKeysFromNotification;
    public int count;
    public final boolean isGroupSummary;

    @VisibleForTesting
    public NotificationKeyData(String notificationKey) {
        this(notificationKey, null, 1, new String[]{}, false);
    }

    private NotificationKeyData(String notificationKey, String shortcutId, int count,
            String[] personKeysFromNotification, boolean isGroupSummary) {
        this.notificationKey = notificationKey;
        this.shortcutId = shortcutId;
        this.count = Math.max(1, count);
        this.personKeysFromNotification = personKeysFromNotification;
        this.isGroupSummary = isGroupSummary;
    }

    public static NotificationKeyData fromNotification(StatusBarNotification sbn) {
        Notification notif = sbn.getNotification();
        int count = notif.number;
        if (count <= 0 && notif.extras != null) {
            java.util.List<?> messages = notif.extras.getParcelableArrayList(
                    Notification.EXTRA_MESSAGES, android.os.Bundle.class);
            if (messages != null && !messages.isEmpty()) {
                count = messages.size();
            } else {
                Object[] rawMessages = (Object[]) notif.extras.get(Notification.EXTRA_MESSAGES);
                if (rawMessages != null && rawMessages.length > 0) {
                    count = rawMessages.length;
                }
            }
        }
        boolean isSummary = (notif.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        return new NotificationKeyData(sbn.getKey(), notif.getShortcutId(), count,
                extractPersonKeyOnly(notif.extras != null ? notif.extras.getParcelableArrayList(
                        Notification.EXTRA_PEOPLE_LIST) : null), isSummary);
    }

    private static String[] extractPersonKeyOnly(@Nullable ArrayList<Person> people) {
        if (people == null || people.isEmpty()) {
            return Utilities.EMPTY_STRING_ARRAY;
        }
        return people.stream().filter(person -> person.getKey() != null)
                .map(Person::getKey).sorted().toArray(String[]::new);
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof NotificationKeyData)) {
            return false;
        }
        // Only compare the keys.
        return ((NotificationKeyData) obj).notificationKey.equals(notificationKey);
    }
}
