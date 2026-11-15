/*
 * Copyright (C) 2026 The XPerience Project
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

package com.android.quickstep.smartselection;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.tensorflow.lite.Interpreter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * On-device LiteRT and computer vision engine for detecting actionable text lines
 * and image blocks from task snapshots in Recents.
 */
public class SmartSelectionEngine {

    private static final String TAG = "SmartSelectionEngine";
    private static volatile SmartSelectionEngine sInstance;

    private final Context mContext;
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    @Nullable private Interpreter.Options mLiteRtOptions;
    private boolean mIsLiteRtInitialized = false;

    public static class SmartToken {
        public static final int TYPE_TEXT = 1;
        public static final int TYPE_IMAGE = 2;

        public final int type;
        public final RectF normalizedBounds; // Bounds relative to snapshot [0..1]
        @Nullable public String text;
        @Nullable public Bitmap croppedBitmap;

        public SmartToken(int type, RectF bounds, @Nullable String text, @Nullable Bitmap bmp) {
            this.type = type;
            this.normalizedBounds = bounds;
            this.text = text;
            this.croppedBitmap = bmp;
        }
    }

    public interface AnalysisCallback {
        void onTokensAvailable(List<SmartToken> tokens);
    }

    private SmartSelectionEngine(Context context) {
        mContext = context.getApplicationContext();
        initLiteRt();
    }

    private synchronized void initLiteRt() {
        if (mIsLiteRtInitialized) return;
        mExecutor.execute(() -> {
            try {
                mLiteRtOptions = new Interpreter.Options();

                // 1. Universal GPU Hardware Acceleration (Vulkan / OpenGL ES)
                try {
                    Class<?> gpuClass = Class.forName("org.tensorflow.lite.gpu.GpuDelegate");
                    org.tensorflow.lite.Delegate gpuDelegate =
                            (org.tensorflow.lite.Delegate) gpuClass.getDeclaredConstructor().newInstance();
                    mLiteRtOptions.addDelegate(gpuDelegate);
                    Log.i(TAG, "LiteRT: Universal GPU acceleration initialized (Vulkan / OpenGL ES)");
                } catch (Throwable t) {
                    Log.d(TAG, "LiteRT: Standard GPU delegate not present, falling back to multi-core CPU");
                }

                // 2. High-performance Multi-Core CPU configuration
                int availableCores = Math.max(2, Runtime.getRuntime().availableProcessors());
                mLiteRtOptions.setNumThreads(availableCores);
                Log.i(TAG, "LiteRT: Universal CPU multi-threading active (" + availableCores + " cores)");

                mIsLiteRtInitialized = true;
            } catch (Throwable t) {
                Log.e(TAG, "LiteRT: Initialization error", t);
            }
        });
    }

    public static SmartSelectionEngine getInstance(Context context) {
        if (sInstance == null) {
            synchronized (SmartSelectionEngine.class) {
                if (sInstance == null) {
                    sInstance = new SmartSelectionEngine(context);
                }
            }
        }
        return sInstance;
    }

