package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AspectRatioLock
import com.example.data.AudioSourceOption
import com.example.data.BitrateOption
import com.example.data.ControlMode
import com.example.data.CountdownOption
import com.example.data.CropPresetDatabase
import com.example.data.CropPresetEntity
import com.example.data.FpsOption
import com.example.data.LiveRecordingState
import com.example.data.NormalizedCropRect
import com.example.data.RecorderSettings
import com.example.data.RecordingItem
import com.example.data.RecordingRepository
import com.example.data.ResolutionOption
import com.example.data.SettingsRepository
import com.example.data.VideoCodecOption
import com.example.recorder.CropMath
import com.example.recorder.RecordingStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppTab(val label: String) {
    VIDEOS("Videos"),
    CROP("Crop"),
    SETTINGS("Settings")
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    private val recordingRepo = RecordingRepository(application)
    private val presetDao = CropPresetDatabase.getInstance(application).cropPresetDao()

    val settings: StateFlow<RecorderSettings> = settingsRepo.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = RecorderSettings()
        )

    val presets: StateFlow<List<CropPresetEntity>> = presetDao.observeAll()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val liveState: StateFlow<LiveRecordingState> = RecordingStateHolder.state

    private val _selectedTab = MutableStateFlow(AppTab.CROP)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _recordings = MutableStateFlow<List<RecordingItem>>(emptyList())
    val recordings: StateFlow<List<RecordingItem>> = _recordings.asStateFlow()

    private val _isLoadingRecordings = MutableStateFlow(false)
    val isLoadingRecordings: StateFlow<Boolean> = _isLoadingRecordings.asStateFlow()

    private val _thumbnails = MutableStateFlow<Map<Long, Bitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<Long, Bitmap>> = _thumbnails.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        viewModelScope.launch {
            if (presetDao.count() == 0) {
                presetDao.insertAll(CropPresetDatabase.DEFAULT_PRESETS)
            }
        }
        viewModelScope.launch {
            RecordingStateHolder.recordingsRevision.collect {
                refreshRecordings()
            }
        }
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect {
                RecordingStateHolder.setActiveCropRect(it.cropRect)
            }
        }
        refreshRecordings()
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        if (tab == AppTab.VIDEOS) {
            refreshRecordings()
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            _isLoadingRecordings.value = true
            val items = recordingRepo.loadRecordings()
            _recordings.value = items
            _isLoadingRecordings.value = false

            // Load missing thumbnails lazily
            items.forEach { item ->
                if (!_thumbnails.value.containsKey(item.id)) {
                    val bmp = recordingRepo.loadThumbnail(item.uri)
                    if (bmp != null) {
                        _thumbnails.value = _thumbnails.value + (item.id to bmp)
                    }
                }
            }
        }
    }

    fun deleteRecording(item: RecordingItem) {
        viewModelScope.launch {
            val ok = recordingRepo.deleteRecording(item)
            if (ok) {
                _recordings.value = _recordings.value.filterNot { it.id == item.id }
                _thumbnails.value = _thumbnails.value - item.id
                _snackbarMessage.value = "Recording deleted"
            } else {
                _snackbarMessage.value = "Could not delete file"
            }
        }
    }

    fun renameRecording(item: RecordingItem, newName: String) {
        viewModelScope.launch {
            val ok = recordingRepo.renameRecording(item, newName)
            if (ok) {
                refreshRecordings()
                _snackbarMessage.value = "Renamed recording"
            } else {
                _snackbarMessage.value = "Invalid name or rename failed"
            }
        }
    }

    fun buildShareIntent(item: RecordingItem) = recordingRepo.buildShareIntent(item)

    fun updateCropRect(rect: NormalizedCropRect) {
        RecordingStateHolder.setActiveCropRect(rect)
        viewModelScope.launch { settingsRepo.updateCropRect(rect) }
    }

    fun centerCrop() {
        updateCropRect(CropMath.centerRect(settings.value.cropRect))
    }

    fun resetFullCrop() {
        viewModelScope.launch {
            settingsRepo.updateAspectLock(AspectRatioLock.FREE)
            settingsRepo.updateCropRect(NormalizedCropRect.FULL)
        }
    }

    fun setAspectLock(lock: AspectRatioLock) {
        viewModelScope.launch {
            settingsRepo.updateAspectLock(lock)
            if (lock != AspectRatioLock.FREE) {
                val fitted = CropMath.applyAspectLock(settings.value.cropRect, lock)
                settingsRepo.updateCropRect(fitted)
            }
        }
    }

    fun applyPreset(preset: CropPresetEntity) {
        val lock = runCatching { AspectRatioLock.valueOf(preset.aspectLockName) }.getOrDefault(AspectRatioLock.FREE)
        val rect = preset.toNormalizedRect()
        viewModelScope.launch {
            settingsRepo.updateAspectLock(lock)
            settingsRepo.updateCropRect(rect)
            _snackbarMessage.value = "Applied \"${preset.name}\""
        }
    }

    fun saveCustomPreset(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val current = settings.value
        val rect = current.cropRect
        viewModelScope.launch {
            presetDao.insert(
                CropPresetEntity(
                    name = clean,
                    subtitle = "${(rect.width * 100).toInt()}% × ${(rect.height * 100).toInt()}% crop",
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    aspectLockName = current.aspectLock.name,
                    isBuiltIn = false
                )
            )
            _snackbarMessage.value = "Saved preset \"$clean\""
        }
    }

    fun deletePreset(preset: CropPresetEntity) {
        if (preset.isBuiltIn) return
        viewModelScope.launch {
            presetDao.delete(preset)
            _snackbarMessage.value = "Removed preset \"${preset.name}\""
        }
    }

    fun setFps(fps: FpsOption) { viewModelScope.launch { settingsRepo.updateFps(fps) } }
    fun setResolution(res: ResolutionOption) { viewModelScope.launch { settingsRepo.updateResolution(res) } }
    fun setBitrate(br: BitrateOption) { viewModelScope.launch { settingsRepo.updateBitrate(br) } }
    fun setAudioSource(src: AudioSourceOption) { viewModelScope.launch { settingsRepo.updateAudioSource(src) } }
    fun setControlMode(mode: ControlMode) { viewModelScope.launch { settingsRepo.updateControlMode(mode) } }
    fun setCountdown(cd: CountdownOption) { viewModelScope.launch { settingsRepo.updateCountdown(cd) } }
    fun setCodec(codec: VideoCodecOption) { viewModelScope.launch { settingsRepo.updateCodec(codec) } }
    fun setShakeToStop(enabled: Boolean) { viewModelScope.launch { settingsRepo.updateShakeToStop(enabled) } }
    fun setStopOnScreenOff(enabled: Boolean) { viewModelScope.launch { settingsRepo.updateStopOnScreenOff(enabled) } }
    fun setShowGrid(enabled: Boolean) { viewModelScope.launch { settingsRepo.updateShowGrid(enabled) } }
}
