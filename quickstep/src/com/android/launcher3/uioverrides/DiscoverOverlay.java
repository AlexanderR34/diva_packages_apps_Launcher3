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

package com.android.launcher3.uioverrides;

import android.content.Intent;
import android.net.Uri;
import android.view.MotionEvent;

import com.android.launcher3.Utilities;
import com.android.systemui.plugins.shared.LauncherOverlayManager;

/**
 * Overlay manager connecting the home screen -1 page swipe gesture to Google Discover.
 */
public class DiscoverOverlay implements LauncherOverlayManager, LauncherOverlayManager.LauncherOverlayTouchProxy {

    private final QuickstepLauncher mLauncher;
    private LauncherOverlayCallbacks mCallbacks;
    private float mProgress = 0f;
    private boolean mOpened = false;

    public DiscoverOverlay(QuickstepLauncher launcher) {
        mLauncher = launcher;
    }

    @Override
    public void openOverlay() {
        if (!Utilities.isGoogleDiscoverEnabled(mLauncher)) return;
        launchGoogleApp();
    }

    @Override
    public void hideOverlay(int duration) {
        mProgress = 0f;
        if (mCallbacks != null) {
            mCallbacks.onOverlayScrollChanged(0f);
        }
    }

    @Override
    public void onOverlayMotionEvent(MotionEvent ev, float scrollProgress) {
        if (!Utilities.isGoogleDiscoverEnabled(mLauncher)) {
            mProgress = 0f;
            if (mCallbacks != null) {
                mCallbacks.onOverlayScrollChanged(0f);
            }
            return;
        }
        mProgress = scrollProgress;
        if (mCallbacks != null) {
            mCallbacks.onOverlayScrollChanged(scrollProgress);
        }

        if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) {
            if (scrollProgress >= 0.06f && !mOpened) {
                mOpened = true;
                launchGoogleApp();
            }
            mProgress = 0f;
            if (mCallbacks != null) {
                mCallbacks.onOverlayScrollChanged(0f);
            }
            mOpened = false;
        }
    }

    @Override
    public void onFlingVelocity(float velocity) {
        if (!Utilities.isGoogleDiscoverEnabled(mLauncher)) return;
        if (mProgress > 0.01f && Math.abs(velocity) > 150 && !mOpened) {
            mOpened = true;
            launchGoogleApp();
            mOpened = false;
        }
    }

    @Override
    public void setOverlayCallbacks(LauncherOverlayCallbacks callbacks) {
        mCallbacks = callbacks;
    }

    private void launchGoogleApp() {
        if (!Utilities.isGoogleDiscoverEnabled(mLauncher)) return;
        try {
            Intent intent = mLauncher.getPackageManager()
                    .getLaunchIntentForPackage("com.google.android.googlequicksearchbox");
            android.app.ActivityOptions options = android.app.ActivityOptions.makeCustomAnimation(
                    mLauncher, android.R.anim.slide_in_left, android.R.anim.slide_out_right);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                mLauncher.startActivity(intent, options.toBundle());
            } else {
                Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://google.com"));
                webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                mLauncher.startActivity(webIntent, options.toBundle());
            }
        } catch (Exception ignored) { }
    }
}

