package com.firenestv.emulator.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SaveSlotMeta(
    val savedAtMillis: Long,
    val romSha256: String?,
    val sizeBytes: Long
)

/**
 * Pure Kotlin metadata codec supporting both new structured key=value format
 * and legacy plain-timestamp `.meta` files created by earlier FireNES TV builds.
 */
object SaveSlotMetaCodec {
    fun encode(meta: SaveSlotMeta): String {
        return buildString {
            appendLine("savedAt=${meta.savedAtMillis}")
            if (!meta.romSha256.isNullOrBlank()) {
                appendLine("romSha256=${meta.romSha256}")
            }
            append("sizeBytes=${meta.sizeBytes}")
        }
    }

    fun decode(raw: String?): SaveSlotMeta? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()

        // Backward-compatibility with v1.0.x plain Long timestamp metadata
        trimmed.toLongOrNull()?.let { legacyTs ->
            return SaveSlotMeta(savedAtMillis = legacyTs, romSha256 = null, sizeBytes = 0L)
        }

        val map = mutableMapOf<String, String>()
        trimmed.lineSequence().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        val ts = map["savedAt"]?.toLongOrNull() ?: return null
        return SaveSlotMeta(
            savedAtMillis = ts,
            romSha256 = map["romSha256"]?.takeIf { it.isNotBlank() },
            sizeBytes = map["sizeBytes"]?.toLongOrNull() ?: 0L
        )
    }

    fun isCompatible(meta: SaveSlotMeta?, expectedRomSha256: String?): Boolean {
        if (meta == null || expectedRomSha256.isNullOrBlank()) return true
        val recorded = meta.romSha256 ?: return true // legacy save without hash remains loadable
        return recorded.equals(expectedRomSha256, ignoreCase = true)
    }
}

data class SaveSlotInfo(
    val slot: Int, // 0 = Auto-Save, 1..4 = Manuell
    val exists: Boolean,
    val savedAtMillis: Long,
    val sizeBytes: Long,
    val hasBackup: Boolean = false,
    val thumbnailPath: String? = null,
    val isCompatible: Boolean = true
) {
    val label: String get() = if (slot == 0) "Auto-Save" else "Slot $slot"

    val formattedTime: String
        get() {
            if (!exists || savedAtMillis <= 0L) return "Leer"
            val fmt = SimpleDateFormat("dd.MM. · HH:mm", Locale.GERMANY)
            return fmt.format(Date(savedAtMillis))
        }
}

data class LoadedSaveState(
    val bytes: ByteArray,
    val recoveredFromBackup: Boolean
)

/**
 * Manages persistent NES save states (Auto-Save + 4 manual slots) on internal app storage.
 * Features:
 * - Atomic temp-write + rename
 * - Automatic .bak backup before overwriting any existing slot
 * - Automatic recovery from .bak if primary state is missing/corrupt
 * - ROM SHA-256 compatibility guard
 * - Optional PNG preview thumbnail per slot
 */
class SaveStateManager(private val context: Context) {
    private val slotRange = 0..4

    private fun dirForRom(romId: String): File {
        return File(context.filesDir, "saves/$romId").apply { mkdirs() }
    }

    private fun stateFile(romId: String, slot: Int): File =
        File(dirForRom(romId), "slot_$slot.state")

    private fun backupFile(romId: String, slot: Int): File =
        File(dirForRom(romId), "slot_$slot.state.bak")

    private fun metaFile(romId: String, slot: Int): File =
        File(dirForRom(romId), "slot_$slot.meta")

    private fun thumbFile(romId: String, slot: Int): File =
        File(dirForRom(romId), "slot_$slot.png")

    fun listSlots(romId: String, expectedRomSha256: String? = null): List<SaveSlotInfo> {
        return slotRange.map { slot ->
            val file = stateFile(romId, slot)
            val bak = backupFile(romId, slot)
            val hasBak = bak.exists() && bak.length() > 0L
            val activeFile = when {
                file.exists() && file.length() > 0L -> file
                hasBak -> bak
                else -> null
            }

            if (activeFile != null) {
                val metaRaw = runCatching {
                    metaFile(romId, slot).takeIf { it.exists() }?.readText()
                }.getOrNull()
                val meta = SaveSlotMetaCodec.decode(metaRaw)
                val thumb = thumbFile(romId, slot)
                SaveSlotInfo(
                    slot = slot,
                    exists = true,
                    savedAtMillis = meta?.savedAtMillis ?: activeFile.lastModified(),
                    sizeBytes = activeFile.length(),
                    hasBackup = hasBak,
                    thumbnailPath = thumb.takeIf { it.exists() && it.length() > 0L }?.absolutePath,
                    isCompatible = SaveSlotMetaCodec.isCompatible(meta, expectedRomSha256)
                )
            } else {
                SaveSlotInfo(
                    slot = slot,
                    exists = false,
                    savedAtMillis = 0L,
                    sizeBytes = 0L,
                    hasBackup = false
                )
            }
        }
    }

