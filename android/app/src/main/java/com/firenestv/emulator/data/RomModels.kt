package com.firenestv.emulator.data

import android.content.Context
import android.view.KeyEvent
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    SMOOTH("Sanft (LCD-Raster)"),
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
    val isFavorite: Boolean = false,
    // Added in DB schema v2 (non-destructive migration preserves all existing ROMs & saves)
    val prgBytes: Int = 0,
    val chrBytes: Int = 0,
    val mirroring: String = "Horizontal",
    val hasBattery: Boolean = false,
    val isNes2: Boolean = false,
    val playCount: Int = 0,
    val totalPlayTimeMs: Long = 0L,
    val overrideScaling: String? = null,
    val overrideFilter: String? = null
) {
    fun effectiveScaling(global: TvScalingMode): TvScalingMode {
        val raw = overrideScaling ?: return global
        return runCatching { TvScalingMode.valueOf(raw) }.getOrDefault(global)
    }

    fun effectiveFilter(global: TvVideoFilter): TvVideoFilter {
        val raw = overrideFilter ?: return global
        return runCatching { TvVideoFilter.valueOf(raw) }.getOrDefault(global)
    }
}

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

    @Query("SELECT * FROM roms WHERE sha256 = :sha256 LIMIT 1")
    suspend fun findByHash(sha256: String): RomEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(rom: RomEntity): Long

    @Query("UPDATE roms SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE roms SET lastPlayedAt = :timestamp, playCount = playCount + 1 WHERE id = :id")
    suspend fun markPlayed(id: String, timestamp: Long)

    @Query(
        "UPDATE roms SET lastPlayedAt = :timestamp, totalPlayTimeMs = totalPlayTimeMs + :durationMs WHERE id = :id"
    )
    suspend fun recordPlaySession(id: String, timestamp: Long, durationMs: Long)

    @Query(
        "UPDATE roms SET overrideScaling = :scaling, overrideFilter = :filter WHERE id = :id"
    )
    suspend fun updateGameOverrides(id: String, scaling: String?, filter: String?)

    @Delete
    suspend fun delete(rom: RomEntity)
}

@Database(entities = [RomEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun romDao(): RomDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE roms ADD COLUMN prgBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE roms ADD COLUMN chrBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE roms ADD COLUMN mirroring TEXT NOT NULL DEFAULT 'Horizontal'")
                db.execSQL("ALTER TABLE roms ADD COLUMN hasBattery INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE roms ADD COLUMN isNes2 INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE roms ADD COLUMN playCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE roms ADD COLUMN totalPlayTimeMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE roms ADD COLUMN overrideScaling TEXT")
                db.execSQL("ALTER TABLE roms ADD COLUMN overrideFilter TEXT")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "firenes_tv.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

private val Context.settingsDataStore by preferencesDataStore(name = "firenes_tv_settings")

data class TvEmulatorSettings(
    val scalingMode: TvScalingMode = TvScalingMode.FOUR_THREE,
    val videoFilter: TvVideoFilter = TvVideoFilter.CRISP,
    val audioEnabled: Boolean = true,
    val lowLatencyAudio: Boolean = true,
    val autoSaveOnExit: Boolean = true,
    val autoLoadLatest: Boolean = false,
    val showFps: Boolean = false,
    val showControlsHint: Boolean = true,
    val axisDeadzone: Float = 0.45f,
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
        val LOW_LATENCY_AUDIO = booleanPreferencesKey("low_latency_audio")
        val AUTOSAVE = booleanPreferencesKey("autosave_enabled")
        val AUTOLOAD = booleanPreferencesKey("autoload_latest")
        val FPS = booleanPreferencesKey("show_fps")
        val CONTROLS_HINT = booleanPreferencesKey("show_controls_hint")
        val AXIS_DEADZONE = floatPreferencesKey("axis_deadzone")
        val KEY_A = intPreferencesKey("key_a")
        val KEY_B = intPreferencesKey("key_b")
        val KEY_START = intPreferencesKey("key_start")
        val KEY_SELECT = intPreferencesKey("key_select")
    }

    private fun readSettings(prefs: androidx.datastore.preferences.core.Preferences): TvEmulatorSettings {
        return TvEmulatorSettings(
            scalingMode = runCatching {
                TvScalingMode.valueOf(prefs[Keys.SCALING] ?: TvScalingMode.FOUR_THREE.name)
            }.getOrDefault(TvScalingMode.FOUR_THREE),
            videoFilter = runCatching {
                TvVideoFilter.valueOf(prefs[Keys.FILTER] ?: TvVideoFilter.CRISP.name)
            }.getOrDefault(TvVideoFilter.CRISP),
            audioEnabled = prefs[Keys.AUDIO] ?: true,
            lowLatencyAudio = prefs[Keys.LOW_LATENCY_AUDIO] ?: true,
            autoSaveOnExit = prefs[Keys.AUTOSAVE] ?: true,
            autoLoadLatest = prefs[Keys.AUTOLOAD] ?: false,
            showFps = prefs[Keys.FPS] ?: false,
            showControlsHint = prefs[Keys.CONTROLS_HINT] ?: true,
            axisDeadzone = (prefs[Keys.AXIS_DEADZONE] ?: 0.45f).coerceIn(0.15f, 0.80f),
            keyA = prefs[Keys.KEY_A] ?: KeyEvent.KEYCODE_BUTTON_A,
            keyB = prefs[Keys.KEY_B] ?: KeyEvent.KEYCODE_BUTTON_B,
            keyStart = prefs[Keys.KEY_START] ?: KeyEvent.KEYCODE_BUTTON_START,
            keySelect = prefs[Keys.KEY_SELECT] ?: KeyEvent.KEYCODE_BUTTON_SELECT
        )
    }

    val settingsFlow: Flow<TvEmulatorSettings> = context.settingsDataStore.data.map { prefs ->
        readSettings(prefs)
    }

    suspend fun update(transform: (TvEmulatorSettings) -> TvEmulatorSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = readSettings(prefs)
            val next = transform(current)
            prefs[Keys.SCALING] = next.scalingMode.name
            prefs[Keys.FILTER] = next.videoFilter.name
            prefs[Keys.AUDIO] = next.audioEnabled
            prefs[Keys.LOW_LATENCY_AUDIO] = next.lowLatencyAudio
            prefs[Keys.AUTOSAVE] = next.autoSaveOnExit
            prefs[Keys.AUTOLOAD] = next.autoLoadLatest
            prefs[Keys.FPS] = next.showFps
            prefs[Keys.CONTROLS_HINT] = next.showControlsHint
            prefs[Keys.AXIS_DEADZONE] = next.axisDeadzone.coerceIn(0.15f, 0.80f)
            prefs[Keys.KEY_A] = next.keyA
            prefs[Keys.KEY_B] = next.keyB
            prefs[Keys.KEY_START] = next.keyStart
            prefs[Keys.KEY_SELECT] = next.keySelect
        }
    }
}
