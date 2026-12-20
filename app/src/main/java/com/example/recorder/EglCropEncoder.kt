package com.example.recorder

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.example.data.NormalizedCropRect
import com.example.data.VideoCodecOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe MediaMuxer coordinator shared between video & audio encoders.
 * Starts muxing as soon as all expected tracks report INFO_OUTPUT_FORMAT_CHANGED.
 */
class MuxerCoordinator(
    private val muxer: MediaMuxer,
    private var expectAudio: Boolean
) {
    private val lock = Any()
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var started = false
    private var stopped = false
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private var videoSamplesWritten = 0

    fun isStarted(): Boolean = synchronized(lock) { started }

    fun disableAudioTrack() {
        synchronized(lock) {
            expectAudio = false
            tryStartLocked()
        }
    }

    fun setVideoFormat(format: MediaFormat): Int = synchronized(lock) {
        if (stopped || videoTrackIndex >= 0) return videoTrackIndex
        videoTrackIndex = muxer.addTrack(format)
        tryStartLocked()
        videoTrackIndex
    }

    fun setAudioFormat(format: MediaFormat): Int = synchronized(lock) {
        if (stopped || audioTrackIndex >= 0 || !expectAudio) return audioTrackIndex
        audioTrackIndex = muxer.addTrack(format)
        tryStartLocked()
        audioTrackIndex
    }

    private fun tryStartLocked() {
        if (started || stopped) return
        val ready = videoTrackIndex >= 0 && (!expectAudio || audioTrackIndex >= 0)
        if (ready) {
            runCatching {
                muxer.start()
                started = true
            }.onFailure {
                Log.e("MuxerCoordinator", "Failed to start MediaMuxer", it)
            }
        }
    }

    fun writeVideoSample(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!started || stopped || videoTrackIndex < 0) return
            if (info.presentationTimeUs <= lastVideoPtsUs) {
                info.presentationTimeUs = lastVideoPtsUs + 1_000L
            }
            lastVideoPtsUs = info.presentationTimeUs
            runCatching {
                muxer.writeSampleData(videoTrackIndex, data, info)
                videoSamplesWritten++
            }.onFailure {
                Log.e("MuxerCoordinator", "Video writeSampleData failed", it)
            }
        }
    }

    fun writeAudioSample(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!started || stopped || audioTrackIndex < 0) return
            if (info.presentationTimeUs <= lastAudioPtsUs) {
                info.presentationTimeUs = lastAudioPtsUs + 1_000L
            }
            lastAudioPtsUs = info.presentationTimeUs
            runCatching {
                muxer.writeSampleData(audioTrackIndex, data, info)
            }.onFailure {
                Log.e("MuxerCoordinator", "Audio writeSampleData failed", it)
            }
        }
    }

    fun stopAndRelease(): Boolean {
        synchronized(lock) {
            if (stopped) return videoSamplesWritten > 0
            stopped = true
            var success = false
            try {
                if (started && videoSamplesWritten > 0) {
                    muxer.stop()
                    success = true
                }
            } catch (e: Exception) {
                Log.e("MuxerCoordinator", "Error stopping muxer", e)
            } finally {
                runCatching { muxer.release() }
            }
            return success
        }
    }
}

/**
 * Hardware-accelerated OpenGL ES 2.0 GPU Crop & Video Encoder.
 * Takes VirtualDisplay frames via SurfaceTexture, crops strictly inside [cropRect]
 * on the GPU shader (so outside floating controls are literally absent from the MP4),
 * and feeds straight into a MediaCodec H.264/HEVC encoder surface at 60+ FPS.
 */
