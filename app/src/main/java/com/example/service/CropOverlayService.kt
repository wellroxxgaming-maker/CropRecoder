package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.data.ControlMode
import com.example.data.NormalizedCropRect
import com.example.data.RecordingPhase
import com.example.data.SettingsRepository
import com.example.recorder.CropMath
import com.example.recorder.RecordingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Real interactive floating crop frame overlay over any landscape game!
 * Lets the user visually position/resize their crop box over the exact game area,
 * then either hides completely (Built-in Invisible Mode) or snaps a tiny stealth
 * control pill strictly OUTSIDE the crop box so zero buttons appear in the video.
 */
class CropOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "croprec_overlay_channel"
        const val NOTIFICATION_ID = 4102
        const val ACTION_SHOW_EDITOR = "com.example.action.SHOW_CROP_OVERLAY"
        const val ACTION_ENTER_STEALTH_PILL = "com.example.action.ENTER_STEALTH_PILL"
        const val ACTION_HIDE = "com.example.action.HIDE_CROP_OVERLAY"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: SettingsRepository

    private var rootView: View? = null
    private var isStealthPillMode = false
    private var currentCrop: NormalizedCropRect = NormalizedCropRect.CENTER_4_3

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        settingsRepository = SettingsRepository(applicationContext)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_HIDE -> {
                removeOverlay()
                stopSelf()
            }
            ACTION_ENTER_STEALTH_PILL -> {
                startForegroundCompat()
                showStealthOutsidePill()
            }
            else -> {
                startForegroundCompat()
                scope.launch {
                    val settings = settingsRepository.getSnapshot()
                    currentCrop = settings.cropRect
                    showCropEditorOverlay(settings.fps.fps, settings.controlMode)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_croprec)
            .setContentTitle("Crop Frame Active")
            .setContentText("Drag corners to crop your game screen")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun showCropEditorOverlay(fps: Int, controlMode: ControlMode) {
        removeOverlay()
        isStealthPillMode = false

        val container = FrameLayout(this)
        val cropView = FloatingCropEditorView(this, currentCrop, fps) { updated ->
            currentCrop = updated
            RecordingStateHolder.setActiveCropRect(updated)
            scope.launch { settingsRepository.updateCropRect(updated) }
        }
        container.addView(
            cropView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Compact floating action bar placed at top edge (outside common center crop)
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE6151821.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0xFF2E3546.toInt())
            }
        }

        val hintText = TextView(this).apply {
            text = if (controlMode == ControlMode.INVISIBLE_NOTIFICATION) "Auto-hides on REC" else "Outside-crop pill"
            setTextColor(0xFFA2AABF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(6), 0, dp(10), 0)
        }

        val btnCenter = makePillButton("Center", 0xFF242937.toInt(), 0xFFF3F5FA.toInt()) {
            val centered = CropMath.centerRect(currentCrop)
            currentCrop = centered
            cropView.setCropRect(centered)
            RecordingStateHolder.setActiveCropRect(centered)
            scope.launch { settingsRepository.updateCropRect(centered) }
        }

        val btnClose = makePillButton("Done", 0xFF242937.toInt(), 0xFFF3F5FA.toInt()) {
            scope.launch { settingsRepository.updateCropRect(currentCrop) }
            removeOverlay()
            stopSelf()
        }

        val btnRec = makePillButton("● REC", 0xFFFF4D2E.toInt(), 0xFFFFFFFF.toInt()) {
            scope.launch {
                settingsRepository.updateCropRect(currentCrop)
                // Launch translucent MediaProjection requester immediately
                val recIntent = Intent(this@CropOverlayService, QuickRecordActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(recIntent)
            }
        }

        toolbar.addView(hintText)
        toolbar.addView(btnCenter, lpWithMargin())
        toolbar.addView(btnClose, lpWithMargin())
        toolbar.addView(btnRec, lpWithMargin())

        val toolbarLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dp(18)
        }
        container.addView(toolbar, toolbarLp)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        rootView = container
        RecordingStateHolder.setOverlayVisible(true)
        runCatching { windowManager.addView(container, params) }
    }

    /**
     * Snaps a minimal translucent Pause/Stop pill strictly OUTSIDE the user's crop region
     * so the GPU shader never captures it inside the recorded MP4.
     */
    private fun showStealthOutsidePill() {
        removeOverlay()
        isStealthPillMode = true

        val crop = RecordingStateHolder.state.value.activeCropRect
        val edge = CropMath.bestOutsideEdge(crop)
        val vertical = (edge == CropMath.OutsideEdge.LEFT || edge == CropMath.OutsideEdge.RIGHT)

        val pill = LinearLayout(this).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = 0.72f
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xD90E1015.toInt())
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), 0x66FF4D2E)
            }
        }

        val btnPause = TextView(this).apply {
            text = "❚❚"
            setTextColor(0xFFF3F5FA.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setOnClickListener {
                val phase = RecordingStateHolder.state.value.phase
                val action = if (phase is RecordingPhase.Paused) {
                    ScreenRecordService.ACTION_RESUME
                } else {
                    ScreenRecordService.ACTION_PAUSE
                }
                text = if (action == ScreenRecordService.ACTION_PAUSE) "▶" else "❚❚"
                startService(ScreenRecordService.controlIntent(this@CropOverlayService, action))
            }
        }

        val btnStop = TextView(this).apply {
            text = "■"
            setTextColor(0xFFFF4D2E.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setOnClickListener {
                startService(ScreenRecordService.controlIntent(this@CropOverlayService, ScreenRecordService.ACTION_STOP))
                removeOverlay()
                stopSelf()
            }
        }

        pill.addView(btnPause)
        pill.addView(btnStop)

        val gravity = when (edge) {
            CropMath.OutsideEdge.RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
            CropMath.OutsideEdge.LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
            CropMath.OutsideEdge.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
            CropMath.OutsideEdge.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            x = dp(6)
            y = dp(6)
        }

        rootView = pill
        RecordingStateHolder.setOverlayVisible(true)
        runCatching { windowManager.addView(pill, params) }
    }

    private fun makePillButton(label: String, bgColor: Int, fgColor: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(38)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun lpWithMargin() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { marginStart = dp(6) }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun removeOverlay() {
        rootView?.let { runCatching { windowManager.removeView(it) } }
        rootView = null
        RecordingStateHolder.setOverlayVisible(false)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Crop Overlay", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        removeOverlay()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Custom interactive View rendering the darkened mask, crop frame, corner handles,
     * rule-of-thirds grid, and live pixel telemetry badge.
     */
    private class FloatingCropEditorView(
        context: Context,
        initialCrop: NormalizedCropRect,
        private val fps: Int,
        private val onCropChanged: (NormalizedCropRect) -> Unit
    ) : View(context) {

        private var crop = initialCrop.clamped()
        private var dragMode = DragMode.NONE
        private var lastX = 0f
        private var lastY = 0f

        private val maskPaint = Paint().apply { color = Color.argb(145, 8, 10, 14) }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF4D2E.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 10f
            strokeCap = Paint.Cap.ROUND
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 21, 24, 33)
        }
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00E5A0.toInt()
            textSize = 32f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        private val rect = RectF()

        private enum class DragMode { NONE, MOVE, TL, TR, BL, BR }

        fun setCropRect(newCrop: NormalizedCropRect) {
            crop = newCrop.clamped()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            rect.set(crop.left * w, crop.top * h, crop.right * w, crop.bottom * h)

            // 4 darkened mask strips outside crop region
            canvas.drawRect(0f, 0f, w, rect.top, maskPaint)
            canvas.drawRect(0f, rect.bottom, w, h, maskPaint)
            canvas.drawRect(0f, rect.top, rect.left, rect.bottom, maskPaint)
            canvas.drawRect(rect.right, rect.top, w, rect.bottom, maskPaint)

            // Rule of thirds
            val thirdW = rect.width() / 3f
            val thirdH = rect.height() / 3f
            canvas.drawLine(rect.left + thirdW, rect.top, rect.left + thirdW, rect.bottom, gridPaint)
            canvas.drawLine(rect.left + thirdW * 2f, rect.top, rect.left + thirdW * 2f, rect.bottom, gridPaint)
            canvas.drawLine(rect.left, rect.top + thirdH, rect.right, rect.top + thirdH, gridPaint)
            canvas.drawLine(rect.left, rect.top + thirdH * 2f, rect.right, rect.top + thirdH * 2f, gridPaint)

            // Glowing border
            canvas.drawRect(rect, borderPaint)

            // Crisp white corner L-handles
            val len = 46f
            canvas.drawLine(rect.left, rect.top, rect.left + len, rect.top, handlePaint)
            canvas.drawLine(rect.left, rect.top, rect.left, rect.top + len, handlePaint)

            canvas.drawLine(rect.right, rect.top, rect.right - len, rect.top, handlePaint)
            canvas.drawLine(rect.right, rect.top, rect.right, rect.top + len, handlePaint)

            canvas.drawLine(rect.left, rect.bottom, rect.left + len, rect.bottom, handlePaint)
            canvas.drawLine(rect.left, rect.bottom, rect.left, rect.bottom - len, handlePaint)

            canvas.drawLine(rect.right, rect.bottom, rect.right - len, rect.bottom, handlePaint)
            canvas.drawLine(rect.right, rect.bottom, rect.right, rect.bottom - len, handlePaint)

            // Output dimension pill
            val outW = ((rect.width().toInt() / 2) * 2).coerceAtLeast(128)
            val outH = ((rect.height().toInt() / 2) * 2).coerceAtLeast(128)
            val label = "${outW}×${outH}  •  ${fps} FPS"
            val tw = badgeTextPaint.measureText(label) + 44f
            val th = 54f
            val cx = rect.centerX()
            val cy = (rect.bottom + 44f).coerceAtMost(h - 36f)
            val badgeRect = RectF(cx - tw / 2f, cy - th / 2f, cx + tw / 2f, cy + th / 2f)
            canvas.drawRoundRect(badgeRect, 27f, 27f, badgeBgPaint)
            canvas.drawText(label, cx, cy + 11f, badgeTextPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val x = event.x
            val y = event.y
            val handleRadius = 84f

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    rect.set(crop.left * w, crop.top * h, crop.right * w, crop.bottom * h)
                    dragMode = when {
                        abs(x - rect.left) < handleRadius && abs(y - rect.top) < handleRadius -> DragMode.TL
                        abs(x - rect.right) < handleRadius && abs(y - rect.top) < handleRadius -> DragMode.TR
                        abs(x - rect.left) < handleRadius && abs(y - rect.bottom) < handleRadius -> DragMode.BL
                        abs(x - rect.right) < handleRadius && abs(y - rect.bottom) < handleRadius -> DragMode.BR
                        rect.contains(x, y) -> DragMode.MOVE
                        else -> DragMode.NONE
                    }
                    lastX = x
                    lastY = y
                    return dragMode != DragMode.NONE
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (x - lastX) / w
                    val dy = (y - lastY) / h
                    lastX = x
                    lastY = y
                    val next = when (dragMode) {
                        DragMode.TL -> crop.copy(left = crop.left + dx, top = crop.top + dy).clamped()
                        DragMode.TR -> crop.copy(right = crop.right + dx, top = crop.top + dy).clamped()
                        DragMode.BL -> crop.copy(left = crop.left + dx, bottom = crop.bottom + dy).clamped()
                        DragMode.BR -> crop.copy(right = crop.right + dx, bottom = crop.bottom + dy).clamped()
                        DragMode.MOVE -> {
                            val cw = crop.width
                            val ch = crop.height
                            val newL = (crop.left + dx).coerceIn(0f, 1f - cw)
                            val newT = (crop.top + dy).coerceIn(0f, 1f - ch)
                            NormalizedCropRect(newL, newT, newL + cw, newT + ch)
                        }
                        DragMode.NONE -> return false
                    }
                    crop = next
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragMode != DragMode.NONE) {
                        onCropChanged(crop)
                        dragMode = DragMode.NONE
                    }
                    return true
                }
            }
            return false
        }
    }
}
