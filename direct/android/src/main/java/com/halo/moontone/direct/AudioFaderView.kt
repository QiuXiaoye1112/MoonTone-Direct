package com.halo.moontone.direct

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Studio-grade thick rounded fader (replaces stock Android SeekBar).
 * Supports smooth drag-anywhere interaction without scroll-container stealing.
 */
internal class AudioFaderView(context: Context) : View(context) {
    var max: Int = 100
        set(value) {
            field = value.coerceAtLeast(1)
            progress = progress.coerceIn(0, field)
            invalidate()
        }

    var progress: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, max)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var accentColor: Int = 0xFF72B8FF.toInt()
        set(value) {
            if (field != value) {
                field = value
                rebuildShader()
                invalidate()
            }
        }

    var accentEndColor: Int = 0xFFC5BCFF.toInt()
        set(value) {
            if (field != value) {
                field = value
                rebuildShader()
                invalidate()
            }
        }

    var detentValue: Int? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isTracking: Boolean = false
        private set

    var onChange: ((value: Int, fromUser: Boolean) -> Unit)? = null
    var onStopTracking: ((value: Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1F1A2E.toInt()
        style = Paint.Style.FILL
    }
    private val trackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x26FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val detentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.ROUND
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF7F5FF.toInt()
        style = Paint.Style.FILL
    }
    private val knobShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44000000
        style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val fillRect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(dp(38f).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShader()
    }

    private fun rebuildShader() {
        if (width <= 0) return
        fillPaint.shader = LinearGradient(
            0f, 0f, width.toFloat(), 0f,
            accentColor, accentEndColor, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val sideInset = dp(12f)
        val trackH = if (isTracking) dp(13f) else dp(9.5f)
        val top = (h - trackH) / 2f
        val r = trackH / 2f

        rect.set(sideInset, top, w - sideInset, top + trackH)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        canvas.drawRoundRect(rect, r, r, trackBorderPaint)

        val fraction = (progress.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        val usableW = (rect.width() - trackH).coerceAtLeast(0f)
        val knobX = rect.left + r + usableW * fraction

        if (fraction > 0f) {
            fillRect.set(rect.left, rect.top, knobX + r, rect.bottom)
            canvas.drawRoundRect(fillRect, r, r, fillPaint)
        }

        val detent = detentValue
        if (detent != null && detent in 1 until max) {
            val detentX = rect.left + r + usableW * (detent.toFloat() / max.toFloat())
            canvas.drawLine(detentX, top - dp(3.5f), detentX, top + trackH + dp(3.5f), detentPaint)
        }

        val knobR = if (isTracking) dp(9.5f) else dp(8f)
        canvas.drawCircle(knobX, h / 2f + dp(1f), knobR + dp(1.5f), knobShadowPaint)
        canvas.drawCircle(knobX, h / 2f, knobR, knobPaint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isTracking = true
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromX(event.x)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isTracking) {
                    updateFromX(event.x)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isTracking) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        updateFromX(event.x)
                        performClick()
                    }
                    isTracking = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onStopTracking?.invoke(progress)
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromX(x: Float) {
        val pad = dp(16f)
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        val fraction = ((x - pad) / usable).coerceIn(0f, 1f)
        var next = Math.round(fraction * max).coerceIn(0, max)
        val detent = detentValue
        if (detent != null && kotlin.math.abs(next - detent) <= 4) {
            next = detent
        }
        if (next != progress) {
            if (next == 0 || next == max || next == detent) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            progress = next
            onChange?.invoke(next, true)
        }
    }
}
