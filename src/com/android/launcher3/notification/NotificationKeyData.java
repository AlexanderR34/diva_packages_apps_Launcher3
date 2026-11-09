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

    public NotificationKeyData(String notificationKey, String shortcutId, int count,
            String[] personKeysFromNotification, boolean isGroupSummary) {
        this.notificationKey = notificationKey;
        this.shortcutId = shortcutId;
        this.count = Math.max(1, count);
        this.personKeysFromNotification = personKeysFromNotification != null
                ? personKeysFromNotification : Utilities.EMPTY_STRING_ARRAY;
        this.isGroupSummary = isGroupSummary;
    }

    public static NotificationKeyData fromNotification(StatusBarNotification sbn) {
        Notification notif = sbn.getNotification();
        int count = notif.number;

        if (notif.extras != null) {
            // 1. Integer extras for notification/badge count
            String[] intKeys = new String[] {
                    "android.notificationCount",
                    "badge_count",
                    "notification_count",
                    "unread_count",
                    "message_count",
                    "count"
            };
            for (String k : intKeys) {
                int val = notif.extras.getInt(k, 0);
                if (val > 0) {
                    count = Math.max(count, val);
                }
            }

            // 2. Xiaomi extraNotification via reflection
            try {
                java.lang.reflect.Field field = notif.getClass().getDeclaredField("extraNotification");
                Object extraNotification = field.get(notif);
                if (extraNotification != null) {
                    java.lang.reflect.Method method = extraNotification.getClass().getDeclaredMethod("getMessageCount");
                    Object res = method.invoke(extraNotification);
                    if (res instanceof Integer && ((Integer) res) > 0) {
                        count = Math.max(count, (Integer) res);
                    }
                }
            } catch (Throwable ignored) {}

            // 3. EXTRA_MESSAGES (MessagingStyle)
            Object rawMessages = notif.extras.get(Notification.EXTRA_MESSAGES);
            if (rawMessages instanceof Object[]) {
                count = Math.max(count, ((Object[]) rawMessages).length);
            } else if (rawMessages instanceof java.util.Collection) {
                count = Math.max(count, ((java.util.Collection<?>) rawMessages).size());
            }

            // 4. EXTRA_HISTORIC_MESSAGES
            Object rawHistoric = notif.extras.get(Notification.EXTRA_HISTORIC_MESSAGES);
            if (rawHistoric instanceof Object[]) {
                count = Math.max(count, ((Object[]) rawHistoric).length);
            } else if (rawHistoric instanceof java.util.Collection) {
                count = Math.max(count, ((java.util.Collection<?>) rawHistoric).size());
            }

            // 5. EXTRA_TEXT_LINES (InboxStyle)
            CharSequence[] lines = notif.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) {
                count = Math.max(count, lines.length);
            }

            // 6. SubText, InfoText, SummaryText, Title parsing for numbers (e.g. "5" or "5 messages")
            CharSequence[] textCandidates = new CharSequence[] {
                    notif.extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
                    notif.extras.getCharSequence(Notification.EXTRA_INFO_TEXT),
                    notif.extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT),
                    notif.extras.getCharSequence(Notification.EXTRA_TITLE)
            };
            for (CharSequence cs : textCandidates) {
                if (cs != null) {
                    String str = cs.toString().trim();
                    if (str.matches("^\\d+$")) {
                        try {
                            int parsed = Integer.parseInt(str);
                            if (parsed > 0) count = Math.max(count, parsed);
                        } catch (Exception ignored) {}
                    } else {
                        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                                "(\\d+)\\s+(?:new\\s+|nuevos?\\s+)?(?:messages?|mensajes?|chats?|notificaciones?)",
                                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(str);
                        if (m.find()) {
                            try {
                                int parsed = Integer.parseInt(m.group(1));
                                if (parsed > 0) count = Math.max(count, parsed);
                            } catch (Exception ignored) {}
                        }
                    }
                }
            }
        }

        // 7. Check reported badge count from BadgeReceiver
        int reported = BadgeReceiver.getReportedBadgeCount(sbn.getPackageName(), sbn.getUser().getIdentifier());
        if (reported > 0) {
            count = Math.max(count, reported);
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
