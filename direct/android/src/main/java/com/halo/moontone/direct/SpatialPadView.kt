package com.halo.moontone.direct

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

internal class SpatialPadView(context: Context) : View(context) {
    data class Node(
        val id: String,
        val color: Int,
        val position: SpatialPosition,
        val level: Int,
        val muted: Boolean
    )

    private class PhysicsState(
        var x: Float,
        var y: Float,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var targetX: Float = x,
        var targetY: Float = y,
        var dragScale: Float = 1f,
        var coasting: Boolean = false
    )

    var onPositionChange: ((id: String, position: SpatialPosition) -> Unit)? = null
    var onActiveChange: ((id: String?, position: SpatialPosition?) -> Unit)? = null

    private var nodes: List<Node> = emptyList()
    private val physics = LinkedHashMap<String, PhysicsState>()
    private var draggingId: String? = null
    private var grabOffsetX = 0f
    private var grabOffsetY = 0f
    private var wasSnappedCenter = true
    private var velocityTracker: VelocityTracker? = null
    private var lastFrameMs = 0L
    private var animating = false
    private var snapRingAlpha = 0f

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val stageBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44A79CE8
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
    }
    private val innerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1EFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val dashedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66C5BCFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1.3f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x16FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2AFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val directionTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8C83AA.toInt()
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val listenerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1D182C.toInt()
        style = Paint.Style.FILL
    }
    private val listenerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x7772B8FF
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val headphonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFECE6FF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(1.9f)
        strokeCap = Paint.Cap.ROUND
    }
    private val headphoneCupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFECE6FF.toInt()
        style = Paint.Style.FILL
    }
    private val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        strokeCap = Paint.Cap.ROUND
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val nodeSpecPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x6EFFFFFF
        style = Paint.Style.FILL
    }
    private val nodeActiveRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val arcRect = RectF()
    private val cupRect = RectF()

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f

    private val frameTick = Runnable { stepPhysics() }

    fun setNodes(next: List<Node>) {
        nodes = next
        val activeIds = next.map { it.id }.toSet()
        physics.keys.retainAll(activeIds)
        var needsAnim = false
        for (node in next) {
            val state = physics[node.id]
            if (state == null) {
                physics[node.id] = PhysicsState(node.position.x, node.position.y)
            } else if (node.id != draggingId && !state.coasting) {
                if (abs(state.targetX - node.position.x) > 0.002f || abs(state.targetY - node.position.y) > 0.002f) {
                    state.targetX = node.position.x
                    state.targetY = node.position.y
                    needsAnim = true
                }
            }
        }
        if (draggingId != null && draggingId !in activeIds) {
            draggingId = null
            onActiveChange?.invoke(null, null)
            needsAnim = true
        }
        if (needsAnim) ensureAnimating() else invalidate()
    }

    fun animateAllToCenter() {
        for ((id, state) in physics) {
            if (id != draggingId) {
                state.coasting = false
                state.targetX = 0f
                state.targetY = 0f
            }
        }
        ensureAnimating()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = dp(356f).toInt()
        val desiredH = min(w, maxH).coerceAtLeast(dp(260f).toInt())
        setMeasuredDimension(w, resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        val pad = dp(34f)
        radius = (min(w, h) / 2f - pad).coerceAtLeast(dp(48f))
        stageBgPaint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(0xFF1F1934.toInt(), 0xFF141023.toInt(), 0xFF0E0B18.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun screenX(nx: Float) = cx + nx * radius
    private fun screenY(ny: Float) = cy - ny * radius

    private fun ensureAnimating() {
        if (!animating) {
            animating = true
            lastFrameMs = SystemClock.uptimeMillis()
            postOnAnimation(frameTick)
        }
    }

    private fun stepPhysics() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(4L, 33L)) / 1000f
        lastFrameMs = now

        var stillMoving = false

        // Smoothly fade center snap ring
        val targetRingAlpha = if (draggingId != null) 1f else 0f
        snapRingAlpha += (targetRingAlpha - snapRingAlpha) * (1f - exp(-14f * dt))
        if (abs(snapRingAlpha - targetRingAlpha) > 0.01f) {
            stillMoving = true
        } else {
            snapRingAlpha = targetRingAlpha
        }

        for (node in nodes) {
            val st = physics[node.id] ?: continue
            val isDragging = node.id == draggingId

            // Smooth orb scale animation
            val targetScale = if (isDragging) 1.24f else 1f
            st.dragScale += (targetScale - st.dragScale) * (1f - exp(-18f * dt))
            if (abs(st.dragScale - targetScale) > 0.005f) stillMoving = true
            else st.dragScale = targetScale

            if (st.coasting) {
                // Fling momentum with silky fluid friction + soft outer-rim bounce
                val friction = exp(-7.5f * dt)
                st.vx *= friction
                st.vy *= friction
                st.x += st.vx * dt
                st.y += st.vy * dt

                val r = hypot(st.x.toDouble(), st.y.toDouble()).toFloat()
                if (r > 1f) {
                    val nx = st.x / r
                    val ny = st.y / r
                    st.x = nx
                    st.y = ny
                    val dot = st.vx * nx + st.vy * ny
                    if (dot > 0f) {
                        st.vx -= 1.25f * dot * nx
                        st.vy -= 1.25f * dot * ny
                    }
                }

                // Gentle magnetic settle into center when gliding slowly near center
                val speed = hypot(st.vx.toDouble(), st.vy.toDouble()).toFloat()
                if (speed < 0.08f) {
                    st.coasting = false
                    val settled = SpatialPosition.clamped(st.x, st.y, snapToCenter = true)
                    st.targetX = settled.x
                    st.targetY = settled.y
                    st.vx = 0f
                    st.vy = 0f
                    if (settled.isCentered && (abs(st.x) > 0.001f || abs(st.y) > 0.001f)) {
                        stillMoving = true
                    }
                } else {
                    stillMoving = true
                }

                val livePos = SpatialPosition.clamped(st.x, st.y, snapToCenter = false)
                onPositionChange?.invoke(node.id, livePos)
            } else {
                // Critically damped spring toward target (silky tracking while dragging & smooth return on reset)
                val stiffness = if (isDragging) 360f else 190f
                val damping = if (isDragging) 34f else 24f
                val ax = (st.targetX - st.x) * stiffness - st.vx * damping
                val ay = (st.targetY - st.y) * stiffness - st.vy * damping
                st.vx += ax * dt
                st.vy += ay * dt
                st.x += st.vx * dt
                st.y += st.vy * dt

                val dist = hypot((st.targetX - st.x).toDouble(), (st.targetY - st.y).toDouble()).toFloat()
                val speed = hypot(st.vx.toDouble(), st.vy.toDouble()).toFloat()
                if (dist > 0.0015f || speed > 0.004f || isDragging) {
                    stillMoving = true
                    val livePos = SpatialPosition.clamped(st.x, st.y, snapToCenter = false)
                    onPositionChange?.invoke(node.id, livePos)
                    if (isDragging) onActiveChange?.invoke(node.id, livePos)
                } else {
                    st.x = st.targetX
                    st.y = st.targetY
                    st.vx = 0f
                    st.vy = 0f
                    val finalPos = SpatialPosition.clamped(st.x, st.y, snapToCenter = true)
                    onPositionChange?.invoke(node.id, finalPos)
                }
            }
        }

        invalidate()
        if (stillMoving) {
            postOnAnimation(frameTick)
        } else {
            animating = false
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return

        // Acoustic soundstage disc
        canvas.drawCircle(cx, cy, radius, stageBgPaint)
        canvas.drawCircle(cx, cy, radius * 0.34f, innerRingPaint)
        canvas.drawCircle(cx, cy, radius * 0.67f, innerRingPaint)
        canvas.drawCircle(cx, cy, radius, outerRingPaint)

        // Crosshairs + 45° ticks
        canvas.drawLine(cx - radius, cy, cx + radius, cy, axisPaint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, axisPaint)
        for (deg in intArrayOf(45, 135, 225, 315)) {
            val rad = Math.toRadians(deg.toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            canvas.drawLine(
                cx + cosA * (radius - dp(8f)),
                cy + sinA * (radius - dp(8f)),
                cx + cosA * radius,
                cy + sinA * radius,
                tickPaint
            )
        }

        // Smoothly faded magnetic center snap zone
        if (snapRingAlpha > 0.01f) {
            dashedRingPaint.alpha = (snapRingAlpha * 115f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, radius * 0.12f, dashedRingPaint)
        }

        // Cardinal labels with safe clearance inside padding
        val textOffset = (directionTextPaint.descent() + directionTextPaint.ascent()) / 2f
        canvas.drawText("前", cx, cy - radius - dp(11f), directionTextPaint)
        canvas.drawText("后", cx, cy + radius + dp(19f), directionTextPaint)
        canvas.drawText("左", cx - radius - dp(17f), cy - textOffset, directionTextPaint)
        canvas.drawText("右", cx + radius + dp(17f), cy - textOffset, directionTextPaint)

        // Acoustic beams
        for (node in nodes) {
            val st = physics[node.id] ?: continue
            val r = hypot(st.x.toDouble(), st.y.toDouble()).toFloat()
            if (r >= SpatialPosition.BYPASS_RADIUS) {
                val nx = screenX(st.x)
                val ny = screenY(st.y)
                val endAlpha = if (node.id == draggingId) 200 else 100
                rayPaint.shader = LinearGradient(
                    cx, cy, nx, ny,
                    withAlpha(node.color, 18),
                    withAlpha(node.color, endAlpha),
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(cx, cy, nx, ny, rayPaint)
            }
        }

        // Center listener headphone badge
        val listenerR = dp(18f)
        canvas.drawCircle(cx, cy, listenerR, listenerFillPaint)
        canvas.drawCircle(cx, cy, listenerR, listenerStrokePaint)
        drawHeadphoneIcon(canvas, cx, cy, dp(8f))

        // Source orbs (no text — pure luminous colored orbs)
        val ordered = if (draggingId == null) nodes else nodes.sortedBy { it.id == draggingId }
        val centeredIds = ordered.filter { n ->
            val st = physics[n.id]
            val r = if (st != null) hypot(st.x.toDouble(), st.y.toDouble()).toFloat() else n.position.radius
            r < SpatialPosition.BYPASS_RADIUS && n.id != draggingId
        }
        val centeredCount = centeredIds.size

        for (node in ordered) {
            val st = physics[node.id]
            val isDragging = node.id == draggingId
            val px = st?.x ?: node.position.x
            val py = st?.y ?: node.position.y
            val scale = st?.dragScale ?: 1f

            var nx = screenX(px)
            var ny = screenY(py)

            val centeredIdx = centeredIds.indexOfFirst { it.id == node.id }
            if (centeredIdx >= 0 && centeredCount > 1) {
                val angle = (centeredIdx * 2.0 * Math.PI / centeredCount) - Math.PI / 2.0
                val spread = dp(24f)
                nx = cx + (cos(angle) * spread).toFloat()
                ny = cy + (sin(angle) * spread).toFloat()
            }

            val orbColor = if (node.muted) 0xFF6B6280.toInt() else node.color
            val baseR = dp(10.5f) * scale
            val levelBoost = if (node.muted) 0f else (node.level / 100f) * dp(11f)
            val haloR = baseR + dp(9f) + levelBoost

            haloPaint.shader = RadialGradient(
                nx, ny, haloR,
                intArrayOf(
                    withAlpha(orbColor, if (isDragging) 145 else 92),
                    withAlpha(orbColor, if (isDragging) 48 else 24),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(nx, ny, haloR, haloPaint)

            nodePaint.color = orbColor
            canvas.drawCircle(nx, ny, baseR, nodePaint)
            canvas.drawCircle(nx - baseR * 0.28f, ny - baseR * 0.28f, baseR * 0.30f, nodeSpecPaint)

            if (scale > 1.04f) {
                nodeActiveRingPaint.alpha = (((scale - 1f) / 0.24f).coerceIn(0f, 1f) * 230f).toInt()
                canvas.drawCircle(nx, ny, baseR + dp(2.5f), nodeActiveRingPaint)
            }
        }
    }

    private fun drawHeadphoneIcon(canvas: Canvas, x: Float, y: Float, r: Float) {
        arcRect.set(x - r, y - r + dp(0.5f), x + r, y + r + dp(0.5f))
        canvas.drawArc(arcRect, 180f, 180f, false, headphonePaint)
        val cupW = dp(3.2f)
        val cupH = dp(6.4f)
        cupRect.set(x - r - cupW * 0.4f, y - dp(0.5f), x - r + cupW * 0.6f, y - dp(0.5f) + cupH)
        canvas.drawRoundRect(cupRect, dp(1.5f), dp(1.5f), headphoneCupPaint)
        cupRect.set(x + r - cupW * 0.6f, y - dp(0.5f), x + r + cupW * 0.4f, y - dp(0.5f) + cupH)
        canvas.drawRoundRect(cupRect, dp(1.5f), dp(1.5f), headphoneCupPaint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (nodes.isEmpty() || radius <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = findTargetNode(event.x, event.y) ?: return false
                draggingId = hit.node.id
                val st = physics.getOrPut(hit.node.id) { PhysicsState(hit.node.position.x, hit.node.position.y) }
                st.coasting = false
                wasSnappedCenter = hypot(st.x.toDouble(), st.y.toDouble()) < SpatialPosition.BYPASS_RADIUS
                // Offset-grab: preserve finger offset when grabbing an orb directly; tap-to-glide when tapping empty space in single-node mode
                if (hit.directHit) {
                    grabOffsetX = hit.screenX - event.x
                    grabOffsetY = hit.screenY - event.y
                } else {
                    grabOffsetX = 0f
                    grabOffsetY = 0f
                }
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                parent?.requestDisallowInterceptTouchEvent(true)
                updateDragTarget(event.x, event.y)
                ensureAnimating()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingId != null) {
                    velocityTracker?.addMovement(event)
                    updateDragTarget(event.x, event.y)
                    ensureAnimating()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val id = draggingId
                if (id != null) {
                    val st = physics[id]
                    if (event.actionMasked == MotionEvent.ACTION_UP && st != null) {
                        velocityTracker?.addMovement(event)
                        velocityTracker?.computeCurrentVelocity(1000)
                        val vxPx = velocityTracker?.xVelocity ?: 0f
                        val vyPx = velocityTracker?.yVelocity ?: 0f
                        val vxNorm = (vxPx / radius) * 0.32f
                        val vyNorm = (-vyPx / radius) * 0.32f
                        val speed = hypot(vxNorm.toDouble(), vyNorm.toDouble()).toFloat()
                        if (speed > 0.35f) {
                            // Launch silky fling momentum
                            st.vx = vxNorm.coerceIn(-4.5f, 4.5f)
                            st.vy = vyNorm.coerceIn(-4.5f, 4.5f)
                            st.coasting = true
                        } else {
                            // Settle cleanly (with magnetic snap if near center)
                            val settled = SpatialPosition.clamped(st.targetX, st.targetY, snapToCenter = true)
                            st.targetX = settled.x
                            st.targetY = settled.y
                            st.coasting = false
                        }
                        performClick()
                    }
                    velocityTracker?.recycle()
                    velocityTracker = null
                    draggingId = null
                    onActiveChange?.invoke(null, null)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    ensureAnimating()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private data class HitResult(val node: Node, val screenX: Float, val screenY: Float, val directHit: Boolean)

    private fun findTargetNode(touchX: Float, touchY: Float): HitResult? {
        val centeredIds = nodes.filter { n ->
            val st = physics[n.id]
            val r = if (st != null) hypot(st.x.toDouble(), st.y.toDouble()).toFloat() else n.position.radius
            r < SpatialPosition.BYPASS_RADIUS
        }
        val centeredCount = centeredIds.size
        var best: HitResult? = null
        var bestDist = dp(46f)

        for (node in nodes) {
            val st = physics[node.id]
            var nx = screenX(st?.x ?: node.position.x)
            var ny = screenY(st?.y ?: node.position.y)
            val centeredIdx = centeredIds.indexOfFirst { it.id == node.id }
            if (centeredIdx >= 0 && centeredCount > 1) {
                val angle = (centeredIdx * 2.0 * Math.PI / centeredCount) - Math.PI / 2.0
                val spread = dp(24f)
                nx = cx + (cos(angle) * spread).toFloat()
                ny = cy + (sin(angle) * spread).toFloat()
            }
            val d = hypot((touchX - nx).toDouble(), (touchY - ny).toDouble()).toFloat()
            if (d < bestDist) {
                bestDist = d
                best = HitResult(node, nx, ny, directHit = true)
            }
        }
        if (best != null) return best

        if (nodes.size == 1) {
            val distFromCenter = hypot((touchX - cx).toDouble(), (touchY - cy).toDouble()).toFloat()
            if (distFromCenter <= radius + dp(24f)) {
                val n = nodes[0]
                return HitResult(n, touchX, touchY, directHit = false)
            }
        }
        return null
    }

    private fun updateDragTarget(touchX: Float, touchY: Float) {
        val id = draggingId ?: return
        val st = physics[id] ?: return
        val desiredX = touchX + grabOffsetX
        val desiredY = touchY + grabOffsetY
        val nx = (desiredX - cx) / radius
        val ny = (cy - desiredY) / radius
        val raw = SpatialPosition.clamped(nx, ny, snapToCenter = false)

        // Smooth magnetic pull near center instead of a harsh cliff
        val r = raw.radius
        val pulled = when {
            r < SpatialPosition.BYPASS_RADIUS -> SpatialPosition.CENTER
            r < 0.13f -> {
                val t = (r - SpatialPosition.BYPASS_RADIUS) / (0.13f - SpatialPosition.BYPASS_RADIUS)
                val scale = (t * t * 0.13f) / r
                SpatialPosition(raw.x * scale, raw.y * scale)
            }
            else -> raw
        }

        if (pulled.isCentered && !wasSnappedCenter) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        wasSnappedCenter = pulled.isCentered
        st.targetX = pulled.x
        st.targetY = pulled.y
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        animating = false
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
