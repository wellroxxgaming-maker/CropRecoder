package com.example.data

import android.net.Uri
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Normalized crop rectangle in landscape screen coordinates [0f..1f].
 * (0,0) is top-left of the landscape frame, (1,1) is bottom-right.
 */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceIn(0.05f, 1f)
    val height: Float get() = (bottom - top).coerceIn(0.05f, 1f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val isFullScreen: Boolean
        get() = left <= 0.01f && top <= 0.01f && right >= 0.99f && bottom >= 0.99f

    fun clamped(): NormalizedCropRect {
        val minSpan = 0.12f
        val l = left.coerceIn(0f, 1f - minSpan)
        val t = top.coerceIn(0f, 1f - minSpan)
        val r = right.coerceIn(l + minSpan, 1f)
        val b = bottom.coerceIn(t + minSpan, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    companion object {
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
        val CENTER_4_3 = NormalizedCropRect(0.16f, 0.04f, 0.84f, 0.96f)
        val CENTER_SQUARE = NormalizedCropRect(0.24f, 0.04f, 0.76f, 0.96f)
        val SHORTS_VERTICAL = NormalizedCropRect(0.34f, 0f, 0.66f, 1f)
        val CENTER_BAND = NormalizedCropRect(0.12f, 0.18f, 0.88f, 0.82f)
        val SNIPER_CENTER = NormalizedCropRect(0.30f, 0.20f, 0.70f, 0.80f)
    }
}

enum class AspectRatioLock(val label: String, val ratio: Float?) {
    FREE("Free", null),
    LANDSCAPE_16_9("16:9", 16f / 9f),
    VERTICAL_9_16("9:16", 9f / 16f),
    CLASSIC_4_3("4:3", 4f / 3f),
    SQUARE_1_1("1:1", 1f),
    CINEMA_21_9("21:9", 21f / 9f)
}

enum class FpsOption(val fps: Int, val label: String) {
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS"),
    FPS_90(90, "90 FPS"),
    FPS_120(120, "120 FPS")
}

enum class ResolutionOption(val label: String, val shortEdge: Int) {
    R_720P("720p", 720),
    R_1080P("1080p", 1080),
    R_1440P("1440p", 1440),
    NATIVE("Native", 0)
}

enum class BitrateOption(val mbps: Int, val label: String) {
    B_8(8, "8 Mbps"),
    B_12(12, "12 Mbps"),
    B_16(16, "16 Mbps"),
    B_24(24, "24 Mbps"),
    B_32(32, "32 Mbps")
}

enum class AudioSourceOption(val label: String, val subtitle: String) {
    INTERNAL("Internal", "Game audio only (Android 10+)"),
    MIC("Microphone", "Voice commentary only"),
    BOTH("Internal + Mic", "Mixed game audio & voice"),
    MUTE("Muted", "Silent video capture")
}

enum class ControlMode(val label: String, val badge: String, val description: String) {
    INVISIBLE_NOTIFICATION(
        label = "Built-in Invisible",
        badge = "Zero UI",
        description = "No floating switch on screen during gameplay. Pause/Stop from notification shade, Quick Settings tile, or shake."
    ),
    OUTSIDE_CROP_STEALTH(
        label = "Outside-Crop Pill",
        badge = "Excluded",
        description = "Tiny translucent control pill snapped strictly outside your crop box so it never appears in the recorded video."
    ),
    GHOST_AUTO_HIDE(
        label = "Ghost Auto-Hide",
        badge = "Stealth",
        description = "Shows controls briefly when setting up, then hides automatically 1s after countdown ends."
    )
}

enum class CountdownOption(val seconds: Int, val label: String) {
    OFF(0, "Off"),
    SEC_3(3, "3s"),
    SEC_5(5, "5s")
}

enum class VideoCodecOption(val label: String, val mimeType: String) {
    H264("H.264", "video/avc"),
    HEVC("H.265", "video/hevc")
}

data class RecorderSettings(
    val cropRect: NormalizedCropRect = NormalizedCropRect.CENTER_4_3,
    val aspectLock: AspectRatioLock = AspectRatioLock.FREE,
    val fps: FpsOption = FpsOption.FPS_60,
    val resolution: ResolutionOption = ResolutionOption.R_1080P,
    val bitrate: BitrateOption = BitrateOption.B_16,
    val audioSource: AudioSourceOption = AudioSourceOption.INTERNAL,
    val controlMode: ControlMode = ControlMode.INVISIBLE_NOTIFICATION,
    val countdown: CountdownOption = CountdownOption.SEC_3,
    val codec: VideoCodecOption = VideoCodecOption.H264,
    val shakeToStop: Boolean = true,
    val stopOnScreenOff: Boolean = true,
    val showRuleOfThirds: Boolean = true,
    val landscapeLockOutput: Boolean = true
)

sealed interface RecordingPhase {
    data object Idle : RecordingPhase
    data class Countdown(val secondsRemaining: Int) : RecordingPhase
    data class Recording(
        val elapsedMs: Long,
        val outputWidth: Int,
        val outputHeight: Int,
        val fps: Int
    ) : RecordingPhase
    data class Paused(
        val elapsedMs: Long,
        val outputWidth: Int,
        val outputHeight: Int,
        val fps: Int
    ) : RecordingPhase
    data object Saving : RecordingPhase
    data class Saved(val displayName: String, val uri: String) : RecordingPhase
    data class Error(val message: String) : RecordingPhase
}

data class LiveRecordingState(
    val phase: RecordingPhase = RecordingPhase.Idle,
    val overlayVisible: Boolean = false,
    val activeCropRect: NormalizedCropRect = NormalizedCropRect.CENTER_4_3
)

data class RecordingItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateAddedSec: Long
)

@Entity(tableName = "crop_presets")
data class CropPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val subtitle: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val aspectLockName: String = AspectRatioLock.FREE.name,
    val isBuiltIn: Boolean = false
) {
    fun toNormalizedRect(): NormalizedCropRect =
        NormalizedCropRect(left, top, right, bottom).clamped()
}
