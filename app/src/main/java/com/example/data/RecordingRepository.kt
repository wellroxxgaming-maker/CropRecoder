package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class RecordingRepository(private val context: Context) {

    companion object {
        const val RELATIVE_FOLDER = "Movies/CropRec"
    }

    suspend fun loadRecordings(): List<RecordingItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreQPlus()
        } else {
            queryLegacyFolder()
        }
    }

    private fun queryMediaStoreQPlus(): List<RecordingItem> {
        val result = mutableListOf<RecordingItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("$RELATIVE_FOLDER%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    result.add(
                        RecordingItem(
                            id = id,
                            uri = uri,
                            displayName = cursor.getString(nameCol) ?: "CropRec_$id.mp4",
                            durationMs = cursor.getLong(durCol),
                            sizeBytes = size,
                            width = cursor.getInt(wCol),
                            height = cursor.getInt(hCol),
                            dateAddedSec = cursor.getLong(dateCol)
                        )
                    )
                }
            }
        }
        return result
    }

    private fun queryLegacyFolder(): List<RecordingItem> {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CropRec")
        if (!dir.exists()) return emptyList()
        return dir.listFiles { file -> file.extension.equals("mp4", ignoreCase = true) && file.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.mapIndexed { idx, file ->
                var dur = 0L
                var w = 0
                var h = 0
                val retriever = MediaMetadataRetriever()
                runCatching {
                    retriever.setDataSource(file.absolutePath)
                    dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                }
                runCatching { retriever.release() }
                RecordingItem(
                    id = file.hashCode().toLong() + idx,
                    uri = Uri.fromFile(file),
                    displayName = file.name,
                    durationMs = dur,
                    sizeBytes = file.length(),
                    width = w,
                    height = h,
                    dateAddedSec = file.lastModified() / 1000L
                )
            } ?: emptyList()
    }

    suspend fun loadThumbnail(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
                context.contentResolver.loadThumbnail(uri, Size(480, 270), null)
            } else {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }.getOrNull()
    }

    suspend fun deleteRecording(item: RecordingItem): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (item.uri.scheme == "content") {
                context.contentResolver.delete(item.uri, null, null) > 0
            } else {
                item.uri.path?.let { File(it).delete() } ?: false
            }
        }.getOrDefault(false)
    }

    suspend fun renameRecording(item: RecordingItem, newBaseName: String): Boolean = withContext(Dispatchers.IO) {
        val clean = newBaseName
            .trim()
            .replace(Regex("[^a-zA-Z0-9_\\- ]"), "")
            .trim()
        if (clean.isEmpty()) return@withContext false
        val finalName = if (clean.endsWith(".mp4", ignoreCase = true)) clean else "$clean.mp4"

        runCatching {
            if (item.uri.scheme == "content") {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                }
                context.contentResolver.update(item.uri, values, null, null) > 0
            } else {
                val oldFile = item.uri.path?.let { File(it) } ?: return@withContext false
                val newFile = File(oldFile.parentFile, finalName)
                oldFile.renameTo(newFile)
            }
        }.getOrDefault(false)
    }

    fun buildShareIntent(item: RecordingItem): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, item.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share Recording")
    }
}
