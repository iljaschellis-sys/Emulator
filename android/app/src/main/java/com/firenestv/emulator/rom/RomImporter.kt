package com.firenestv.emulator.rom

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.firenestv.emulator.data.RomDao
import com.firenestv.emulator.data.RomEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class InesHeader(
    val mapperId: Int,
    val mapperName: String,
    val prgBytes: Int,
    val chrBytes: Int,
    val isChrRam: Boolean,
    val mirroring: String,
    val hasBattery: Boolean,
    val hasTrainer: Boolean,
    val isNes2: Boolean
)

/**
 * Pure Kotlin iNES 1.0 & NES 2.0 header parser and validator.
 * Kept Android-free so it can run directly in fast JVM unit tests.
 */
object InesHeaderParser {
    private val MAPPER_NAMES = mapOf(
        0 to "NROM",
        1 to "MMC1 (SxROM)",
        2 to "UxROM",
        3 to "CNROM",
        4 to "MMC3 (TxROM)",
        5 to "MMC5 (ExROM)",
        7 to "AxROM",
        9 to "MMC2 (PxROM)",
        10 to "MMC4 (FxROM)",
        11 to "Color Dreams",
        13 to "CPROM",
        16 to "Bandai FCG",
        19 to "Namco 163",
        21 to "VRC4",
        23 to "VRC2/VRC4",
        24 to "VRC6",
        26 to "VRC6b",
        34 to "BNROM / NINA-001",
        66 to "GxROM",
        69 to "Sunsoft FME-7",
        71 to "Camerica",
        85 to "VRC7",
        118 to "TxSROM",
        119 to "TQROM",
        140 to "Jaleco JF-11",
        206 to "Namco 118"
    )

    fun looksLikeZip(headerBytes: ByteArray, length: Int = headerBytes.size): Boolean {
        return length >= 4 &&
            headerBytes[0] == 0x50.toByte() &&
            headerBytes[1] == 0x4B.toByte() &&
            (headerBytes[2] == 0x03.toByte() || headerBytes[2] == 0x05.toByte())
    }

    fun looksLikeInes(bytes: ByteArray, length: Int = bytes.size): Boolean {
        return length >= 16 &&
            bytes[0] == 0x4E.toByte() &&
            bytes[1] == 0x45.toByte() &&
            bytes[2] == 0x53.toByte() &&
            bytes[3] == 0x1A.toByte()
    }

    /**
     * Parses iNES 1.0 and NES 2.0 headers and validates that the file is not truncated.
     */
    fun parse(bytes: ByteArray): InesHeader? {
        if (!looksLikeInes(bytes)) return null

        val prgLsb = bytes[4].toInt() and 0xFF
        val chrLsb = bytes[5].toInt() and 0xFF
        val flags6 = bytes[6].toInt() and 0xFF
        val flags7 = bytes[7].toInt() and 0xFF
        val flags8 = bytes[8].toInt() and 0xFF
        val flags9 = bytes[9].toInt() and 0xFF

        val isNes2 = (flags7 and 0x0C) == 0x08

        val mapperId: Int = if (isNes2) {
            ((flags8 and 0x0F) shl 8) or (flags7 and 0xF0) or ((flags6 ushr 4) and 0x0F)
        } else {
            (flags7 and 0xF0) or ((flags6 ushr 4) and 0x0F)
        }

        val prgBytes: Int
        val chrBytes: Int

        if (isNes2) {
            val prgMsb = flags9 and 0x0F
            val chrMsb = (flags9 ushr 4) and 0x0F
            prgBytes = if (prgMsb == 0x0F) {
                val exp = (prgLsb ushr 2) and 0x3F
                val mul = ((prgLsb and 0x03) * 2) + 1
                if (exp > 22) return null
                (1 shl exp) * mul
            } else {
                ((prgMsb shl 8) or prgLsb) * 16 * 1024
            }
            chrBytes = if (chrMsb == 0x0F) {
                val exp = (chrLsb ushr 2) and 0x3F
                val mul = ((chrLsb and 0x03) * 2) + 1
                if (exp > 22) return null
                (1 shl exp) * mul
            } else {
                ((chrMsb shl 8) or chrLsb) * 8 * 1024
            }
        } else {
            prgBytes = prgLsb * 16 * 1024
            chrBytes = chrLsb * 8 * 1024
        }

        if (prgBytes <= 0) return null

        val hasTrainer = (flags6 and 0x04) != 0
        val hasBattery = (flags6 and 0x02) != 0
        val mirroring = when {
            (flags6 and 0x08) != 0 -> "Vier-Screen"
            (flags6 and 0x01) != 0 -> "Vertikal"
            else -> "Horizontal"
        }

        // Reject severely truncated / corrupt ROM files
        val expectedMinSize = 16L + (if (hasTrainer) 512L else 0L) + prgBytes.toLong() + chrBytes.toLong()
        if (bytes.size.toLong() < expectedMinSize) return null

        val mapperName = MAPPER_NAMES[mapperId] ?: "Mapper $mapperId"

        return InesHeader(
            mapperId = mapperId,
            mapperName = mapperName,
            prgBytes = prgBytes,
            chrBytes = chrBytes,
            isChrRam = chrBytes == 0,
            mirroring = mirroring,
            hasBattery = hasBattery,
            hasTrainer = hasTrainer,
            isNes2 = isNes2
        )
    }