    fun getLatestSlot(romId: String, expectedRomSha256: String? = null): SaveSlotInfo? {
        return listSlots(romId, expectedRomSha256)
            .filter { it.exists && it.isCompatible }
            .maxByOrNull { it.savedAtMillis }
    }

    suspend fun writeSlot(
        romId: String,
        slot: Int,
        bytes: ByteArray,
        romSha256: String? = null,
        thumbnail: Bitmap? = null
    ): Result<SaveSlotInfo> = withContext(Dispatchers.IO) {
        runCatching {
            check(bytes.isNotEmpty()) { "Leerer Spielstand wird nicht geschrieben" }
            val now = System.currentTimeMillis()
            val dir = dirForRom(romId)
            val target = stateFile(romId, slot)
            val backup = backupFile(romId, slot)
            val tmp = File(dir, "slot_$slot.state.tmp")

            // Write new data atomically to temp file first
            tmp.writeBytes(bytes)

            // Preserve previous valid save state as .bak before overwriting
            if (target.exists() && target.length() > 0L) {
                runCatching {
                    target.copyTo(backup, overwrite = true)
                }
            }

            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }

            val meta = SaveSlotMeta(
                savedAtMillis = now,
                romSha256 = romSha256,
                sizeBytes = target.length()
            )
            metaFile(romId, slot).writeText(SaveSlotMetaCodec.encode(meta))

            var thumbPath: String? = null
            if (thumbnail != null && !thumbnail.isRecycled) {
                runCatching {
                    val tf = thumbFile(romId, slot)
                    val tmpThumb = File(dir, "slot_$slot.png.tmp")
                    FileOutputStream(tmpThumb).use { out ->
                        thumbnail.compress(Bitmap.CompressFormat.PNG, 90, out)
                    }
                    if (!tmpThumb.renameTo(tf)) {
                        tmpThumb.copyTo(tf, overwrite = true)
                        tmpThumb.delete()
                    }
                    thumbPath = tf.absolutePath
                }
            } else {
                val existingThumb = thumbFile(romId, slot)
                if (existingThumb.exists() && existingThumb.length() > 0L) {
                    thumbPath = existingThumb.absolutePath
                }
            }

            SaveSlotInfo(
                slot = slot,
                exists = true,
                savedAtMillis = now,
                sizeBytes = target.length(),
                hasBackup = backup.exists() && backup.length() > 0L,
                thumbnailPath = thumbPath,
                isCompatible = true
            )
        }
    }

    suspend fun readSlot(
        romId: String,
        slot: Int,
        expectedRomSha256: String? = null
    ): Result<LoadedSaveState> = withContext(Dispatchers.IO) {
        runCatching {
            val metaRaw = runCatching {
                metaFile(romId, slot).takeIf { it.exists() }?.readText()
            }.getOrNull()
            val meta = SaveSlotMetaCodec.decode(metaRaw)
            if (!SaveSlotMetaCodec.isCompatible(meta, expectedRomSha256)) {
                error("Spielstand gehört zu einer anderen ROM-Version")
            }

            val primary = stateFile(romId, slot)
            if (primary.exists() && primary.length() > 0L) {
                val bytes = runCatching { primary.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    return@runCatching LoadedSaveState(bytes = bytes, recoveredFromBackup = false)
                }
            }

            val backup = backupFile(romId, slot)
            if (backup.exists() && backup.length() > 0L) {
                val bytes = backup.readBytes()
                if (bytes.isNotEmpty()) {
                    return@runCatching LoadedSaveState(bytes = bytes, recoveredFromBackup = true)
                }
            }

            error("Spielstand ist leer")
        }
    }

    fun loadThumbnailBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val f = File(path)
            if (f.exists() && f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath) else null
        }.getOrNull()
    }

    fun deleteSlot(romId: String, slot: Int): Boolean {
        val okState = runCatching { stateFile(romId, slot).delete() }.getOrDefault(false)
        runCatching { backupFile(romId, slot).delete() }
        runCatching { metaFile(romId, slot).delete() }
        runCatching { thumbFile(romId, slot).delete() }
        return okState
    }

    fun deleteAllForRom(romId: String) {
        runCatching { dirForRom(romId).deleteRecursively() }
    }
}
