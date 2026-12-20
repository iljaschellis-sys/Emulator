package com.firenestv.emulator.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SaveSlotInfo(
    val slot: Int, // 0 = Auto-Save, 1..4 = Manuell
    val exists: Boolean,
    val savedAtMillis: Long,
    val sizeBytes: Long
) {
    val label: String get() = if (slot == 0) "Auto-Save" else "Slot $slot"

    val formattedTime: String
        get() {
            if (!exists || savedAtMillis <= 0L) return "Leer"
            val fmt = SimpleDateFormat("dd.MM. · HH:mm", Locale.GERMANY)
            return fmt.format(Date(savedAtMillis))
        }
}

/**
 * Manages persistent NES save states (Auto-Save + 4 manual slots) on internal app storage.
 * All file operations are wrapped in runCatching so corrupt or missing files never crash the APK.
 */
class SaveStateManager(private val context: Context) {
    private val slotRange = 0..4

    private fun dirForRom(romId: String): File {
        return File(context.filesDir, "saves/$romId").apply { mkdirs() }
    }

    private fun stateFile(romId: String, slot: Int): File {
        return File(dirForRom(romId), "slot_$slot.state")
    }

    private fun metaFile(romId: String, slot: Int): File {
        return File(dirForRom(romId), "slot_$slot.meta")
    }

    fun listSlots(romId: String): List<SaveSlotInfo> {
        return slotRange.map { slot ->
            val file = stateFile(romId, slot)
            if (file.exists() && file.length() > 0L) {
                val metaTs = runCatching {
                    metaFile(romId, slot).takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()
                }.getOrNull()
                SaveSlotInfo(
                    slot = slot,
                    exists = true,
                    savedAtMillis = metaTs ?: file.lastModified(),
                    sizeBytes = file.length()
                )
            } else {
                SaveSlotInfo(slot = slot, exists = false, savedAtMillis = 0L, sizeBytes = 0L)
            }
        }
    }

    fun getLatestSlot(romId: String): SaveSlotInfo? {
        return listSlots(romId)
            .filter { it.exists }
            .maxByOrNull { it.savedAtMillis }
    }

    suspend fun writeSlot(romId: String, slot: Int, bytes: ByteArray): Result<SaveSlotInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis()
                val tmp = File(dirForRom(romId), "slot_$slot.state.tmp")
                val target = stateFile(romId, slot)
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                    tmp.delete()
                }
                metaFile(romId, slot).writeText(now.toString())
                SaveSlotInfo(
                    slot = slot,
                    exists = true,
                    savedAtMillis = now,
                    sizeBytes = target.length()
                )
            }
        }

    suspend fun readSlot(romId: String, slot: Int): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = stateFile(romId, slot)
                check(file.exists() && file.length() > 0L) { "Spielstand ist leer" }
                file.readBytes()
            }
        }

    fun deleteSlot(romId: String, slot: Int): Boolean {
        val okState = runCatching { stateFile(romId, slot).delete() }.getOrDefault(false)
        runCatching { metaFile(romId, slot).delete() }
        return okState
    }

    fun deleteAllForRom(romId: String) {
        runCatching { dirForRom(romId).deleteRecursively() }
    }
}
