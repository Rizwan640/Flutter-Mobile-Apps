package com.rizwan.airbridge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * Full-display, touch-through handoff animation. This window is explicitly removed
 * before GLOBAL_ACTION_TAKE_SCREENSHOT so it can never be part of a captured image.
 */
object AirBridgeAnimationOverlay {
    const val PALM = 0
    const val GRAB = 1
    const val MOVE = 2
    const val DROP = 3

    @Volatile private var currentView: HandoffView? = null
    @Volatile private var currentAnimator: ValueAnimator? = null

    fun show(context: Context, mode: Int, normalizedX: Float = 0.5f, normalizedY: Float = 0.5f) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) return
        val app = context.applicationContext
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val view = HandoffView(app, mode)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                hideOnMain(wm)
                currentView = view
                wm.addView(view, params)
                val animator = view.animateOnce {
                    try { wm.removeView(view) } catch (_: Exception) {}
                    if (currentView === view) {
                        currentView = null
                        currentAnimator = null
                    }
                }
                currentAnimator = animator
            } catch (_: Exception) {
                currentView = null
                currentAnimator = null
            }
        }
    }

    fun hide(context: Context) {
        val app = context.applicationContext
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val action = { hideOnMain(wm) }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) action()
        else android.os.Handler(android.os.Looper.getMainLooper()).post(action)
    }

    private fun hideOnMain(wm: WindowManager) {
        currentAnimator?.cancel()
        currentAnimator = null
        currentView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        currentView = null
    }

    private class HandoffView(context: Context, private val mode: Int) : View(context) {
        private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(174, 0, 0, 0) }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f * resources.displayMetrics.density
            color = Color.WHITE
            setShadowLayer(18f * resources.displayMetrics.density, 0f, 0f, Color.WHITE)
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setShadowLayer(24f * resources.displayMetrics.density, 0f, 0f, Color.WHITE)
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setShadowLayer(12f * resources.displayMetrics.density, 0f, 2f, Color.BLACK)
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 235
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private var progress = 0f
        private var animator: ValueAnimator? = null

        fun animateOnce(onEnd: () -> Unit): ValueAnimator {
            val duration = when (mode) { PALM -> 900L; GRAB -> 1250L; MOVE -> 1500L; else -> 1250L }
            return ValueAnimator.ofFloat(0f, 1f).apply {
                this.duration = duration
                interpolator = DecelerateInterpolator()
                addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) { onEnd() }
                })
                animator = this
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val density = resources.displayMetrics.density
            val minSide = min(w, h)
            val maxSide = max(w, h)
            val p = progress
            val fade = if (p > 0.82f) (1f - p) / 0.18f else 1f

            // Dark translucent scrim makes the animation legible over any app or wallpaper.
            dimPaint.alpha = (158f * fade).toInt().coerceIn(0, 158)
            canvas.drawRect(0f, 0f, w, h, dimPaint)

            // Large radial glow and concentric waves span most of the display.
            val glowRadius = minSide * (0.25f + 0.12f * p)
            haloPaint.shader = RadialGradient(
                cx, cy, glowRadius,
                intArrayOf(Color.argb(105, 255, 255, 255), Color.argb(35, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, glowRadius, haloPaint)
            haloPaint.shader = null

            ringPaint.alpha = (240f * fade).toInt().coerceIn(0, 240)
            val waveRadius = minSide * (0.12f + 0.58f * p)
            canvas.drawCircle(cx, cy, waveRadius, ringPaint)
            canvas.drawCircle(cx, cy, waveRadius * 0.72f, ringPaint.apply { alpha = (190f * fade).toInt().coerceIn(0, 190) })
            canvas.drawCircle(cx, cy, waveRadius * 0.42f, ringPaint.apply { alpha = (145f * fade).toInt().coerceIn(0, 145) })

            // Force text-presentation glyphs so Android does not render yellow emoji.
            val showHand = mode == PALM || mode == DROP || (mode == GRAB && p < 0.62f)
            if (showHand) {
                val symbol = if (mode == GRAB) "✊︎" else "✋︎"
                val iconSize = minSide * when (mode) {
                    GRAB -> 0.31f * (1f - 0.25f * p)
                    DROP -> 0.31f
                    else -> 0.30f
                }
                iconPaint.textSize = iconSize
                iconPaint.alpha = (255f * fade).toInt().coerceIn(0, 255)
                canvas.drawText(symbol, cx, cy + iconSize * 0.34f, iconPaint)
            } else {
                // Replace the square file glyph with a white, concentric-wave symbol.
                // The three expanding rings visually match the full-screen wave animation.
                val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.STROKE
                    strokeWidth = 6f * density
                    alpha = (250f * fade).toInt().coerceIn(0, 250)
                    setShadowLayer(22f * density, 0f, 0f, Color.WHITE)
                }
                val baseRadius = minSide * (0.075f + 0.035f * p)
                canvas.drawCircle(cx, cy, baseRadius, wavePaint)
                wavePaint.alpha = (205f * fade).toInt().coerceIn(0, 205)
                canvas.drawCircle(cx, cy, baseRadius * 1.65f, wavePaint)
                wavePaint.alpha = (155f * fade).toInt().coerceIn(0, 155)
                canvas.drawCircle(cx, cy, baseRadius * 2.30f, wavePaint)
                val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    alpha = (255f * fade).toInt().coerceIn(0, 255)
                    setShadowLayer(18f * density, 0f, 0f, Color.WHITE)
                }
                canvas.drawCircle(cx, cy, 5f * density, centerPaint)
            }

            val title = when (mode) {
                PALM -> "OPEN PALM DETECTED"
                GRAB -> if (p < 0.62f) "GRABBING MEDIA" else "MEDIA CAPTURED"
                MOVE -> "AIRBRIDGE TRANSFERRING"
                else -> "MEDIA RECEIVED"
            }
            titlePaint.textSize = 24f * density
            titlePaint.alpha = (255f * fade).toInt().coerceIn(0, 255)
            canvas.drawText(title, cx, cy + minSide * 0.29f, titlePaint)

            val subtitle = when (mode) {
                PALM -> "Preparing nearby device connection"
                GRAB -> "Your screen capture is being prepared"
                MOVE -> "Sending original media to receiver"
                else -> "The file is ready on this device"
            }
            subPaint.textSize = 15f * density
            subPaint.alpha = (230f * fade).toInt().coerceIn(0, 230)
            canvas.drawText(subtitle, cx, cy + minSide * 0.29f + 32f * density, subPaint)

            // Subtle edge sweep communicates that the animation covers the whole screen.
            val sweepY = h * p
            val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                alpha = (50f * fade).toInt().coerceIn(0, 50)
                strokeWidth = 2f * density
            }
            canvas.drawLine(0f, sweepY, w, sweepY, sweepPaint)
        }
    }
}