class EglCropEncoder(
    private val captureWidth: Int,
    private val captureHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    private val fps: Int,
    private val bitrateMbps: Int,
    private val codecOption: VideoCodecOption,
    private val cropRect: NormalizedCropRect,
    private val muxerCoordinator: MuxerCoordinator
) {
    companion object {
        private const val TAG = "EglCropEncoder"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val VERTEX_SHADER = """
            uniform mat4 uMVPMatrix;
            uniform mat4 uSTMatrix;
            uniform vec2 uCropOffset;
            uniform vec2 uCropScale;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = uMVPMatrix * aPosition;
                vec2 cropped = uCropOffset + aTextureCoord.xy * uCropScale;
                vTextureCoord = (uSTMatrix * vec4(cropped, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTextureCoord);
            }
        """

        private val QUAD_COORDS = floatArrayOf(
            // X, Y, Z,  U, V
            -1f, -1f, 0f, 0f, 0f,
             1f, -1f, 0f, 1f, 0f,
            -1f,  1f, 0f, 0f, 1f,
             1f,  1f, 0f, 1f, 1f
        )
    }

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var textureId = 0
    private var aPositionLoc = 0
    private var aTextureCoordLoc = 0
    private var uMvpLoc = 0
    private var uStLoc = 0
    private var uCropOffsetLoc = 0
    private var uCropScaleLoc = 0

    private val mvpMatrix = FloatArray(16)
    private val stMatrix = FloatArray(16)
    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    private var codec: MediaCodec? = null
    private var encoderInputSurface: Surface? = null
    private var surfaceTexture: SurfaceTexture? = null
    var virtualDisplaySurface: Surface? = null
        private set

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val bufferInfo = MediaCodec.BufferInfo()

    private var firstFrameNs = -1L
    private var pauseStartedNs = -1L
    private var accumulatedPauseNs = 0L

    @Volatile
    private var currentCrop: NormalizedCropRect = cropRect.clamped()

    fun updateCropRect(newCrop: NormalizedCropRect) {
        currentCrop = newCrop.clamped()
    }

    fun start(): Surface {
        val thread = HandlerThread("CropRec-GLEncoder").apply { start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        var initError: Throwable? = null
        val latch = java.util.concurrent.CountDownLatch(1)

        handler.post {
            try {
                setupCodecAndEgl()
                running.set(true)
            } catch (t: Throwable) {
                initError = t
                Log.e(TAG, "Failed to initialize EGL crop encoder", t)
            } finally {
                latch.countDown()
            }
        }
        latch.await()

        initError?.let { throw it }
        return requireNotNull(virtualDisplaySurface) { "VirtualDisplay surface not created" }
    }

    private fun setupCodecAndEgl() {
        val format = MediaFormat.createVideoFormat(
            codecOption.mimeType,
            outputWidth,
            outputHeight
        ).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateMbps * 1_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
        }

        val mediaCodec = try {
            MediaCodec.createEncoderByType(codecOption.mimeType).also {
                it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        } catch (e: Exception) {
            // Safe fallback to H.264 if HEVC encoder fails on older hardware
            Log.w(TAG, "Codec ${codecOption.mimeType} failed, falling back to H.264", e)
            val fallbackFormat = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                outputWidth,
                outputHeight
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                it.configure(fallbackFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }

        codec = mediaCodec
        encoderInputSurface = mediaCodec.createInputSurface()
        mediaCodec.start()

        setupEgl(requireNotNull(encoderInputSurface))
        setupGlProgramAndTexture()

        val st = SurfaceTexture(textureId).apply {
            setDefaultBufferSize(captureWidth, captureHeight)
            setOnFrameAvailableListener({ onFrameAvailable() }, glHandler)
        }
        surfaceTexture = st
        virtualDisplaySurface = Surface(st)
    }

    private fun setupEgl(surface: Surface) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay === EGL14.EGL_NO_DISPLAY) {
            throw RuntimeException("Unable to get EGL14 display")
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            throw RuntimeException("Unable to initialize EGL14")
        }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, configs.size, numConfigs, 0)) {
            throw RuntimeException("Unable to find RGB888+recordable ES2 EGL config")
        }

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (eglContext === EGL14.EGL_NO_CONTEXT) {
            throw RuntimeException("Unable to create EGL context")
        }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], surface, surfaceAttribs, 0)
        if (eglSurface === EGL14.EGL_NO_SURFACE) {
            throw RuntimeException("Unable to create EGL window surface")
        }

        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw RuntimeException("eglMakeCurrent failed")
        }
    }

    private fun setupGlProgramAndTexture() {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vShader)
            GLES20.glAttachShader(it, fShader)
            GLES20.glLinkProgram(it)
            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] != GLES20.GL_TRUE) {
                val msg = GLES20.glGetProgramInfoLog(it)
                GLES20.glDeleteProgram(it)
                throw RuntimeException("Could not link GL program: $msg")
            }
        }
        GLES20.glDeleteShader(vShader)
        GLES20.glDeleteShader(fShader)

        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        aTextureCoordLoc = GLES20.glGetAttribLocation(program, "aTextureCoord")
        uMvpLoc = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        uStLoc = GLES20.glGetUniformLocation(program, "uSTMatrix")
        uCropOffsetLoc = GLES20.glGetUniformLocation(program, "uCropOffset")
        uCropScaleLoc = GLES20.glGetUniformLocation(program, "uCropScale")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        Matrix.setIdentityM(mvpMatrix, 0)
        Matrix.setIdentityM(stMatrix, 0)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val msg = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Shader compile error: $msg")
        }
        return shader
    }

    fun setPaused(isPaused: Boolean) {
        val wasPaused = paused.getAndSet(isPaused)
        if (isPaused && !wasPaused) {
            pauseStartedNs = System.nanoTime()
        } else if (!isPaused && wasPaused && pauseStartedNs > 0L) {
            accumulatedPauseNs += (System.nanoTime() - pauseStartedNs).coerceAtLeast(0L)
            pauseStartedNs = -1L
        }
    }

    fun resizeCaptureBuffer(width: Int, height: Int) {
        glHandler?.post {
            runCatching {
                surfaceTexture?.setDefaultBufferSize(width, height)
            }
        }
    }

    private fun onFrameAvailable() {
        if (!running.get()) return
        val st = surfaceTexture ?: return

        try {
            st.updateTexImage()
        } catch (e: Exception) {
            Log.w(TAG, "updateTexImage skipped", e)
            return
        }

        if (paused.get()) {
            // Drain codec output even while paused without submitting new video frames
            drainEncoder(endOfStream = false)
            return
        }

        st.getTransformMatrix(stMatrix)
        val rawNs = st.timestamp
        val nowNs = if (rawNs > 0L) rawNs else System.nanoTime()
        if (firstFrameNs < 0L) {
            firstFrameNs = nowNs
        }
        val presentationNs = (nowNs - firstFrameNs - accumulatedPauseNs).coerceAtLeast(0L)

        drawCroppedFrame()
        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationNs)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        drainEncoder(endOfStream = false)
    }

    private fun drawCroppedFrame() {
        val crop = currentCrop
        GLES20.glViewport(0, 0, outputWidth, outputHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

        // Vertex positions
        quadBuffer.position(0)
        GLES20.glVertexAttribPointer(aPositionLoc, 3, GLES20.GL_FLOAT, false, 20, quadBuffer)
        GLES20.glEnableVertexAttribArray(aPositionLoc)

        // Texture coordinates
        quadBuffer.position(3)
        GLES20.glVertexAttribPointer(aTextureCoordLoc, 2, GLES20.GL_FLOAT, false, 20, quadBuffer)
        GLES20.glEnableVertexAttribArray(aTextureCoordLoc)

        GLES20.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uStLoc, 1, false, stMatrix, 0)

        // Map screen top-left normalized coords [left..right, top..bottom] into OpenGL UV space
        // (OpenGL V=0 is bottom, V=1 is top)
        val offsetX = crop.left
        val offsetY = 1f - crop.bottom
        val scaleX = crop.width
        val scaleY = crop.height
        GLES20.glUniform2f(uCropOffsetLoc, offsetX, offsetY)
        GLES20.glUniform2f(uCropScaleLoc, scaleX, scaleY)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionLoc)
        GLES20.glDisableVertexAttribArray(aTextureCoordLoc)
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val mediaCodec = codec ?: return
        if (endOfStream) {
            runCatching { mediaCodec.signalEndOfInputStream() }
        }

        val timeoutUs = if (endOfStream) 10_000L else 0L
        var eosAttempts = 0

        while (true) {
            val outIndex = mediaCodec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++eosAttempts > 20) break
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    muxerCoordinator.setVideoFormat(mediaCodec.outputFormat)
                }
                outIndex >= 0 -> {
                    val encoded = mediaCodec.getOutputBuffer(outIndex)
                    if (encoded != null) {
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size > 0 && muxerCoordinator.isStarted()) {
                            encoded.position(bufferInfo.offset)
                            encoded.limit(bufferInfo.offset + bufferInfo.size)
                            muxerCoordinator.writeVideoSample(encoded, bufferInfo)
                        }
                    }
                    mediaCodec.releaseOutputBuffer(outIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        break
                    }
                }
            }
        }
    }

    fun stopAndRelease() {
        if (!running.getAndSet(false)) {
            cleanupResources()
            return
        }
        val handler = glHandler
        if (handler != null) {
            val latch = java.util.concurrent.CountDownLatch(1)
            handler.post {
                try {
                    // Push one final frame so short recordings always have video frames
                    drainEncoder(endOfStream = true)
                } finally {
                    cleanupResources()
                    latch.countDown()
                }
            }
            latch.await(2_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        } else {
            cleanupResources()
        }
        glThread?.quitSafely()
        glThread = null
        glHandler = null
    }

    private fun cleanupResources() {
        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        runCatching { virtualDisplaySurface?.release() }
        virtualDisplaySurface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { encoderInputSurface?.release() }
        encoderInputSurface = null

        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext !== EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            runCatching { EGL14.eglTerminate(eglDisplay) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }
}
