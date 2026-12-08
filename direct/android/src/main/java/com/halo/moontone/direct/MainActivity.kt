package com.halo.moontone.direct

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var roomName: TextView
    private lateinit var roomSubtitle: TextView
    private lateinit var statusPill: TextView
    private lateinit var quickControlsRow: LinearLayout
    private lateinit var loudnessTogglePill: TextView
    private lateinit var bufferTogglePill: TextView
    private lateinit var errorText: TextView
    private lateinit var actionButton: TextView
    private lateinit var bufferDrawer: LinearLayout
    private lateinit var bufferValue: TextView
    private lateinit var bufferSlider: AudioFaderView
    private var bufferDrawerOpen = false

    private lateinit var spatialCard: LinearLayout
    private lateinit var spatialLiveBadge: TextView
    private lateinit var spatialReset: TextView
    private lateinit var spatialPad: SpatialPadView

    private lateinit var sectionHeader: LinearLayout
    private lateinit var countBadge: TextView
    private lateinit var soloBadge: TextView
    private lateinit var muteAllButton: TextView
    private lateinit var emptyState: LinearLayout
    private lateinit var sources: LinearLayout

    private val rows = mutableMapOf<String, SourceRow>()
    private val sourceColors = mutableMapOf<String, Int>()
    private var nextColorIndex = 0

    private data class SourceRow(
        val stream: Stream,
        val view: View,
        val color: Int,
        val title: TextView,
        val spatialBadge: TextView,
        val latency: TextView,
        val level: LevelMeterView,
        val volume: AudioFaderView,
        val volumeValue: TextView,
        val muteChip: TextView,
        val soloChip: TextView
    )

    private val refresh = object : Runnable {
        override fun run() {
            val receiver = ReceiverService.receiver
            val running = receiver != null
            val current = receiver?.streams().orEmpty()
            val solo = receiver?.currentSoloSource()
            val failure = ReceiverService.error

            roomName.showText(receiver?.roomName ?: Build.MODEL)
            roomSubtitle.showText(
                when {
                    !running -> "局域网多设备无损混音"
                    current.isEmpty() -> "320 kbps · 等待设备连接"
                    else -> "320 kbps · ${current.size} 台设备混音中"
                }
            )
            statusPill.showText(if (running) "● 运行中" else "● 未开启")
            statusPill.setTextColor(if (running) MINT else MUTED)
            statusPill.background = pillDrawable(
                if (running) MINT_SOFT else SURFACE_HIGH,
                999,
                if (running) MINT_BORDER else BORDER
            )

            errorText.visibility = if (failure != null) View.VISIBLE else View.GONE
            if (failure != null) errorText.showText(failure)

            actionButton.showText(if (running) "退出音频组" else "开启音频组")
            actionButton.setTextColor(if (running) DANGER else ON_ACCENT)
            actionButton.background = if (running) {
                ripplePill(DANGER_SOFT, 18, DANGER_BORDER)
            } else {
                rippleGradientPill(ACCENT, VIOLET, 18)
            }

            quickControlsRow.visibility = if (running) View.VISIBLE else View.GONE
            if (!running) bufferDrawerOpen = false
            bufferDrawer.visibility = if (running && bufferDrawerOpen) View.VISIBLE else View.GONE
            if (running) {
                updateLoudnessPill(receiver.loudnessEqualizer)
                if (!bufferSlider.isTracking) {
                    val floorMs = receiver.bufferFloorMs
                    val step = floorMs / OPUS_FRAME_MS
                    if (bufferSlider.progress != step) bufferSlider.progress = step
                    updateBufferBadges(floorMs)
                }
            }

            val showSection = running || current.isNotEmpty()
            sectionHeader.visibility = if (showSection) View.VISIBLE else View.GONE
            countBadge.showText("${current.size}")
            soloBadge.visibility = if (solo != null) View.VISIBLE else View.GONE
            if (solo != null) soloBadge.showText("独听 · ${solo.deviceName ?: solo.address}")
            muteAllButton.visibility = if (current.isNotEmpty()) View.VISIBLE else View.GONE
            if (current.isNotEmpty()) {
                updateMuteAllButton(current.values.all { it.muted })
            }

            emptyState.visibility = if (running && current.isEmpty()) View.VISIBLE else View.GONE

            for (id in rows.keys.toList()) {
                val row = rows.getValue(id)
                if (row.stream !== current[id]) {
                    sources.removeView(row.view)
                    rows.remove(id)
                    sourceColors.remove(id)
                }
            }

            val padNodes = ArrayList<SpatialPadView.Node>(current.size)
            for ((id, stream) in current) {
                val color = sourceColors.getOrPut(id) {
                    NODE_PALETTE[nextColorIndex++ % NODE_PALETTE.size]
                }
                val row = rows.getOrPut(id) { sourceRow(stream, color).also { sources.addView(it.view) } }
                val labelText = stream.deviceName ?: stream.address
                row.title.showText(labelText)
                row.latency.showText("${stream.targetMs}ms")
                row.level.setLevel(stream.inputLevel)
                val percent = stream.volume.percent()
                if (!row.volume.isTracking) {
                    if (row.volume.progress != percent) row.volume.progress = percent
                    row.volumeValue.showText("$percent%")
                    row.volumeValue.setTextColor(if (percent > 100) VIOLET else TEXT)
                }
                row.volume.contentDescription = if (stream.volume.synchronized) "音源音量（与发送设备同步）" else "音源音量"
                updateSpatialBadge(row.spatialBadge, stream.spatialPosition)
                updateMuteChip(row.muteChip, stream.muted)
                updateSoloChip(row.soloChip, solo === stream)
                row.soloChip.contentDescription = "${row.soloChip.text} · ${row.title.text}"
                padNodes.add(
                    SpatialPadView.Node(
                        id = id,
                        color = color,
                        position = stream.spatialPosition,
                        level = stream.inputLevel,
                        muted = stream.muted
                    )
                )
            }

            spatialCard.visibility = if (current.isNotEmpty()) View.VISIBLE else View.GONE
            if (current.isNotEmpty()) {
                spatialPad.setNodes(padNodes)
                updateSpatialReset(current.values.any { !it.spatialPosition.isCentered })
            }

            handler.postDelayed(this, 160)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        configureSystemBars()

        val frame = FrameLayout(this).apply {
            setBackgroundColor(BACKGROUND)
            addView(AuroraBackdropView(this@MainActivity), FrameLayout.LayoutParams(-1, -1))
        }

        val root = column().apply {
            clipChildren = false
            clipToPadding = false
            setPadding(dp(16), dp(20), dp(16), dp(34))
        }
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { _, insets ->
                    val system = insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                    root.setPadding(
                        dp(16) + system.left,
                        dp(16) + system.top,
                        dp(16) + system.right,
                        dp(34) + system.bottom
                    )
                    insets
                }
            }
        }
        frame.addView(scroller, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)

        // Top studio app bar
        val appBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        appBar.addView(BrandMarkView(this), LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(10) })
        val appTitle = label("MoonTone", 22f, TEXT, true).apply {
            letterSpacing = -0.02f
        }
        appBar.addView(appTitle, LinearLayout.LayoutParams(0, -2, 1f))
        statusPill = label("● 未开启", 12f, MUTED, true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = pillDrawable(SURFACE_HIGH, 999, BORDER)
        }
        appBar.addView(statusPill)
        root.addView(appBar)

        // Hero console card
        val heroCard = glassCard(26)
        val roomHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        val roomMeta = column().apply {
            roomName = label(Build.MODEL, 19f, TEXT, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            roomSubtitle = label("局域网多设备无损混音", 12f, MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(roomName)
            addSpaced(roomSubtitle, 3)
        }
        roomHeader.addView(roomMeta, LinearLayout.LayoutParams(0, -2, 1f))
        heroCard.addView(roomHeader)

        errorText = label("", 13f, DANGER).apply {
            visibility = View.GONE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = pillDrawable(DANGER_SOFT, 14, DANGER_BORDER)
        }.also { heroCard.addSpaced(it, 12) }

        actionButton = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(50)
            setPadding(dp(20), dp(13), dp(20), dp(13))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val intent = Intent(this@MainActivity, ReceiverService::class.java)
                if (ReceiverService.receiver != null) stopService(intent) else requestAccess()
            }
        }.also { heroCard.addSpaced(it, 16) }

        quickControlsRow = LinearLayout(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            loudnessTogglePill = pillLabel("响度均衡 · 开", 12f, ACCENT).apply {
                minHeight = dp(36)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val rec = ReceiverService.receiver ?: return@setOnClickListener
                    val next = !rec.loudnessEqualizer
                    rec.loudnessEqualizer = next
                    updateLoudnessPill(next)
                    getSharedPreferences(PLAYBACK_PREFERENCES, MODE_PRIVATE).edit()
                        .putBoolean(LOUDNESS_EQUALIZER, next)
                        .apply()
                }
            }
            bufferTogglePill = pillLabel("缓冲 · 自动", 12f, MUTED).apply {
                minHeight = dp(36)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = ripplePill(SURFACE_HIGH, 16, BORDER)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    bufferDrawerOpen = !bufferDrawerOpen
                    bufferDrawer.visibility = if (bufferDrawerOpen) View.VISIBLE else View.GONE
                }
            }
            addView(loudnessTogglePill, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            addView(bufferTogglePill, LinearLayout.LayoutParams(0, -2, 1f))
        }.also { heroCard.addSpaced(it, 10) }

        // Collapsible anti-jitter buffer drawer
        bufferDrawer = column().apply {
            visibility = View.GONE
            addView(View(this@MainActivity).apply { setBackgroundColor(BORDER) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(14) })
            val headerRow = LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
                addView(label("抗干扰缓冲", 13f, MUTED, true), LinearLayout.LayoutParams(0, -2, 1f))
                bufferValue = label("自动", 12f, ACCENT, true).apply {
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = pillDrawable(ACCENT_SOFT, 999)
                }.also(::addView)
            }
            addView(headerRow)
            bufferSlider = AudioFaderView(this@MainActivity).apply {
                max = MAX_BUFFER_FLOOR_MS / OPUS_FRAME_MS
                accentColor = ACCENT
                accentEndColor = VIOLET
                contentDescription = "抗干扰缓冲"
                onChange = { step, fromUser ->
                    if (fromUser) updateBufferBadges(step * OPUS_FRAME_MS)
                }
                onStopTracking = { step ->
                    val ms = step * OPUS_FRAME_MS
                    updateBufferBadges(ms)
                    ReceiverService.receiver?.setBufferFloorMs(ms)
                    getSharedPreferences(PLAYBACK_PREFERENCES, MODE_PRIVATE).edit()
                        .putInt(BUFFER_FLOOR_MS, ms)
                        .putBoolean(PREFER_STABILITY, ms > 0)
                        .apply()
                }
            }.also { addView(it, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(6) }) }
        }
        heroCard.addView(bufferDrawer)
        root.addSpaced(heroCard, 18)

        // 360° Spatial Soundstage card (visible when connected)
        spatialCard = glassCard(26).apply {
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
            setPadding(dp(12), dp(16), dp(12), dp(14))
            val header = LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), 0, dp(6), 0)
                addView(label("360° 声场", 15f, TEXT, true))
                spatialLiveBadge = pillLabel("", 11f, VIOLET).apply {
                    visibility = View.GONE
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    background = pillDrawable(VIOLET_SOFT, 999)
                }.also {
                    addView(it, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
                }
                addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                spatialReset = pillLabel("全部归中", 12f, MUTED).apply {
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    background = ripplePill(SURFACE_HIGH, 999, BORDER)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val current = ReceiverService.receiver?.streams().orEmpty()
                        current.values.forEach { it.spatialPosition = SpatialPosition.CENTER }
                        rows.values.forEach { updateSpatialBadge(it.spatialBadge, SpatialPosition.CENTER) }
                        updateSpatialReset(false)
                        spatialPad.animateAllToCenter()
                    }
                }.also(::addView)
            }
            addView(header)
            spatialPad = SpatialPadView(this@MainActivity).apply {
                contentDescription = "360度声场定位"
                onPositionChange = { id, pos ->
                    val current = ReceiverService.receiver?.streams().orEmpty()
                    current[id]?.spatialPosition = pos
                    rows[id]?.let { updateSpatialBadge(it.spatialBadge, pos) }
                    updateSpatialReset(current.values.any { !it.spatialPosition.isCentered })
                }
                onActiveChange = { id, pos ->
                    if (id != null && pos != null) {
                        val name = ReceiverService.receiver?.streams()?.get(id)?.let { it.deviceName ?: it.address } ?: ""
                        val shortName = if (name.length > 8) name.take(7) + "…" else name
                        spatialLiveBadge.showText("$shortName · ${pos.directionLabel()}")
                        spatialLiveBadge.visibility = View.VISIBLE
                    } else {
                        spatialLiveBadge.visibility = View.GONE
                    }
                }
            }.also {
                addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
        }.also { root.addSpaced(it, 16) }

        // Connected devices section header
        sectionHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(4), 0, dp(4), 0)
            addView(label("已连接设备", 15f, TEXT, true))
            countBadge = pillLabel("0", 12f, ACCENT).apply {
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = pillDrawable(ACCENT_SOFT, 999)
            }.also {
                addView(it, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            }
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            soloBadge = pillLabel("", 11f, VIOLET).apply {
                visibility = View.GONE
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(96)
                setPadding(dp(9), dp(4), dp(9), dp(4))
                background = pillDrawable(VIOLET_SOFT, 999)
            }.also {
                addView(it, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            }
            muteAllButton = pillLabel("全部静音", 12f, TEXT).apply {
                visibility = View.GONE
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = ripplePill(SURFACE_HIGH, 999, BORDER)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val current = ReceiverService.receiver?.streams().orEmpty()
                    if (current.isEmpty()) return@setOnClickListener
                    val nextMuted = current.values.any { !it.muted }
                    current.values.forEach { it.muted = nextMuted }
                    rows.values.forEach { updateMuteChip(it.muteChip, nextMuted) }
                    updateMuteAllButton(nextMuted)
                }
            }.also(::addView)
        }
        root.addSpaced(sectionHeader, 20)

        emptyState = glassCard(22).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(20), dp(30), dp(20), dp(30))
            addView(label("等待设备加入音频组…", 14f, MUTED).apply { gravity = Gravity.CENTER })
        }.also { root.addSpaced(it, 12) }

        sources = column().also { root.addSpaced(it, 6) }
    }

    private fun configureSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
            window.decorView.post {
                window.insetsController?.setSystemBarsAppearance(
                    0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
        }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
    }

    private fun sourceRow(stream: Stream, nodeColor: Int): SourceRow {
        val row = glassCard(24)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }

        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val colorDot = GlowingDotView(this, nodeColor)
        val title = label("", 16f, TEXT, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val spatialBadge = pillLabel("居中", 11f, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                stream.spatialPosition = SpatialPosition.CENTER
                updateSpatialBadge(this, SpatialPosition.CENTER)
            }
        }
        val latency = pillLabel("", 11f, MUTED, emphasis = false).apply {
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = pillDrawable(SURFACE_HIGH, 999)
        }
        heading.addView(colorDot, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
        heading.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        heading.addView(spatialBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        heading.addView(latency)
        row.addView(heading)

        val level = LevelMeterView(this, nodeColor).apply {
            contentDescription = "输入电平"
        }.also { row.addView(it, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(12) }) }

        val volumeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val volumeValue = label("${stream.volume.percent()}%", 14f, TEXT, true).apply {
            gravity = Gravity.END
            maxLines = 1
            fontFeatureSettings = "tnum"
        }
        val slider = AudioFaderView(this).apply {
            max = MAX_VOLUME_PERCENT
            detentValue = 100
            progress = stream.volume.percent()
            accentColor = nodeColor
            accentEndColor = blendColor(nodeColor, TEXT, 0.35f)
            contentDescription = "音源音量"
            onChange = { progress, fromUser ->
                if (fromUser) {
                    stream.volume.setPercent(progress)
                    volumeValue.showText("$progress%")
                    volumeValue.setTextColor(if (progress > 100) VIOLET else TEXT)
                }
            }
        }
        volumeRow.addView(slider, LinearLayout.LayoutParams(0, dp(38), 1f))
        volumeRow.addView(volumeValue, LinearLayout.LayoutParams(dp(52), -2))
        row.addSpaced(volumeRow, 10)

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val muteChip = actionChip().apply {
            setOnClickListener {
                stream.muted = !stream.muted
                updateMuteChip(this, stream.muted)
            }
        }
        val soloChip = actionChip().apply {
            setOnClickListener { ReceiverService.receiver?.toggleSolo(stream) }
        }
        actions.addView(muteChip, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        actions.addView(soloChip, LinearLayout.LayoutParams(0, -2, 1f))
        row.addSpaced(actions, 10)

        updateSpatialBadge(spatialBadge, stream.spatialPosition)
        updateMuteChip(muteChip, stream.muted)
        updateSoloChip(soloChip, ReceiverService.receiver?.currentSoloSource() === stream)
        return SourceRow(stream, row, nodeColor, title, spatialBadge, latency, level, slider, volumeValue, muteChip, soloChip)
    }

    private fun actionChip() = TextView(this).apply {
        textSize = 13f
        typeface = Typeface.create(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        minHeight = dp(40)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        isClickable = true
        isFocusable = true
    }

    private fun updateLoudnessPill(enabled: Boolean) {
        loudnessTogglePill.showText(if (enabled) "响度均衡 · 开" else "响度均衡 · 关")
        loudnessTogglePill.setTextColor(if (enabled) MINT else MUTED)
        loudnessTogglePill.background = ripplePill(
            if (enabled) MINT_SOFT else SURFACE_HIGH,
            16,
            if (enabled) MINT_BORDER else BORDER
        )
    }

    private fun updateBufferBadges(milliseconds: Int) {
        val manual = milliseconds > 0
        val shortLabel = if (manual) "${milliseconds}ms" else "自动"
        bufferValue.showText(shortLabel)
        bufferValue.setTextColor(if (manual) ACCENT else MUTED)
        bufferValue.background = pillDrawable(if (manual) ACCENT_SOFT else SURFACE_HIGH, 999)

        bufferTogglePill.showText("缓冲 · $shortLabel")
        bufferTogglePill.setTextColor(if (manual) ACCENT else MUTED)
        bufferTogglePill.background = ripplePill(
            if (manual) ACCENT_SOFT else SURFACE_HIGH,
            16,
            if (manual) ACCENT_BORDER else BORDER
        )
    }

    private fun updateMuteAllButton(allMuted: Boolean) {
        muteAllButton.showText(if (allMuted) "取消静音" else "全部静音")
        muteAllButton.setTextColor(if (allMuted) DANGER else TEXT)
        muteAllButton.background = ripplePill(
            if (allMuted) DANGER_SOFT else SURFACE_HIGH,
            999,
            if (allMuted) DANGER_BORDER else BORDER
        )
    }

    private fun updateMuteChip(chip: TextView, muted: Boolean) {
        chip.showText(if (muted) "已静音" else "静音")
        chip.setTextColor(if (muted) DANGER else TEXT)
        chip.background = ripplePill(
            if (muted) DANGER_SOFT else SURFACE_HIGH,
            16,
            if (muted) DANGER_BORDER else BORDER
        )
    }

    private fun updateSoloChip(chip: TextView, active: Boolean) {
        chip.showText(if (active) "恢复混音" else "只听这台")
        chip.setTextColor(if (active) VIOLET else TEXT)
        chip.background = ripplePill(
            if (active) VIOLET_SOFT else SURFACE_HIGH,
            16,
            if (active) VIOLET_BORDER else BORDER
        )
    }

    private fun updateSpatialBadge(badge: TextView, position: SpatialPosition) {
        val centered = position.isCentered
        badge.showText(position.directionLabel())
        badge.setTextColor(if (centered) MUTED else VIOLET)
        badge.background = ripplePill(
            if (centered) SURFACE_HIGH else VIOLET_SOFT,
            999,
            if (centered) Color.TRANSPARENT else VIOLET_BORDER
        )
    }

    private fun updateSpatialReset(anyOffCenter: Boolean) {
        spatialReset.setTextColor(if (anyOffCenter) VIOLET else MUTED)
        spatialReset.background = ripplePill(
            if (anyOffCenter) VIOLET_SOFT else SURFACE_HIGH,
            999,
            if (anyOffCenter) VIOLET_BORDER else BORDER
        )
    }

    private fun label(value: String, size: Float, color: Int, emphasis: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (emphasis) typeface = Typeface.create(typeface, Typeface.BOLD)
        }

    private fun pillLabel(value: String, size: Float, color: Int, emphasis: Boolean = true) =
        label(value, size, color, emphasis).apply {
            maxLines = 1
            includeFontPadding = false
            gravity = Gravity.CENTER
        }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun glassCard(radiusDp: Int) = column().apply {
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(SURFACE_TOP, SURFACE_BOTTOM)
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), BORDER)
        }
    }

    private fun pillDrawable(fill: Int, radiusDp: Int, stroke: Int = Color.TRANSPARENT) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    private fun ripplePill(fill: Int, radiusDp: Int, stroke: Int = Color.TRANSPARENT): Drawable {
        val content = pillDrawable(fill, radiusDp, stroke)
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(RIPPLE), content, mask)
    }

    private fun rippleGradientPill(start: Int, end: Int, radiusDp: Int): Drawable {
        val content = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(start, end)
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(0x33000000), content, mask)
    }

    private fun LinearLayout.addSpaced(view: View, margin: Int) =
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })

    private fun TextView.showText(value: String) {
        if (text.toString() != value) text = value
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun blendColor(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        return Color.rgb(
            (Color.red(a) * inv + Color.red(b) * ratio).toInt().coerceIn(0, 255),
            (Color.green(a) * inv + Color.green(b) * ratio).toInt().coerceIn(0, 255),
            (Color.blue(a) * inv + Color.blue(b) * ratio).toInt().coerceIn(0, 255)
        )
    }

    private fun requestAccess() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 37) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (permissions.isEmpty()) launchReceiver() else requestPermissions(permissions.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != 1) return
        if (Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) {
            launchReceiver()
        } else {
            Toast.makeText(this, "需要局域网权限", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchReceiver() = startForegroundService(Intent(this, ReceiverService::class.java))

    override fun onStart() {
        super.onStart()
        handler.post(refresh)
    }

    override fun onStop() {
        handler.removeCallbacks(refresh)
        super.onStop()
    }

    private class AuroraBackdropView(context: Context) : View(context) {
        private val blueGlow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val violetGlow = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            val r = w * 0.78f
            blueGlow.shader = RadialGradient(
                w * 0.14f, h * 0.04f, r,
                intArrayOf(0x2872B8FF, 0x0A72B8FF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            violetGlow.shader = RadialGradient(
                w * 0.88f, h * 0.12f, r * 0.9f,
                intArrayOf(0x26C5BCFF, 0x08C5BCFF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), blueGlow)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), violetGlow)
        }
    }

    private class BrandMarkView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0A0F1D.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0A0F1D.toInt()
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private val arcRect = RectF()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            bgPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                ACCENT, VIOLET, Shader.TileMode.CLAMP
            )
            arcPaint.strokeWidth = w * 0.09f
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, w * 0.30f, h * 0.30f, bgPaint)
            // Crescent + acoustic wave mark
            canvas.drawCircle(w * 0.36f, h * 0.50f, w * 0.16f, moonPaint)
            arcRect.set(w * 0.36f, h * 0.30f, w * 0.72f, h * 0.70f)
            canvas.drawArc(arcRect, -55f, 110f, false, arcPaint)
            arcRect.set(w * 0.44f, h * 0.21f, w * 0.84f, h * 0.79f)
            canvas.drawArc(arcRect, -50f, 100f, false, arcPaint)
        }
    }

    private class GlowingDotView(context: Context, private val dotColor: Int) : View(context) {
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(cx, cy)
            if (r > 0f) {
                haloPaint.shader = RadialGradient(
                    cx, cy, r,
                    intArrayOf(
                        Color.argb(120, Color.red(dotColor), Color.green(dotColor), Color.blue(dotColor)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.25f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(cx, cy)
            canvas.drawCircle(cx, cy, r, haloPaint)
            canvas.drawCircle(cx, cy, r * 0.52f, corePaint)
        }
    }

    private class LevelMeterView(context: Context, private val startColor: Int) : View(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TRACK }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var level = 0f

        fun setLevel(value: Int) {
            val target = value.coerceIn(0, 100) / 100f
            val next = if (target > level) target else level * 0.65f + target * 0.35f
            if (kotlin.math.abs(next - level) > 0.005f || (target == 0f && level != 0f)) {
                level = if (next < 0.01f && target == 0f) 0f else next
                invalidate()
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0) {
                fillPaint.shader = LinearGradient(
                    0f, 0f, w.toFloat(), 0f,
                    startColor, VIOLET, Shader.TileMode.CLAMP
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            val r = height / 2f
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, r, r, trackPaint)
            if (level > 0f) {
                val fillW = (width * level).coerceAtLeast(height.toFloat())
                rect.set(0f, 0f, fillW.coerceAtMost(width.toFloat()), height.toFloat())
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
        }
    }

    private companion object {
        const val BACKGROUND = 0xFF090810.toInt()
        const val SURFACE_TOP = 0xFF191528.toInt()
        const val SURFACE_BOTTOM = 0xFF120F1E.toInt()
        const val SURFACE_HIGH = 0xFF211C33.toInt()
        const val BORDER = 0x22FFFFFF
        const val TRACK = 0xFF231D36.toInt()
        const val RIPPLE = 0x26FFFFFF
        const val TEXT = 0xFFF5F2FC.toInt()
        const val MUTED = 0xFF968EB0.toInt()
        const val ACCENT = 0xFF72B8FF.toInt()
        const val ACCENT_SOFT = 0x2472B8FF
        const val ACCENT_BORDER = 0x4D72B8FF
        const val ON_ACCENT = 0xFF08101E.toInt()
        const val VIOLET = 0xFFC5BCFF.toInt()
        const val VIOLET_SOFT = 0x24C5BCFF
        const val VIOLET_BORDER = 0x4DC5BCFF
        const val MINT = 0xFF5CE1B8.toInt()
        const val MINT_SOFT = 0x225CE1B8
        const val MINT_BORDER = 0x4D5CE1B8
        const val DANGER = 0xFFFF6B7A.toInt()
        const val DANGER_SOFT = 0x22FF6B7A
        const val DANGER_BORDER = 0x4DFF6B7A
        val NODE_PALETTE = intArrayOf(
            ACCENT,
            VIOLET,
            MINT,
            0xFFFFB86C.toInt(),
            0xFFFF85A1.toInt(),
            0xFF64D2FF.toInt()
        )
    }
}
