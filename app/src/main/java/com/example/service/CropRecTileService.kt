package com.example.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.data.RecordingPhase
import com.example.recorder.RecordingStateHolder

/**
 * Built-in recorder style Quick Settings Tile!
 * Lets gamers start/stop cropped recording straight from the pull-down panel
 * with ZERO floating switches on screen.
 */
@RequiresApi(Build.VERSION_CODES.N)
class CropRecTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val phase = RecordingStateHolder.state.value.phase
        if (phase is RecordingPhase.Recording || phase is RecordingPhase.Paused || phase is RecordingPhase.Countdown) {
            startService(ScreenRecordService.controlIntent(this, ScreenRecordService.ACTION_STOP))
        } else {
            val intent = Intent(this, QuickRecordActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = android.app.PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        when (RecordingStateHolder.state.value.phase) {
            is RecordingPhase.Recording -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Recording"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Tap to stop"
                }
            }
            is RecordingPhase.Paused -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Paused"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Tap to stop"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "CropRec"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "60 FPS Crop"
                }
            }
        }
        tile.updateTile()
    }
}
