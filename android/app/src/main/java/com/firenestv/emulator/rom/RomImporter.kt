package com.firenestv.emulator.rom

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.firenestv.emulator.data.RomDao
import com.firenestv.emulator.data.RomEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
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
    val invalidNames: List<String>,
    val errorMessage: String? = null
)

data class LocalBrowserEntry(
    val file: File,
    val label: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

class RomImporter(
    private val context: Context,
    private val romDao: RomDao
) {
    private val romDir: File by lazy {
        File(context.filesDir, "roms").apply { mkdirs() }
    }

    val appExternalImportDir: File by lazy {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        File(base, "roms").apply { mkdirs() }
    }

    fun getQuickStartDirectories(): List<Pair<String, File>> {
        val result = mutableListOf<Pair<String, File>>()
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (downloads != null) {
            result.add("Downloads (Downloader-App)" to downloads)
        }
        val externalRoot = Environment.getExternalStorageDirectory()
        if (externalRoot != null) {
            val nesDir = File(externalRoot, "NES")
            val romsDir = File(externalRoot, "ROMs")
            if (nesDir.exists() && nesDir.isDirectory) result.add("Ordner: /NES" to nesDir)
            if (romsDir.exists() && romsDir.isDirectory) result.add("Ordner: /ROMs" to romsDir)
            result.add("Interner Speicher" to externalRoot)
        }
        result.add("App-ROM-Ordner" to appExternalImportDir)
        return result
    }

    fun listDirectory(dir: File): List<LocalBrowserEntry> {
        return runCatching {
            val children = dir.listFiles()?.toList().orEmpty()
            val folders = children
                .filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase() }
                .map {
                    LocalBrowserEntry(
                        file = it,
                        label = it.name,
                        isDirectory = true,
                        sizeBytes = 0L
                    )
                }

            val files = children
                .filter {
                    it.isFile && (
                        it.name.lowercase().endsWith(".zip") ||
                            it.name.lowercase().endsWith(".nes")
                        )
                }
                .sortedBy { it.name.lowercase() }
                .map {
                    LocalBrowserEntry(
                        file = it,
                        label = it.name,
                        isDirectory = false,
                        sizeBytes = it.length()
                    )
                }

            folders + files
        }.getOrDefault(emptyList())
    }

    suspend fun importFile(file: File): RomImportSummary = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || !file.canRead()) {
                return@withContext RomImportSummary(
                    importedCount = 0,
                    duplicateNames = emptyList(),
                    invalidNames = listOf(file.name),
                    errorMessage = "Datei kann nicht gelesen werden. Prüfe die Speicherberechtigung."
                )
            }
            val existingHashes = romDao.getAllHashes().toMutableSet()
            file.inputStream().use { stream ->
                importFromStream(
                    displayName = file.name,
                    stream = stream,
                    existingHashes = existingHashes
                )
            }
        } catch (t: Throwable) {
            RomImportSummary(
                importedCount = 0,
                duplicateNames = emptyList(),
                invalidNames = listOf(file.name),
                errorMessage = t.localizedMessage ?: "Unbekannter Fehler beim Importieren."
            )
        }
    }

    suspend fun importUri(uri: Uri): RomImportSummary = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri)
        try {
            val existingHashes = romDao.getAllHashes().toMutableSet()
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext RomImportSummary(
                    importedCount = 0,
                    duplicateNames = emptyList(),
                    invalidNames = listOf(displayName),
                    errorMessage = "Die ausgewählte Datei konnte nicht geöffnet werden."
                )

            stream.use { input ->
                importFromStream(
                    displayName = displayName,
                    stream = input,
                    existingHashes = existingHashes
                )
            }
        } catch (t: Throwable) {
            RomImportSummary(
                importedCount = 0,
                duplicateNames = emptyList(),
                invalidNames = listOf(displayName),
                errorMessage = t.localizedMessage ?: "Fehler beim Lesen der ausgewählten Datei."
            )
        }
    }

    private suspend fun importFromStream(
        displayName: String,
        stream: InputStream,
        existingHashes: MutableSet<String>
    ): RomImportSummary {
        var imported = 0
        val duplicates = mutableListOf<String>()
        val invalid = mutableListOf<String>()

        // Read into memory safely up to 64 MB so we can detect ZIP/iNES by magic bytes even if extension is missing
        val allBytes = readSafely(stream, maxBytes = 64 * 1024 * 1024)
            ?: return RomImportSummary(
                importedCount = 0,
                duplicateNames = emptyList(),
                invalidNames = listOf("$displayName (Datei zu groß, max. 64 MB)")
            )

        val lower = displayName.lowercase()
        val isZip = lower.endsWith(".zip") || looksLikeZip(allBytes)
        val isNes = lower.endsWith(".nes") || looksLikeInes(allBytes)

        when {
            isZip -> {
                var foundAnyNes = false
                try {
                    ZipInputStream(ByteArrayInputStream(allBytes)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val name = entry.name
                            if (!entry.isDirectory &&
                                !name.startsWith("__MACOSX/") &&
                                name.lowercase().endsWith(".nes")
                            ) {
                                foundAnyNes = true
                                val entryBytes = readSafely(zis, maxBytes = 16 * 1024 * 1024)
                                if (entryBytes == null) {
                                    invalid.add("$name (ROM zu groß)")
                                } else {
                                    when (val res = processNesBytes(name, entryBytes, displayName, existingHashes)) {
                                        is ProcessResult.Imported -> imported++
                                        is ProcessResult.Duplicate -> duplicates.add(res.title)
                                        is ProcessResult.Invalid -> invalid.add("$name (ungültiger iNES-Header)")
                                    }
                                }
                            }
                            runCatching { zis.closeEntry() }
                            entry = zis.nextEntry
                        }
                    }
                } catch (t: Throwable) {
                    return RomImportSummary(
                        importedCount = imported,
                        duplicateNames = duplicates,
                        invalidNames = invalid + "$displayName (ZIP-Archiv beschädigt oder verschlüsselt)",
                        errorMessage = t.localizedMessage
                    )
                }

                if (!foundAnyNes) {
                    invalid.add("$displayName (keine .nes-Datei im ZIP gefunden)")
                }
            }

            isNes -> {
                when (val res = processNesBytes(displayName, allBytes, null, existingHashes)) {
                    is ProcessResult.Imported -> imported++
                    is ProcessResult.Duplicate -> duplicates.add(res.title)
                    is ProcessResult.Invalid -> invalid.add("$displayName (ungültiger iNES-Header)")
                }
            }

            else -> invalid.add("$displayName (nur .nes und .zip unterstützt)")
        }

        return RomImportSummary(imported, duplicates, invalid)
    }

    private fun readSafely(input: InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun looksLikeZip(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())
    }

    private fun looksLikeInes(bytes: ByteArray): Boolean {
        return bytes.size >= 16 &&
            bytes[0] == 0x4E.toByte() &&
            bytes[1] == 0x45.toByte() &&
            bytes[2] == 0x53.toByte() &&
            bytes[3] == 0x1A.toByte()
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
        if (!looksLikeInes(bytes)) return null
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
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "import.zip"
    }
}
