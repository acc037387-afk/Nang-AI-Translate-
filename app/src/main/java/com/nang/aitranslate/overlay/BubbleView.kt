package com.nang.aitranslate.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.nang.aitranslate.R

/**
 * The floating button. Hand-drawn (no layout inflation, no child views) so that moving
 * it around costs a single `invalidate()` and never triggers a measure/layout pass —
 * that is what keeps the launcher at 60/90/120 fps while the bubble is on screen.
 */
class BubbleView(context: Context) : View(context) {

    enum class State { IDLE, BUSY, ERROR }

    var state: State = State.IDLE
        set(value) {
            if (field == value) return
            field = value
            if (value == State.BUSY) startSpin() else stopSpin()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = Color.argb(70, 255, 255, 255)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#7BE0C4")
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }

    private val icon = ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)
    private val iconRect = RectF()
    private val arcRect = RectF()

    private var spin = 0f
    private var animator: ValueAnimator? = null
    private var errorFlash = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val r = minOf(w, h) / 2f
        bgPaint.shader = RadialGradient(
            r * 0.7f, r * 0.45f, r * 1.5f,
            intArrayOf(Color.parseColor("#2B4A8F"), Color.parseColor("#101A33"), Color.parseColor("#070C18")),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        val inset = dp(4f)
        arcRect.set(inset, inset, w - inset, h - inset)
        val iconSize = r * 1.06f
        iconRect.set(
            w / 2f - iconSize / 2f,
            h / 2f - iconSize / 2f,
            w / 2f + iconSize / 2f,
            h / 2f + iconSize / 2f
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - dp(2f)

        canvas.drawCircle(cx, cy, r, bgPaint)

        // soft outer glow
        ringBgPaint.alpha = 60
        canvas.drawCircle(cx, cy, r - dp(1.5f), ringBgPaint)
        ringBgPaint.alpha = 255

        icon?.let {
            it.setBounds(
                iconRect.left.toInt(), iconRect.top.toInt(),
                iconRect.right.toInt(), iconRect.bottom.toInt()
            )
            it.alpha = if (state == State.ERROR) 140 else 255
            it.draw(canvas)
        }

        if (state == State.BUSY) {
            canvas.drawArc(arcRect, -90f + spin, 100f, false, ringPaint)
            canvas.drawArc(arcRect, 90f + spin, 60f, false, ringPaint)
        } else if (state == State.ERROR) {
            ringPaint.color = Color.parseColor("#FF7A7A")
            canvas.drawArc(arcRect, -90f, 360f * errorFlash, false, ringPaint)
            ringPaint.color = Color.parseColor("#7BE0C4")
        }
    }

    private fun startSpin() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                spin = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopSpin() {
        animator?.cancel()
        animator = null
        spin = 0f
    }

    fun flashError() {
        state = State.ERROR
        errorFlash = 0f
        val a = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 500
            addUpdateListener {
                errorFlash = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        postDelayed({ state = State.IDLE }, 900)
        a.start()
    }

    override fun onDetachedFromWindow() {
        stopSpin()
        super.onDetachedFromWindow()
    }
}