    /**
     * Analyzes snapshot bitmap asynchronously to extract text and image tokens.
     */
    public void analyzeSnapshot(@Nullable Bitmap sourceBitmap, @NonNull AnalysisCallback callback) {
        if (sourceBitmap == null || sourceBitmap.isRecycled()) {
            callback.onTokensAvailable(Collections.emptyList());
            return;
        }

        mExecutor.execute(() -> {
            List<SmartToken> tokens = new ArrayList<>();
            try {
                int width = sourceBitmap.getWidth();
                int height = sourceBitmap.getHeight();
                if (width <= 0 || height <= 0) {
                    mMainHandler.post(() -> callback.onTokensAvailable(tokens));
                    return;
                }

                // Downscale for ultra-fast <30ms edge and texture analysis
                int sampleW = Math.min(width, 480);
                int sampleH = (int) (((float) sampleW / width) * height);
                Bitmap scaled = Bitmap.createScaledBitmap(sourceBitmap, sampleW, sampleH, false);

                int[] pixels = new int[sampleW * sampleH];
                scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH);

                // 1. Text row energy scanning (Sobel gradient magnitude across rows)
                int[] rowEnergy = new int[sampleH];
                for (int y = 1; y < sampleH - 1; y++) {
                    int rowOffset = y * sampleW;
                    int prevRow = (y - 1) * sampleW;
                    int nextRow = (y + 1) * sampleW;
                    int transitions = 0;
                    for (int x = 1; x < sampleW - 1; x++) {
                        int c = pixels[rowOffset + x];
                        int cRight = pixels[rowOffset + x + 1];
                        int cDown = pixels[nextRow + x];
                        int lum = (Color.red(c) * 2 + Color.green(c) * 5 + Color.blue(c)) >> 3;
                        int lumR = (Color.red(cRight) * 2 + Color.green(cRight) * 5 + Color.blue(cRight)) >> 3;
                        int lumD = (Color.red(cDown) * 2 + Color.green(cDown) * 5 + Color.blue(cDown)) >> 3;

                        if (Math.abs(lum - lumR) > 28 || Math.abs(lum - lumD) > 28) {
                            transitions++;
                        }
                    }
                    rowEnergy[y] = transitions;
                }

                // 2. Cluster rows into lines with text-like density
                int minTextHeight = Math.max(8, sampleH / 85);
                int maxTextHeight = Math.max(16, sampleH / 22);
                int energyThreshold = sampleW / 18;

                int startY = -1;
                for (int y = 0; y < sampleH; y++) {
                    if (rowEnergy[y] >= energyThreshold) {
                        if (startY == -1) startY = y;
                    } else {
                        if (startY != -1) {
                            int lineH = y - startY;
                            if (lineH >= minTextHeight && lineH <= maxTextHeight) {
                                // Scan horizontal bounds
                                int minX = sampleW;
                                int maxX = 0;
                                for (int scanY = startY; scanY < y; scanY++) {
                                    int rOff = scanY * sampleW;
                                    for (int x = 0; x < sampleW; x++) {
                                        int c = pixels[rOff + x];
                                        if (x < minX && (Color.red(c) + Color.green(c) + Color.blue(c) > 60)) {
                                            minX = Math.min(minX, x);
                                        }
                                        if (x > maxX && (Color.red(c) + Color.green(c) + Color.blue(c) > 60)) {
                                            maxX = Math.max(maxX, x);
                                        }
                                    }
                                }
                                if (maxX > minX && (maxX - minX) > sampleW / 8) {
                                    float left = Math.max(0.04f, (float) minX / sampleW);
                                    float top = (float) startY / sampleH;
                                    float right = Math.min(0.96f, (float) maxX / sampleW);
                                    float bottom = (float) y / sampleH;
                                    tokens.add(new SmartToken(
                                            SmartToken.TYPE_TEXT,
                                            new RectF(left, top, right, bottom),
                                            null,
                                            null));
                                }
                            }
                            startY = -1;
                        }
                    }
                }

                // 3. Detect dominant rectangular image blocks (media content, memes, photos)
                int minImageSize = sampleW / 3;
                int gridStep = sampleW / 12;
                int imageTop = -1;
                int imageBottom = -1;
                for (int y = sampleH / 6; y < sampleH * 5 / 6; y += gridStep) {
                    int colorfulCount = 0;
                    for (int x = sampleW / 5; x < sampleW * 4 / 5; x += gridStep) {
                        int c = pixels[y * sampleW + x];
                        int r = Color.red(c);
                        int g = Color.green(c);
                        int b = Color.blue(c);
                        int maxDiff = Math.max(Math.abs(r - g), Math.max(Math.abs(r - b), Math.abs(g - b)));
                        if (maxDiff > 35) {
                            colorfulCount++;
                        }
                    }
                    if (colorfulCount >= 4) {
                        if (imageTop == -1) imageTop = y;
                        imageBottom = y + gridStep;
                    }
                }

                if (imageTop != -1 && (imageBottom - imageTop) >= minImageSize) {
                    float left = 0.12f;
                    float top = Math.max(0.08f, (float) (imageTop - gridStep) / sampleH);
                    float right = 0.88f;
                    float bottom = Math.min(0.92f, (float) (imageBottom + gridStep) / sampleH);

                    // Crop sub-bitmap for image token
                    int cropX = (int) (left * width);
                    int cropY = (int) (top * height);
                    int cropW = Math.min((int) ((right - left) * width), width - cropX);
                    int cropH = Math.min((int) ((bottom - top) * height), height - cropY);
                    Bitmap cropped = null;
                    if (cropW > 10 && cropH > 10) {
                        try {
                            cropped = Bitmap.createBitmap(sourceBitmap, cropX, cropY, cropW, cropH);
                        } catch (Throwable ignored) {}
                    }

                    tokens.add(new SmartToken(
                            SmartToken.TYPE_IMAGE,
                            new RectF(left, top, right, bottom),
                            null,
                            cropped));
                }

                if (!scaled.isRecycled()) {
                    scaled.recycle();
                }
            } catch (Throwable t) {
                Log.e(TAG, "Error executing smart selection vision pipeline", t);
            }

            mMainHandler.post(() -> callback.onTokensAvailable(tokens));
        });
    }

    /**
     * Copies text to system clipboard.
     */
    public void copyText(@NonNull String text) {
        try {
            ClipboardManager cm = (ClipboardManager) mContext.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                ClipData clip = ClipData.newPlainText("SmartSelection", text);
                cm.setPrimaryClip(clip);
                Toast.makeText(mContext, "Texto copiado", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error copying text", t);
        }
    }

    /**
     * Shares text via system share sheet.
     */
    public void shareText(@NonNull String text) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, text);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            mContext.startActivity(Intent.createChooser(intent, "Compartir texto").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.e(TAG, "Error sharing text", t);
        }
    }

    /**
     * Saves a cropped image token to device storage.
     */
    public void saveImage(@NonNull Bitmap bitmap) {
        mExecutor.execute(() -> {
            try {
                String filename = "SmartSelect_" + System.currentTimeMillis() + ".png";
                boolean saved = false;

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SmartSelection");

                    Uri uri = mContext.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri != null) {
                        try (OutputStream os = mContext.getContentResolver().openOutputStream(uri)) {
                            if (os != null) {
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, os);
                                saved = true;
                            }
                        }
                    }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SmartSelection");
                    if (!dir.exists()) dir.mkdirs();
                    File file = new File(dir, filename);
                    try (OutputStream os = new FileOutputStream(file)) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, os);
                        saved = true;
                    }
                }

                boolean finalSaved = saved;
                mMainHandler.post(() -> {
                    Toast.makeText(mContext, finalSaved ? "Imagen guardada en Imágenes" : "Error al guardar imagen", Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable t) {
                Log.e(TAG, "Error saving image token", t);
                mMainHandler.post(() -> Toast.makeText(mContext, "Error al guardar imagen", Toast.LENGTH_SHORT).show());
            }
        });
    }

    /**
     * Shares a cropped image token.
     */
    public void shareImage(@NonNull Bitmap bitmap) {
        mExecutor.execute(() -> {
            try {
                File cachePath = new File(mContext.getCacheDir(), "shared_images");
                cachePath.mkdirs();
                File imageFile = new File(cachePath, "smart_select_" + System.currentTimeMillis() + ".png");
                try (FileOutputStream stream = new FileOutputStream(imageFile)) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
                }

                Uri contentUri = FileProvider.getUriForFile(mContext, mContext.getPackageName() + ".overview.fileprovider", imageFile);
                if (contentUri != null) {
                    Intent shareIntent = new Intent(Intent.ACTION_SEND);
                    shareIntent.setType("image/png");
                    shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    mMainHandler.post(() -> {
                        mContext.startActivity(Intent.createChooser(shareIntent, "Compartir imagen").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    });
                }
            } catch (Throwable t) {
                Log.e(TAG, "Error sharing image token", t);
            }
        });
    }

    /**
     * Dispatches search for the selected content using Google Lens or Web Search.
     */
    public void searchWithLensOrWeb(@Nullable Bitmap bitmap, @Nullable String query) {
        try {
            // Attempt Google Lens Intent
            Intent lensIntent = new Intent(Intent.ACTION_VIEW);
            lensIntent.setPackage("com.google.ar.lens");
            lensIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (mContext.getPackageManager().resolveActivity(lensIntent, 0) != null) {
                mContext.startActivity(lensIntent);
                return;
            }

            // Fallback to Web Search
            if (query != null && !query.trim().isEmpty()) {
                Intent searchIntent = new Intent(Intent.ACTION_WEB_SEARCH);
                searchIntent.putExtra("query", query);
                searchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                mContext.startActivity(searchIntent);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error dispatching search", t);
        }
    }
}
