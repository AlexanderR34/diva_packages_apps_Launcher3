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
import android.graphics.Canvas;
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

                // 2. High-performance Multi-Core CPU configuration (4 big cores avoids little-core XNNPACK overhead)
                int availableCores = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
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
    private Interpreter loadCpuInterpreter(String assetName, boolean useXnnpack) {
        try (AssetFileDescriptor afd = mContext.getAssets().openFd(assetName);
             FileInputStream fis = new FileInputStream(afd.getFileDescriptor())) {
            FileChannel channel = fis.getChannel();
            MappedByteBuffer buffer = channel.map(
                    FileChannel.MapMode.READ_ONLY, afd.getStartOffset(), afd.getDeclaredLength());
            Interpreter.Options cpuOpts = new Interpreter.Options();
            cpuOpts.setNumThreads(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));
            cpuOpts.setUseXNNPACK(useXnnpack);
            Interpreter interp = new Interpreter(buffer, cpuOpts);
            interp.allocateTensors();
            return interp;
        } catch (Throwable t) {
            Log.w(TAG, "LiteRT: Failed to load CPU interpreter for " + assetName, t);
            return null;
        }
    }

    @Nullable
    private Interpreter loadInterpreter(String assetName) {
        try (AssetFileDescriptor afd = mContext.getAssets().openFd(assetName);
             FileInputStream fis = new FileInputStream(afd.getFileDescriptor())) {
            FileChannel channel = fis.getChannel();
            MappedByteBuffer buffer = channel.map(
                    FileChannel.MapMode.READ_ONLY, afd.getStartOffset(), afd.getDeclaredLength());
            try {
                Interpreter interp = new Interpreter(buffer, mLiteRtOptions);
                interp.allocateTensors();
                return interp;
            } catch (Throwable gpuErr) {
                Log.w(TAG, "LiteRT: GPU delegate failed for " + assetName + ", retrying CPU-only", gpuErr);
                return loadCpuInterpreter(assetName, true);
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

    @Nullable private Bitmap mCachedSnapshot;

    /**
     * Analyzes snapshot bitmap asynchronously to extract text and image tokens.
     * Phase 1 delivers bounding boxes immediately after fast detection + image segmentation;
     * Phase 2 populates OCR text strings in the background (or on demand when tapped).
     */
    public void analyzeSnapshot(@Nullable Bitmap sourceBitmap, @NonNull AnalysisCallback callback) {
        if (sourceBitmap == null || sourceBitmap.isRecycled()) {
            callback.onTokensAvailable(Collections.emptyList());
            return;
        }

        mExecutor.execute(() -> {
            List<SmartToken> tokens = new ArrayList<>();
            Bitmap softwareBitmap = sourceBitmap;
            try {
                if (softwareBitmap.getConfig() == Bitmap.Config.HARDWARE) {
                    softwareBitmap = softwareBitmap.copy(Bitmap.Config.ARGB_8888, false);
                    if (softwareBitmap == null) {
                        mMainHandler.post(() -> callback.onTokensAvailable(tokens));
                        return;
                    }
                } else {
                    softwareBitmap = softwareBitmap.copy(Bitmap.Config.ARGB_8888, false);
                }
                int width = softwareBitmap.getWidth();
                int height = softwareBitmap.getHeight();
                if (width <= 0 || height <= 0) {
                    softwareBitmap.recycle();
                    mMainHandler.post(() -> callback.onTokensAvailable(tokens));
                    return;
                }

                if (mCachedSnapshot != null && !mCachedSnapshot.isRecycled() && mCachedSnapshot != softwareBitmap) {
                    mCachedSnapshot.recycle();
                }
                mCachedSnapshot = softwareBitmap;

                // 1. Run fast PP-OCRv5 detection-only pass first
                runTfliteOcr(softwareBitmap, tokens);

                // 2. Detect rectangular image blocks (photos, memes, thumbnails) excluding text regions
                detectImageRegions(softwareBitmap, tokens);

                // Sort text tokens top-to-bottom, left-to-right
                Collections.sort(tokens, (a, b) -> {
                    if (a.type != b.type) {
                        return Integer.compare(a.type, b.type);
                    }
                    int yCmp = Float.compare(Math.round(a.normalizedBounds.top * 50f),
                            Math.round(b.normalizedBounds.top * 50f));
                    return yCmp != 0 ? yCmp : Float.compare(a.normalizedBounds.left, b.normalizedBounds.left);
                });

                final List<SmartToken> snapshotTokens = new ArrayList<>(tokens);
                mMainHandler.post(() -> callback.onTokensAvailable(snapshotTokens));

                // 3. Recognize text strings lazily in background so boxes appear immediately
                final Bitmap recSource = softwareBitmap;
                for (SmartToken token : snapshotTokens) {
                    if (token.type == SmartToken.TYPE_TEXT && token.text == null && recSource == mCachedSnapshot && !recSource.isRecycled()) {
                        recognizeTokenSync(recSource, token);
                    }
                }
                return;
            } catch (Throwable t) {
                Log.e(TAG, "Error executing smart selection vision pipeline", t);
            }

            mMainHandler.post(() -> callback.onTokensAvailable(tokens));
        });
    }

    public void ensureTokenText(@NonNull SmartToken token, @NonNull Runnable onReady) {
        if (token.type != SmartToken.TYPE_TEXT || (token.text != null && !token.text.isEmpty())) {
            onReady.run();
            return;
        }
        mExecutor.execute(() -> {
            Bitmap src = mCachedSnapshot;
            if (src != null && !src.isRecycled() && token.text == null) {
                recognizeTokenSync(src, token);
            }
            mMainHandler.post(onReady);
        });
    }

    public void ensureTokensText(@NonNull List<SmartToken> tokens, @NonNull Runnable onReady) {
        boolean allReady = true;
        for (SmartToken t : tokens) {
            if (t.type == SmartToken.TYPE_TEXT && t.text == null) {
                allReady = false;
                break;
            }
        }
        if (allReady) {
            onReady.run();
            return;
        }
        mExecutor.execute(() -> {
            Bitmap src = mCachedSnapshot;
            if (src != null && !src.isRecycled()) {
                for (SmartToken t : tokens) {
                    if (t.type == SmartToken.TYPE_TEXT && t.text == null) {
                        recognizeTokenSync(src, t);
                    }
                }
            }
            mMainHandler.post(onReady);
        });
    }

    private void recognizeTokenSync(@NonNull Bitmap source, @NonNull SmartToken token) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        int cropX = Math.max(0, Math.round(token.normalizedBounds.left * srcW));
        int cropY = Math.max(0, Math.round(token.normalizedBounds.top * srcH));
        int cropW = Math.min(Math.max(1, Math.round(token.normalizedBounds.width() * srcW)), srcW - cropX);
        int cropH = Math.min(Math.max(1, Math.round(token.normalizedBounds.height() * srcH)), srcH - cropY);
        String text = recognizeLine(source, cropX, cropY, cropW, cropH);
        token.text = text != null ? text : "";
    }

    /**
     * Detects multiple rectangular image regions using local pixel variance and color richness,
     * excluding regions already covered by detected text boxes.
     */
    private void detectImageRegions(@NonNull Bitmap source, @NonNull List<SmartToken> tokens) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        int sampleW = Math.min(srcW, 256);
        int sampleH = Math.max(1, Math.round((float) sampleW * srcH / srcW));
        Bitmap thumb = null;
        try {
            thumb = Bitmap.createScaledBitmap(source, sampleW, sampleH, true);
            int[] pixels = new int[sampleW * sampleH];
            thumb.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH);

            int cellSize = Math.max(6, sampleW / 32);
            int cols = Math.max(1, sampleW / cellSize);
            int rows = Math.max(1, sampleH / cellSize);
            boolean[][] isImageCell = new boolean[rows][cols];

            for (int r = 0; r < rows; r++) {
                float cellTop = (float) (r * cellSize) / sampleH;
                float cellBottom = (float) Math.min(sampleH, (r + 1) * cellSize) / sampleH;
                // Skip status bar & nav bar edges
                if (cellTop < 0.04f || cellBottom > 0.96f) continue;

                for (int c = 0; c < cols; c++) {
                    float cellLeft = (float) (c * cellSize) / sampleW;
                    float cellRight = (float) Math.min(sampleW, (c + 1) * cellSize) / sampleW;
                    float cx = (cellLeft + cellRight) * 0.5f;
                    float cy = (cellTop + cellBottom) * 0.5f;

                    // Skip cells whose center lies inside an existing text token
                    boolean insideText = false;
                    for (SmartToken t : tokens) {
                        if (t.type == SmartToken.TYPE_TEXT && t.normalizedBounds.contains(cx, cy)) {
                            insideText = true;
                            break;
                        }
                    }
                    if (insideText) continue;

                    int startX = c * cellSize;
                    int startY = r * cellSize;
                    int endX = Math.min(sampleW, startX + cellSize);
                    int endY = Math.min(sampleH, startY + cellSize);

                    long sumLum = 0;
                    long sumLumSq = 0;
                    int count = 0;
                    int colorful = 0;
                    int lumBucketMask = 0;

                    for (int y = startY; y < endY; y += 2) {
                        int rowOff = y * sampleW;
                        for (int x = startX; x < endX; x += 2) {
                            int px = pixels[rowOff + x];
                            int red = Color.red(px);
                            int green = Color.green(px);
                            int blue = Color.blue(px);
                            int lum = (red * 2 + green * 5 + blue) >> 3;
                            sumLum += lum;
                            sumLumSq += (long) lum * lum;
                            lumBucketMask |= (1 << ((lum >> 4) & 0xF));
                            int sat = Math.max(red, Math.max(green, blue))
                                    - Math.min(red, Math.min(green, blue));
                            if (sat > 26) colorful++;
                            count++;
                        }
                    }
                    if (count == 0) continue;
                    float mean = (float) sumLum / count;
                    float variance = ((float) sumLumSq / count) - (mean * mean);
                    int distinctLumBuckets = Integer.bitCount(lumBucketMask);
                    // Photos have either rich color or many continuous shading levels (unlike bimodal text)
                    if ((variance > 95f && (colorful * 5 >= count || distinctLumBuckets >= 5))
                            || (colorful * 4 >= count && variance > 65f)) {
                        isImageCell[r][c] = true;
                    }
                }
            }

            // Bridge 1-cell uniform gaps inside a photo/meme so it forms a single unified region
            boolean[][] bridged = new boolean[rows][cols];
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    if (isImageCell[r][c]) {
                        bridged[r][c] = true;
                        continue;
                    }
                    boolean horiz = c > 0 && c + 1 < cols && isImageCell[r][c - 1] && isImageCell[r][c + 1];
                    boolean vert = r > 0 && r + 1 < rows && isImageCell[r - 1][c] && isImageCell[r + 1][c];
                    if (horiz || vert) {
                        bridged[r][c] = true;
                    }
                }
            }
            isImageCell = bridged;

            boolean[][] visited = new boolean[rows][cols];
            int[] qR = new int[rows * cols];
            int[] qC = new int[rows * cols];
            int imageCount = 0;

            for (int r = 0; r < rows && imageCount < 4; r++) {
                for (int c = 0; c < cols && imageCount < 4; c++) {
                    if (!isImageCell[r][c] || visited[r][c]) continue;
                    int head = 0, tail = 0;
                    qR[tail] = r;
                    qC[tail] = c;
                    tail++;
                    visited[r][c] = true;

                    int minR = r, maxR = r, minC = c, maxC = c;
                    int cellCount = 0;

                    while (head < tail) {
                        int cr = qR[head];
                        int cc = qC[head];
                        head++;
                        cellCount++;
                        if (cr < minR) minR = cr;
                        if (cr > maxR) maxR = cr;
                        if (cc < minC) minC = cc;
                        if (cc > maxC) maxC = cc;

                        final int[] dr = {-1, 1, 0, 0};
                        final int[] dc = {0, 0, -1, 1};
                        for (int k = 0; k < 4; k++) {
                            int nr = cr + dr[k];
                            int nc = cc + dc[k];
                            if (nr >= 0 && nr < rows && nc >= 0 && nc < cols
                                    && !visited[nr][nc] && isImageCell[nr][nc]) {
                                visited[nr][nc] = true;
                                qR[tail] = nr;
                                qC[tail] = nc;
                                tail++;
                            }
                        }
                    }

                    // Expand top/bottom to include uniform dark/solid edges inside the photo/album card
                    // (stop once we match the surrounding app background or hit a text token)
                    int refRow = Math.max(0, minR - 5);
                    if (minR >= 5) {
                        int bgR = 0, bgG = 0, bgB = 0, bgCnt = 0;
                        int bgStartY = refRow * cellSize;
                        int bgEndY = Math.min(sampleH, bgStartY + cellSize);
                        int bgStartX = minC * cellSize;
                        int bgEndX = Math.min(sampleW, (maxC + 1) * cellSize);
                        for (int y = bgStartY; y < bgEndY; y += 2) {
                            int ro = y * sampleW;
                            for (int x = bgStartX; x < bgEndX; x += 2) {
                                int px = pixels[ro + x];
                                bgR += Color.red(px);
                                bgG += Color.green(px);
                                bgB += Color.blue(px);
                                bgCnt++;
                            }
                        }
                        if (bgCnt > 0) {
                            bgR /= bgCnt;
                            bgG /= bgCnt;
                            bgB /= bgCnt;
                            for (int step = 0; step < 4 && minR > 1; step++) {
                                int candR = minR - 1;
                                float candTop = (float) (candR * cellSize) / sampleH;
                                if (candTop < 0.04f) break;
                                int rStartY = candR * cellSize;
                                int rEndY = Math.min(sampleH, rStartY + cellSize);
                                int cr = 0, cg = 0, cb = 0, cc = 0;
                                for (int y = rStartY; y < rEndY; y += 2) {
                                    int ro = y * sampleW;
                                    for (int x = bgStartX; x < bgEndX; x += 2) {
                                        int px = pixels[ro + x];
                                        cr += Color.red(px);
                                        cg += Color.green(px);
                                        cb += Color.blue(px);
                                        cc++;
                                    }
                                }
                                if (cc == 0) break;
                                int diff = Math.abs(cr / cc - bgR) + Math.abs(cg / cc - bgG) + Math.abs(cb / cc - bgB);
                                if (diff > 18) {
                                    minR = candR;
                                } else {
                                    break;
                                }
                            }
                        }
                    }

                    int leftPx = minC * cellSize;
                    int rightPx = Math.min(sampleW, (maxC + 1) * cellSize);
                    int topPx = minR * cellSize;
                    int bottomPx = Math.min(sampleH, (maxR + 1) * cellSize);

                    // Pixel-level edge trimming against the surrounding app background so corners don't overshoot
                    if (leftPx >= 4 && rightPx - leftPx > cellSize * 2) {
                        int refX = leftPx - 4;
                        int bgR = 0, bgG = 0, bgB = 0, bgCnt = 0;
                        for (int y = topPx + cellSize; y < bottomPx - cellSize; y += 2) {
                            int px = pixels[y * sampleW + refX];
                            bgR += Color.red(px);
                            bgG += Color.green(px);
                            bgB += Color.blue(px);
                            bgCnt++;
                        }
                        if (bgCnt > 0) {
                            bgR /= bgCnt;
                            bgG /= bgCnt;
                            bgB /= bgCnt;
                            for (int step = 0; step < cellSize + 2 && leftPx < rightPx - cellSize; step++) {
                                int cr = 0, cg = 0, cb = 0, cc = 0;
                                for (int y = topPx + cellSize; y < bottomPx - cellSize; y += 2) {
                                    int px = pixels[y * sampleW + leftPx];
                                    cr += Color.red(px);
                                    cg += Color.green(px);
                                    cb += Color.blue(px);
                                    cc++;
                                }
                                if (cc > 0 && (Math.abs(cr / cc - bgR) + Math.abs(cg / cc - bgG) + Math.abs(cb / cc - bgB)) <= 18) {
                                    leftPx++;
                                } else {
                                    break;
                                }
                            }
                        }
                    }
                    if (rightPx <= sampleW - 4 && rightPx - leftPx > cellSize * 2) {
                        int refX = rightPx + 3;
                        int bgR = 0, bgG = 0, bgB = 0, bgCnt = 0;
                        for (int y = topPx + cellSize; y < bottomPx - cellSize; y += 2) {
                            int px = pixels[y * sampleW + refX];
                            bgR += Color.red(px);
                            bgG += Color.green(px);
                            bgB += Color.blue(px);
                            bgCnt++;
                        }
                        if (bgCnt > 0) {
                            bgR /= bgCnt;
                            bgG /= bgCnt;
                            bgB /= bgCnt;
                            for (int step = 0; step < cellSize + 2 && rightPx > leftPx + cellSize; step++) {
                                int cr = 0, cg = 0, cb = 0, cc = 0;
                                for (int y = topPx + cellSize; y < bottomPx - cellSize; y += 2) {
                                    int px = pixels[y * sampleW + (rightPx - 1)];
                                    cr += Color.red(px);
                                    cg += Color.green(px);
                                    cb += Color.blue(px);
                                    cc++;
                                }
                                if (cc > 0 && (Math.abs(cr / cc - bgR) + Math.abs(cg / cc - bgG) + Math.abs(cb / cc - bgB)) <= 18) {
                                    rightPx--;
                                } else {
                                    break;
                                }
                            }
                        }
                    }
                    if (bottomPx <= sampleH - 4 && bottomPx - topPx > cellSize * 2) {
                        int refY = bottomPx + 3;
                        int bgR = 0, bgG = 0, bgB = 0, bgCnt = 0;
                        int roRef = refY * sampleW;
                        for (int x = leftPx + cellSize; x < rightPx - cellSize; x += 2) {
                            int px = pixels[roRef + x];
                            bgR += Color.red(px);
                            bgG += Color.green(px);
                            bgB += Color.blue(px);
                            bgCnt++;
                        }
                        if (bgCnt > 0) {
                            bgR /= bgCnt;
                            bgG /= bgCnt;
                            bgB /= bgCnt;
                            for (int step = 0; step < cellSize + 2 && bottomPx > topPx + cellSize; step++) {
                                int cr = 0, cg = 0, cb = 0, cc = 0;
                                int ro = (bottomPx - 1) * sampleW;
                                for (int x = leftPx + cellSize; x < rightPx - cellSize; x += 2) {
                                    int px = pixels[ro + x];
                                    cr += Color.red(px);
                                    cg += Color.green(px);
                                    cb += Color.blue(px);
                                    cc++;
                                }
                                if (cc > 0 && (Math.abs(cr / cc - bgR) + Math.abs(cg / cc - bgG) + Math.abs(cb / cc - bgB)) <= 18) {
                                    bottomPx--;
                                } else {
                                    break;
                                }
                            }
                        }
                    }

                    float left = (float) leftPx / sampleW;
                    float top = (float) topPx / sampleH;
                    float right = Math.min(1f, (float) rightPx / sampleW);
                    float bottom = Math.min(1f, (float) bottomPx / sampleH);
                    float bw = right - left;
                    float bh = bottom - top;
                    int boxCells = (maxR - minR + 1) * (maxC - minC + 1);

                    // Collect candidate TYPE_IMAGE rects first so we can merge/deduplicate overlapping boxes
                    int boundedEdges = countBoundedEdges(pixels, sampleW, sampleH, leftPx, topPx, rightPx, bottomPx);
                    if (bw >= 0.20f && bh >= 0.12f && cellCount >= 14 && cellCount * 3 >= boxCells && boundedEdges >= 3) {
                        RectF candidateRect = new RectF(left, top, right, bottom);
                        float candidateArea = bw * bh;
                        float textOverlapArea = 0f;
                        for (SmartToken t : tokens) {
                            if (t.type == SmartToken.TYPE_TEXT && RectF.intersects(candidateRect, t.normalizedBounds)) {
                                float ol = Math.max(candidateRect.left, t.normalizedBounds.left);
                                float ot = Math.max(candidateRect.top, t.normalizedBounds.top);
                                float orr = Math.min(candidateRect.right, t.normalizedBounds.right);
                                float ob = Math.min(candidateRect.bottom, t.normalizedBounds.bottom);
                                if (orr > ol && ob > ot) {
                                    textOverlapArea += (orr - ol) * (ob - ot);
                                }
                            }
                        }
                        if (candidateArea > 0f && textOverlapArea / candidateArea >= 0.30f) {
                            continue;
                        }
                        // Deduplicate/merge with existing TYPE_IMAGE tokens so boxes never stack on top of each other
                        boolean merged = false;
                        for (int ti = 0; ti < tokens.size(); ti++) {
                            SmartToken existing = tokens.get(ti);
                            if (existing.type != SmartToken.TYPE_IMAGE) continue;
                            RectF eb = existing.normalizedBounds;
                            if (RectF.intersects(candidateRect, eb)) {
                                float ol = Math.max(candidateRect.left, eb.left);
                                float ot = Math.max(candidateRect.top, eb.top);
                                float orr = Math.min(candidateRect.right, eb.right);
                                float ob = Math.min(candidateRect.bottom, eb.bottom);
                                float interArea = Math.max(0f, orr - ol) * Math.max(0f, ob - ot);
                                float existingArea = eb.width() * eb.height();
                                float minArea = Math.min(candidateArea, existingArea);
                                if (minArea > 0f && interArea / minArea >= 0.20f) {
                                    if (candidateArea > existingArea) {
                                        int cropX = Math.max(0, Math.round(left * srcW));
                                        int cropY = Math.max(0, Math.round(top * srcH));
                                        int cropW = Math.min(Math.round(bw * srcW), srcW - cropX);
                                        int cropH = Math.min(Math.round(bh * srcH), srcH - cropY);
                                        if (cropW > 16 && cropH > 16) {
                                            try {
                                                Bitmap cropped = Bitmap.createBitmap(source, cropX, cropY, cropW, cropH);
                                                if (existing.croppedBitmap != null && !existing.croppedBitmap.isRecycled()) {
                                                    existing.croppedBitmap.recycle();
                                                }
                                                tokens.set(ti, new SmartToken(
                                                        SmartToken.TYPE_IMAGE,
                                                        candidateRect,
                                                        null,
                                                        cropped));
                                            } catch (Throwable ignored) {}
                                        }
                                    }
                                    merged = true;
                                    break;
                                }
                            }
                        }
                        if (merged) continue;

                        int cropX = Math.max(0, Math.round(left * srcW));
                        int cropY = Math.max(0, Math.round(top * srcH));
                        int cropW = Math.min(Math.round(bw * srcW), srcW - cropX);
                        int cropH = Math.min(Math.round(bh * srcH), srcH - cropY);
                        Bitmap cropped = null;
                        if (cropW > 16 && cropH > 16) {
                            try {
                                cropped = Bitmap.createBitmap(source, cropX, cropY, cropW, cropH);
                            } catch (Throwable ignored) {}
                        }
                        if (cropped != null) {
                            tokens.add(new SmartToken(
                                    SmartToken.TYPE_IMAGE,
                                    candidateRect,
                                    null,
                                    cropped));
                            imageCount++;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error detecting image regions", t);
        } finally {
            if (thumb != null && !thumb.isRecycled()) {
                thumb.recycle();
            }
        }
    }

    /**
     * Counts how many of the 4 candidate edges (left, right, top, bottom) border either
     * the screen edge or a uniform exterior app background (low luminance variance).
     */
    private int countBoundedEdges(
            int[] pixels, int w, int h, int left, int top, int right, int bottom) {
        int bounded = 0;
        // Left edge
        if (left <= Math.max(4, w / 25)) {
            bounded++;
        } else {
            int sx = Math.max(0, left - 4);
            if (isVerticalStripUniform(pixels, w, sx, top, bottom)) bounded++;
        }
        // Right edge
        if (right >= w - Math.max(4, w / 25)) {
            bounded++;
        } else {
            int sx = Math.min(w - 1, right + 3);
            if (isVerticalStripUniform(pixels, w, sx, top, bottom)) bounded++;
        }
        // Top edge
        if (top <= Math.max(6, h / 16)) {
            bounded++;
        } else {
            int sy = Math.max(0, top - 4);
            if (isHorizontalStripUniform(pixels, w, sy, left, right)) bounded++;
        }
        // Bottom edge
        if (bottom >= h - Math.max(6, h / 16)) {
            bounded++;
        } else {
            int sy = Math.min(h - 1, bottom + 3);
            if (isHorizontalStripUniform(pixels, w, sy, left, right)) bounded++;
        }
        return bounded;
    }

    private boolean isVerticalStripUniform(int[] pixels, int w, int x, int top, int bottom) {
        long sum = 0, sumSq = 0;
        int cnt = 0;
        for (int y = top; y < bottom; y += 2) {
            int px = pixels[y * w + x];
            int lum = (Color.red(px) * 2 + Color.green(px) * 5 + Color.blue(px)) >> 3;
            sum += lum;
            sumSq += (long) lum * lum;
            cnt++;
        }
        if (cnt < 3) return false;
        float mean = (float) sum / cnt;
        float var = ((float) sumSq / cnt) - mean * mean;
        return var < 220f;
    }

    private boolean isHorizontalStripUniform(int[] pixels, int w, int y, int left, int right) {
        long sum = 0, sumSq = 0;
        int cnt = 0;
        int ro = y * w;
        for (int x = left; x < right; x += 2) {
            int px = pixels[ro + x];
            int lum = (Color.red(px) * 2 + Color.green(px) * 5 + Color.blue(px)) >> 3;
            sum += lum;
            sumSq += (long) lum * lum;
            cnt++;
        }
        if (cnt < 3) return false;
        float mean = (float) sum / cnt;
        float var = ((float) sumSq / cnt) - mean * mean;
        return var < 220f;
    }

    private void runDetInference(
            @NonNull Interpreter det,
            @NonNull int[] detOutShape,
            @NonNull Object detInputObj,
            @NonNull float[][] prob) {
        if (detOutShape.length == 3) {
            float[][][] detOut = new float[1][DET_SIZE][DET_SIZE];
            det.run(detInputObj, detOut);
            for (int y = 0; y < DET_SIZE; y++) {
                System.arraycopy(detOut[0][y], 0, prob[y], 0, DET_SIZE);
            }
        } else if (detOutShape.length == 4 && detOutShape[1] == 1) {
            float[][][][] detOut = new float[1][1][DET_SIZE][DET_SIZE];
            det.run(detInputObj, detOut);
            for (int y = 0; y < DET_SIZE; y++) {
                System.arraycopy(detOut[0][0][y], 0, prob[y], 0, DET_SIZE);
            }
        } else {
            float[][][][] detOut = new float[1][DET_SIZE][DET_SIZE][1];
            det.run(detInputObj, detOut);
            for (int y = 0; y < DET_SIZE; y++) {
                for (int x = 0; x < DET_SIZE; x++) {
                    prob[y][x] = detOut[0][y][x][0];
                }
            }
        }
    }

    private boolean runTfliteOcr(@NonNull Bitmap source, @NonNull List<SmartToken> outTokens) {
        if (mDetInterpreter == null || mRecInterpreter == null || mDict.isEmpty()) {
            return false;
        }
        Bitmap scaledBmp = null;
        Bitmap detBmp = null;
        try {
            int srcW = source.getWidth();
            int srcH = source.getHeight();
            float scale = Math.min((float) DET_SIZE / srcW, (float) DET_SIZE / srcH);
            int scaledW = Math.max(1, Math.round(srcW * scale));
            int scaledH = Math.max(1, Math.round(srcH * scale));

            scaledBmp = Bitmap.createScaledBitmap(source, scaledW, scaledH, true);
            detBmp = Bitmap.createBitmap(DET_SIZE, DET_SIZE, Bitmap.Config.ARGB_8888);
            Canvas detCanvas = new Canvas(detBmp);
            detCanvas.drawColor(Color.BLACK);
            detCanvas.drawBitmap(scaledBmp, 0f, 0f, null);
            scaledBmp.recycle();
            scaledBmp = null;

            int[] detPixels = new int[DET_SIZE * DET_SIZE];
            detBmp.getPixels(detPixels, 0, DET_SIZE, 0, 0, DET_SIZE, DET_SIZE);

            int[] detInShape = mDetInterpreter.getInputTensor(0).shape();
            boolean detNhwc = !(detInShape.length == 4 && detInShape[1] == 3);
            if (detInShape.length == 4 && (detInShape[1] != (detNhwc ? DET_SIZE : 3)
                    || detInShape[2] != DET_SIZE
                    || detInShape[3] != (detNhwc ? 3 : DET_SIZE))) {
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
            float[][] prob = new float[DET_SIZE][DET_SIZE];
            try {
                runDetInference(mDetInterpreter, detOutShape, detInputObj, prob);
            } catch (Throwable runErr) {
                Log.w(TAG, "LiteRT: Det run failed, falling back to CPU (no XNNPACK)", runErr);
                Interpreter fallbackDet = loadCpuInterpreter(MODEL_DET, false);
                if (fallbackDet != null) {
                    mDetInterpreter.close();
                    mDetInterpreter = fallbackDet;
                    int[] fbShape = mDetInterpreter.getInputTensor(0).shape();
                    boolean fbNhwc = !(fbShape.length == 4 && fbShape[1] == 3);
                    if (fbShape.length == 4 && (fbShape[1] != (fbNhwc ? DET_SIZE : 3)
                            || fbShape[2] != DET_SIZE
                            || fbShape[3] != (fbNhwc ? 3 : DET_SIZE))) {
                        mDetInterpreter.resizeInput(0, fbNhwc
                                ? new int[]{1, DET_SIZE, DET_SIZE, 3}
                                : new int[]{1, 3, DET_SIZE, DET_SIZE});
                        mDetInterpreter.allocateTensors();
                    }
                    detOutShape = mDetInterpreter.getOutputTensor(0).shape();
                    runDetInference(mDetInterpreter, detOutShape, detInputObj, prob);
                } else {
                    throw runErr;
                }
            }

            boolean[] visited = new boolean[scaledH * scaledW];
            int[] queue = new int[scaledH * scaledW];

            int detectedCount = 0;
            for (int sy = 0; sy < scaledH && detectedCount < 60; sy++) {
                for (int sx = 0; sx < scaledW && detectedCount < 60; sx++) {
                    int startIdx = sy * scaledW + sx;
                    if (visited[startIdx] || prob[sy][sx] <= 0.26f) continue;

                    int head = 0;
                    int tail = 0;
                    queue[tail++] = startIdx;
                    visited[startIdx] = true;

                    int minX = sx, maxX = sx, minY = sy, maxY = sy;
                    float probSum = 0f;
                    int count = 0;

                    while (head < tail) {
                        int idx = queue[head++];
                        int cy = idx / scaledW;
                        int cx = idx % scaledW;
                        probSum += prob[cy][cx];
                        count++;
                        if (cx < minX) minX = cx;
                        if (cx > maxX) maxX = cx;
                        if (cy < minY) minY = cy;
                        if (cy > maxY) maxY = cy;

                        if (cx + 1 < scaledW && !visited[idx + 1] && prob[cy][cx + 1] > 0.26f) {
                            visited[idx + 1] = true;
                            queue[tail++] = idx + 1;
                        }
                        if (cx - 1 >= 0 && !visited[idx - 1] && prob[cy][cx - 1] > 0.26f) {
                            visited[idx - 1] = true;
                            queue[tail++] = idx - 1;
                        }
                        if (cy + 1 < scaledH && !visited[idx + scaledW] && prob[cy + 1][cx] > 0.26f) {
                            visited[idx + scaledW] = true;
                            queue[tail++] = idx + scaledW;
                        }
                        if (cy - 1 >= 0 && !visited[idx - scaledW] && prob[cy - 1][cx] > 0.26f) {
                            visited[idx - scaledW] = true;
                            queue[tail++] = idx - scaledW;
                        }
                    }

                    int bw = maxX - minX + 1;
                    int bh = maxY - minY + 1;
                    if (bw < 4 || bh < 3 || (probSum / count) < 0.40f) continue;
                    // Skip tall/square non-text shapes (icons, stickers, drawings like a shark fin)
                    if (bh > scaledH * 0.055f && bw < bh * 1.15f) continue;

                    // Unshrink DBNet box & map back to full-resolution source bitmap
                    int padX = Math.max(3, Math.round(0.45f * bh));
                    int padY = Math.max(2, Math.round(0.35f * bh));
                    float normL = Math.max(0f, (float) (minX - padX) / scaledW);
                    float normT = Math.max(0f, (float) (minY - padY) / scaledH);
                    float normR = Math.min(1f, (float) (maxX + 1 + padX) / scaledW);
                    float normB = Math.min(1f, (float) (maxY + 1 + padY) / scaledH);
                    if (normT < 0.035f || normB > 0.95f) continue;

                    outTokens.add(new SmartToken(
                            SmartToken.TYPE_TEXT,
                            new RectF(normL, normT, normR, normB),
                            null,
                            null));
                    detectedCount++;
                }
            }
            return detectedCount > 0;
        } catch (Throwable t) {
            Log.w(TAG, "LiteRT: PP-OCRv5 inference failed", t);
            return false;
        } finally {
            if (scaledBmp != null && !scaledBmp.isRecycled()) {
                scaledBmp.recycle();
            }
            if (detBmp != null && !detBmp.isRecycled()) {
                detBmp.recycle();
            }
        }
    }

    @Nullable
    private String recognizeLine(@NonNull Bitmap sourceBmp, int x, int y, int w, int h) {
        if (mRecInterpreter == null || w <= 0 || h <= 0) return null;
        Bitmap crop = null;
        Bitmap resized = null;
        try {
            crop = Bitmap.createBitmap(sourceBmp, x, y, w, h);
            int rw = Math.max(1, Math.min(REC_W, Math.round((float) REC_H * w / h)));
            resized = Bitmap.createScaledBitmap(crop, rw, REC_H, true);

            int[] pixels = new int[rw * REC_H];
            resized.getPixels(pixels, 0, rw, 0, 0, rw, REC_H);

            int[] recInShape = mRecInterpreter.getInputTensor(0).shape();
            boolean recNhwc = !(recInShape.length == 4 && recInShape[1] == 3);
            if (recInShape.length == 4 && (recInShape[1] != (recNhwc ? REC_H : 3)
                    || recInShape[2] != (recNhwc ? REC_W : REC_H)
                    || recInShape[3] != (recNhwc ? 3 : REC_W))) {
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
            int actualTimeSteps = actualRecOutShape.length >= 2 && actualRecOutShape[1] > 0 ? actualRecOutShape[1] : 40;
            int actualVocabSize = actualRecOutShape.length >= 3 && actualRecOutShape[2] > 0 ? actualRecOutShape[2] : 18385;
            float[][][] recOutput = new float[1][actualTimeSteps][actualVocabSize];
            try {
                mRecInterpreter.run(recInputObj, recOutput);
            } catch (Throwable recRunErr) {
                Log.w(TAG, "LiteRT: Rec run failed, falling back to CPU (no XNNPACK)", recRunErr);
                Interpreter fallbackRec = loadCpuInterpreter(MODEL_REC, false);
                if (fallbackRec != null) {
                    mRecInterpreter.close();
                    mRecInterpreter = fallbackRec;
                    int[] fbIn = mRecInterpreter.getInputTensor(0).shape();
                    boolean fbNhwc = !(fbIn.length == 4 && fbIn[1] == 3);
                    if (fbIn.length == 4 && (fbIn[1] != (fbNhwc ? REC_H : 3)
                            || fbIn[2] != (fbNhwc ? REC_W : REC_H)
                            || fbIn[3] != (fbNhwc ? 3 : REC_W))) {
                        mRecInterpreter.resizeInput(0, fbNhwc
                                ? new int[]{1, REC_H, REC_W, 3}
                                : new int[]{1, 3, REC_H, REC_W});
                        mRecInterpreter.allocateTensors();
                    }
                    actualRecOutShape = mRecInterpreter.getOutputTensor(0).shape();
                    actualTimeSteps = actualRecOutShape.length >= 2 && actualRecOutShape[1] > 0 ? actualRecOutShape[1] : 40;
                    actualVocabSize = actualRecOutShape.length >= 3 && actualRecOutShape[2] > 0 ? actualRecOutShape[2] : 18385;
                    recOutput = new float[1][actualTimeSteps][actualVocabSize];
                    mRecInterpreter.run(recInputObj, recOutput);
                } else {
                    throw recRunErr;
                }
            }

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
                    String ch = mDict.get(bestId);
                    if (isBasicTextChar(ch)) {
                        sb.append(ch);
                    }
                }
                prevId = bestId;
            }
            String result = sb.toString().trim();
            return hasAlphaNumeric(result) ? result : "";
        } finally {
            if (resized != null && !resized.isRecycled()) resized.recycle();
            if (crop != null && !crop.isRecycled()) crop.recycle();
        }
    }

    private static boolean isBasicTextChar(@Nullable String s) {
        if (s == null || s.isEmpty()) return false;
        int cp = s.codePointAt(0);
        // Basic ASCII printable (letters, digits, punctuation, space) + Latin-1 Supplement (accents, ñ, ¿, ¡)
        return (cp >= 0x20 && cp <= 0x7E) || (cp >= 0xA0 && cp <= 0xFF);
    }

    private static boolean hasAlphaNumeric(@NonNull String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) return true;
        }
        return false;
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
                    ClipData clipData = new ClipData(
                            new android.content.ClipDescription("content", new String[]{"image/png"}),
                            new ClipData.Item(contentUri));
                    Intent shareIntent = new Intent(Intent.ACTION_SEND);
                    shareIntent.setType("image/png");
                    shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
                    shareIntent.setClipData(clipData);
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    Intent chooser = Intent.createChooser(shareIntent, "Compartir imagen");
                    chooser.setClipData(clipData);
                    chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    mMainHandler.post(() -> mContext.startActivity(chooser));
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
