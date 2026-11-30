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

package com.android.launcher3.graphics

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherPrefs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

object IconBurstEffect {
    const val PREF_UNINSTALL_EFFECT = "pref_uninstall_effect"

    private const val MODE_NONE = 0
    private const val MODE_HYPEROS_PARTICLES = 1
    private const val MODE_SHATTER = 2
    private const val MODE_VORTEX = 3
    private const val MODE_DISINTEGRATE = 4
    private const val MODE_NINJA_SLASH = 5
    private const val MODE_PIZZA_SLICE = 6
    private const val MODE_BLACK_HOLE = 7
    private const val MODE_BUBBLE_POP = 8
    private const val MODE_GLITCH = 9
    private const val MODE_BURN_ASH = 10
    private const val MODE_THANOS_SNAP = 11
    private const val MODE_BASKET_SLINGSHOT = 12
    private const val MODE_TRASH_TOSS = 13
    private const val MODE_SHREDDER = 14
    private const val MODE_UFO_ABDUCTION = 15

    @JvmStatic
    fun isSlingshotMode(context: Context): Boolean = false

    @JvmStatic
    fun launchSlingshotDelete(
        launcher: Launcher,
        iconBitmap: Bitmap?,
        onScored: Runnable,
        onCancelled: Runnable,
    ) {
        val dragLayer = launcher.dragLayer
        if (dragLayer == null || dragLayer.width <= 0 || dragLayer.height <= 0) {
            onScored.run()
            return
        }
        val mode = LauncherPrefs.getPrefs(launcher)
            .getString(PREF_UNINSTALL_EFFECT, "1")
            ?.toIntOrNull() ?: MODE_BASKET_SLINGSHOT
        val softIcon = toSoftwareBitmap(iconBitmap)
        val sampledColors = sampleColors(softIcon)
        val density = launcher.resources.displayMetrics.density
        val overlay = SlingshotOverlayView(
            context = launcher,
            iconBitmap = softIcon,
            colors = sampledColors,
            density = density,
            isTrashBin = (mode == MODE_TRASH_TOSS),
            onScored = {
                dragLayer.removeView(it)
                onScored.run()
            },
            onCancelled = {
                dragLayer.removeView(it)
                onCancelled.run()
            },
        )
        dragLayer.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        overlay.requestFocus()
    }

    @JvmStatic
    fun trigger(
        launcher: Launcher,
        anchorView: View?,
        centerX: Float? = null,
        centerY: Float? = null,
        iconBitmap: Bitmap? = null,
    ) {
        val mode = LauncherPrefs.getPrefs(launcher)
            .getString(PREF_UNINSTALL_EFFECT, "1")
            ?.toIntOrNull() ?: MODE_HYPEROS_PARTICLES
        if (mode == MODE_NONE) return

        val dragLayer = launcher.dragLayer ?: return
        val dragLoc = IntArray(2)
        dragLayer.getLocationOnScreen(dragLoc)

        var cx = centerX
        var cy = centerY
        if ((cx == null || cy == null) && anchorView != null) {
            val loc = IntArray(2)
            anchorView.getLocationOnScreen(loc)
            if (anchorView is com.android.launcher3.BubbleTextView) {
                val iconBounds = Rect()
                anchorView.getIconBounds(iconBounds)
                cx = loc[0] - dragLoc[0] + iconBounds.exactCenterX() * anchorView.scaleX
                cy = loc[1] - dragLoc[1] + iconBounds.exactCenterY() * anchorView.scaleY
            } else {
                cx = loc[0] - dragLoc[0] + (anchorView.width * anchorView.scaleX) * 0.5f
                cy = loc[1] - dragLoc[1] + (anchorView.height * anchorView.scaleY) * 0.5f
            }
        }
        val burstX = cx ?: (dragLayer.width * 0.5f)
        val burstY = cy ?: (dragLayer.height * 0.35f)

        triggerHaptics(launcher, dragLayer, mode)

        val rawIcon = iconBitmap
            ?: (anchorView?.tag as? com.android.launcher3.model.data.ItemInfoWithIcon)?.bitmap?.icon
            ?: captureViewBitmap(anchorView)
        val capturedIcon = toSoftwareBitmap(rawIcon) ?: captureViewBitmap(anchorView)
        val sampledColors = sampleColors(capturedIcon)
        val density = launcher.resources.displayMetrics.density
        val overlay = BurstOverlayView(
            context = launcher,
            centerX = burstX,
            centerY = burstY,
            mode = mode,
            colors = sampledColors,
            iconBitmap = capturedIcon,
            density = density,
        )
        dragLayer.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        overlay.start {
            dragLayer.removeView(overlay)
        }

        animateNearbyIcons(launcher, anchorView, burstX, burstY, dragLoc, density, mode)
    }

