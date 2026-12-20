package com.firenestv.emulator.rom

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.firenestv.emulator.data.RomDao
import com.firenestv.emulator.data.RomEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class InesHeader(
    val mapperId: Int,
    val mapperName: String,
    val prgBanks: Int,
    val chrBanks: Int
)

data class RomImportSummary(
    val importedCount: Int,
    val duplicateNames: List<String>,
    val invalidNames: List<String>
)

class RomImporter(
    private val context: Context,
    private val romDao: RomDao
) {
    private val romDir: File by lazy {
        File(context.filesDir, "roms").apply { mkdirs() }
    }

    suspend fun importUri(uri: Uri): RomImportSummary = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri)
        val existingHashes = romDao.getAllHashes().toMutableSet()
        var imported = 0
        val duplicates = mutableListOf<String>()
        val invalid = mutableListOf<String>()

        val lower = displayName.lowercase()
        when {
            lower.endsWith(".zip") -> {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ZipInputStream(stream).use { zis ->
                        var entry = zis.nextEntry
                        var foundAnyNes = false
                        while (entry != null) {
                            val name = entry.name
                            if (!entry.isDirectory && !name.startsWith("__MACOSX/") && name.lowercase().endsWith(".nes")) {
                                foundAnyNes = true
                                val bytes = zis.readBytes()
                                when (val res = processNesBytes(name, bytes, displayName, existingHashes)) {
                                    is ProcessResult.Imported -> imported++
                                    is ProcessResult.Duplicate -> duplicates.add(res.title)
                                    is ProcessResult.Invalid -> invalid.add(name)
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                        if (!foundAnyNes) {
                            invalid.add("$displayName (keine .nes-Datei im ZIP)")
                        }
                    }
                }
            }

            lower.endsWith(".nes") -> {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null) {
                    invalid.add(displayName)
                } else {
                    when (val res = processNesBytes(displayName, bytes, null, existingHashes)) {
                        is ProcessResult.Imported -> imported++
                        is ProcessResult.Duplicate -> duplicates.add(res.title)
                        is ProcessResult.Invalid -> invalid.add(displayName)
                    }
                }
            }

            else -> invalid.add("$displayName (nur .nes und .zip unterstützt)")
        }

        RomImportSummary(imported, duplicates, invalid)
    }

    private sealed class ProcessResult {
        data object Imported : ProcessResult()
        data class Duplicate(val title: String) : ProcessResult()
        data object Invalid : ProcessResult()
    }

    private suspend fun processNesBytes(
        rawName: String,
        bytes: ByteArray,
        sourceArchive: String?,
        existingHashes: MutableSet<String>
    ): ProcessResult {
        val header = parseInesHeader(bytes) ?: return ProcessResult.Invalid
        val hash = sha256Hex(bytes)
        val cleanTitle = cleanTitle(rawName)

        if (!existingHashes.add(hash)) {
            return ProcessResult.Duplicate(cleanTitle)
        }

        val id = "rom_${hash.take(16)}"
        val targetFile = File(romDir, "$id.nes")
        targetFile.writeBytes(bytes)

        val entity = RomEntity(
            id = id,
            title = cleanTitle,
            fileName = rawName.substringAfterLast('/'),
            localPath = targetFile.absolutePath,
            sha256 = hash,
            sizeBytes = bytes.size.toLong(),
            mapperId = header.mapperId,
            mapperName = header.mapperName,
            sourceArchive = sourceArchive,
            addedAt = System.currentTimeMillis()
        )
        romDao.insert(entity)
        return ProcessResult.Imported
    }

    private fun parseInesHeader(bytes: ByteArray): InesHeader? {
        if (bytes.size < 16) return null
        if (bytes[0] != 0x4E.toByte() || bytes[1] != 0x45.toByte() ||
            bytes[2] != 0x53.toByte() || bytes[3] != 0x1A.toByte()
        ) {
            return null
        }
        val prgBanks = bytes[4].toInt() and 0xFF
        val chrBanks = bytes[5].toInt() and 0xFF
        if (prgBanks == 0) return null

        val flags6 = bytes[6].toInt() and 0xFF
        val flags7 = bytes[7].toInt() and 0xFF
        val mapperId = (flags7 and 0xF0) or ((flags6 ushr 4) and 0x0F)
        val mapperName = when (mapperId) {
            0 -> "NROM"
            1 -> "MMC1"
            2 -> "UxROM"
            3 -> "CNROM"
            4 -> "MMC3"
            7 -> "AxROM"
            else -> "Mapper $mapperId"
        }
        return InesHeader(mapperId, mapperName, prgBanks, chrBanks)
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun cleanTitle(name: String): String {
        return name.substringAfterLast('/')
            .replace(Regex("\\.nes$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^]]*]"), "")
            .replace(Regex("\\([^)]*\\)"), "")
            .replace(Regex("[_-]+"), " ")
            .trim()
            .ifEmpty { "NES Spiel" }
    }

    private fun resolveDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "import.nes"
    }
}
