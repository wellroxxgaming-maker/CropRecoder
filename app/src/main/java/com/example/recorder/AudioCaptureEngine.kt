package com.example.recorder

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import com.example.data.AudioSourceOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * Real-time audio capture & AAC encoder supporting:
 * - Internal Game Audio (Android 10+ AudioPlaybackCapture)
 * - Microphone Commentary
 * - Internal + Mic Mixed (PCM16 soft-clamped mixer)
 */
class AudioCaptureEngine(
    private val sourceOption: AudioSourceOption,
    private val mediaProjection: MediaProjection?,
    private val muxerCoordinator: MuxerCoordinator
) {
    companion object {
        private const val TAG = "AudioCaptureEngine"
        private const val SAMPLE_RATE = 48_000
        private const val CHANNEL_COUNT = 2
        private const val BIT_RATE = 192_000
    }

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private var workerThread: Thread? = null

    private var internalRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var totalSamplesEncoded = 0L

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (sourceOption == AudioSourceOption.MUTE) return false

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val bufferSize = minBuf * 2

        try {
            val needInternal = (sourceOption == AudioSourceOption.INTERNAL || sourceOption == AudioSourceOption.BOTH) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaProjection != null
            val needMic = sourceOption == AudioSourceOption.MIC || sourceOption == AudioSourceOption.BOTH

            if (needInternal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection!!)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()

                val audioFormat = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()

                internalRecord = AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build()
                if (internalRecord?.state != AudioRecord.STATE_INITIALIZED) {
                    internalRecord?.release()
                    internalRecord = null
                }
            }

            if (needMic) {
                micRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (micRecord?.state != AudioRecord.STATE_INITIALIZED) {
                    micRecord?.release()
                    micRecord = null
                }
            }

            if (internalRecord == null && micRecord == null) {
                Log.w(TAG, "No audio capture source initialized")
                return false
            }

            val aacFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                SAMPLE_RATE,
                CHANNEL_COUNT
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
            }

            internalRecord?.startRecording()
            micRecord?.startRecording()
            running.set(true)

            workerThread = Thread({ captureLoop(bufferSize) }, "CropRec-Audio").apply { start() }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start audio capture engine", e)
            stopAndRelease()
            return false
        }
    }

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
    }

    private fun captureLoop(chunkSize: Int) {
        val internalBuf = ByteArray(chunkSize)
        val micBuf = ByteArray(chunkSize)
        val mixedBuf = ByteArray(chunkSize)
        val info = MediaCodec.BufferInfo()
        val aacCodec = codec ?: return

        while (running.get()) {
            val readInternal = internalRecord?.read(internalBuf, 0, chunkSize) ?: 0
            val readMic = micRecord?.read(micBuf, 0, chunkSize) ?: 0

            val validBytes = max(readInternal, readMic)
            if (validBytes <= 0) {
                Thread.sleep(5)
                continue
            }

            if (paused.get()) {
                drainAudioEncoder(aacCodec, info, endOfStream = false)
                continue
            }

            val outArray = when {
                readInternal > 0 && readMic > 0 -> {
                    mixPcm16(internalBuf, readInternal, micBuf, readMic, mixedBuf, validBytes)
                    mixedBuf
                }
                readInternal > 0 -> internalBuf
                else -> micBuf
            }

            val inputIndex = aacCodec.dequeueInputBuffer(10_000L)
            if (inputIndex >= 0) {
                val inputBuffer = aacCodec.getInputBuffer(inputIndex)
                if (inputBuffer != null) {
                    inputBuffer.clear()
                    val toCopy = min(validBytes, inputBuffer.remaining())
                    inputBuffer.put(outArray, 0, toCopy)
                    val ptsUs = (totalSamplesEncoded * 1_000_000L) / SAMPLE_RATE
                    val frames = toCopy / (CHANNEL_COUNT * 2)
                    totalSamplesEncoded += frames
                    aacCodec.queueInputBuffer(inputIndex, 0, toCopy, ptsUs, 0)
                }
            }
            drainAudioEncoder(aacCodec, info, endOfStream = false)
        }

        // Send EOS
        val eosIdx = aacCodec.dequeueInputBuffer(10_000L)
        if (eosIdx >= 0) {
            val ptsUs = (totalSamplesEncoded * 1_000_000L) / SAMPLE_RATE
            aacCodec.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        drainAudioEncoder(aacCodec, info, endOfStream = true)
    }

    private fun mixPcm16(
        a: ByteArray,
        lenA: Int,
        b: ByteArray,
        lenB: Int,
        out: ByteArray,
        outLen: Int
    ) {
        val bbA = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        val bbB = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val bbOut = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val samples = outLen / 2
        for (i in 0 until samples) {
            val sA = if (i * 2 + 1 < lenA) bbA.getShort(i * 2).toInt() else 0
            val sB = if (i * 2 + 1 < lenB) bbB.getShort(i * 2).toInt() else 0
            // Slight headroom mix so game explosions + mic don't clip
            val mixed = (sA + sB).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bbOut.putShort(i * 2, mixed.toShort())
        }
    }

    private fun drainAudioEncoder(
        aacCodec: MediaCodec,
        info: MediaCodec.BufferInfo,
        endOfStream: Boolean
    ) {
        var eosAttempts = 0
        while (true) {
            val idx = aacCodec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++eosAttempts > 10) break
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    muxerCoordinator.setAudioFormat(aacCodec.outputFormat)
                }
                idx >= 0 -> {
                    val outBuf = aacCodec.getOutputBuffer(idx)
                    if (outBuf != null) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            info.size = 0
                        }
                        if (info.size > 0 && muxerCoordinator.isStarted()) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxerCoordinator.writeAudioSample(outBuf, info)
                        }
                    }
                    aacCodec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
    }

    fun stopAndRelease() {
        running.set(false)
        workerThread?.let {
            runCatching { it.join(1_000L) }
        }
        workerThread = null
        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null
        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
    }
}
