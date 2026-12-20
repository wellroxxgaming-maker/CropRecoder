package com.example.recorder

import com.example.data.AspectRatioLock
import com.example.data.NormalizedCropRect
import com.example.data.ResolutionOption
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object CropMath {

    /**
     * Computes exact even encoder dimensions for the cropped region based on
     * a landscape source frame (sourceW >= sourceH) and chosen ResolutionOption.
     * Ensures width & height are multiples of 2 (and safely >= 128) for hardware MediaCodec.
     */
    fun computeOutputSize(
        sourceWidth: Int,
        sourceHeight: Int,
        cropRect: NormalizedCropRect,
        resolution: ResolutionOption
    ): Pair<Int, Int> {
        val landW = max(sourceWidth, sourceHeight).coerceAtLeast(640)
        val landH = min(sourceWidth, sourceHeight).coerceAtLeast(360)

        val safeCrop = cropRect.clamped()
        val rawCropW = (safeCrop.width * landW).coerceAtLeast(128f)
        val rawCropH = (safeCrop.height * landH).coerceAtLeast(128f)

        val scale = if (resolution == ResolutionOption.NATIVE) {
            1.0f
        } else {
            val targetShort = resolution.shortEdge.toFloat()
            val fullScale = targetShort / landH.toFloat()
            // Keep crisp detail when user crops a small center area by scaling up slightly if needed
            // up to 1.0 of native pixels (avoid pointless blurry upscale unless super small).
            min(fullScale, 1.0f)
        }

        // Compute cropped pixel dimensions, ensuring the longest dimension doesn't exceed 2560
        var outW = (rawCropW * scale).roundToInt()
        var outH = (rawCropH * scale).roundToInt()

        val maxDim = 2560
        if (max(outW, outH) > maxDim) {
            val factor = maxDim.toFloat() / max(outW, outH).toFloat()
            outW = (outW * factor).roundToInt()
            outH = (outH * factor).roundToInt()
        }

        // Round down to nearest even integer (hardware encoder requirement)
        outW = ((outW / 2) * 2).coerceAtLeast(128)
        outH = ((outH / 2) * 2).coerceAtLeast(128)

        return outW to outH
    }

    /**
     * Fits a centered crop rect inside [0..1]x[0..1] respecting an aspect ratio lock
     * relative to a landscape screen aspect ratio (e.g., 16f/9f).
     */
    fun fitCenteredAspect(
        current: NormalizedCropRect,
        targetAspect: Float?,
        containerAspect: Float = 16f / 9f
    ): NormalizedCropRect {
        if (targetAspect == null) return current.clamped()

        // In normalized coordinates, normW / normH * containerAspect == targetAspect
        val normRatio = targetAspect / containerAspect
        val cx = current.centerX
        val cy = current.centerY

        var w = current.width
        var h = w / normRatio
        if (h > 1f) {
            h = 1f
            w = h * normRatio
        }
        if (w > 1f) {
            w = 1f
            h = w / normRatio
        }

        val halfW = w * 0.5f
        val halfH = h * 0.5f
        val finalCx = cx.coerceIn(halfW, 1f - halfW)
        val finalCy = cy.coerceIn(halfH, 1f - halfH)

        return NormalizedCropRect(
            left = finalCx - halfW,
            top = finalCy - halfH,
            right = finalCx + halfW,
            bottom = finalCy + halfH
        ).clamped()
    }

    fun applyAspectLock(
        rect: NormalizedCropRect,
        lock: AspectRatioLock,
        containerAspect: Float = 16f / 9f
    ): NormalizedCropRect = fitCenteredAspect(rect, lock.ratio, containerAspect)

    fun centerRect(rect: NormalizedCropRect): NormalizedCropRect {
        val w = rect.width
        val h = rect.height
        val l = (1f - w) * 0.5f
        val t = (1f - h) * 0.5f
        return NormalizedCropRect(l, t, l + w, t + h).clamped()
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hrs > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun estimateMbPerMinute(bitrateMbps: Int, includeAudio: Boolean): Int {
        val audioMbps = if (includeAudio) 0.192 else 0.0
        val totalMegabytesPerSec = (bitrateMbps + audioMbps) / 8.0
        return (totalMegabytesPerSec * 60.0).roundToInt()
    }

    /**
     * Suggests whether the stealth pill should sit in the LEFT, RIGHT, TOP, or BOTTOM
     * margin outside the crop box so it is literally never captured by the GPU shader.
     */
    enum class OutsideEdge { LEFT, RIGHT, TOP, BOTTOM }

    fun bestOutsideEdge(crop: NormalizedCropRect): OutsideEdge {
        val leftMargin = crop.left
        val rightMargin = 1f - crop.right
        val topMargin = crop.top
        val bottomMargin = 1f - crop.bottom
        return listOf(
            OutsideEdge.RIGHT to rightMargin,
            OutsideEdge.LEFT to leftMargin,
            OutsideEdge.TOP to topMargin,
            OutsideEdge.BOTTOM to bottomMargin
        ).maxByOrNull { it.second }?.first ?: OutsideEdge.RIGHT
    }
}
