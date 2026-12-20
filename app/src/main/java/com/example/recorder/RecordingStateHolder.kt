package com.example.recorder

import com.example.data.LiveRecordingState
import com.example.data.NormalizedCropRect
import com.example.data.RecordingPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared live state across MainActivity, ScreenRecordService,
 * CropOverlayService, and CropRecTileService.
 */
object RecordingStateHolder {
    private val _state = MutableStateFlow(LiveRecordingState())
    val state: StateFlow<LiveRecordingState> = _state.asStateFlow()

    // One-shot flag telling VideosScreen to refresh after a recording saves
    private val _recordingsRevision = MutableStateFlow(0)
    val recordingsRevision: StateFlow<Int> = _recordingsRevision.asStateFlow()

    fun setPhase(phase: RecordingPhase) {
        _state.update { it.copy(phase = phase) }
    }

    fun setOverlayVisible(visible: Boolean) {
        _state.update { it.copy(overlayVisible = visible) }
    }

    fun setActiveCropRect(rect: NormalizedCropRect) {
        _state.update { it.copy(activeCropRect = rect.clamped()) }
    }

    fun notifyRecordingSaved() {
        _recordingsRevision.update { it + 1 }
    }

    fun isActiveOrCountingDown(): Boolean {
        return when (_state.value.phase) {
            is RecordingPhase.Countdown,
            is RecordingPhase.Recording,
            is RecordingPhase.Paused,
            is RecordingPhase.Saving -> true
            else -> false
        }
    }
}