    fun cleanTitle(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        return base
            .replace(Regex("\\.nes$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^]]*]"), "")
            .replace(Regex("\\([^)]*\\)"), "")
            .replace(Regex("[_-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "NES Spiel" }
    }
}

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
        val seenPaths = mutableSetOf<String>()

        fun addIfNew(label: String, dir: File?) {
            if (dir != null && seenPaths.add(dir.absolutePath)) {
                result.add(label to dir)
            }
        }

        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        addIfNew("Downloads", downloads)

        val externalRoot = Environment.getExternalStorageDirectory()
        if (externalRoot != null) {
            val nesDir = File(externalRoot, "NES")
            val romsDir = File(externalRoot, "ROMs")
            if (nesDir.exists() && nesDir.isDirectory) addIfNew("/NES", nesDir)
            if (romsDir.exists() && romsDir.isDirectory) addIfNew("/ROMs", romsDir)
            addIfNew("Intern", externalRoot)
        }

        // Safely detect mounted USB / SD-Card storage volumes on Fire TV Cube / OTG hubs
        runCatching {
            val storageRoot = File("/storage")
            storageRoot.listFiles()?.forEach { child ->
                if (child.isDirectory &&
                    child.name != "self" &&
                    child.name != "emulated" &&
                    child.canRead()
                ) {
                    addIfNew("USB (${child.name.take(8)})", child)
                }
            }
        }

        // Include app-specific external directories on secondary volumes if present
        runCatching {
            context.getExternalFilesDirs(null).drop(1).filterNotNull().forEachIndexed { idx, dir ->
                addIfNew("USB-App ${idx + 1}", dir)
            }
        }

        addIfNew("App-ROMs", appExternalImportDir)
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

    /**
     * Fast batch import of ALL .zip and .nes files inside the given folder.
     * Queries existing SHA-256 hashes only once and streams every archive sequentially
     * to keep memory usage low on Fire TV Stick Lite.
     */
    suspend fun importAllInFolder(
        dir: File,
        onProgress: (current: Int, total: Int, fileName: String) -> Unit = { _, _, _ -> }
    ): RomImportSummary = withContext(Dispatchers.IO) {
        val candidates: List<File> = runCatching {
            dir.listFiles()
                ?.filter { file: File ->
                    file.isFile && file.canRead() && (
                        file.name.lowercase().endsWith(".zip") ||
                            file.name.lowercase().endsWith(".nes")
                        )
                }
                ?.sortedBy { file: File -> file.name.lowercase() }
                .orEmpty()
        }.getOrDefault(emptyList<File>())

        if (candidates.isEmpty()) {
            return@withContext RomImportSummary(
                importedCount = 0,
                duplicateNames = emptyList(),
                invalidNames = emptyList(),
                errorMessage = "Keine .zip- oder .nes-Dateien in diesem Ordner gefunden."
            )
        }

        val existingHashes = romDao.getAllHashes().toMutableSet()
        var totalImported = 0
        val totalDuplicates = mutableListOf<String>()
        val totalInvalid = mutableListOf<String>()
        var lastError: String? = null

        candidates.forEachIndexed { idx, file ->
            withContext(Dispatchers.Main) {
                onProgress(idx + 1, candidates.size, file.name)
            }
            try {
                file.inputStream().use { stream ->
                    val res = importFromStream(
                        displayName = file.name,
                        stream = stream,
                        existingHashes = existingHashes
                    )
                    totalImported += res.importedCount
                    totalDuplicates.addAll(res.duplicateNames)
                    totalInvalid.addAll(res.invalidNames)
                    if (res.errorMessage != null) lastError = res.errorMessage
                }
            } catch (t: Throwable) {
                totalInvalid.add("${file.name} (Lesefehler)")
                lastError = t.localizedMessage
            }
        }

        RomImportSummary(
            importedCount = totalImported,
            duplicateNames = totalDuplicates,
            invalidNames = totalInvalid,
            errorMessage = lastError
        )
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

    /**
     * Streams ZIP archives entry-by-entry instead of loading the entire ZIP into RAM,
     * keeping peak memory usage low on Fire TV Stick Lite (1 GB RAM).
     */
    private suspend fun importFromStream(
        displayName: String,
        stream: InputStream,
        existingHashes: MutableSet<String>
    ): RomImportSummary {
        var imported = 0
        val duplicates = mutableListOf<String>()
        val invalid = mutableListOf<String>()

        val pushback = PushbackInputStream(BufferedInputStream(stream, 16 * 1024), 16)
        val header = ByteArray(16)
        val headerRead = readUpTo(pushback, header)
        if (headerRead <= 0) {
            return RomImportSummary(
                importedCount = 0,
                duplicateNames = emptyList(),
                invalidNames = listOf("$displayName (Datei ist leer)")
            )
        }
        pushback.unread(header, 0, headerRead)

        val lower = displayName.lowercase()
        val isZip = InesHeaderParser.looksLikeZip(header, headerRead) || lower.endsWith(".zip")
        val isNes = InesHeaderParser.looksLikeInes(header, headerRead) || lower.endsWith(".nes")

        when {
            isZip -> {
                var foundAnyNes = false
                try {
                    ZipInputStream(pushback).use { zis ->
                        var entry = zis.nextEntry
                        var entriesVisited = 0
                        while (entry != null && entriesVisited < 1000) {
                            entriesVisited++
                            val name = entry.name
                            // Ignore directories, macOS metadata, and zip-slip paths
                            val safeEntry = !entry.isDirectory &&
                                !name.startsWith("__MACOSX/") &&
                                !name.contains("..") &&
                                name.lowercase().endsWith(".nes")

                            if (safeEntry) {
                                foundAnyNes = true
                                val entryBytes = readSafely(zis, maxBytes = 16 * 1024 * 1024)
                                if (entryBytes == null) {
                                    invalid.add("$name (ROM zu groß, max. 16 MB)")
                                } else {
                                    when (val res = processNesBytes(name, entryBytes, displayName, existingHashes)) {
                                        is ProcessResult.Imported -> imported++
                                        is ProcessResult.Duplicate -> duplicates.add(res.title)
                                        is ProcessResult.Invalid -> invalid.add("$name (${res.reason})")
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
                val allBytes = readSafely(pushback, maxBytes = 16 * 1024 * 1024)
                if (allBytes == null) {
                    invalid.add("$displayName (ROM zu groß, max. 16 MB)")
                } else {
                    when (val res = processNesBytes(displayName, allBytes, null, existingHashes)) {
                        is ProcessResult.Imported -> imported++
                        is ProcessResult.Duplicate -> duplicates.add(res.title)
                        is ProcessResult.Invalid -> invalid.add("$displayName (${res.reason})")
                    }
                }
            }

            else -> invalid.add("$displayName (nur .nes und .zip unterstützt)")
        }

        return RomImportSummary(imported, duplicates, invalid)
    }

    private fun readUpTo(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read <= 0) break
            offset += read
        }
        return offset
    }

    private fun readSafely(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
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

    private sealed class ProcessResult {
        data object Imported : ProcessResult()
        data class Duplicate(val title: String) : ProcessResult()
        data class Invalid(val reason: String) : ProcessResult()
    }

    private suspend fun processNesBytes(
        rawName: String,
        bytes: ByteArray,
        sourceArchive: String?,
        existingHashes: MutableSet<String>
    ): ProcessResult {
        if (!InesHeaderParser.looksLikeInes(bytes)) {
            return ProcessResult.Invalid("kein gültiges iNES/NES-2.0-Header-Format")
        }
        val header = InesHeaderParser.parse(bytes)
            ?: return ProcessResult.Invalid("beschädigtes oder unvollständiges NES-ROM")

        val hash = sha256Hex(bytes)
        val cleanTitle = InesHeaderParser.cleanTitle(rawName)

        if (!existingHashes.add(hash)) {
            return ProcessResult.Duplicate(cleanTitle)
        }

        val id = "rom_${hash.take(16)}"
        val targetFile = File(romDir, "$id.nes")
        val tmpFile = File(romDir, "$id.nes.tmp")
        tmpFile.writeBytes(bytes)
        if (!tmpFile.renameTo(targetFile)) {
            targetFile.writeBytes(bytes)
            tmpFile.delete()
        }

        val entity = RomEntity(
            id = id,
            title = cleanTitle,
            fileName = rawName.substringAfterLast('/').substringAfterLast('\\'),
            localPath = targetFile.absolutePath,
            sha256 = hash,
            sizeBytes = bytes.size.toLong(),
            mapperId = header.mapperId,
            mapperName = header.mapperName,
            sourceArchive = sourceArchive,
            addedAt = System.currentTimeMillis(),
            prgBytes = header.prgBytes,
            chrBytes = header.chrBytes,
            mirroring = header.mirroring,
            hasBattery = header.hasBattery,
            isNes2 = header.isNes2
        )
        romDao.insert(entity)
        return ProcessResult.Imported
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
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
