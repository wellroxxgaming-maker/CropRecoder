package com.example.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * Translucent zero-UI permission helper triggered from the Quick Settings Tile
 * or the Floating Crop Overlay so the user returns straight to their game.
 */
class QuickRecordActivity : Activity() {

    companion object {
        private const val REQ_MEDIA_PROJECTION = 5011
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpManager.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MEDIA_PROJECTION && resultCode == RESULT_OK && data != null) {
            val svcIntent = ScreenRecordService.startIntent(this, resultCode, data)
            ContextCompat.startForegroundService(this, svcIntent)
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
