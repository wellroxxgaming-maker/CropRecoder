package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cropRecDataStore: DataStore<Preferences> by preferencesDataStore(name = "croprec_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val CROP_LEFT = floatPreferencesKey("crop_left")
        val CROP_TOP = floatPreferencesKey("crop_top")
        val CROP_RIGHT = floatPreferencesKey("crop_right")
        val CROP_BOTTOM = floatPreferencesKey("crop_bottom")
        val ASPECT_LOCK = stringPreferencesKey("aspect_lock")
        val FPS = stringPreferencesKey("fps")
        val RESOLUTION = stringPreferencesKey("resolution")
        val BITRATE = stringPreferencesKey("bitrate")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val CONTROL_MODE = stringPreferencesKey("control_mode")
        val COUNTDOWN = stringPreferencesKey("countdown")
        val CODEC = stringPreferencesKey("codec")
        val SHAKE_TO_STOP = booleanPreferencesKey("shake_to_stop")
        val STOP_ON_SCREEN_OFF = booleanPreferencesKey("stop_on_screen_off")
        val SHOW_GRID = booleanPreferencesKey("show_grid")
        val LANDSCAPE_LOCK = booleanPreferencesKey("landscape_lock")
    }

    val settingsFlow: Flow<RecorderSettings> = context.cropRecDataStore.data.map { prefs ->
        val crop = NormalizedCropRect(
            left = prefs[Keys.CROP_LEFT] ?: NormalizedCropRect.CENTER_4_3.left,
            top = prefs[Keys.CROP_TOP] ?: NormalizedCropRect.CENTER_4_3.top,
            right = prefs[Keys.CROP_RIGHT] ?: NormalizedCropRect.CENTER_4_3.right,
            bottom = prefs[Keys.CROP_BOTTOM] ?: NormalizedCropRect.CENTER_4_3.bottom
        ).clamped()

        RecorderSettings(
            cropRect = crop,
            aspectLock = safeEnum(prefs[Keys.ASPECT_LOCK], AspectRatioLock.FREE),
            fps = safeEnum(prefs[Keys.FPS], FpsOption.FPS_60),
            resolution = safeEnum(prefs[Keys.RESOLUTION], ResolutionOption.R_1080P),
            bitrate = safeEnum(prefs[Keys.BITRATE], BitrateOption.B_16),
            audioSource = safeEnum(prefs[Keys.AUDIO_SOURCE], AudioSourceOption.INTERNAL),
            controlMode = safeEnum(prefs[Keys.CONTROL_MODE], ControlMode.INVISIBLE_NOTIFICATION),
            countdown = safeEnum(prefs[Keys.COUNTDOWN], CountdownOption.SEC_3),
            codec = safeEnum(prefs[Keys.CODEC], VideoCodecOption.H264),
            shakeToStop = prefs[Keys.SHAKE_TO_STOP] ?: true,
            stopOnScreenOff = prefs[Keys.STOP_ON_SCREEN_OFF] ?: true,
            showRuleOfThirds = prefs[Keys.SHOW_GRID] ?: true,
            landscapeLockOutput = prefs[Keys.LANDSCAPE_LOCK] ?: true
        )
    }

    suspend fun getSnapshot(): RecorderSettings = settingsFlow.first()

    suspend fun updateCropRect(rect: NormalizedCropRect) {
        val c = rect.clamped()
        context.cropRecDataStore.edit { prefs ->
            prefs[Keys.CROP_LEFT] = c.left
            prefs[Keys.CROP_TOP] = c.top
            prefs[Keys.CROP_RIGHT] = c.right
            prefs[Keys.CROP_BOTTOM] = c.bottom
        }
    }

    suspend fun updateAspectLock(lock: AspectRatioLock) {
        context.cropRecDataStore.edit { it[Keys.ASPECT_LOCK] = lock.name }
    }

    suspend fun updateFps(fps: FpsOption) {
        context.cropRecDataStore.edit { it[Keys.FPS] = fps.name }
    }

    suspend fun updateResolution(resolution: ResolutionOption) {
        context.cropRecDataStore.edit { it[Keys.RESOLUTION] = resolution.name }
    }

    suspend fun updateBitrate(bitrate: BitrateOption) {
        context.cropRecDataStore.edit { it[Keys.BITRATE] = bitrate.name }
    }

    suspend fun updateAudioSource(audioSource: AudioSourceOption) {
        context.cropRecDataStore.edit { it[Keys.AUDIO_SOURCE] = audioSource.name }
    }

    suspend fun updateControlMode(controlMode: ControlMode) {
        context.cropRecDataStore.edit { it[Keys.CONTROL_MODE] = controlMode.name }
    }

    suspend fun updateCountdown(countdown: CountdownOption) {
        context.cropRecDataStore.edit { it[Keys.COUNTDOWN] = countdown.name }
    }

    suspend fun updateCodec(codec: VideoCodecOption) {
        context.cropRecDataStore.edit { it[Keys.CODEC] = codec.name }
    }

    suspend fun updateShakeToStop(enabled: Boolean) {
        context.cropRecDataStore.edit { it[Keys.SHAKE_TO_STOP] = enabled }
    }

    suspend fun updateStopOnScreenOff(enabled: Boolean) {
        context.cropRecDataStore.edit { it[Keys.STOP_ON_SCREEN_OFF] = enabled }
    }

    suspend fun updateShowGrid(enabled: Boolean) {
        context.cropRecDataStore.edit { it[Keys.SHOW_GRID] = enabled }
    }

    private inline fun <reified T : Enum<T>> safeEnum(name: String?, fallback: T): T {
        if (name == null) return fallback
        return runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)
    }
}
