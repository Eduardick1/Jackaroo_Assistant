package com.jackaroo.screencatch.ui

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.jackaroo.screencatch.AppGraph
import com.jackaroo.screencatch.R
import com.jackaroo.screencatch.databinding.OverlayPanelBinding
import com.jackaroo.screencatch.model.AutoClickTarget
import com.jackaroo.screencatch.model.DeckState
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val ANCHOR_V = 2
private val HAND_ANCHOR = RoiBox(0.04f, 0.70f, 0.96f, 0.85f)

/** The spread five-card hand reaches both screen edges. Later drags must stick. */
internal fun handBoxMigration(version: Int, hand: RoiBox): RoiBox? {
    if (version >= ANCHOR_V) return null
    return hand.copy(
        leftPct = min(hand.leftPct, HAND_ANCHOR.leftPct),
        rightPct = max(hand.rightPct, HAND_ANCHOR.rightPct),
    )
}

internal class RankCell(context: Context, private val rank: Rank) : TextView(context) {
    private val density = resources.displayMetrics.density
    private var held = false

    init {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 10f
        includeFontPadding = false
        maxLines = 2
        setTextIsSelectable(false)
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun render(state: DeckState) {
        val count = state.remaining.getValue(rank)
        held = rank in state.handRanks
        alpha = if (count == 0) 0.3f else 1f
        contentDescription = "${rank.shortLabel}, осталось $count" + if (held) ", на руке" else ""
        val label = rank.panelLabel()
        text = SpannableString("$label\n$count").apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(AbsoluteSizeSpan(13, true), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val countStart = label.length + 1
            setSpan(AbsoluteSizeSpan(10, true), countStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (count < 3) {
                setSpan(ForegroundColorSpan(HIGHLIGHT), countStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Use the space above the two lines so the label never moves as the hand changes.
        if (held) canvas.drawCircle(width / 2f, totalPaddingTop - 5f * density, 2.5f * density, DOT)
    }

    private companion object {
        const val HIGHLIGHT = 0xFFFFC107.toInt()
        val DOT = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF55FF88.toInt() }
    }
}

class OverlayService : Service() {
    private val ui = CoroutineScope(Dispatchers.Main.immediate + Job())
    private val themed by lazy { ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault) }
    private val wm: WindowManager by lazy { getSystemService(WindowManager::class.java)!! }
    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val edgePx by lazy { dp(24) }

    private lateinit var binding: OverlayPanelBinding
    private lateinit var panelParams: WindowManager.LayoutParams
    private val cells = ArrayList<RankCell>()
    private var panelShown = false
    private var expanded = true
    private var capturing = false
    private var projectionGen = 0
    private var autoClickListening = false
    private val autoClickListener: (AutoClickTarget) -> Unit = { target ->
        DiscardClickService.tryTap(target) {
            autoClickAllowed() && !tapInPanel(target.x, target.y)
        }
    }

    private var handBox = HAND_ANCHOR
    private var centerBox = CENTER_ANCHOR
    private var handView: View? = null
    private var centerView: View? = null
    private var menuView: View? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        AppGraph.analyzer.clearObservations()
        AppGraph.tracker.resetAll()
        migrateRoi(this)
        handBox = prefs.stored("hand_", HAND_ANCHOR)
        centerBox = prefs.stored("center_", CENTER_ANCHOR)
        ui.launch {
            DiscardClickService.status.collect {
                refreshAutoClickListener()
                menuView?.findViewById<TextView>(R.id.menu_autoclick_status)?.let { status ->
                    status.text = autoClickStatus()
                    resizeMenu(status.parent as View)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        showPanel()
        if (intent != null && panelShown) startCapture(intent)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capturing = false
        refreshAutoClickListener()
        ui.cancel()
        hideMenu()
        if (panelShown) runCatching { wm.removeView(binding.root) }
        try {
            AppGraph.analyzer.stop()
        } finally {
            AppGraph.analyzer.clearObservations()
            AppGraph.tracker.resetAll()
            hideCalibration()
            super.onDestroy()
        }
    }

    private fun startInForeground() {
        val channelId = "capture"
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(channelId, "Capture", NotificationManager.IMPORTANCE_LOW),
        )
        val note = Notification.Builder(this, channelId)
            .setSmallIcon(noteIcon())
            .setContentTitle("Jackaroo screen catch")
            .build()
        // API 34 requires this foreground type before getMediaProjection.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTE_ID, note)
        }
    }

    private fun showPanel() {
        if (panelShown) return
        binding = OverlayPanelBinding.inflate(LayoutInflater.from(themed))
        panelParams = overlayParams(0, 0).apply { y = dp(32) }
        applyPanelSize()
        buildCells()
        wirePanel()
        binding.root.alpha = prefs.getFloat(KEY_ALPHA, 1f).coerceIn(MIN_ALPHA, 1f)
        render(AppGraph.tracker.state.value)
        try {
            wm.addView(binding.root, panelParams)
        } catch (_: RuntimeException) {
            stopSelf()
            return
        }
        panelShown = true
        ui.launch { AppGraph.tracker.state.collect { render(it) } }
    }

    private fun buildCells() {
        Rank.entries.forEach { rank ->
            val cell = RankCell(themed, rank).apply {
                setOnClickListener { AppGraph.tracker.adjustCard(rank, -1) }
                setOnLongClickListener {
                    AppGraph.tracker.adjustCard(rank, 1)
                    true
                }
            }
            cells.add(cell)
            binding.rankRow.addView(
                cell,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
        }
    }

    private fun wirePanel() {
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val round = AppGraph.tracker.state.value.round
                AppGraph.tracker.setRound(if (round in 1..2) round + 1 else 1)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                AppGraph.analyzer.clearObservations()
                AppGraph.tracker.resetAll()
                // No VIBRATE permission; this haptic is the one vibration.
                binding.roundBadge.performHapticFeedback(
                    HapticFeedbackConstants.LONG_PRESS,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or
                        HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
                )
            }
        })
        binding.roundBadge.setTextIsSelectable(false)
        binding.collapsedIcon.setTextIsSelectable(false)
        binding.roundBadge.setOnTouchListener { _, event ->
            taps.onTouchEvent(event)
            true
        }
        binding.dragEdge.setOnTouchListener(panelDrag { setExpanded(false) })
        binding.collapsedIcon.setOnTouchListener(panelDrag { setExpanded(true) })
        binding.gear.contentDescription = "Настройки"
        binding.gear.setOnClickListener { toggleMenu() }
    }

    private fun panelDrag(onTap: () -> Unit): View.OnTouchListener {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        return View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    downX = event.rawX
                    downY = event.rawY
                    startX = panelParams.x
                    startY = panelParams.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        hideMenu()
                    }
                    if (dragging) movePanel(startX + dx.toInt(), startY + dy.toInt())
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) onTap()
                    true
                }
                else -> false
            }
        }
    }

    private fun movePanel(x: Int, y: Int) {
        val (sw, sh) = screen()
        val maxX = (sw - panelParams.width).coerceAtLeast(0)
        val maxY = (sh - panelParams.height).coerceAtLeast(0)
        panelParams.x = x.coerceIn(0, maxX)
        panelParams.y = y.coerceIn(0, maxY)
        wm.updateViewLayout(binding.root, panelParams)
    }

    private fun setExpanded(open: Boolean) {
        if (expanded == open) return
        expanded = open
        if (!open) {
            hideMenu()
            hideCalibration()
        }
        binding.panel.visibility = if (open) View.VISIBLE else View.GONE
        binding.collapsedIcon.visibility = if (open) View.GONE else View.VISIBLE
        applyPanelSize()
        val (sw, sh) = screen()
        panelParams.x = panelParams.x.coerceIn(0, (sw - panelParams.width).coerceAtLeast(0))
        panelParams.y = panelParams.y.coerceIn(0, (sh - panelParams.height).coerceAtLeast(0))
        wm.updateViewLayout(binding.root, panelParams)
    }

    // shortcut: size is captured here, not on rotation — recompute if a match is played sideways.
    private fun applyPanelSize() {
        panelParams.width = if (expanded) screen().first else dp(40)
        panelParams.height = if (expanded) dp(60) else dp(40)
    }

    private fun render(state: DeckState) {
        val label = "R${state.round}" + if (state.isSynced) "" else "?"
        binding.roundBadge.text = label
        binding.collapsedIcon.text = label
        cells.forEach { it.render(state) }
    }

    private fun startCapture(intent: Intent) {
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = resultData(intent) ?: return
        if (code != Activity.RESULT_OK) return
        val gen = ++projectionGen
        if (capturing) {
            capturing = false
            refreshAutoClickListener()
            AppGraph.analyzer.stop()
        }
        val projection = try {
            getSystemService(MediaProjectionManager::class.java)!!.getMediaProjection(code, data)
        } catch (_: SecurityException) {
            stopSelf()
            return
        }
        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    if (gen == projectionGen) {
                        capturing = false
                        refreshAutoClickListener()
                        stopSelf()
                    }
                }
            },
            Handler(Looper.getMainLooper()),
        )
        AppGraph.analyzer.updateRoi(handBox, centerBox)
        val (width, height) = screen()
        AppGraph.analyzer.start(projection, width, height)
        if (handView != null) AppGraph.analyzer.setCalibrating(true)
        capturing = true
        refreshAutoClickListener()
    }

    private fun autoClickAllowed(): Boolean = capturing && panelShown &&
        prefs.getBoolean(DiscardClickService.KEY_ENABLED, false) &&
        menuView == null && handView == null && DiscardClickService.isConnected

    private fun refreshAutoClickListener() {
        val enabled = autoClickAllowed()
        if (enabled == autoClickListening) return
        autoClickListening = enabled
        AppGraph.analyzer.setAutoClickListener(if (enabled) autoClickListener else null)
    }

    private fun autoClickStatus(): String = when {
        !prefs.getBoolean(DiscardClickService.KEY_ENABLED, false) -> "Автоклик выключен."
        !DiscardClickService.isConnected -> "Включите службу в настройках Android."
        !capturing -> "Запустите захват экрана."
        handView != null -> "Приостановлен: открыты зоны."
        else -> DiscardClickService.status.value
    }

    private fun resultData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
    }

    private fun toggleMenu() {
        if (menuView != null) hideMenu() else showMenu()
    }

    private fun showMenu() {
        if (menuView != null || !panelShown) return
        val view = LayoutInflater.from(themed).inflate(R.layout.overlay_menu, null)
        val alphaBar = view.findViewById<SeekBar>(R.id.menu_alpha)
        val confirm = view.findViewById<View>(R.id.menu_confirm)
        val autoClick = view.findViewById<Switch>(R.id.menu_autoclick)
        autoClick.isChecked = prefs.getBoolean(DiscardClickService.KEY_ENABLED, false)
        autoClick.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(DiscardClickService.KEY_ENABLED, checked).apply()
            refreshAutoClickListener()
            view.findViewById<TextView>(R.id.menu_autoclick_status).text = autoClickStatus()
            resizeMenu(view)
        }
        view.findViewById<TextView>(R.id.menu_autoclick_status).text = autoClickStatus()
        view.findViewById<View>(R.id.menu_accessibility).setOnClickListener {
            hideMenu()
            DiscardClickService.openSettings(this)
        }
        alphaBar.progress = (binding.root.alpha * 100f).toInt().coerceIn((MIN_ALPHA * 100).toInt(), 100)
        alphaBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val floor = (MIN_ALPHA * 100).toInt()
                val clamped = progress.coerceAtLeast(floor)
                if (clamped != progress) seekBar?.progress = clamped
                binding.root.alpha = clamped / 100f
                if (fromUser) prefs.edit().putFloat(KEY_ALPHA, binding.root.alpha).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        view.findViewById<View>(R.id.menu_zones).setOnClickListener { toggleCalibration() }
        view.findViewById<View>(R.id.menu_auto).setOnClickListener { snapAnchors() }
        view.findViewById<View>(R.id.menu_opacity).setOnClickListener {
            confirm.visibility = View.GONE
            alphaBar.visibility = if (alphaBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            resizeMenu(view)
        }
        view.findViewById<View>(R.id.menu_stop).setOnClickListener {
            alphaBar.visibility = View.GONE
            confirm.visibility = View.VISIBLE
            resizeMenu(view)
        }
        view.findViewById<View>(R.id.menu_no).setOnClickListener {
            confirm.visibility = View.GONE
            resizeMenu(view)
        }
        view.findViewById<View>(R.id.menu_yes).setOnClickListener {
            capturing = false
            refreshAutoClickListener()
            try {
                AppGraph.analyzer.stop()
            } finally {
                stopSelf()
            }
        }
        val (sw, sh) = screen()
        val cardW = dp(320).coerceAtMost(sw)
        val cardH = measureMenu(view, cardW, sh)
        val cardX = (panelParams.x + panelParams.width - cardW).coerceIn(0, (sw - cardW).coerceAtLeast(0))
        val below = panelParams.y + panelParams.height + dp(4)
        val cardY = if (below + cardH <= sh) below else (panelParams.y - cardH - dp(4)).coerceAtLeast(0)
        val scrim = FrameLayout(themed).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) onMenuScrimUp(view, event.rawX, event.rawY)
                true
            }
        }
        scrim.addView(view, FrameLayout.LayoutParams(cardW, cardH).apply {
            leftMargin = cardX
            topMargin = cardY
        })
        try {
            wm.addView(
                scrim,
                overlayParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                ),
            )
        } catch (_: RuntimeException) {
            return
        }
        menuView = scrim
        refreshAutoClickListener()
    }

    private fun resizeMenu(card: View) {
        val params = card.layoutParams as? FrameLayout.LayoutParams ?: return
        val (_, sh) = screen()
        params.height = measureMenu(card, params.width, sh)
        if (params.topMargin + params.height > sh) params.topMargin = (sh - params.height).coerceAtLeast(0)
        card.layoutParams = params
    }

    private fun measureMenu(card: View, width: Int, maxHeight: Int): Int {
        card.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
        )
        return card.measuredHeight
    }

    /** A near miss still hits the icon. A tap on the panel only closes, so the gear still toggles. */
    private fun onMenuScrimUp(card: View, rawX: Float, rawY: Float) {
        if (tapInPanel(rawX, rawY)) {
            hideMenu()
            return
        }
        val slop = dp(24).toFloat()
        val seek = card.findViewById<View>(R.id.menu_alpha)
        if (seek.visibility == View.VISIBLE && distToView(seek, rawX, rawY) <= slop) return
        // The switch handles direct taps itself; the scrim only sees misses around its row.
        val toggle = card.findViewById<Switch>(R.id.menu_autoclick)
        if (distToView(toggle, rawX, rawY) == 0f) {
            toggle.toggle()
            return
        }
        val hit = MENU_HIT_IDS.map { card.findViewById<View>(it) }
            .filter { target ->
                val parent = target.parent as? View
                target.visibility == View.VISIBLE && (parent == null || parent.visibility == View.VISIBLE)
            }
            .minByOrNull { distToView(it, rawX, rawY) }
            ?.takeIf { distToView(it, rawX, rawY) <= slop }
        if (hit != null) hit.performClick() else hideMenu()
    }

    private fun tapInPanel(rawX: Float, rawY: Float): Boolean {
        val loc = IntArray(2)
        binding.root.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX < loc[0] + binding.root.width &&
            rawY >= loc[1] && rawY < loc[1] + binding.root.height
    }

    private fun distToView(view: View, rawX: Float, rawY: Float): Float {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val left = loc[0].toFloat()
        val top = loc[1].toFloat()
        val right = left + view.width
        val bottom = top + view.height
        val dx = when {
            rawX < left -> left - rawX
            rawX > right -> rawX - right
            else -> 0f
        }
        val dy = when {
            rawY < top -> top - rawY
            rawY > bottom -> rawY - bottom
            else -> 0f
        }
        return hypot(dx, dy)
    }

    private fun hideMenu() {
        menuView?.let { runCatching { wm.removeView(it) } }
        menuView = null
        refreshAutoClickListener()
    }

    private fun toggleCalibration() {
        if (handView != null) hideCalibration() else showCalibration()
    }

    /** Puts both boxes back on the screenshot anchors. Dragging afterwards keeps the correction. */
    private fun snapAnchors() {
        handBox = HAND_ANCHOR
        centerBox = CENTER_ANCHOR
        prefs.saveRoi(handBox, centerBox)
        AppGraph.analyzer.updateRoi(handBox, centerBox)
        val hand = handView
        val center = centerView
        if (hand == null || center == null) {
            showCalibration()
            return
        }
        wm.updateViewLayout(hand, paramsFor(handBox))
        wm.updateViewLayout(center, paramsFor(centerBox))
    }

    private fun showCalibration() {
        if (handView != null) return
        val hand = roiBox(R.drawable.ic_roi_hand, "Рука", Color.parseColor("#6600ACC1"), Color.parseColor("#FF00ACC1"))
        val center = roiBox(R.drawable.ic_roi_center, "Сброс", Color.parseColor("#66EF6C00"), Color.parseColor("#FFEF6C00"))
        AppGraph.analyzer.setCalibrating(true)
        try {
            wm.addView(hand, paramsFor(handBox))
            wm.addView(center, paramsFor(centerBox))
        } catch (_: RuntimeException) {
            runCatching { wm.removeView(hand) }
            runCatching { wm.removeView(center) }
            AppGraph.analyzer.setCalibrating(false)
            return
        }
        handView = hand
        centerView = center
        refreshAutoClickListener()
        attachRoiDrag(hand)
        attachRoiDrag(center)
    }

    private fun hideCalibration() {
        if (handView == null && centerView == null) return
        handView?.let { runCatching { wm.removeView(it) } }
        centerView?.let { runCatching { wm.removeView(it) } }
        handView = null
        centerView = null
        AppGraph.analyzer.setCalibrating(false)
        refreshAutoClickListener()
    }

    private fun roiBox(icon: Int, label: String, fill: Int, stroke: Int): View {
        val view = LayoutInflater.from(themed).inflate(R.layout.roi_box, null)
        view.findViewById<ImageView>(R.id.roi_icon).setImageResource(icon)
        view.findViewById<TextView>(R.id.roi_label).text = label
        view.background = GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(2), stroke)
        }
        return view
    }

    private fun attachRoiDrag(view: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var startW = 0
        var startH = 0
        var resize = false
        view.setOnTouchListener { _, event ->
            val params = view.layoutParams as WindowManager.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    startW = params.width
                    startH = params.height
                    val width = if (view.width > 0) view.width else params.width
                    val height = if (view.height > 0) view.height else params.height
                    resize = event.x >= width - edgePx || event.y >= height - edgePx
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    val (sw, sh) = screen()
                    if (resize) {
                        val maxW = (sw - startX).coerceAtLeast(1)
                        val maxH = (sh - startY).coerceAtLeast(1)
                        params.width = (startW + dx).coerceIn(min(edgePx * 2, maxW), maxW)
                        params.height = (startH + dy).coerceIn(min(edgePx * 2, maxH), maxH)
                        params.x = startX
                        params.y = startY
                    } else {
                        params.x = (startX + dx).coerceIn(0, (sw - params.width).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(0, (sh - params.height).coerceAtLeast(0))
                    }
                    wm.updateViewLayout(view, params)
                    val box = boxFrom(params)
                    if (view === handView) handBox = box else centerBox = box
                    prefs.saveRoi(handBox, centerBox)
                    AppGraph.analyzer.updateRoi(handBox, centerBox)
                    true
                }
                else -> true
            }
        }
    }

    private fun paramsFor(box: RoiBox): WindowManager.LayoutParams {
        val (sw, sh) = screen()
        val safeW = sw.coerceAtLeast(1)
        val safeH = sh.coerceAtLeast(1)
        val left = (box.leftPct * safeW).toInt().coerceIn(0, safeW - 1)
        val top = (box.topPct * safeH).toInt().coerceIn(0, safeH - 1)
        val right = (box.rightPct * safeW).toInt().coerceIn(left + 1, safeW)
        val bottom = (box.bottomPct * safeH).toInt().coerceIn(top + 1, safeH)
        return overlayParams(right - left, bottom - top).apply {
            x = left
            y = top
        }
    }

    private fun boxFrom(params: WindowManager.LayoutParams): RoiBox {
        val (sw, sh) = screen()
        val swf = sw.toFloat().coerceAtLeast(1f)
        val shf = sh.toFloat().coerceAtLeast(1f)
        val left = (params.x / swf).coerceIn(0f, 1f)
        val top = (params.y / shf).coerceIn(0f, 1f)
        val right = ((params.x + params.width) / swf).coerceIn(0f, 1f)
        val bottom = ((params.y + params.height) / shf).coerceIn(0f, 1f)
        return RoiBox(min(left, right), min(top, bottom), max(left, right), max(top, bottom))
    }

    private fun overlayParams(width: Int, height: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }

    @Suppress("DEPRECATION")
    private fun screen(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        val metrics = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun noteIcon(): Icon {
        val size = dp(24)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(size / 2f, size / 2f, size / 3f, paint)
        return Icon.createWithBitmap(bitmap)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt().coerceAtLeast(1)

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        private const val PREFS = "roi"
        private const val NOTE_ID = 1
        private const val KEY_ALPHA = "widget_alpha"
        private const val KEY_ANCHOR = "anchor_v"
        private const val MIN_ALPHA = 0.25f
        private val MENU_HIT_IDS = intArrayOf(
            R.id.menu_zones,
            R.id.menu_auto,
            R.id.menu_opacity,
            R.id.menu_stop,
            R.id.menu_yes,
            R.id.menu_no,
            R.id.menu_accessibility,
        )

        private val CENTER_ANCHOR = RoiBox(0.36f, 0.31f, 0.64f, 0.48f)

        internal fun migrateRoi(context: Context) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val hand = handBoxMigration(
                prefs.getInt(KEY_ANCHOR, 0),
                prefs.stored("hand_", HAND_ANCHOR),
            ) ?: return
            prefs.saveRoi(hand, prefs.stored("center_", CENTER_ANCHOR))
        }

        private fun SharedPreferences.stored(prefix: String, fallback: RoiBox): RoiBox {
            val left = getFloat(prefix + "l", fallback.leftPct).coerceIn(0f, 1f)
            val top = getFloat(prefix + "t", fallback.topPct).coerceIn(0f, 1f)
            val right = getFloat(prefix + "r", fallback.rightPct).coerceIn(0f, 1f)
            val bottom = getFloat(prefix + "b", fallback.bottomPct).coerceIn(0f, 1f)
            return RoiBox(min(left, right), min(top, bottom), max(left, right), max(top, bottom))
        }

        private fun SharedPreferences.saveRoi(handBox: RoiBox, centerBox: RoiBox) {
            edit()
                .putFloat("hand_l", handBox.leftPct)
                .putFloat("hand_t", handBox.topPct)
                .putFloat("hand_r", handBox.rightPct)
                .putFloat("hand_b", handBox.bottomPct)
                .putFloat("center_l", centerBox.leftPct)
                .putFloat("center_t", centerBox.topPct)
                .putFloat("center_r", centerBox.rightPct)
                .putFloat("center_b", centerBox.bottomPct)
                .putInt(KEY_ANCHOR, ANCHOR_V)
                .apply()
        }
    }
}
