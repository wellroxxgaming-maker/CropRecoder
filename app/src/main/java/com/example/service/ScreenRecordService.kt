package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.service.quicksettings.TileService
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AudioSourceOption
import com.example.data.ControlMode
import com.example.data.RecorderSettings
import com.example.data.RecordingPhase
import com.example.data.RecordingRepository
import com.example.data.SettingsRepository
import com.example.recorder.AudioCaptureEngine
import com.example.recorder.CropMath
import com.example.recorder.EglCropEncoder
import com.example.recorder.MuxerCoordinator
import com.example.recorder.RecordingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

class ScreenRecordService : Service(), SensorEventListener {

    companion object {
        private const val TAG = "ScreenRecordService"
        const val CHANNEL_ID = "croprec_recording_channel"
        const val NOTIFICATION_ID = 4101

        const val ACTION_START = "com.example.action.START_RECORD"
        const val ACTION_PAUSE = "com.example.action.PAUSE_RECORD"
        const val ACTION_RESUME = "com.example.action.RESUME_RECORD"
        const val ACTION_STOP = "com.example.action.STOP_RECORD"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val SHAKE_THRESHOLD_G = 2.65f
        private const val SHAKE_COOLDOWN_MS = 1800L

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
        }

        fun controlIntent(context: Context, action: String): Intent {
            return Intent(context, ScreenRecordService::class.java).apply {
                this.action = action
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settingsRepository: SettingsRepository

    private var activeSettings: RecorderSettings = RecorderSettings()
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var eglEncoder: EglCropEncoder? = null
    private var audioEngine: AudioCaptureEngine? = null
    private var muxerCoordinator: MuxerCoordinator? = null

    private var outputUri: Uri? = null
    private var outputFile: File? = null
    private var outputPfd: ParcelFileDescriptor? = null
    private var outputDisplayName: String = ""

    private var timerJob: Job? = null
    private var countdownJob: Job? = null
    private var recordingStartMs = 0L
    private var pausedAtMs = 0L
    private var totalPausedMs = 0L
    private var isPaused = false
    private var isRecording = false
    private var outWidth = 1280
    private var outHeight = 720
    private var densityDpi = 320

    private var sensorManager: SensorManager? = null
    private var lastShakeMs = 0L
    private var screenOffReceiverRegistered = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped externally")
            stopRecordingAndFinish()
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && activeSettings.stopOnScreenOff && isRecording) {
                Log.i(TAG, "Screen turned off — stopping recording like built-in recorder")
                stopRecordingAndFinish()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data != null && !isRecording) {
                    beginSession(resultCode, data)
                }
            }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopRecordingAndFinish()
        }
        return START_NOT_STICKY
    }

    private fun beginSession(resultCode: Int, data: Intent) {
        serviceScope.launch {
            activeSettings = settingsRepository.getSnapshot()
            RecordingStateHolder.setActiveCropRect(activeSettings.cropRect)

            val hasMicPermission = ContextCompat.checkSelfPermission(
                this@ScreenRecordService,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val willRecordAudio = activeSettings.audioSource != AudioSourceOption.MUTE && hasMicPermission

            // Android 14+ requires startForeground() with matching type BEFORE getMediaProjection()
            val notif = buildNotification(title = "Preparing CropRec...", body = "${activeSettings.fps.label} • Invisible Controls", paused = false, showControls = false)
            startForegroundCompat(notif, includeMicrophone = willRecordAudio)

            // Hide floating crop box immediately if user chose Built-in Invisible mode
            if (activeSettings.controlMode == ControlMode.INVISIBLE_NOTIFICATION) {
                stopService(Intent(this@ScreenRecordService, CropOverlayService::class.java))
            }

            // Optional countdown (lets gamer jump into gameplay cleanly)
            val countdownSec = activeSettings.countdown.seconds
            if (countdownSec > 0) {
                countdownJob?.cancel()
                for (sec in countdownSec downTo 1) {
                    RecordingStateHolder.setPhase(RecordingPhase.Countdown(sec))
                    updateNotification(
                        title = "Starting in ${sec}s",
                        body = "Switch to your game • Controls hidden",
                        paused = false,
                        showControls = false
                    )
                    delay(1000L)
                }
            }

            // On outside-crop or ghost modes, notify CropOverlayService to switch into stealth pill / hide
            if (activeSettings.controlMode == ControlMode.OUTSIDE_CROP_STEALTH) {
                val pillIntent = Intent(this@ScreenRecordService, CropOverlayService::class.java).apply {
                    action = CropOverlayService.ACTION_ENTER_STEALTH_PILL
                }
                if (RecordingStateHolder.state.value.overlayVisible) {
                    startService(pillIntent)
                }
            } else {
                stopService(Intent(this@ScreenRecordService, CropOverlayService::class.java))
            }

            startMediaProjectionPipeline(resultCode, data, willRecordAudio)
        }
    }

    private fun startMediaProjectionPipeline(resultCode: Int, data: Intent, willRecordAudio: Boolean) {
        try {
            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpManager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjection permission denied or expired")
            mediaProjection = projection
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

            val (screenW, screenH, dpi) = getRealDisplaySize()
            densityDpi = dpi

            // Calculate cropped output size in landscape coordinates if desired
            val (cropW, cropH) = CropMath.computeOutputSize(
                sourceWidth = screenW,
                sourceHeight = screenH,
                cropRect = activeSettings.cropRect,
                resolution = activeSettings.resolution
            )
            outWidth = cropW
            outHeight = cropH

            val muxer = createOutputMuxer()
            val coordinator = MuxerCoordinator(muxer, expectAudio = willRecordAudio)
            muxerCoordinator = coordinator

            val encoder = EglCropEncoder(
                captureWidth = screenW,
                captureHeight = screenH,
                outputWidth = outWidth,
                outputHeight = outHeight,
                fps = activeSettings.fps.fps,
                bitrateMbps = activeSettings.bitrate.mbps,
                codecOption = activeSettings.codec,
                cropRect = activeSettings.cropRect,
                muxerCoordinator = coordinator
            )
            eglEncoder = encoder
            val inputSurface = encoder.start()

            virtualDisplay = projection.createVirtualDisplay(
                "CropRec-Display",
                screenW,
                screenH,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface,
                null,
                null
            )

            if (willRecordAudio) {
                val engine = AudioCaptureEngine(
                    sourceOption = activeSettings.audioSource,
                    mediaProjection = projection,
                    muxerCoordinator = coordinator
                )
                val audioOk = engine.start()
                if (audioOk) {
                    audioEngine = engine
                } else {
                    Log.w(TAG, "Audio failed to start, continuing with video-only")
                    coordinator.disableAudioTrack()
                }
            }

            isRecording = true
            isPaused = false
            totalPausedMs = 0L
            recordingStartMs = SystemClock.elapsedRealtime()

            registerHelpers()
            startTimerLoop()
            requestTileRefresh()
            vibrateShort()

        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start recording pipeline", t)
            RecordingStateHolder.setPhase(RecordingPhase.Error(t.message ?: "Could not start recording"))
            cleanupPendingOutput()
            teardownEverything()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun createOutputMuxer(): MediaMuxer {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        outputDisplayName = "CropRec_${timestamp}_${activeSettings.fps.fps}fps.mp4"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, outputDisplayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RecordingRepository.RELATIVE_FOLDER)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create MediaStore video entry")
            outputUri = uri
            val pfd = contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Could not open MediaStore output descriptor")
            outputPfd = pfd
            MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CropRec").apply { mkdirs() }
            val file = File(dir, outputDisplayName)
            outputFile = file
            MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
    }

    private fun pauseRecording() {
        if (!isRecording || isPaused) return
        isPaused = true
        pausedAtMs = SystemClock.elapsedRealtime()
        eglEncoder?.setPaused(true)
        audioEngine?.setPaused(true)
        val elapsed = (pausedAtMs - recordingStartMs - totalPausedMs).coerceAtLeast(0L)
        RecordingStateHolder.setPhase(RecordingPhase.Paused(elapsed, outWidth, outHeight, activeSettings.fps.fps))
        updateNotification(
            title = getString(R.string.notif_paused_title, CropMath.formatDuration(elapsed)),
            body = getString(R.string.notif_recording_body, outWidth, outHeight, activeSettings.fps.fps, activeSettings.audioSource.label),
            paused = true,
            showControls = true
        )
        vibrateShort()
    }

    private fun resumeRecording() {
        if (!isRecording || !isPaused) return
        totalPausedMs += (SystemClock.elapsedRealtime() - pausedAtMs).coerceAtLeast(0L)
        isPaused = false
        eglEncoder?.setPaused(false)
        audioEngine?.setPaused(false)
        val elapsed = (SystemClock.elapsedRealtime() - recordingStartMs - totalPausedMs).coerceAtLeast(0L)
        RecordingStateHolder.setPhase(RecordingPhase.Recording(elapsed, outWidth, outHeight, activeSettings.fps.fps))
        updateNotification(
            title = getString(R.string.notif_recording_title, CropMath.formatDuration(elapsed)),
            body = getString(R.string.notif_recording_body, outWidth, outHeight, activeSettings.fps.fps, activeSettings.audioSource.label),
            paused = false,
            showControls = true
        )
        vibrateShort()
    }

    private fun stopRecordingAndFinish() {
        countdownJob?.cancel()
        if (!isRecording) {
            RecordingStateHolder.setPhase(RecordingPhase.Idle)
            teardownEverything()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        isRecording = false
        timerJob?.cancel()
        RecordingStateHolder.setPhase(RecordingPhase.Saving)
        vibrateShort()

        serviceScope.launch(Dispatchers.IO) {
            val savedOk = runCatching {
                audioEngine?.stopAndRelease()
                audioEngine = null
                eglEncoder?.stopAndRelease()
                eglEncoder = null
                muxerCoordinator?.stopAndRelease() ?: false
            }.getOrDefault(false)

            val finalUriStr = finalizeOutput(savedOk)
            teardownEverything()

            if (savedOk && finalUriStr != null) {
                RecordingStateHolder.setPhase(RecordingPhase.Saved(outputDisplayName, finalUriStr))
                RecordingStateHolder.notifyRecordingSaved()
            } else {
                RecordingStateHolder.setPhase(RecordingPhase.Error("Recording stopped too early or had no video frames"))
            }

            requestTileRefresh()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun finalizeOutput(success: Boolean): String? {
        runCatching { outputPfd?.close() }
        outputPfd = null

        val uri = outputUri
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
            return if (success) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    contentResolver.update(uri, values, null, null)
                }
                uri.toString()
            } else {
                runCatching { contentResolver.delete(uri, null, null) }
                null
            }
        }
        val file = outputFile
        if (file != null) {
            return if (success && file.exists() && file.length() > 0L) {
                Uri.fromFile(file).toString()
            } else {
                runCatching { file.delete() }
                null
            }
        }
        return null
    }

    private fun cleanupPendingOutput() {
        runCatching { outputPfd?.close() }
        outputPfd = null
        outputUri?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { contentResolver.delete(it, null, null) }
            }
        }
        outputFile?.let { runCatching { it.delete() } }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && isRecording) {
                if (!isPaused) {
                    val elapsed = (SystemClock.elapsedRealtime() - recordingStartMs - totalPausedMs).coerceAtLeast(0L)
                    RecordingStateHolder.setPhase(
                        RecordingPhase.Recording(elapsed, outWidth, outHeight, activeSettings.fps.fps)
                    )
                    updateNotification(
                        title = getString(R.string.notif_recording_title, CropMath.formatDuration(elapsed)),
                        body = getString(
                            R.string.notif_recording_body,
                            outWidth,
                            outHeight,
                            activeSettings.fps.fps,
                            activeSettings.audioSource.label
                        ),
                        paused = false,
                        showControls = true
                    )
                }
                delay(500L)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isRecording) return
        val (w, h, dpi) = getRealDisplaySize()
        runCatching {
            eglEncoder?.resizeCaptureBuffer(w, h)
            virtualDisplay?.resize(w, h, dpi)
        }
    }

    private fun registerHelpers() {
        if (activeSettings.shakeToStop) {
            val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            sensorManager = sm
            val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accel != null) {
                sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI)
            }
        }
        if (activeSettings.stopOnScreenOff && !screenOffReceiverRegistered) {
            runCatching {
                registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
                screenOffReceiverRegistered = true
            }
        }
    }

    private fun teardownEverything() {
        runCatching { sensorManager?.unregisterListener(this) }
        sensorManager = null
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        muxerCoordinator = null

        // Restore or dismiss overlay cleanly
        if (RecordingStateHolder.state.value.overlayVisible) {
            stopService(Intent(this, CropOverlayService::class.java))
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER || !isRecording) return
        val gX = event.values[0] / SensorManager.GRAVITY_EARTH
        val gY = event.values[1] / SensorManager.GRAVITY_EARTH
        val gZ = event.values[2] / SensorManager.GRAVITY_EARTH
        val gForce = sqrt(gX * gX + gY * gY + gZ * gZ)
        val now = SystemClock.elapsedRealtime()
        if (gForce > SHAKE_THRESHOLD_G && now - lastShakeMs > SHAKE_COOLDOWN_MS) {
            lastShakeMs = now
            Log.i(TAG, "Shake detected — stopping recording")
            stopRecordingAndFinish()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun getRealDisplaySize(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dpi = resources.configuration.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            Triple(bounds.width().coerceAtLeast(640), bounds.height().coerceAtLeast(360), dpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels.coerceAtLeast(640), dm.heightPixels.coerceAtLeast(360), dm.densityDpi)
        }
    }

    private fun startForegroundCompat(notification: Notification, includeMicrophone: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (includeMicrophone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_recording_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_recording_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(title: String, body: String, paused: Boolean, showControls: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(title, body, paused, showControls))
    }

    private fun buildNotification(title: String, body: String, paused: Boolean, showControls: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_croprec)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(0xFFFF4D2E.toInt())
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (showControls) {
            val pauseOrResumeAction = if (paused) {
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_media_play,
                    getString(R.string.notif_action_resume),
                    PendingIntent.getService(
                        this, 1, controlIntent(this, ACTION_RESUME),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                ).build()
            } else {
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_media_pause,
                    getString(R.string.notif_action_pause),
                    PendingIntent.getService(
                        this, 2, controlIntent(this, ACTION_PAUSE),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                ).build()
            }

            val stopAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notif_action_stop),
                PendingIntent.getService(
                    this, 3, controlIntent(this, ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            ).build()

            builder.addAction(pauseOrResumeAction)
            builder.addAction(stopAction)
        }
        return builder.build()
    }

    private fun vibrateShort() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(45L)
            }
        }
    }

    private fun requestTileRefresh() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                TileService.requestListeningState(
                    this,
                    android.content.ComponentName(this, CropRecTileService::class.java)
                )
            }
        }
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        timerJob?.cancel()
        teardownEverything()
        serviceScope.cancel()
        super.onDestroy()
    }
}
