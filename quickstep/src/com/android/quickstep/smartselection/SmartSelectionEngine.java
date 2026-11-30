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
import android.content.res.AssetFileDescriptor;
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

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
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

    private static final String MODEL_DET = "ppocr_det_fp16.tflite";
    private static final String MODEL_REC = "ppocr_rec_fp16.tflite";
    private static final String DICT_FILE = "ppocrv5_dict.txt";
    private static final int DET_SIZE = 640;
    private static final int REC_H = 48;
    private static final int REC_W = 320;
    private static final float[] IMAGENET_MEAN = {0.485f, 0.456f, 0.406f};
    private static final float[] IMAGENET_STD = {0.229f, 0.224f, 0.225f};

    @Nullable private Interpreter.Options mLiteRtOptions;
    @Nullable private Interpreter mDetInterpreter;
    @Nullable private Interpreter mRecInterpreter;
    private final List<String> mDict = new ArrayList<>();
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

                // 3. Load PP-OCRv5 detection + recognition models and dictionary
                loadDict();
                mDetInterpreter = loadInterpreter(MODEL_DET);
                mRecInterpreter = loadInterpreter(MODEL_REC);
                Log.i(TAG, "LiteRT: PP-OCRv5 models loaded (det=" + (mDetInterpreter != null)
                        + ", rec=" + (mRecInterpreter != null) + ", dict=" + mDict.size() + ")");

                mIsLiteRtInitialized = true;
            } catch (Throwable t) {
                Log.e(TAG, "LiteRT: Initialization error", t);
            }
        });
    }

    @Nullable
    private Interpreter loadInterpreter(String assetName) {
        try (AssetFileDescriptor afd = mContext.getAssets().openFd(assetName);
             FileInputStream fis = new FileInputStream(afd.getFileDescriptor())) {
            FileChannel channel = fis.getChannel();
            MappedByteBuffer buffer = channel.map(
                    FileChannel.MapMode.READ_ONLY, afd.getStartOffset(), afd.getDeclaredLength());
            try {
                return new Interpreter(buffer, mLiteRtOptions);
            } catch (Throwable gpuErr) {
                Log.w(TAG, "LiteRT: GPU delegate failed for " + assetName + ", retrying CPU-only", gpuErr);
                Interpreter.Options cpuOpts = new Interpreter.Options();
                cpuOpts.setNumThreads(Math.max(2, Runtime.getRuntime().availableProcessors()));
                return new Interpreter(buffer, cpuOpts);
            }
        } catch (Throwable t) {
            Log.w(TAG, "LiteRT: Failed to load " + assetName, t);
            return null;
        }
    }

    private void loadDict() {
        mDict.clear();
        mDict.add(""); // CTC blank at index 0
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(mContext.getAssets().open(DICT_FILE), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                mDict.add(line);
            }
        } catch (Throwable t) {
            Log.w(TAG, "LiteRT: Failed to load " + DICT_FILE, t);
        }
        mDict.add(" ");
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
            Bitmap softwareBitmap = sourceBitmap;
            boolean createdSoftwareCopy = false;
            Bitmap scaled = null;
            try {
                if (softwareBitmap.getConfig() == Bitmap.Config.HARDWARE) {
                    softwareBitmap = softwareBitmap.copy(Bitmap.Config.ARGB_8888, false);
                    if (softwareBitmap == null) {
                        mMainHandler.post(() -> callback.onTokensAvailable(tokens));
                        return;
                    }
                    createdSoftwareCopy = true;
                }
                int width = softwareBitmap.getWidth();
                int height = softwareBitmap.getHeight();
                if (width <= 0 || height <= 0) {
                    mMainHandler.post(() -> callback.onTokensAvailable(tokens));
                    return;
                }

                // 1. Run PP-OCRv5 TFLite detection + recognition if loaded
                boolean usedTfliteOcr = runTfliteOcr(softwareBitmap, tokens);

                // Downscale for ultra-fast <30ms edge/image analysis (and text fallback)
                int sampleW = Math.min(width, 480);
                int sampleH = (int) (((float) sampleW / width) * height);
                scaled = Bitmap.createScaledBitmap(softwareBitmap, sampleW, sampleH, false);

                int[] pixels = new int[sampleW * sampleH];
                scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH);

                if (!usedTfliteOcr) {
                // Fallback: Text row energy scanning (Sobel gradient magnitude across rows)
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
                } // end fallback !usedTfliteOcr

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
                            cropped = Bitmap.createBitmap(softwareBitmap, cropX, cropY, cropW, cropH);
                        } catch (Throwable ignored) {}
                    }

                    tokens.add(new SmartToken(
                            SmartToken.TYPE_IMAGE,
                            new RectF(left, top, right, bottom),
                            null,
                            cropped));
                }

            } catch (Throwable t) {
                Log.e(TAG, "Error executing smart selection vision pipeline", t);
            } finally {
                if (scaled != null && !scaled.isRecycled()) {
                    scaled.recycle();
                }
                if (createdSoftwareCopy && softwareBitmap != null && !softwareBitmap.isRecycled()) {
                    softwareBitmap.recycle();
                }
            }

            mMainHandler.post(() -> callback.onTokensAvailable(tokens));
        });
    }

    private boolean runTfliteOcr(@NonNull Bitmap source, @NonNull List<SmartToken> outTokens) {
        if (mDetInterpreter == null || mRecInterpreter == null || mDict.isEmpty()) {
            return false;
        }
        Bitmap detBmp = null;
        try {
            detBmp = Bitmap.createScaledBitmap(source, DET_SIZE, DET_SIZE, true);
            int[] detPixels = new int[DET_SIZE * DET_SIZE];
            detBmp.getPixels(detPixels, 0, DET_SIZE, 0, 0, DET_SIZE, DET_SIZE);

            int[] detInShape = mDetInterpreter.getInputTensor(0).shape();
            boolean detNhwc = detInShape.length == 4 && detInShape[3] == 3;
            if (detInShape.length == 4 && (detInShape[1] <= 0 || detInShape[2] <= 0 || detInShape[3] <= 0)) {
                mDetInterpreter.resizeInput(0, detNhwc
                        ? new int[]{1, DET_SIZE, DET_SIZE, 3}
                        : new int[]{1, 3, DET_SIZE, DET_SIZE});
                mDetInterpreter.allocateTensors();
            }

            Object detInputObj;
            if (detNhwc) {
                float[][][][] detInputNhwc = new float[1][DET_SIZE][DET_SIZE][3];
                for (int y = 0; y < DET_SIZE; y++) {
                    int rowOff = y * DET_SIZE;
                    for (int x = 0; x < DET_SIZE; x++) {
                        int c = detPixels[rowOff + x];
                        detInputNhwc[0][y][x][0] = (Color.red(c) / 255f - IMAGENET_MEAN[0]) / IMAGENET_STD[0];
                        detInputNhwc[0][y][x][1] = (Color.green(c) / 255f - IMAGENET_MEAN[1]) / IMAGENET_STD[1];
                        detInputNhwc[0][y][x][2] = (Color.blue(c) / 255f - IMAGENET_MEAN[2]) / IMAGENET_STD[2];
                    }
                }
                detInputObj = detInputNhwc;
            } else {
                float[][][][] detInputNchw = new float[1][3][DET_SIZE][DET_SIZE];
                for (int y = 0; y < DET_SIZE; y++) {
                    int rowOff = y * DET_SIZE;
                    for (int x = 0; x < DET_SIZE; x++) {
                        int c = detPixels[rowOff + x];
                        detInputNchw[0][0][y][x] = (Color.red(c) / 255f - IMAGENET_MEAN[0]) / IMAGENET_STD[0];
                        detInputNchw[0][1][y][x] = (Color.green(c) / 255f - IMAGENET_MEAN[1]) / IMAGENET_STD[1];
                        detInputNchw[0][2][y][x] = (Color.blue(c) / 255f - IMAGENET_MEAN[2]) / IMAGENET_STD[2];
                    }
                }
                detInputObj = detInputNchw;
            }

            int[] detOutShape = mDetInterpreter.getOutputTensor(0).shape();
            boolean detOutNhwc = detOutShape.length == 4 && detOutShape[3] == 1;
            float[][] prob = new float[DET_SIZE][DET_SIZE];
            if (detOutNhwc) {
                float[][][][] detOut = new float[1][DET_SIZE][DET_SIZE][1];
                mDetInterpreter.run(detInputObj, detOut);
                for (int y = 0; y < DET_SIZE; y++) {
                    for (int x = 0; x < DET_SIZE; x++) {
                        prob[y][x] = detOut[0][y][x][0];
                    }
                }
            } else {
                float[][][][] detOut = new float[1][1][DET_SIZE][DET_SIZE];
                mDetInterpreter.run(detInputObj, detOut);
                prob = detOut[0][0];
            }

            boolean[] visited = new boolean[DET_SIZE * DET_SIZE];
            int[] queue = new int[DET_SIZE * DET_SIZE];
            int[] recShape = mRecInterpreter.getOutputTensor(0).shape();
            int timeSteps = recShape.length >= 2 ? recShape[1] : 40;
            int vocabSize = recShape.length >= 3 ? recShape[2] : 18385;

            int detectedCount = 0;
            for (int sy = 0; sy < DET_SIZE && detectedCount < 40; sy++) {
                for (int sx = 0; sx < DET_SIZE && detectedCount < 40; sx++) {
                    int startIdx = sy * DET_SIZE + sx;
                    if (visited[startIdx] || prob[sy][sx] <= 0.3f) continue;

                    int head = 0;
                    int tail = 0;
                    queue[tail++] = startIdx;
                    visited[startIdx] = true;

                    int minX = sx, maxX = sx, minY = sy, maxY = sy;
                    float probSum = 0f;
                    int count = 0;

                    while (head < tail) {
                        int idx = queue[head++];
                        int cy = idx / DET_SIZE;
                        int cx = idx % DET_SIZE;
                        probSum += prob[cy][cx];
                        count++;
                        if (cx < minX) minX = cx;
                        if (cx > maxX) maxX = cx;
                        if (cy < minY) minY = cy;
                        if (cy > maxY) maxY = cy;

                        if (cx + 1 < DET_SIZE && !visited[idx + 1] && prob[cy][cx + 1] > 0.3f) {
                            visited[idx + 1] = true;
                            queue[tail++] = idx + 1;
                        }
                        if (cx - 1 >= 0 && !visited[idx - 1] && prob[cy][cx - 1] > 0.3f) {
                            visited[idx - 1] = true;
                            queue[tail++] = idx - 1;
                        }
                        if (cy + 1 < DET_SIZE && !visited[idx + DET_SIZE] && prob[cy + 1][cx] > 0.3f) {
                            visited[idx + DET_SIZE] = true;
                            queue[tail++] = idx + DET_SIZE;
                        }
                        if (cy - 1 >= 0 && !visited[idx - DET_SIZE] && prob[cy - 1][cx] > 0.3f) {
                            visited[idx - DET_SIZE] = true;
                            queue[tail++] = idx - DET_SIZE;
                        }
                    }

                    int bw = maxX - minX + 1;
                    int bh = maxY - minY + 1;
                    if (bw < 6 || bh < 6 || (probSum / count) < 0.45f) continue;

                    int pad = Math.max(2, Math.min(24, (int) (0.35f * Math.min(bw, bh))));
                    int x0 = Math.max(0, minX - pad);
                    int y0 = Math.max(0, minY - pad);
                    int x1 = Math.min(DET_SIZE, maxX + 1 + pad);
                    int y1 = Math.min(DET_SIZE, maxY + 1 + pad);

                    String text = recognizeLine(detBmp, x0, y0, x1 - x0, y1 - y0, timeSteps, vocabSize);
                    if (text != null && !text.isEmpty()) {
                        outTokens.add(new SmartToken(
                                SmartToken.TYPE_TEXT,
                                new RectF(
                                        (float) x0 / DET_SIZE,
                                        (float) y0 / DET_SIZE,
                                        (float) x1 / DET_SIZE,
                                        (float) y1 / DET_SIZE),
                                text,
                                null));
                        detectedCount++;
                    }
                }
            }
            return detectedCount > 0;
        } catch (Throwable t) {
            Log.w(TAG, "LiteRT: PP-OCRv5 inference failed, using heuristic fallback", t);
            return false;
        } finally {
            if (detBmp != null && !detBmp.isRecycled()) {
                detBmp.recycle();
            }
        }
    }

    @Nullable
    private String recognizeLine(
            @NonNull Bitmap detBmp, int x, int y, int w, int h, int timeSteps, int vocabSize) {
        if (mRecInterpreter == null || w <= 0 || h <= 0) return null;
        Bitmap crop = null;
        Bitmap resized = null;
        try {
            crop = Bitmap.createBitmap(detBmp, x, y, w, h);
            int rw = Math.max(1, Math.min(REC_W, Math.round((float) REC_H * w / h)));
            resized = Bitmap.createScaledBitmap(crop, rw, REC_H, true);

            int[] pixels = new int[rw * REC_H];
            resized.getPixels(pixels, 0, rw, 0, 0, rw, REC_H);

            int[] recInShape = mRecInterpreter.getInputTensor(0).shape();
            boolean recNhwc = recInShape.length == 4 && recInShape[3] == 3;
            if (recInShape.length == 4 && (recInShape[1] <= 0 || recInShape[2] <= 0 || recInShape[3] <= 0)) {
                mRecInterpreter.resizeInput(0, recNhwc
                        ? new int[]{1, REC_H, REC_W, 3}
                        : new int[]{1, 3, REC_H, REC_W});
                mRecInterpreter.allocateTensors();
            }

            Object recInputObj;
            if (recNhwc) {
                float[][][][] recInput = new float[1][REC_H][REC_W][3];
                for (int py = 0; py < REC_H; py++) {
                    int rowOff = py * rw;
                    for (int px = 0; px < rw; px++) {
                        int c = pixels[rowOff + px];
                        recInput[0][py][px][0] = (Color.red(c) / 255f - 0.5f) / 0.5f;
                        recInput[0][py][px][1] = (Color.green(c) / 255f - 0.5f) / 0.5f;
                        recInput[0][py][px][2] = (Color.blue(c) / 255f - 0.5f) / 0.5f;
                    }
                }
                recInputObj = recInput;
            } else {
                float[][][][] recInput = new float[1][3][REC_H][REC_W];
                for (int py = 0; py < REC_H; py++) {
                    int rowOff = py * rw;
                    for (int px = 0; px < rw; px++) {
                        int c = pixels[rowOff + px];
                        recInput[0][0][py][px] = (Color.red(c) / 255f - 0.5f) / 0.5f;
                        recInput[0][1][py][px] = (Color.green(c) / 255f - 0.5f) / 0.5f;
                        recInput[0][2][py][px] = (Color.blue(c) / 255f - 0.5f) / 0.5f;
                    }
                }
                recInputObj = recInput;
            }

            int[] actualRecOutShape = mRecInterpreter.getOutputTensor(0).shape();
            int actualTimeSteps = actualRecOutShape.length >= 2 && actualRecOutShape[1] > 0 ? actualRecOutShape[1] : timeSteps;
            int actualVocabSize = actualRecOutShape.length >= 3 && actualRecOutShape[2] > 0 ? actualRecOutShape[2] : vocabSize;
            float[][][] recOutput = new float[1][actualTimeSteps][actualVocabSize];
            mRecInterpreter.run(recInputObj, recOutput);

            StringBuilder sb = new StringBuilder();
            int prevId = 0;
            for (int t = 0; t < actualTimeSteps; t++) {
                float[] logits = recOutput[0][t];
                int bestId = 0;
                float bestVal = logits[0];
                for (int v = 1; v < actualVocabSize; v++) {
                    if (logits[v] > bestVal) {
                        bestVal = logits[v];
                        bestId = v;
                    }
                }
                if (bestId != 0 && bestId != prevId && bestId < mDict.size()) {
                    sb.append(mDict.get(bestId));
                }
                prevId = bestId;
            }
            return sb.toString().trim();
        } finally {
            if (resized != null && !resized.isRecycled()) resized.recycle();
            if (crop != null && !crop.isRecycled()) crop.recycle();
        }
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
