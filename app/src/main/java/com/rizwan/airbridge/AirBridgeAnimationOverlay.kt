package com.rizwan.airbridge

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/** Touch-through animation layer for the AirBridge handoff gesture. */
object AirBridgeAnimationOverlay {
    const val PALM = 0
    const val GRAB = 1
    const val MOVE = 2
    const val DROP = 3
    @Volatile private var currentView: HandoffView? = null

    fun show(context: Context, mode: Int, normalizedX: Float, normalizedY: Float) {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(context)) return
        val app = context.applicationContext
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val view = HandoffView(app, mode, normalizedX.coerceIn(0.08f, 0.92f), normalizedY.coerceIn(0.08f, 0.92f))
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                currentView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
                currentView = view
                wm.addView(view, params)
                view.animateOnce {
                    try { wm.removeView(view) } catch (_: Exception) {}
                    if (currentView === view) currentView = null
                }
            } catch (_: Exception) { currentView = null }
        }
    }

    private class HandoffView(context: Context, private val mode: Int, private val handX: Float, private val handY: Float) : View(context) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.WHITE }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE; alpha = 35 }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textSize = 58f
            setShadowLayer(18f, 0f, 0f, Color.WHITE)
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setShadowLayer(8f, 0f, 1f, Color.BLACK)
        }
        private var progress = 0f

        fun animateOnce(onEnd: () -> Unit) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (mode == PALM) 650L else 1050L
                interpolator = DecelerateInterpolator()
                addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { onEnd() }
                })
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val x = width * handX
            val y = height * handY
            val density = resources.displayMetrics.density
            val base = 58f * density
            val p = progress
            val size = when (mode) {
                GRAB -> base * (1f - 0.76f * p)
                DROP -> base * (0.24f + 0.76f * p)
                else -> base * (0.9f + 0.1f * kotlin.math.sin(p * Math.PI).toFloat())
            }
            val alpha = (220f * (1f - p * 0.62f)).toInt().coerceIn(0, 220)
            ring.alpha = alpha
            glow.alpha = (34f * (1f - p * 0.45f)).toInt()
            canvas.drawCircle(x, y, base * (1.1f + p * 1.8f), ring)
            canvas.drawCircle(x, y, size * 1.55f, glow)
            val symbol = when (mode) {
                PALM -> "✋"
                GRAB -> if (p < 0.55f) "✊" else "▣"
                MOVE -> "▣"
                else -> "✋"
            }
            val scale = when (mode) { GRAB -> 1f - p * 0.72f; DROP -> 0.28f + p * 0.72f; else -> 1f }
            canvas.save()
            canvas.scale(scale, scale, x, y)
            iconPaint.alpha = alpha
            canvas.drawText(symbol, x, y + base * 0.32f, iconPaint)
            canvas.restore()
            labelPaint.alpha = alpha
            val label = when (mode) {
                PALM -> "OPEN PALM"
                GRAB -> if (p < 0.7f) "GRABBING" else "FILE CAPTURED"
                MOVE -> "AIRBRIDGE TRANSFER"
                else -> "DROP · RECEIVED"
            }
            canvas.drawText(label, x, y + base * 2.25f, labelPaint)
        }
    }
}
