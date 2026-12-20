package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface CropPresetDao {
    @Query("SELECT * FROM crop_presets ORDER BY isBuiltIn DESC, id ASC")
    fun observeAll(): Flow<List<CropPresetEntity>>

    @Query("SELECT COUNT(*) FROM crop_presets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(presets: List<CropPresetEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(preset: CropPresetEntity): Long

    @Delete
    suspend fun delete(preset: CropPresetEntity)
}

@Database(entities = [CropPresetEntity::class], version = 1, exportSchema = false)
abstract class CropPresetDatabase : RoomDatabase() {
    abstract fun cropPresetDao(): CropPresetDao

    companion object {
        @Volatile
        private var INSTANCE: CropPresetDatabase? = null

        fun getInstance(context: Context): CropPresetDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CropPresetDatabase::class.java,
                    "croprec_presets.db"
                ).build().also { INSTANCE = it }
            }
        }

        val DEFAULT_PRESETS = listOf(
            CropPresetEntity(
                name = "Center 4:3",
                subtitle = "Balanced landscape focus",
                left = NormalizedCropRect.CENTER_4_3.left,
                top = NormalizedCropRect.CENTER_4_3.top,
                right = NormalizedCropRect.CENTER_4_3.right,
                bottom = NormalizedCropRect.CENTER_4_3.bottom,
                aspectLockName = AspectRatioLock.CLASSIC_4_3.name,
                isBuiltIn = true
            ),
            CropPresetEntity(
                name = "Square 1:1",
                subtitle = "Center fight & Instagram feed",
                left = NormalizedCropRect.CENTER_SQUARE.left,
                top = NormalizedCropRect.CENTER_SQUARE.top,
                right = NormalizedCropRect.CENTER_SQUARE.right,
                bottom = NormalizedCropRect.CENTER_SQUARE.bottom,
                aspectLockName = AspectRatioLock.SQUARE_1_1.name,
                isBuiltIn = true
            ),
            CropPresetEntity(
                name = "Reels 9:16",
                subtitle = "Vertical center from landscape",
                left = NormalizedCropRect.SHORTS_VERTICAL.left,
                top = NormalizedCropRect.SHORTS_VERTICAL.top,
                right = NormalizedCropRect.SHORTS_VERTICAL.right,
                bottom = NormalizedCropRect.SHORTS_VERTICAL.bottom,
                aspectLockName = AspectRatioLock.VERTICAL_9_16.name,
                isBuiltIn = true
            ),
            CropPresetEntity(
                name = "Action Band",
                subtitle = "Crops out HUD & thumb zones",
                left = NormalizedCropRect.CENTER_BAND.left,
                top = NormalizedCropRect.CENTER_BAND.top,
                right = NormalizedCropRect.CENTER_BAND.right,
                bottom = NormalizedCropRect.CENTER_BAND.bottom,
                aspectLockName = AspectRatioLock.FREE.name,
                isBuiltIn = true
            ),
            CropPresetEntity(
                name = "Sniper Zoom",
                subtitle = "Tight center crosshair zone",
                left = NormalizedCropRect.SNIPER_CENTER.left,
                top = NormalizedCropRect.SNIPER_CENTER.top,
                right = NormalizedCropRect.SNIPER_CENTER.right,
                bottom = NormalizedCropRect.SNIPER_CENTER.bottom,
                aspectLockName = AspectRatioLock.FREE.name,
                isBuiltIn = true
            ),
            CropPresetEntity(
                name = "Full Screen",
                subtitle = "Entire 16:9 landscape frame",
                left = 0f,
                top = 0f,
                right = 1f,
                bottom = 1f,
                aspectLockName = AspectRatioLock.LANDSCAPE_16_9.name,
                isBuiltIn = true
            )
        )
    }
}
