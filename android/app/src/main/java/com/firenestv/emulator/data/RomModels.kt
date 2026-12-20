package com.firenestv.emulator.data

import android.content.Context
import android.view.KeyEvent
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class TvScalingMode(val label: String) {
    FOUR_THREE("4:3 (Standard)"),
    PIXEL_PERFECT("Pixel Perfect"),
    INTEGER("Integer Scaling"),
    SIXTEEN_NINE("16:9 Vollbild")
}

enum class TvVideoFilter(val label: String) {
    CRISP("Scharf (Pixel)"),
    CRT("CRT-Scanlines"),
    SMOOTH("Sanft (Bilinear)"),
    PHOSPHOR("Phosphor-Röhre")
}

@Entity(
    tableName = "roms",
    indices = [Index(value = ["sha256"], unique = true)]
)
data class RomEntity(
    @PrimaryKey val id: String,
    val title: String,
    val fileName: String,
    val localPath: String,
    val sha256: String,
    val sizeBytes: Long,
    val mapperId: Int,
    val mapperName: String,
    val sourceArchive: String? = null,
    val addedAt: Long,
    val lastPlayedAt: Long? = null,
    val isFavorite: Boolean = false
)

@Dao
interface RomDao {
    @Query("SELECT * FROM roms ORDER BY title COLLATE NOCASE ASC")
    fun observeAllByName(): Flow<List<RomEntity>>

    @Query("SELECT * FROM roms WHERE lastPlayedAt IS NOT NULL ORDER BY lastPlayedAt DESC")
    fun observeRecent(): Flow<List<RomEntity>>

    @Query("SELECT * FROM roms WHERE isFavorite = 1 ORDER BY title COLLATE NOCASE ASC")
    fun observeFavorites(): Flow<List<RomEntity>>

    @Query("SELECT sha256 FROM roms")
    suspend fun getAllHashes(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(rom: RomEntity): Long

    @Query("UPDATE roms SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE roms SET lastPlayedAt = :timestamp WHERE id = :id")
    suspend fun markPlayed(id: String, timestamp: Long)

    @Delete
    suspend fun delete(rom: RomEntity)
}

@Database(entities = [RomEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun romDao(): RomDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "firenes_tv.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

private val Context.settingsDataStore by preferencesDataStore(name = "firenes_tv_settings")

data class TvEmulatorSettings(
    val scalingMode: TvScalingMode = TvScalingMode.FOUR_THREE,
    val videoFilter: TvVideoFilter = TvVideoFilter.CRISP,
    val audioEnabled: Boolean = true,
    val autoSaveOnExit: Boolean = true,
    val showFps: Boolean = false,
    val keyA: Int = KeyEvent.KEYCODE_BUTTON_A,
    val keyB: Int = KeyEvent.KEYCODE_BUTTON_B,
    val keyStart: Int = KeyEvent.KEYCODE_BUTTON_START,
    val keySelect: Int = KeyEvent.KEYCODE_BUTTON_SELECT
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val SCALING = stringPreferencesKey("scaling_mode")
        val FILTER = stringPreferencesKey("video_filter")
        val AUDIO = booleanPreferencesKey("audio_enabled")
        val AUTOSAVE = booleanPreferencesKey("autosave_enabled")
        val FPS = booleanPreferencesKey("show_fps")
        val KEY_A = intPreferencesKey("key_a")
        val KEY_B = intPreferencesKey("key_b")
        val KEY_START = intPreferencesKey("key_start")
        val KEY_SELECT = intPreferencesKey("key_select")
    }

    val settingsFlow: Flow<TvEmulatorSettings> = context.settingsDataStore.data.map { prefs ->
        TvEmulatorSettings(
            scalingMode = runCatching {
                TvScalingMode.valueOf(prefs[Keys.SCALING] ?: TvScalingMode.FOUR_THREE.name)
            }.getOrDefault(TvScalingMode.FOUR_THREE),
            videoFilter = runCatching {
                TvVideoFilter.valueOf(prefs[Keys.FILTER] ?: TvVideoFilter.CRISP.name)
            }.getOrDefault(TvVideoFilter.CRISP),
            audioEnabled = prefs[Keys.AUDIO] ?: true,
            autoSaveOnExit = prefs[Keys.AUTOSAVE] ?: true,
            showFps = prefs[Keys.FPS] ?: false,
            keyA = prefs[Keys.KEY_A] ?: KeyEvent.KEYCODE_BUTTON_A,
            keyB = prefs[Keys.KEY_B] ?: KeyEvent.KEYCODE_BUTTON_B,
            keyStart = prefs[Keys.KEY_START] ?: KeyEvent.KEYCODE_BUTTON_START,
            keySelect = prefs[Keys.KEY_SELECT] ?: KeyEvent.KEYCODE_BUTTON_SELECT
        )
    }

    suspend fun update(transform: (TvEmulatorSettings) -> TvEmulatorSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = TvEmulatorSettings(
                scalingMode = runCatching {
                    TvScalingMode.valueOf(prefs[Keys.SCALING] ?: TvScalingMode.FOUR_THREE.name)
                }.getOrDefault(TvScalingMode.FOUR_THREE),
                videoFilter = runCatching {
                    TvVideoFilter.valueOf(prefs[Keys.FILTER] ?: TvVideoFilter.CRISP.name)
                }.getOrDefault(TvVideoFilter.CRISP),
                audioEnabled = prefs[Keys.AUDIO] ?: true,
                autoSaveOnExit = prefs[Keys.AUTOSAVE] ?: true,
                showFps = prefs[Keys.FPS] ?: false,
                keyA = prefs[Keys.KEY_A] ?: KeyEvent.KEYCODE_BUTTON_A,
                keyB = prefs[Keys.KEY_B] ?: KeyEvent.KEYCODE_BUTTON_B,
                keyStart = prefs[Keys.KEY_START] ?: KeyEvent.KEYCODE_BUTTON_START,
                keySelect = prefs[Keys.KEY_SELECT] ?: KeyEvent.KEYCODE_BUTTON_SELECT
            )
            val next = transform(current)
            prefs[Keys.SCALING] = next.scalingMode.name
            prefs[Keys.FILTER] = next.videoFilter.name
            prefs[Keys.AUDIO] = next.audioEnabled
            prefs[Keys.AUTOSAVE] = next.autoSaveOnExit
            prefs[Keys.FPS] = next.showFps
            prefs[Keys.KEY_A] = next.keyA
            prefs[Keys.KEY_B] = next.keyB
            prefs[Keys.KEY_START] = next.keyStart
            prefs[Keys.KEY_SELECT] = next.keySelect
        }
    }
}