    private fun triggerHaptics(context: Context, fallbackView: View, mode: Int) {
        val vibrated = runCatching {
            val vibrator = context.getSystemService(Vibrator::class.java) ?: return@runCatching false
            if (!vibrator.hasVibrator()) return@runCatching false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val comp = VibrationEffect.startComposition()
                when (mode) {
                    MODE_SHATTER, MODE_NINJA_SLASH, MODE_PIZZA_SLICE -> {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.95f)
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, 0.70f, 45)
                    }
                    MODE_BLACK_HOLE, MODE_VORTEX, MODE_UFO_ABDUCTION -> {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.65f)
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.95f, 110)
                    }
                    MODE_SHREDDER -> {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f)
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f, 55)
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.85f, 55)
                    }
                    else -> {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.80f)
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.90f, 35)
                    }
                }
                vibrator.vibrate(comp.compose())
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(28L, 210))
            }
            true
        }.getOrDefault(false)
        if (!vibrated) {
            fallbackView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        }
    }

    private fun captureViewBitmap(view: View?): Bitmap? {
        if (view == null || view.width <= 0 || view.height <= 0) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            bmp
        }.getOrNull()
    }

    private fun toSoftwareBitmap(bitmap: Bitmap?): Bitmap? {
        if (bitmap == null || bitmap.isRecycled) return null
        if (bitmap.config != Bitmap.Config.HARDWARE) return bitmap
        return runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    }

    private fun sampleColors(bitmap: Bitmap?): IntArray {
        val fallback = intArrayOf(
            Color.WHITE,
            Color.parseColor("#60A5FA"),
            Color.parseColor("#34D399"),
            Color.parseColor("#F472B6"),
            Color.parseColor("#FBBF24"),
        )
        val soft = toSoftwareBitmap(bitmap)
        if (soft == null || soft.width <= 0 || soft.height <= 0) return fallback
        val vibrant = ArrayList<Int>(64)
        val nonTransparent = ArrayList<Int>(64)
        val hsv = FloatArray(3)
        val stepX = (soft.width / 14).coerceAtLeast(1)
        val stepY = (soft.height / 14).coerceAtLeast(1)
        var y = stepY / 2
        while (y < soft.height) {
            var x = stepX / 2
            while (x < soft.width) {
                val pixel = soft.getPixel(x, y)
                if (Color.alpha(pixel) > 140) {
                    nonTransparent.add(pixel)
                    Color.colorToHSV(pixel, hsv)
                    if (hsv[1] >= 0.22f && hsv[2] >= 0.18f) {
                        vibrant.add(pixel)
                    }
                }
                x += stepX
            }
            y += stepY
        }
        return when {
            vibrant.isNotEmpty() -> vibrant.toIntArray()
            nonTransparent.isNotEmpty() -> nonTransparent.toIntArray()
            else -> fallback
        }
    }

    @JvmStatic
    fun collectVisibleAppIconViews(launcher: Launcher): List<View> {
        val result = ArrayList<View>(32)
        if (launcher.isInState(com.android.launcher3.LauncherState.ALL_APPS)) {
            val appsView = launcher.appsView ?: return result
            fun collectFrom(vg: ViewGroup) {
                if (vg.visibility != View.VISIBLE) return
                for (i in 0 until vg.childCount) {
                    val child = vg.getChildAt(i) ?: continue
                    if (child.visibility != View.VISIBLE || !child.isAttachedToWindow || child.width <= 0) continue
                    if (child.tag is com.android.launcher3.model.data.ItemInfo) {
                        result.add(child)
                    } else if (child is ViewGroup) {
                        collectFrom(child)
                    }
                }
            }
            collectFrom(appsView)
        } else {
            val workspace = launcher.workspace
            if (workspace != null) {
                val currentPage = workspace.currentPage
                (workspace.getPageAt(currentPage) as? CellLayout)?.shortcutsAndWidgets?.let { sw ->
                    for (i in 0 until sw.childCount) {
                        sw.getChildAt(i)?.let { if (it.visibility == View.VISIBLE && it.width > 0) result.add(it) }
                    }
                }
            }
            launcher.hotseat?.shortcutsAndWidgets?.let { hs ->
                for (i in 0 until hs.childCount) {
                    hs.getChildAt(i)?.let { if (it.visibility == View.VISIBLE && it.width > 0) result.add(it) }
                }
            }
        }
        return result
    }

    private fun animateNearbyIcons(
        launcher: Launcher,
        excludedView: View?,
        burstX: Float,
        burstY: Float,
        dragLoc: IntArray,
        density: Float,
        mode: Int,
    ) {
        val isPull = mode == MODE_BLACK_HOLE || mode == MODE_VORTEX || mode == MODE_UFO_ABDUCTION
        val isBlackHole = mode == MODE_BLACK_HOLE
        val isShockwave = mode == MODE_SHATTER || mode == MODE_BUBBLE_POP || mode == MODE_GLITCH || mode == MODE_HYPEROS_PARTICLES
        val maxRadius = if (isBlackHole) 300f * density else 250f * density
        val pushPx = when {
            isBlackHole -> 30f * density
            isPull -> 18f * density
            isShockwave -> 16f * density
            else -> 9f * density
        }
        val candidates = collectVisibleAppIconViews(launcher)
        val targetLoc = IntArray(2)
        for ((idx, child) in candidates.withIndex()) {
            if (child === excludedView || child.visibility != View.VISIBLE) continue
            child.getLocationOnScreen(targetLoc)
            val ix = targetLoc[0] - dragLoc[0] + child.width * 0.5f
            val iy = targetLoc[1] - dragLoc[1] + child.height * 0.5f
            val dx = ix - burstX
            val dy = iy - burstY
            val dist = hypot(dx, dy)
            if (dist > maxRadius || dist < 1f) continue

            val falloff = (1f - dist / maxRadius).coerceIn(0.20f, 1f)
            val nx = dx / dist
            val ny = dy / dist
            val baseTx = child.translationX
            val baseTy = child.translationY
            val baseRot = child.rotation
            val baseSx = child.scaleX
            val baseSy = child.scaleY
            val sign = if (idx % 2 == 0) 1f else -1f

            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = when {
                    isBlackHole -> 1250L
                    isPull -> 720L
                    else -> 380L
                }
                if (isShockwave) {
                    startDelay = ((dist / maxRadius) * 75L).toLong()
                }
                addUpdateListener { anim ->
                    val t = anim.animatedFraction
                    if (isPull) {
                        val pull = if (t < 0.62f) {
                            sin((t / 0.62f).coerceIn(0f, 1f) * PI * 0.5).toFloat()
                        } else {
                            val inv = 1f - ((t - 0.62f) / 0.38f).coerceIn(0f, 1f)
                            inv * inv
                        }
                        val swirl = if (mode == MODE_VORTEX || isBlackHole) 10f * density * pull * falloff else 0f
                        val lift = if (mode == MODE_UFO_ABDUCTION) -12f * density * pull * falloff else 0f
                        child.translationX = baseTx - nx * pushPx * pull * falloff - ny * swirl
                        child.translationY = baseTy - ny * pushPx * pull * falloff + nx * swirl + lift
                        child.rotation = baseRot + sign * 9f * pull * falloff
                        val shrink = 1f - (if (isBlackHole) 0.15f else 0.08f) * pull * falloff
                        child.scaleX = baseSx * shrink
                        child.scaleY = baseSy * shrink
                    } else {
                        val decay = 1f - t
                        val wave = sin(t * PI * 3.5).toFloat() * decay
                        val impulse = sin(t * PI).toFloat() * falloff
                        child.translationX = baseTx + nx * pushPx * impulse + wave * 4f * density * falloff
                        child.translationY = baseTy + ny * pushPx * impulse + wave * 3f * density * falloff
                        child.rotation = baseRot + wave * 8.5f * falloff * sign
                        val pulseScale = 1f + (if (isShockwave) 0.07f else 0.04f) * impulse
                        child.scaleX = baseSx * pulseScale
                        child.scaleY = baseSy * pulseScale
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        child.translationX = baseTx
                        child.translationY = baseTy
                        child.rotation = baseRot
                        child.scaleX = baseSx
                        child.scaleY = baseSy
                    }
                })
                start()
            }
        }
    }

    private data class Particle(
        val angle: Float,
        val speed: Float,
        val size: Float,
        val spinSpeed: Float,
        val color: Int,
        val startOffsetX: Float,
        val startOffsetY: Float,
        val driftBias: Float,
        val fadeRate: Float,
    )

    private data class IconShard(
        val srcRect: Rect,
        val relCenterX: Float,
        val relCenterY: Float,
        val width: Float,
        val height: Float,
        val vx: Float,
        val vy: Float,
        val spinSpeed: Float,
        val gravity: Float,
    )

    private class BurstOverlayView(
        context: Context,
        private val centerX: Float,
        private val centerY: Float,
        private val mode: Int,
        colors: IntArray,
        private val iconBitmap: Bitmap?,
        private val density: Float,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3.5f * density
        }
        private val particles: List<Particle>
        private val shards: List<IconShard>
        private val clipPath = Path()
        private var progress = 0f
        private val iconW = (iconBitmap?.width?.toFloat() ?: (56f * density)).coerceIn(40f * density, 88f * density)
        private val iconH = (iconBitmap?.height?.toFloat() ?: (56f * density)).coerceIn(40f * density, 88f * density)
        private val primaryColor = colors.firstOrNull() ?: Color.parseColor("#60A5FA")

        init {
            isClickable = false
            isFocusable = false
            val spread = 26f * density
            val count = when (mode) {
                MODE_HYPEROS_PARTICLES -> 88
                MODE_DISINTEGRATE, MODE_BURN_ASH -> 76
                MODE_THANOS_SNAP -> 115
                else -> 52
            }
            particles = List(count) { idx ->
                val randAngle = Random.nextFloat() * (2f * PI.toFloat())
                Particle(
                    angle = randAngle,
                    speed = (50f + Random.nextFloat() * 190f) * density,
                    size = (2.0f + Random.nextFloat() * 5.0f) * density,
                    spinSpeed = (Random.nextFloat() - 0.5f) * 480f,
                    color = colors[Random.nextInt(colors.size)],
                    startOffsetX = (Random.nextFloat() - 0.5f) * spread,
                    startOffsetY = (Random.nextFloat() - 0.5f) * spread,
                    driftBias = (Random.nextFloat() - 0.5f) * 70f * density,
                    fadeRate = 0.75f + Random.nextFloat() * 0.55f,
                )
            }

            if (mode == MODE_SHATTER && iconBitmap != null) {
                val cols = 5
                val rows = 5
                val cw = iconBitmap.width / cols.toFloat()
                val ch = iconBitmap.height / rows.toFloat()
                val scaleToViewX = iconW / iconBitmap.width.coerceAtLeast(1)
                val scaleToViewY = iconH / iconBitmap.height.coerceAtLeast(1)
                val list = ArrayList<IconShard>(cols * rows)
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val sx = (c * cw).toInt()
                        val sy = (r * ch).toInt()
                        val ex = ((c + 1) * cw).toInt().coerceAtMost(iconBitmap.width)
                        val ey = ((r + 1) * ch).toInt().coerceAtMost(iconBitmap.height)
                        val rcx = (c + 0.5f - cols * 0.5f) * cw * scaleToViewX
                        val rcy = (r + 0.5f - rows * 0.5f) * ch * scaleToViewY
                        list.add(
                            IconShard(
                                srcRect = Rect(sx, sy, ex, ey),
                                relCenterX = rcx,
                                relCenterY = rcy,
                                width = (ex - sx) * scaleToViewX,
                                height = (ey - sy) * scaleToViewY,
                                vx = (rcx * 3.8f + (Random.nextFloat() - 0.5f) * 160f) * density,
                                vy = (rcy * 2.2f - 85f - Random.nextFloat() * 170f) * density,
                                spinSpeed = (Random.nextFloat() - 0.5f) * 620f,
                                gravity = (640f + Random.nextFloat() * 480f) * density,
                            )
                        )
                    }
                }
                shards = list
            } else {
                shards = emptyList()
            }
        }

        fun start(onEnd: () -> Unit) {
            val animDuration = when (mode) {
                MODE_THANOS_SNAP -> 1350L
                MODE_BLACK_HOLE -> 1250L
                MODE_UFO_ABDUCTION -> 1150L
                MODE_SHREDDER -> 1050L
                MODE_BURN_ASH -> 960L
                MODE_HYPEROS_PARTICLES -> 920L
                MODE_SHATTER -> 760L
                MODE_NINJA_SLASH, MODE_PIZZA_SLICE -> 620L
                else -> 560L
            }
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = animDuration
                interpolator = if (mode == MODE_SHATTER || mode == MODE_BLACK_HOLE ||
                    mode == MODE_THANOS_SNAP || mode == MODE_SHREDDER || mode == MODE_UFO_ABDUCTION
                ) {
                    LinearInterpolator()
                } else {
                    DecelerateInterpolator(1.25f)
                }
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        onEnd()
                    }
                })
                start()
            }
        }

        private fun drawIconOrTile(canvas: Canvas, src: Rect?, dst: RectF, p: Paint) {
            if (iconBitmap != null) {
                canvas.drawBitmap(iconBitmap, src, dst, p)
            } else {
                p.color = primaryColor
                canvas.drawRoundRect(dst, 14f * density, 14f * density, p)
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val t = progress
            when {
                mode == MODE_SHATTER && shards.isNotEmpty() -> {
                    // Explosive flash + shockwave ring + 5x5 flying icon shards + debris sparks
                    if (t < 0.28f) {
                        val ft = (t / 0.28f).coerceIn(0f, 1f)
                        fxPaint.style = Paint.Style.STROKE
                        fxPaint.strokeWidth = 4f * density * (1f - ft)
                        fxPaint.color = primaryColor
                        fxPaint.alpha = (210 * (1f - ft)).toInt().coerceIn(0, 255)
                        canvas.drawCircle(centerX, centerY, iconW * (0.4f + ft * 1.4f), fxPaint)
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.WHITE
                        fxPaint.alpha = (160 * (1f - ft) * (1f - ft)).toInt().coerceIn(0, 255)
                        canvas.drawCircle(centerX, centerY, iconW * 0.55f * (1f - ft * 0.5f), fxPaint)
                    }
                    for (p in particles) {
                        val pt = (t * p.fadeRate).coerceIn(0f, 1f)
                        val a = (1f - pt * pt).coerceIn(0f, 1f)
                        if (a <= 0.02f) continue
                        val px = centerX + cos(p.angle) * p.speed * 1.15f * t
                        val py = centerY + sin(p.angle) * p.speed * 1.15f * t + 140f * density * t * t
                        paint.color = p.color
                        paint.alpha = (195 * a).toInt().coerceIn(0, 255)
                        canvas.drawCircle(px, py, p.size * 0.55f * (1f - pt * 0.5f), paint)
                    }
                    val alphaFrac = (1f - t * t * 0.85f).coerceIn(0f, 1f)
                    paint.alpha = (255 * alphaFrac).toInt()
                    for (s in shards) {
                        val px = centerX + s.relCenterX + s.vx * t
                        val py = centerY + s.relCenterY + s.vy * t + 0.5f * s.gravity * t * t
                        canvas.save()
                        canvas.translate(px, py)
                        canvas.rotate(s.spinSpeed * t)
                        val dst = RectF(-s.width * 0.5f, -s.height * 0.5f, s.width * 0.5f, s.height * 0.5f)
                        drawIconOrTile(canvas, s.srcRect, dst, paint)
                        canvas.restore()
                    }
                }
                mode == MODE_NINJA_SLASH -> {
                    val alphaFrac = (1f - t * t).coerceIn(0f, 1f)
                    paint.alpha = (255 * alphaFrac).toInt()
                    val halfW = iconW * 0.5f
                    val halfH = iconH * 0.5f
                    val dx = 68f * density * t
                    val dy = 48f * density * t
                    val dst = RectF(-halfW, -halfH, halfW, halfH)

                    // Top-left half (diagonal 45 deg)
                    canvas.save()
                    canvas.translate(centerX - dx, centerY - dy)
                    canvas.rotate(-12f * t)
                    clipPath.reset()
                    clipPath.moveTo(-halfW, -halfH)
                    clipPath.lineTo(halfW, -halfH)
                    clipPath.lineTo(-halfW, halfH)
                    clipPath.close()
                    canvas.clipPath(clipPath)
                    drawIconOrTile(canvas, null, dst, paint)
                    canvas.restore()

                    // Bottom-right half
                    canvas.save()
                    canvas.translate(centerX + dx, centerY + dy)
                    canvas.rotate(12f * t)
                    clipPath.reset()
                    clipPath.moveTo(halfW, -halfH)
                    clipPath.lineTo(halfW, halfH)
                    clipPath.lineTo(-halfW, halfH)
                    clipPath.close()
                    canvas.clipPath(clipPath)
                    drawIconOrTile(canvas, null, dst, paint)
                    canvas.restore()

                    // Bright ninja slash flash at start
                    if (t < 0.35f) {
                        slashPaint.alpha = (255 * (1f - t / 0.35f)).toInt().coerceIn(0, 255)
                        val slashLen = hypot(iconW, iconH) * 0.72f
                        canvas.drawLine(
                            centerX - slashLen * 0.7f,
                            centerY + slashLen * 0.7f,
                            centerX + slashLen * 0.7f,
                            centerY - slashLen * 0.7f,
                            slashPaint,
                        )
                    }
                }
                mode == MODE_PIZZA_SLICE -> {
                    val alphaFrac = (1f - t * t).coerceIn(0f, 1f)
                    paint.alpha = (255 * alphaFrac).toInt()
                    val halfW = iconW * 0.5f
                    val halfH = iconH * 0.5f
                    val radius = hypot(halfW, halfH) * 1.25f
                    val dst = RectF(-halfW, -halfH, halfW, halfH)
                    val slices = 8
                    val stepAngle = (2f * PI.toFloat()) / slices
                    for (i in 0 until slices) {
                        val a0 = i * stepAngle
                        val a1 = (i + 1) * stepAngle
                        val mid = (a0 + a1) * 0.5f
                        val distOut = 76f * density * t
                        canvas.save()
                        canvas.translate(centerX + cos(mid) * distOut, centerY + sin(mid) * distOut)
                        canvas.rotate((if (i % 2 == 0) 1f else -1f) * 18f * t)
                        clipPath.reset()
                        clipPath.moveTo(0f, 0f)
                        clipPath.lineTo(cos(a0) * radius, sin(a0) * radius)
                        clipPath.lineTo(cos(a1) * radius, sin(a1) * radius)
                        clipPath.close()
                        canvas.clipPath(clipPath)
                        drawIconOrTile(canvas, null, dst, paint)
                        canvas.restore()
                    }
                }
                mode == MODE_BLACK_HOLE -> {
                    val holeScale = when {
                        t < 0.22f -> {
                            val k = (t / 0.22f).coerceIn(0f, 1f)
                            1f - (1f - k) * (1f - k)
                        }
                        t < 0.78f -> 1f + 0.04f * sin((t - 0.22f) * 24f).toFloat()
                else -> {
                            val c = ((t - 0.78f) / 0.22f).coerceIn(0f, 1f)
                            (1f - c * c).coerceAtLeast(0f)
                        }
                    }
                    val holeRadius = (iconW * 0.56f) * holeScale

                    // Tilted Interstellar-style accretion disk behind & around the event horizon
                    canvas.save()
                    canvas.translate(centerX, centerY)
                    canvas.rotate(-22f + t * 28f)
                    canvas.scale(1.48f, 0.44f)
                    fxPaint.style = Paint.Style.STROKE
                    fxPaint.strokeWidth = 10f * density * holeScale
                    fxPaint.color = Color.parseColor("#7C3AED")
                    fxPaint.alpha = (130 * holeScale).toInt().coerceIn(0, 255)
                    canvas.drawCircle(0f, 0f, holeRadius * 1.45f, fxPaint)
                    fxPaint.strokeWidth = 5f * density * holeScale
                    fxPaint.color = Color.parseColor("#F59E0B")
                    fxPaint.alpha = (195 * holeScale).toInt().coerceIn(0, 255)
                    canvas.drawCircle(0f, 0f, holeRadius * 1.25f, fxPaint)
                    canvas.restore()

                    // Gravitational photon rings + pitch-black core
                    fxPaint.style = Paint.Style.STROKE
                    fxPaint.strokeWidth = 7f * density * holeScale
                    fxPaint.color = Color.parseColor("#A855F7")
                    fxPaint.alpha = (190 * holeScale).toInt().coerceIn(0, 255)
                    canvas.drawCircle(centerX, centerY, holeRadius * 1.16f, fxPaint)
                    fxPaint.strokeWidth = 2.6f * density * holeScale
                    fxPaint.color = Color.parseColor("#FDE68A")
                    fxPaint.alpha = (235 * holeScale).toInt().coerceIn(0, 255)
                    canvas.drawCircle(centerX, centerY, holeRadius * 1.03f, fxPaint)
                    fxPaint.style = Paint.Style.FILL
                    fxPaint.color = Color.BLACK
                    fxPaint.alpha = (250 * holeScale).toInt().coerceIn(0, 255)
                    canvas.drawCircle(centerX, centerY, holeRadius, fxPaint)

                    // Swirling matter particles spiraling inward into the singularity
                    for (p in particles) {
                        val pt = ((t * 1.15f + p.fadeRate * 0.15f) % 1f)
                        val r = (1f - pt) * (iconW * 1.15f) * holeScale
                        val theta = p.angle + pt * 7.2f
                        val px = centerX + cos(theta) * r
                        val py = centerY + sin(theta) * r
                        paint.color = p.color
                        paint.alpha = (210 * (1f - pt) * holeScale).toInt().coerceIn(0, 255)
                        canvas.drawCircle(px, py, p.size * 0.65f * (1f - pt * 0.6f), paint)
                    }

                    // App icon pulled along a shrinking spiral into the black hole center
                    if (t < 0.72f) {
                        val suckT = (t / 0.72f).coerceIn(0f, 1f)
                        val ease = suckT * suckT
                        val iconScale = (1f - ease * 0.92f).coerceAtLeast(0.04f)
                        val orbitR = (26f * density) * (1f - suckT)
                        val orbitAngle = suckT * 7.8f
                        val ix = centerX + cos(orbitAngle) * orbitR
                        val iy = centerY + sin(orbitAngle) * orbitR
                        paint.alpha = (255 * (1f - ease * 0.85f)).toInt().coerceIn(0, 255)
                        canvas.save()
                        canvas.translate(ix, iy)
                        canvas.rotate(suckT * 680f)
                        canvas.scale(iconScale, iconScale)
                        val dst = RectF(-iconW * 0.5f, -iconH * 0.5f, iconW * 0.5f, iconH * 0.5f)
                        drawIconOrTile(canvas, null, dst, paint)
                        canvas.restore()
                    }
                }
                mode == MODE_BUBBLE_POP -> {
                    if (t < 0.42f) {
                        val p = (t / 0.42f).coerceIn(0f, 1f)
                        val wobble = sin(p * PI * 3.0).toFloat() * 0.08f * (1f - p)
                        val popScaleX = 1f + 0.28f * sin(p * PI * 0.5).toFloat() + wobble
                        val popScaleY = 1f + 0.28f * sin(p * PI * 0.5).toFloat() - wobble
                        paint.alpha = 255
                        canvas.save()
                        canvas.translate(centerX, centerY)
                        canvas.scale(popScaleX, popScaleY)
                        val dst = RectF(-iconW * 0.5f, -iconH * 0.5f, iconW * 0.5f, iconH * 0.5f)
                        drawIconOrTile(canvas, null, dst, paint)
                        canvas.restore()

                        // Iridescent soap bubble inflating around the icon with specular highlight
                        val bubbleR = iconW * (0.58f + 0.22f * p)
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.parseColor("#38BDF8")
                        fxPaint.alpha = (42 * p).toInt().coerceIn(0, 255)
                        canvas.drawCircle(centerX, centerY, bubbleR, fxPaint)

                        fxPaint.style = Paint.Style.STROKE
                        fxPaint.strokeWidth = 2.6f * density
                        fxPaint.color = Color.parseColor("#F472B6")
                        fxPaint.alpha = (165 * p).toInt().coerceIn(0, 255)
                        canvas.drawCircle(centerX, centerY, bubbleR, fxPaint)

                        fxPaint.strokeWidth = 1.6f * density
                        fxPaint.color = Color.WHITE
                        fxPaint.alpha = (210 * p).toInt().coerceIn(0, 255)
                        canvas.drawCircle(centerX, centerY, bubbleR * 0.98f, fxPaint)

                        // Curved top-left specular reflection arc
                        val arcRect = RectF(
                            centerX - bubbleR * 0.72f,
                            centerY - bubbleR * 0.72f,
                            centerX + bubbleR * 0.72f,
                            centerY + bubbleR * 0.72f,
                        )
                        fxPaint.strokeWidth = 2.8f * density
                        fxPaint.alpha = (230 * p).toInt().coerceIn(0, 255)
                        canvas.drawArc(arcRect, 200f, 65f, false, fxPaint)
                    } else {
                        val pt = ((t - 0.42f) / 0.58f).coerceIn(0f, 1f)
                        val easeOut = 1f - (1f - pt) * (1f - pt)
                        val ringRadius = iconW * (0.78f + easeOut * 1.35f)
                        fxPaint.style = Paint.Style.STROKE
                        fxPaint.strokeWidth = 3.2f * density * (1f - pt)
                        fxPaint.color = Color.parseColor("#7DD3FC")
                        fxPaint.alpha = (220 * (1f - pt)).toInt().coerceIn(0, 255)
                        canvas.drawCircle(centerX, centerY, ringRadius, fxPaint)
                        fxPaint.style = Paint.Style.FILL
                        for (p in particles) {
                            val dist = p.speed * 0.88f * easeOut
                            val px = centerX + cos(p.angle) * dist
                            val py = centerY + sin(p.angle) * dist - 14f * density * pt
                            val dropR = p.size * (1f - pt * 0.45f)
                            paint.color = p.color
                            paint.alpha = (235 * (1f - pt * pt)).toInt().coerceIn(0, 255)
                            canvas.drawCircle(px, py, dropR, paint)
                            if (dropR > 2.8f * density) {
                                paint.color = Color.WHITE
                                paint.alpha = (180 * (1f - pt * pt)).toInt().coerceIn(0, 255)
                                canvas.drawCircle(px - dropR * 0.28f, py - dropR * 0.28f, dropR * 0.28f, paint)
                            }
                        }
                    }
                }
                mode == MODE_GLITCH -> {
                    val bands = 10
                    val bh = (iconBitmap?.height ?: iconH.toInt()) / bands.toFloat()
                    val dh = iconH / bands.toFloat()
                    val alphaFrac = (1f - t * t).coerceIn(0f, 1f)
                    for (i in 0 until bands) {
                        val sy = (i * bh).toInt()
                        val ey = ((i + 1) * bh).toInt().coerceAtMost(iconBitmap?.height ?: iconH.toInt())
                        val jitter = sin(i * 9.7 + t * 48.0).toFloat() * 26f * density * (0.3f + t)
                        val yTop = centerY - iconH * 0.5f + i * dh
                        val dst = RectF(
                            centerX - iconW * 0.5f + jitter,
                            yTop,
                            centerX + iconW * 0.5f + jitter,
                            yTop + dh * (1f - t * 0.35f),
                        )
                        paint.alpha = (255 * alphaFrac).toInt().coerceIn(0, 255)
                        drawIconOrTile(
                            canvas,
                            iconBitmap?.let { Rect(0, sy, it.width, ey) },
                            dst,
                            paint,
                        )
                    }
                }
                mode == MODE_BURN_ASH -> {
                    val burnFrac = (t / 0.72f).coerceIn(0f, 1f)
                    val burnY = centerY - iconH * 0.5f + iconH * (1f - burnFrac)

                    // Soft dark smoke puffs billowing upward behind the flame
                    for (i in 0 until 10) {
                        val sp = ((t * 1.15f + i * 0.08f) % 1f)
                        val smokeAlpha = (85 * (1f - sp) * (1f - t * 0.4f)).toInt().coerceIn(0, 255)
                        val sx = centerX + sin(i * 2.1 + t * 5.0).toFloat() * iconW * 0.35f
                        val sy = burnY - (14f + sp * 78f) * density
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.parseColor("#4B5563")
                        fxPaint.alpha = smokeAlpha
                        canvas.drawCircle(sx, sy, (8f + sp * 16f) * density, fxPaint)
                    }

                    // Remaining unburned top of the icon + charred/ember edge
                    if (t < 0.72f) {
                        val remainH = ((1f - burnFrac) * (iconBitmap?.height ?: iconH.toInt())).toInt().coerceAtLeast(0)
                        if (remainH > 0) {
                            val src = iconBitmap?.let { Rect(0, 0, it.width, remainH) }
                            val dst = RectF(
                                centerX - iconW * 0.5f,
                                centerY - iconH * 0.5f,
                                centerX + iconW * 0.5f,
                                burnY,
                            )
                            paint.alpha = (255 * (1f - burnFrac * 0.25f)).toInt().coerceIn(0, 255)
                            drawIconOrTile(canvas, src, dst, paint)

                            // Glowing ember & char line along the burning edge
                            fxPaint.style = Paint.Style.FILL
                            fxPaint.color = Color.parseColor("#7C2D12")
                            fxPaint.alpha = (200 * (1f - burnFrac * 0.5f)).toInt().coerceIn(0, 255)
                            canvas.drawRect(dst.left, burnY - 4f * density, dst.right, burnY + 1f * density, fxPaint)
                            fxPaint.color = Color.parseColor("#F97316")
                            fxPaint.alpha = (235 * (1f - burnFrac * 0.3f)).toInt().coerceIn(0, 255)
                            canvas.drawRect(dst.left, burnY - 2f * density, dst.right, burnY + 2f * density, fxPaint)
                        }
                    }

                    // Flickering game-style flame tongues rising from the burn line
                    if (t < 0.80f) {
                        val flameEnv = if (t < 0.15f) t / 0.15f else (1f - ((t - 0.15f) / 0.65f)).coerceIn(0f, 1f)
                        val tongues = 7
                        val stepX = iconW / tongues
                        fxPaint.style = Paint.Style.FILL
                        for (f in 0 until tongues) {
                            val fx = centerX - iconW * 0.5f + (f + 0.5f) * stepX
                            val sway = sin(t * 24.0 + f * 1.9).toFloat() * 5f * density
                            val fh = (18f + 14f * sin(t * 18.0 + f * 2.3).toFloat()) * density * (0.6f + 0.4f * flameEnv)
                            val fw = stepX * 0.62f

                            // Outer orange-red flame
                            clipPath.reset()
                            clipPath.moveTo(fx - fw, burnY + 2f * density)
                            clipPath.quadTo(fx - fw * 0.5f, burnY - fh * 0.5f, fx + sway, burnY - fh)
                            clipPath.quadTo(fx + fw * 0.5f, burnY - fh * 0.5f, fx + fw, burnY + 2f * density)
                            clipPath.close()
                            fxPaint.color = Color.parseColor("#F97316")
                            fxPaint.alpha = (225 * flameEnv).toInt().coerceIn(0, 255)
                            canvas.drawPath(clipPath, fxPaint)

                            // Bright yellow inner flame core
                            clipPath.reset()
                            clipPath.moveTo(fx - fw * 0.5f, burnY + 1f * density)
                            clipPath.quadTo(fx - fw * 0.2f, burnY - fh * 0.35f, fx + sway * 0.6f, burnY - fh * 0.62f)
                            clipPath.quadTo(fx + fw * 0.2f, burnY - fh * 0.35f, fx + fw * 0.5f, burnY + 1f * density)
                            clipPath.close()
                            fxPaint.color = Color.parseColor("#FDE047")
                            fxPaint.alpha = (235 * flameEnv).toInt().coerceIn(0, 255)
                            canvas.drawPath(clipPath, fxPaint)
                        }
                    }

                    // Rising glowing embers & fine ash dust drifting upward
                    for (p in particles) {
                        val pt = (t * p.fadeRate).coerceIn(0f, 1f)
                        val alphaFrac = (1f - pt * pt).coerceIn(0f, 1f)
                        if (alphaFrac <= 0.01f) continue
                        val px = centerX + p.startOffsetX + p.driftBias * 0.6f * t + sin(t * 8f + p.angle) * 12f * density
                        val py = burnY.coerceAtMost(centerY + iconH * 0.35f) + p.startOffsetY * 0.4f - p.speed * 0.95f * t
                        val isEmber = p.fadeRate > 1.05f && pt < 0.55f
                        paint.color = if (isEmber) Color.parseColor("#FB923C") else Color.parseColor("#D1D5DB")
                        paint.alpha = (if (isEmber) 235 else 175 * alphaFrac).toInt().coerceIn(0, 255)
                        val dustSize = p.size * (if (isEmber) 0.55f else 0.45f) * (1.1f - pt * 0.5f)
                        canvas.drawCircle(px, py, dustSize, paint)
                    }
                }
                mode == MODE_THANOS_SNAP -> {
                    val erodeDur = 0.64f
                    if (t < erodeDur) {
                        val erode = (t / erodeDur).coerceIn(0f, 1f)
                        val remainW = ((1f - erode) * (iconBitmap?.width ?: iconW.toInt())).toInt().coerceAtLeast(0)
                        if (remainW > 0) {
                            val src = iconBitmap?.let { Rect(0, 0, remainW, it.height) }
                            val dst = RectF(
                                centerX - iconW * 0.5f,
                                centerY - iconH * 0.5f,
                                centerX - iconW * 0.5f + iconW * (1f - erode),
                                centerY + iconH * 0.5f,
                            )
                            paint.alpha = (255 * (1f - erode * 0.35f)).toInt().coerceIn(0, 255)
                            drawIconOrTile(canvas, src, dst, paint)
                        }
                    }
                    // Staggered dust motes peeling off the erosion front with gentle aerodynamic drag
                    val count = particles.size.coerceAtLeast(1)
                    particles.forEachIndexed { idx, p ->
                        val fracIdx = idx.toFloat() / count
                        val spawnT = (1f - fracIdx) * 0.56f
                        if (t < spawnT) return@forEachIndexed
                        val localT = ((t - spawnT) / (1f - spawnT)).coerceIn(0f, 1f)
                        val alphaFrac = (1f - localT * localT).coerceIn(0f, 1f)
                        if (alphaFrac <= 0.01f) return@forEachIndexed

                        // Gentle acceleration -> air-drag deceleration (real dust physics)
                        val drift = localT * localT * (1.5f - 0.5f * localT)
                        val originX = centerX - iconW * 0.5f + iconW * fracIdx
                        val originY = centerY + p.startOffsetY * 1.4f
                        val windDist = (p.speed * 0.58f) * drift
                        val swirl = sin(localT * 5.5f + p.angle) * 11f * density * localT
                        val px = originX + windDist * 0.88f + p.driftBias * 0.25f * localT
                        val py = originY - windDist * 0.48f + swirl

                        paint.color = if (idx % 4 == 0) Color.parseColor("#9CA3AF") else p.color
                        paint.alpha = (225 * alphaFrac).toInt().coerceIn(0, 255)
                        val moteSize = p.size * 0.52f * (1f - localT * 0.55f)
                        canvas.drawCircle(px, py, moteSize, paint)
                    }
                }
                mode == MODE_SHREDDER -> {
                    val slotY = centerY + iconH * 0.10f
                    val slotW = iconW * 1.32f
                    val slotH = 14f * density
                    val feed = (t / 0.72f).coerceIn(0f, 1f)
                    val topEdge = centerY - iconH * 0.5f + feed * iconH

                    // Top unshredded portion being pulled into the shredder slot
                    if (feed < 1f) {
                        val remainH = ((1f - feed) * (iconBitmap?.height ?: iconH.toInt())).toInt().coerceAtLeast(0)
                        if (remainH > 0) {
                            val src = iconBitmap?.let { Rect(0, 0, it.width, remainH) }
                            val jitterX = sin(t * 70.0).toFloat() * 1.4f * density
                            val dst = RectF(
                                centerX - iconW * 0.5f + jitterX,
                                topEdge - iconH * (1f - feed) + iconH * (1f - feed) * 0f,
                                centerX + iconW * 0.5f + jitterX,
                                slotY,
                            )
                            val unshredDst = RectF(
                                centerX - iconW * 0.5f + jitterX,
                                slotY - iconH * (1f - feed),
                                centerX + iconW * 0.5f + jitterX,
                                slotY,
                            )
                            paint.alpha = 255
                            drawIconOrTile(canvas, src, unshredDst, paint)
                        }
                    }

                    // Shredded vertical strips fluttering out below the slot
                    val strips = 9
                    val stripW = iconW / strips
                    val srcStripW = (iconBitmap?.width ?: iconW.toInt()) / strips.toFloat()
                    val stripFade = if (t < 0.72f) 1f else (1f - ((t - 0.72f) / 0.28f)).coerceIn(0f, 1f)
                    for (i in 0 until strips) {
                        val dropLen = (feed * iconH + (t - 0.72f).coerceAtLeast(0f) * 140f * density)
                        val wave = sin(t * 14.0 + i * 1.3).toFloat() * 5f * density
                        val left = centerX - iconW * 0.5f + i * stripW + wave * 0.4f
                        val dst = RectF(
                            left + 0.8f * density,
                            slotY + 4f * density,
                            left + stripW - 0.8f * density,
                            slotY + 4f * density + dropLen * 0.85f,
                        )
                        val src = iconBitmap?.let {
                            Rect(
                                (i * srcStripW).toInt(),
                                0,
                                ((i + 1) * srcStripW).toInt().coerceAtMost(it.width),
                                it.height,
                            )
                        }
                        paint.alpha = (235 * stripFade).toInt().coerceIn(0, 255)
                        drawIconOrTile(canvas, src, dst, paint)
                    }

                    // Sleek metallic shredder bar + spinning teeth
                    val barAlpha = if (t < 0.82f) 245 else (245 * (1f - (t - 0.82f) / 0.18f)).toInt().coerceIn(0, 255)
                    fxPaint.style = Paint.Style.FILL
                    fxPaint.color = Color.parseColor("#1E293B")
                    fxPaint.alpha = barAlpha
                    canvas.drawRoundRect(
                        RectF(centerX - slotW * 0.5f, slotY - slotH * 0.5f, centerX + slotW * 0.5f, slotY + slotH * 0.5f),
                        6f * density,
                        6f * density,
                        fxPaint,
                    )
                    fxPaint.color = Color.parseColor("#94A3B8")
                    fxPaint.alpha = barAlpha
                    canvas.drawRect(centerX - slotW * 0.44f, slotY - 2f * density, centerX + slotW * 0.44f, slotY + 2f * density, fxPaint)
                }
                mode == MODE_UFO_ABDUCTION -> {
                    val hoverIn = (t / 0.22f).coerceIn(0f, 1f)
                    val abduct = ((t - 0.22f) / 0.50f).coerceIn(0f, 1f)
                    val flyAway = ((t - 0.72f) / 0.28f).coerceIn(0f, 1f)

                    val ufoBaseY = centerY - 115f * density
                    val ufoY = when {
                        t < 0.22f -> ufoBaseY - (1f - hoverIn) * (1f - hoverIn) * 90f * density
                        t < 0.72f -> ufoBaseY + sin(t * 16.0).toFloat() * 4f * density
                        else -> ufoBaseY - flyAway * flyAway * 240f * density
                    }
                    val ufoX = centerX + (flyAway * flyAway * 180f * density)

                    // Glowing cyan-emerald tractor beam
                    if (t in 0.18f..0.76f) {
                        val beamAlpha = if (t < 0.26f) (t - 0.18f) / 0.08f else if (t > 0.68f) (0.76f - t) / 0.08f else 1f
                        clipPath.reset()
                        clipPath.moveTo(ufoX - 18f * density, ufoY + 10f * density)
                        clipPath.lineTo(ufoX + 18f * density, ufoY + 10f * density)
                        clipPath.lineTo(centerX + iconW * 0.75f, centerY + iconH * 0.45f)
                        clipPath.lineTo(centerX - iconW * 0.75f, centerY + iconH * 0.45f)
                        clipPath.close()
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.parseColor("#22D3EE")
                        fxPaint.alpha = (75 * beamAlpha).toInt().coerceIn(0, 255)
                        canvas.drawPath(clipPath, fxPaint)
                    }

                    // Abducted icon rising & shrinking into the UFO
                    if (t < 0.72f) {
                        val iy = centerY + (ufoY + 12f * density - centerY) * (abduct * abduct)
                        val ix = centerX + sin(abduct * 12.0).toFloat() * 8f * density * (1f - abduct)
                        val scale = (1f - 0.85f * abduct).coerceAtLeast(0.10f)
                        val half = iconW * 0.5f * scale
                        paint.alpha = (255 * (1f - abduct * 0.7f)).toInt().coerceIn(0, 255)
                        canvas.save()
                        canvas.translate(ix, iy)
                        canvas.rotate(abduct * 380f)
                        drawIconOrTile(canvas, null, RectF(-half, -half, half, half), paint)
                        canvas.restore()
                    }

                    // Detailed UFO saucer + glass dome + running lights
                    val ufoAlpha = (255 * (1f - flyAway)).toInt().coerceIn(0, 255)
                    fxPaint.style = Paint.Style.FILL
                    fxPaint.color = Color.parseColor("#38BDF8")
                    fxPaint.alpha = (ufoAlpha * 0.85f).toInt()
                    canvas.drawArc(
                        RectF(ufoX - 20f * density, ufoY - 20f * density, ufoX + 20f * density, ufoY + 6f * density),
                        180f,
                        180f,
                        true,
                        fxPaint,
                    )
                    fxPaint.color = Color.parseColor("#94A3B8")
                    fxPaint.alpha = ufoAlpha
                    canvas.drawOval(
                        RectF(ufoX - 42f * density, ufoY - 8f * density, ufoX + 42f * density, ufoY + 14f * density),
                        fxPaint,
                    )
                    fxPaint.color = Color.parseColor("#FDE047")
                    for (l in -2..2) {
                        canvas.drawCircle(ufoX + l * 14f * density, ufoY + 3f * density, 2.8f * density, fxPaint)
                    }
                }
                mode == MODE_BASKET_SLINGSHOT || mode == MODE_TRASH_TOSS -> {
                    val isTrash = mode == MODE_TRASH_TOSS
                    val targetX = (width * 0.5f).coerceIn(80f * density, width - 80f * density)
                    val targetY = if (isTrash) (height * 0.24f) else (height * 0.22f)
                    val fadeOut = if (t < 0.78f) 1f else (1f - (t - 0.78f) / 0.22f).coerceIn(0f, 1f)
                    val flyT = (t / 0.65f).coerceIn(0f, 1f)
                    val impactT = ((t - 0.65f) / 0.35f).coerceIn(0f, 1f)

                    // 3D Target (Trash bin or Basketball hoop)
                    canvas.save()
                    if (isTrash) {
                        val binW = 68f * density
                        val binH = 82f * density
                        val binAlpha = (255 * fadeOut).toInt()
                        // Shadow
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.argb((90 * fadeOut).toInt(), 0, 0, 0)
                        canvas.drawOval(RectF(targetX - binW * 0.55f, targetY + binH * 0.45f, targetX + binW * 0.55f, targetY + binH * 0.60f), fxPaint)
                        // Metallic body
                        val bodyPath = Path().apply {
                            moveTo(targetX - binW * 0.50f, targetY - binH * 0.35f)
                            lineTo(targetX + binW * 0.50f, targetY - binH * 0.35f)
                            lineTo(targetX + binW * 0.38f, targetY + binH * 0.50f)
                            lineTo(targetX - binW * 0.38f, targetY + binH * 0.50f)
                            close()
                        }
                        fxPaint.color = Color.parseColor("#475569")
                        fxPaint.alpha = binAlpha
                        canvas.drawPath(bodyPath, fxPaint)
                        fxPaint.style = Paint.Style.STROKE
                        fxPaint.strokeWidth = 2.2f * density
                        fxPaint.color = Color.parseColor("#CBD5E1")
                        fxPaint.alpha = binAlpha
                        canvas.drawPath(bodyPath, fxPaint)
                        // Rim & animated lid
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.parseColor("#1E293B")
                        fxPaint.alpha = binAlpha
                        canvas.drawOval(RectF(targetX - binW * 0.52f, targetY - binH * 0.42f, targetX + binW * 0.52f, targetY - binH * 0.28f), fxPaint)
                        val lidAngle = if (t < 0.65f) -36f else (-36f * (1f - (impactT * 2.2f).coerceAtMost(1f)))
                        canvas.save()
                        canvas.translate(targetX - binW * 0.50f, targetY - binH * 0.36f)
                        canvas.rotate(lidAngle)
                        fxPaint.color = Color.parseColor("#94A3B8")
                        fxPaint.alpha = binAlpha
                        canvas.drawRoundRect(RectF(0f, -6f * density, binW, 4f * density), 4f * density, 4f * density, fxPaint)
                        canvas.restore()
                    } else {
                        val bW = 104f * density
                        val bH = 74f * density
                        val bAlpha = (255 * fadeOut).toInt()
                        // Backboard
                        fxPaint.style = Paint.Style.FILL
                        fxPaint.color = Color.argb((210 * fadeOut).toInt(), 248, 250, 252)
                        canvas.drawRoundRect(RectF(targetX - bW * 0.5f, targetY - bH * 0.72f, targetX + bW * 0.5f, targetY + bH * 0.28f), 10f * density, 10f * density, fxPaint)
                        fxPaint.style = Paint.Style.STROKE
                        fxPaint.strokeWidth = 3f * density
                        fxPaint.color = Color.parseColor("#F97316")
                        fxPaint.alpha = bAlpha
                        canvas.drawRoundRect(RectF(targetX - 22f * density, targetY - 26f * density, targetX + 22f * density, targetY + 6f * density), 4f * density, 4f * density, fxPaint)
                        // Net swaying on score
                        val swish = if (impactT > 0f) sin(impactT * 12.0).toFloat() * 7f * density * (1f - impactT) else 0f
                        fxPaint.strokeWidth = 1.6f * density
                        fxPaint.color = Color.WHITE
                        fxPaint.alpha = (200 * fadeOut).toInt()
                        for (i in -3..3) {
                            canvas.drawLine(targetX + i * 7f * density, targetY + 6f * density, targetX + i * 4.5f * density + swish, targetY + 38f * density, fxPaint)
                        }
                        // Rim
                        fxPaint.strokeWidth = 4.5f * density
                        fxPaint.color = Color.parseColor("#EA580C")
                        fxPaint.alpha = bAlpha
                        canvas.drawOval(RectF(targetX - 28f * density, targetY, targetX + 28f * density, targetY + 13f * density), fxPaint)
                    }
                    canvas.restore()

                    // Flying icon in 3D parabolic arc into target
                    if (flyT < 1f) {
                        val arcLift = -110f * density * sin(flyT * Math.PI).toFloat()
                        val ix = centerX + (targetX - centerX) * flyT
                        val iy = centerY + (targetY - centerY) * flyT + arcLift
                        val sc = (1f - flyT * 0.48f).coerceAtLeast(0.45f)
                        val half = iconW * 0.5f * sc
                        canvas.save()
                        canvas.translate(ix, iy)
                        canvas.rotate(flyT * 420f)
                        paint.alpha = 255
                        drawIconOrTile(canvas, null, RectF(-half, -half, half, half), paint)
                        canvas.restore()
                    } else if (impactT > 0f) {
                        for (p in particles) {
                            val pt = impactT
                            val a = (1f - pt * pt).coerceIn(0f, 1f)
                            if (a <= 0.02f) continue
                            val px = targetX + cos(p.angle) * p.speed * 0.7f * pt
                            val py = targetY + sin(p.angle) * p.speed * 0.7f * pt + 90f * density * pt * pt
                            paint.color = p.color
                            paint.alpha = (220 * a * fadeOut).toInt().coerceIn(0, 255)
                            canvas.drawCircle(px, py, p.size * 0.6f * (1f - pt * 0.5f), paint)
                        }
                    }
                }
                else -> {
                    for (p in particles) {
                        val pt = (t * p.fadeRate).coerceIn(0f, 1f)
                        val alphaFrac = (1f - pt * pt).coerceIn(0f, 1f)
                        if (alphaFrac <= 0.01f) continue
                        val px: Float
                        val py: Float
                        when (mode) {
                            MODE_VORTEX -> {
                                val theta = p.angle + t * 5.6f
                                val radius = p.speed * t * 0.9f
                                px = centerX + p.startOffsetX * (1f - t) + cos(theta) * radius
                                py = centerY + p.startOffsetY * (1f - t) + sin(theta) * radius
                            }
                            MODE_DISINTEGRATE -> {
                                px = centerX + p.startOffsetX + p.driftBias * t + cos(p.angle) * p.speed * 0.30f * t
                                py = centerY + p.startOffsetY - p.speed * 0.95f * t
                            }
                else -> {
                                val gravity = 55f * density * t * t
                                px = centerX + p.startOffsetX + cos(p.angle) * p.speed * t
                                py = centerY + p.startOffsetY + sin(p.angle) * p.speed * t + gravity
                            }
                        }
                        val curSize = p.size * (1f - pt * 0.65f).coerceAtLeast(0.15f)
                        paint.color = p.color
                        paint.alpha = (255 * alphaFrac).toInt().coerceIn(0, 255)
                        canvas.drawCircle(px, py, curSize, paint)
                    }
                }
            }
        }
    }

    private class SlingshotOverlayView(
        context: Context,
        private val iconBitmap: Bitmap?,
        private val colors: IntArray,
        private val density: Float,
        private val isTrashBin: Boolean,
        private val onScored: (View) -> Unit,
        private val onCancelled: (View) -> Unit,
    ) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val hoopPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val netPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.6f * density
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 15f * density
            isFakeBoldText = true
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val primaryColor = colors.firstOrNull() ?: Color.parseColor("#60A5FA")
        private val iconSize = 62f * density

        private var hoopX = 0f
        private var hoopY = 0f
        private var hoopDir = 1f
        private var anchorX = 0f
        private var anchorY = 0f
        private var iconX = 0f
        private var iconY = 0f
        private var aimTargetX = 0f
        private var aimPower = 0f // 0..1.3
        private var flightT = 0f
        private var flightStartX = 0f
        private var flightStartY = 0f
        private var flightTargetX = 0f
        private var flightPeakLift = 0f
        private var spin = 0f
        private var state = 0 // 0=idle, 1=aiming, 2=flying in 3D, 3=scored
        private var scoredTimer = 0f
        private var cancelRect = RectF()
        private var closeRect = RectF()
        private val burstParticles = List(48) {
            Particle(
                angle = Random.nextFloat() * (2f * PI.toFloat()),
                speed = (70f + Random.nextFloat() * 190f) * density,
                size = (2.5f + Random.nextFloat() * 4.5f) * density,
                spinSpeed = 0f,
                color = colors[Random.nextInt(colors.size)],
                startOffsetX = 0f,
                startOffsetY = 0f,
                driftBias = 0f,
                fadeRate = 0.8f + Random.nextFloat() * 0.4f,
            )
        }
        private var lastFrameNs = System.nanoTime()
        private var loopRunning = true

        init {
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK &&
                    event.action == android.view.KeyEvent.ACTION_UP &&
                    state != 3
                ) {
                    loopRunning = false
                    onCancelled(this)
                    true
                } else {
                    false
                }
            }
            post { tickLoop() }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            anchorX = w * 0.5f
            anchorY = h * 0.68f
            hoopX = w * 0.5f
            hoopY = h * 0.24f
            if (state == 0) {
                iconX = anchorX
                iconY = anchorY
                aimTargetX = anchorX
            }
            val btnW = 136f * density
            val btnH = 42f * density
            cancelRect = RectF(
                w * 0.5f - btnW * 0.5f,
                h * 0.88f - btnH * 0.5f,
                w * 0.5f + btnW * 0.5f,
                h * 0.88f + btnH * 0.5f,
            )
            val closeSize = 40f * density
            val closeCx = w - 34f * density
            val closeCy = 62f * density
            closeRect = RectF(
                closeCx - closeSize * 0.5f,
                closeCy - closeSize * 0.5f,
                closeCx + closeSize * 0.5f,
                closeCy + closeSize * 0.5f,
            )
        }

        private fun tickLoop() {
            if (!loopRunning || !isAttachedToWindow) return
            val now = System.nanoTime()
            val dt = ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.04f)
            lastFrameNs = now

            // Move basketball hoop horizontally
            val margin = 76f * density
            val w = width.toFloat().coerceAtLeast(margin * 2f + 1f)
            if (state != 3) {
                hoopX += hoopDir * (145f * density) * dt
                if (hoopX < margin) {
                    hoopX = margin
                    hoopDir = 1f
                } else if (hoopX > w - margin) {
                    hoopX = w - margin
                    hoopDir = -1f
                }
            }

            if (state == 2) {
                flightT += dt * 1.65f
                val u = flightT.coerceIn(0f, 1.15f)
                spin += 620f * dt
                // 3D parabolic flight forward into the hoop depth
                val targetY = hoopY + 6f * density
                val baseX = flightStartX + (flightTargetX - flightStartX) * u
                val baseY = flightStartY + (targetY - flightStartY) * u
                val arcLift = sin((u.coerceAtMost(1f)) * PI).toFloat() * flightPeakLift
                iconX = baseX
                iconY = baseY - arcLift

                // Check hoop score vs rim bounce right as the icon reaches the hoop depth
                val distX = kotlin.math.abs(iconX - hoopX)
                val distY = kotlin.math.abs(iconY - (hoopY + 6f * density))
                if (u >= 0.88f && u <= 1.08f && distX < 38f * density && distY < 42f * density) {
                    state = 3
                    scoredTimer = 0f
                    triggerHaptics(context, this, MODE_SHATTER)
                } else if (u in 0.88f..0.98f && distX in (38f * density)..(60f * density) && distY < 48f * density) {
                    // Realistic rim/backboard bounce + micro-haptic tap
                    flightStartX = iconX
                    flightStartY = iconY
                    flightTargetX = iconX + (if (iconX >= hoopX) 1f else -1f) * 75f * density
                    flightPeakLift = 35f * density
                    flightT = 0.55f
                    runCatching {
                        val vib = context.getSystemService(Vibrator::class.java)
                        vib?.vibrate(VibrationEffect.createOneShot(14L, 120))
                    }
                } else if (u >= 1.14f) {
                    // Missed: reset back to bottom launch spot
                    state = 0
                    iconX = anchorX
                    iconY = anchorY
                    spin = 0f
                    aimPower = 0f
                }
            } else if (state == 3) {
                scoredTimer += dt * 1.45f
                if (scoredTimer >= 1f) {
                    loopRunning = false
                    onScored(this)
                    return
                }
            }

            invalidate()
            postOnAnimation { tickLoop() }
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (state == 3) return true
            val ex = event.x
            val ey = event.y
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    if (cancelRect.contains(ex, ey) || closeRect.contains(ex, ey)) {
                        loopRunning = false
                        onCancelled(this)
                        return true
                    }
                    if (state == 0 && hypot(ex - anchorX, ey - anchorY) < 110f * density) {
                        state = 1
                        updatePull(ex, ey)
                        return true
                    }
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (state == 1) {
                        updatePull(ex, ey)
                        return true
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (state == 1) {
                        if (aimPower > 0.25f) {
                            flightT = 0f
                            flightStartX = iconX
                            flightStartY = iconY
                            flightTargetX = aimTargetX
                            flightPeakLift = (95f + 55f * aimPower) * density
                            state = 2
                        } else {
                            state = 0
                            iconX = anchorX
                            iconY = anchorY
                            aimPower = 0f
                        }
                        return true
                    }
                }
            }
            return true
        }

        private fun updatePull(ex: Float, ey: Float) {
            val maxPull = 125f * density
            val dx = ex - anchorX
            val dy = (ey - anchorY).coerceAtLeast(8f * density)
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val clamped = dist.coerceAtMost(maxPull)
            iconX = anchorX + (dx / dist) * clamped
            iconY = anchorY + (dy / dist) * clamped
            aimPower = (clamped / maxPull) * 1.15f
            val aimGain = 2.6f
            aimTargetX = (anchorX + (anchorX - iconX) * aimGain).coerceIn(48f * density, width - 48f * density)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // Dimmed background
            bgPaint.color = Color.argb(185, 10, 14, 24)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

            // Prompt text
            textPaint.color = Color.WHITE
            textPaint.alpha = 225
            textPaint.textSize = 15f * density
            val title = when {
                state == 3 && isTrashBin -> "¡Al bote!"
                state == 3 -> "¡Canasta!"
                isTrashBin -> "Jala hacia atrás y tíralo al bote"
                else -> "Jala hacia atrás y lanza el icono al aro"
            }
            canvas.drawText(title, width * 0.5f, hoopY - 62f * density, textPaint)

            if (isTrashBin) {
                // Moving 3D-perspective metallic Trash Bin with open rim & mesh ribs
                val sway = if (state == 3) sin(scoredTimer * PI * 5.0).toFloat() * 7f * (1f - scoredTimer) else 0f
                val topW = 42f * density
                val botW = 30f * density
                val binH = 66f * density
                canvas.save()
                canvas.translate(hoopX, hoopY + 4f * density)
                canvas.rotate(sway)

                val binPath = Path().apply {
                    moveTo(-topW, 0f)
                    lineTo(topW, 0f)
                    lineTo(botW, binH)
                    lineTo(-botW, binH)
                    close()
                }
                hoopPaint.style = Paint.Style.FILL
                hoopPaint.color = Color.parseColor("#334155")
                canvas.drawPath(binPath, hoopPaint)

                // Subtle vertical mesh ribs
                netPaint.color = Color.parseColor("#64748B")
                netPaint.strokeWidth = 2f * density
                for (r in -2..2) {
                    val f = r / 2.5f
                    canvas.drawLine(f * topW * 0.85f, 8f * density, f * botW * 0.85f, binH - 6f * density, netPaint)
                }

                // Dark interior opening + silver rim
                hoopPaint.color = Color.parseColor("#0F172A")
                canvas.drawOval(RectF(-topW, -10f * density, topW, 10f * density), hoopPaint)
                hoopPaint.style = Paint.Style.STROKE
                hoopPaint.strokeWidth = 4.5f * density
                hoopPaint.color = Color.parseColor("#CBD5E1")
                canvas.drawOval(RectF(-topW, -10f * density, topW, 10f * density), hoopPaint)
                canvas.restore()
            } else {
                // Backboard + Hoop + Net
                val boardW = 108f * density
                val boardH = 66f * density
                hoopPaint.style = Paint.Style.FILL
                hoopPaint.color = Color.argb(225, 245, 248, 255)
                val boardRect = RectF(hoopX - boardW * 0.5f, hoopY - boardH * 0.72f, hoopX + boardW * 0.5f, hoopY + boardH * 0.28f)
                canvas.drawRoundRect(boardRect, 10f * density, 10f * density, hoopPaint)
                hoopPaint.style = Paint.Style.STROKE
                hoopPaint.strokeWidth = 3f * density
                hoopPaint.color = Color.parseColor("#EF4444")
                canvas.drawRect(hoopX - 24f * density, hoopY - 26f * density, hoopX + 24f * density, hoopY + 6f * density, hoopPaint)

                // Net swaying on score
                val rimW = 36f * density
                val netH = 38f * density
                val sway = if (state == 3) sin(scoredTimer * PI * 4.0).toFloat() * 10f * density * (1f - scoredTimer) else 0f
                netPaint.color = Color.WHITE
                netPaint.strokeWidth = 2f * density
                for (i in -3..3) {
                    val topX = hoopX + (i / 3f) * rimW
                    val botX = hoopX + (i / 3f) * (rimW * 0.55f) + sway
                    canvas.drawLine(topX, hoopY + 8f * density, botX, hoopY + 8f * density + netH, netPaint)
                }
                canvas.drawLine(hoopX - rimW * 0.8f, hoopY + 26f * density, hoopX + rimW * 0.8f + sway * 0.5f, hoopY + 26f * density, netPaint)

                // Orange rim
                hoopPaint.strokeWidth = 5.5f * density
                hoopPaint.color = Color.parseColor("#F97316")
                canvas.drawOval(RectF(hoopX - rimW, hoopY + 2f * density, hoopX + rimW, hoopY + 14f * density), hoopPaint)
            }

            // 3D perspective dashed aim lane + center trajectory arc (no slingshot!)
            if (state == 1 && aimPower > 0.10f) {
                val reach = aimPower.coerceIn(0.15f, 1.0f)
                val farY = iconY + ((hoopY + 6f * density) - iconY) * reach
                val farX = iconX + (aimTargetX - iconX) * reach
                val nearHalfW = iconSize * 0.52f
                val farHalfW = nearHalfW * (1f - 0.58f * reach)

                val steps = 8
                for (s in 0 until steps) {
                    val t0 = s.toFloat() / steps
                    val t1 = (s + 0.55f) / steps
                    val a = ((1f - t0 * 0.65f) * 210 * reach).toInt().coerceIn(30, 220)
                    guidePaint.alpha = a
                    guidePaint.strokeWidth = (3.2f - 1.6f * t0) * density

                    val y0 = iconY + (farY - iconY) * t0
                    val y1 = iconY + (farY - iconY) * t1
                    val lift0 = sin(t0 * PI).toFloat() * 75f * density * reach
                    val lift1 = sin(t1 * PI).toFloat() * 75f * density * reach

                    val cx0 = iconX + (farX - iconX) * t0
                    val cx1 = iconX + (farX - iconX) * t1
                    val hw0 = nearHalfW + (farHalfW - nearHalfW) * t0
                    val hw1 = nearHalfW + (farHalfW - nearHalfW) * t1

                    // Left & right converging 3D lane lines + center parabolic arc
                    canvas.drawLine(cx0 - hw0, y0, cx1 - hw1, y1, guidePaint)
                    canvas.drawLine(cx0 + hw0, y0, cx1 + hw1, y1, guidePaint)
                    canvas.drawLine(cx0, y0 - lift0, cx1, y1 - lift1, guidePaint)
                }
            }

            // App icon (shrinks in 3D perspective as it flies forward toward the hoop)
            if (state != 3) {
                val depthScale = if (state == 2) {
                    (1f - 0.58f * flightT.coerceIn(0f, 1f)).coerceAtLeast(0.38f)
                } else {
                    1f
                }
                val half = iconSize * 0.5f * depthScale
                canvas.save()
                canvas.translate(iconX, iconY)
                canvas.rotate(spin)
                val dst = RectF(-half, -half, half, half)
                iconPaint.alpha = 255
                if (iconBitmap != null) {
                    canvas.drawBitmap(iconBitmap, null, dst, iconPaint)
                } else {
                    iconPaint.color = primaryColor
                    canvas.drawRoundRect(dst, 14f * density, 14f * density, iconPaint)
                }
                canvas.restore()
            } else {
                // Celebratory burst particles on basket
                for (p in burstParticles) {
                    val dist = p.speed * scoredTimer
                    val px = hoopX + cos(p.angle) * dist
                    val py = hoopY + 12f * density + sin(p.angle) * dist + 180f * density * scoredTimer * scoredTimer
                    iconPaint.color = p.color
                    iconPaint.alpha = (255 * (1f - scoredTimer)).toInt().coerceIn(0, 255)
                    canvas.drawCircle(px, py, p.size * (1f - scoredTimer * 0.5f), iconPaint)
                }
            }

            // Top-right X close button + bottom Cancel button pill
            if (state != 3) {
                hoopPaint.style = Paint.Style.FILL
                hoopPaint.color = Color.argb(190, 38, 42, 54)
                canvas.drawCircle(closeRect.centerX(), closeRect.centerY(), closeRect.width() * 0.5f, hoopPaint)
                val xOff = 7.5f * density
                netPaint.color = Color.WHITE
                netPaint.strokeWidth = 2.4f * density
                canvas.drawLine(
                    closeRect.centerX() - xOff,
                    closeRect.centerY() - xOff,
                    closeRect.centerX() + xOff,
                    closeRect.centerY() + xOff,
                    netPaint,
                )
                canvas.drawLine(
                    closeRect.centerX() + xOff,
                    closeRect.centerY() - xOff,
                    closeRect.centerX() - xOff,
                    closeRect.centerY() + xOff,
                    netPaint,
                )

                canvas.drawRoundRect(cancelRect, 22f * density, 22f * density, hoopPaint)
                textPaint.color = Color.WHITE
                textPaint.alpha = 230
                textPaint.textSize = 14f * density
                canvas.drawText("Cancelar", cancelRect.centerX(), cancelRect.centerY() + 5f * density, textPaint)
            }
        }
    }
}
