package com.firenestv.emulator.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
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

data class BackupSummary(
    val filesProcessed: Int,
    val backupDirPath: String,
    val writable: Boolean,
    val errorMessage: String? = null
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
    val isCompatible: Boolean = true,
    val storedExternally: Boolean = false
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
    val recoveredFromBackup: Boolean,
    val restoredFromExternal: Boolean = false
)

/**
 * Manages persistent NES save states (Auto-Save + 4 manual slots).
 *
 * APK-UPDATE & REINSTALL PROTECTION:
 * Every save state is stored internally (`filesDir/saves/<romId>/`) AND automatically mirrored
 * to public local storage (`Documents/FireNES-TV/Saves/<romId>/`) whenever storage access is granted.
 * Even if the user uninstalls FireNES TV to install a freshly signed APK update, all save states
 * and thumbnails survive in `Documents/FireNES-TV/Saves` and are automatically restored on demand.
 */
class SaveStateManager(private val context: Context) {
    private val slotRange = 0..4

    private val internalRoot: File by lazy {
        File(context.filesDir, "saves").apply { mkdirs() }
    }

    val persistentExternalRoot: File by lazy {
        val docs = runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                ?: Environment.getExternalStorageDirectory()
        }.getOrNull() ?: File(context.getExternalFilesDir(null) ?: context.filesDir, "Documents")
        File(docs, "FireNES-TV/Saves")
    }

    val fallbackDownloadRoot: File by lazy {
        val dl = runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: Environment.getExternalStorageDirectory()
        }.getOrNull() ?: File(context.getExternalFilesDir(null) ?: context.filesDir, "Download")
        File(dl, "FireNES-TV/Saves")
    }

    private fun testDirectRootWritable(dir: File): String? {
        return try {
            if (!dir.exists() && !dir.mkdirs()) {
                return "Ordner konnte nicht erstellt werden (${dir.absolutePath})"
            }
            if (!dir.isDirectory) {
                return "Ziel ist kein Ordner (${dir.absolutePath})"
            }
            val probe = File(dir, "firenes_write_check.tmp")
            probe.writeText("ok")
            val ok = probe.exists() && probe.length() > 0L
            runCatching { probe.delete() }
            if (ok) null else "Schreibprobe fehlgeschlagen (${dir.absolutePath})"
        } catch (t: Throwable) {
            "${t.javaClass.simpleName}: ${t.message ?: "Zugriff verweigert"}"
        }
    }

    private fun findWritableDirectRoot(): Pair<File?, String?> {
        val docsErr = testDirectRootWritable(persistentExternalRoot)
        if (docsErr == null) return persistentExternalRoot to null
        val dlErr = testDirectRootWritable(fallbackDownloadRoot)
        if (dlErr == null) return fallbackDownloadRoot to null
        return null to "$docsErr | $dlErr"
    }

    fun isExternalBackupWritable(): Boolean {
        return findWritableDirectRoot().first != null
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeFileViaMediaStore(
        collection: Uri,
        relativePath: String,
        displayName: String,
        mimeType: String,
        source: File
    ): Result<Unit> = runCatching {
        val resolver = context.contentResolver
        val normalizedPath = if (relativePath.endsWith("/")) relativePath else "$relativePath/"
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(normalizedPath, displayName)

        val existingUri: Uri? = resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                Uri.withAppendedPath(collection, id.toString())
            } else {
                null
            }
        }

        if (existingUri != null) {
            val updated = runCatching {
                resolver.openOutputStream(existingUri, "wt")?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out) }
                } != null
            }.getOrDefault(false)
            if (updated) return@runCatching
            runCatching { resolver.delete(existingUri, null, null) }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, normalizedPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val insertedUri = resolver.insert(collection, values)
            ?: error("MediaStore insert fehlgeschlagen für $displayName")
        try {
            val out = resolver.openOutputStream(insertedUri, "w")
                ?: error("OutputStream null für $displayName")
            out.use { stream ->
                source.inputStream().use { input -> input.copyTo(stream) }
            }
            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(insertedUri, doneValues, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(insertedUri, null, null) }
            throw t
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mirrorSlotViaMediaStore(
        srcDir: File,
        romId: String,
        slot: Int
    ): Pair<Boolean, String?> {
        val state = stateFile(srcDir, slot)
        if (!state.exists() || state.length() <= 0L) return false to null

        val filesToMirror = buildList {
            add(Triple(state, "slot_$slot.state", "application/octet-stream"))
            val meta = metaFile(srcDir, slot)
            if (meta.exists() && meta.length() > 0L) {
                add(Triple(meta, "slot_$slot.meta", "text/plain"))
            }
            val thumb = thumbFile(srcDir, slot)
            if (thumb.exists() && thumb.length() > 0L) {
                add(Triple(thumb, "slot_$slot.png", "image/png"))
            }
        }

        val targets = listOf(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "Documents/FireNES-TV/Saves/$romId/",
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "Download/FireNES-TV/Saves/$romId/"
        )

        var lastError: String? = null
        for ((collection, relPath) in targets) {
            var allOk = true
            for ((file, name, mime) in filesToMirror) {
                val res = writeFileViaMediaStore(collection, relPath, name, mime, file)
                if (res.isFailure) {
                    val err = res.exceptionOrNull()
                    lastError = "${err?.javaClass?.simpleName}: ${err?.message ?: "Fehler"}"
                    allOk = false
                    break
                }
            }
            if (allOk) {
                val baseLabel = if (relPath.startsWith("Documents/")) "Documents/FireNES-TV/Saves" else "Download/FireNES-TV/Saves"
                return true to baseLabel
            }
        }
        return false to lastError
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun restoreAllViaMediaStore(): Int {
        var restoredSlots = 0
        val restoredStateKeys = mutableSetOf<String>()
        val resolver = context.contentResolver
        val collections = listOf(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        )
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH
        )

        for (collection in collections) {
            runCatching {
                resolver.query(collection, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val pathIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    if (idIdx < 0 || nameIdx < 0 || pathIdx < 0) return@use

                    while (cursor.moveToNext()) {
                        val relPath = cursor.getString(pathIdx) ?: continue
                        val marker = "FireNES-TV/Saves/"
                        val markerIdx = relPath.indexOf(marker, ignoreCase = true)
                        if (markerIdx < 0) continue

                        val displayName = cursor.getString(nameIdx) ?: continue
                        if (!displayName.startsWith("slot_")) continue

                        val romId = relPath.substring(markerIdx + marker.length)
                            .trim('/')
                            .substringBefore('/')
                        if (romId.isBlank()) continue

                        val uri = Uri.withAppendedPath(collection, cursor.getLong(idIdx).toString())
                        val dstDir = internalDirForRom(romId)
                        val dstFile = File(dstDir, displayName)
                        val copied = runCatching {
                            resolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(dstFile).use { out -> input.copyTo(out) }
                            } != null
                        }.getOrDefault(false)

                        if (copied && displayName.endsWith(".state") && dstFile.length() > 0L) {
                            if (restoredStateKeys.add("$romId/$displayName")) {
                                restoredSlots++
                            }
                        }
                    }
                }
            }
        }
        return restoredSlots
    }

    private fun internalDirForRom(romId: String): File =
        File(internalRoot, romId).apply { mkdirs() }

    private fun externalDirForRom(romId: String): File =
        File(persistentExternalRoot, romId)

    private fun stateFile(dir: File, slot: Int): File = File(dir, "slot_$slot.state")
    private fun backupFile(dir: File, slot: Int): File = File(dir, "slot_$slot.state.bak")
    private fun metaFile(dir: File, slot: Int): File = File(dir, "slot_$slot.meta")
    private fun thumbFile(dir: File, slot: Int): File = File(dir, "slot_$slot.png")

    private fun copySlotFiles(srcDir: File, dstDir: File, slot: Int): Boolean {
        return runCatching {
            val srcState = stateFile(srcDir, slot)
            if (!srcState.exists() || srcState.length() <= 0L) return@runCatching false
            dstDir.mkdirs()
            val tmp = File(dstDir, "slot_$slot.state.tmp")
            srcState.copyTo(tmp, overwrite = true)
            val dstState = stateFile(dstDir, slot)
            if (!tmp.renameTo(dstState)) {
                tmp.copyTo(dstState, overwrite = true)
                tmp.delete()
            }
            val srcMeta = metaFile(srcDir, slot)
            if (srcMeta.exists()) {
                runCatching { srcMeta.copyTo(metaFile(dstDir, slot), overwrite = true) }
            }
            val srcThumb = thumbFile(srcDir, slot)
            if (srcThumb.exists() && srcThumb.length() > 0L) {
                runCatching { srcThumb.copyTo(thumbFile(dstDir, slot), overwrite = true) }
            }
            true
        }.getOrDefault(false)
    }

    fun listSlots(romId: String, expectedRomSha256: String? = null): List<SaveSlotInfo> {
        return runCatching {
            val intDir = internalDirForRom(romId)
            val extDir = externalDirForRom(romId)

            slotRange.map { slot ->
                val intState = stateFile(intDir, slot)
                val intBak = backupFile(intDir, slot)
                val extState = stateFile(extDir, slot)

                val hasInt = intState.exists() && intState.length() > 0L
                val hasBak = intBak.exists() && intBak.length() > 0L
                val hasExt = runCatching { extState.exists() && extState.length() > 0L }.getOrDefault(false)

                // Automatically restore slot from persistent external storage if internal copy is missing
                if (!hasInt && !hasBak && hasExt) {
                    copySlotFiles(extDir, intDir, slot)
                }

                val finalInt = stateFile(intDir, slot)
                val activeFile = when {
                    finalInt.exists() && finalInt.length() > 0L -> finalInt
                    hasBak -> intBak
                    hasExt -> extState
                    else -> null
                }

                if (activeFile != null) {
                    val metaRaw = runCatching {
                        val mInt = metaFile(intDir, slot)
                        val mExt = metaFile(extDir, slot)
                        when {
                            mInt.exists() -> mInt.readText()
                            mExt.exists() -> mExt.readText()
                            else -> null
                        }
                    }.getOrNull()
                    val meta = SaveSlotMetaCodec.decode(metaRaw)
                    val thumb = thumbFile(intDir, slot).takeIf { it.exists() && it.length() > 0L }
                        ?: thumbFile(extDir, slot).takeIf { it.exists() && it.length() > 0L }

                    SaveSlotInfo(
                        slot = slot,
                        exists = true,
                        savedAtMillis = meta?.savedAtMillis ?: activeFile.lastModified(),
                        sizeBytes = activeFile.length(),
                        hasBackup = hasBak,
                        thumbnailPath = thumb?.absolutePath,
                        isCompatible = SaveSlotMetaCodec.isCompatible(meta, expectedRomSha256),
                        storedExternally = hasExt
                    )
                } else {
                    SaveSlotInfo(
                        slot = slot,
                        exists = false,
                        savedAtMillis = 0L,
                        sizeBytes = 0L,
                        hasBackup = false,
                        storedExternally = false
                    )
                }
            }
        }.getOrElse {
            slotRange.map { slot ->
                SaveSlotInfo(
                    slot = slot,
                    exists = false,
                    savedAtMillis = 0L,
                    sizeBytes = 0L,
                    hasBackup = false,
                    storedExternally = false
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
            val intDir = internalDirForRom(romId)
            val target = stateFile(intDir, slot)
            val backup = backupFile(intDir, slot)
            val tmp = File(intDir, "slot_$slot.state.tmp")

            // Write new data atomically to temp file first
            tmp.writeBytes(bytes)

            // Preserve previous valid save state as .bak before overwriting
            if (target.exists() && target.length() > 0L) {
                runCatching { target.copyTo(backup, overwrite = true) }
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
            metaFile(intDir, slot).writeText(SaveSlotMetaCodec.encode(meta))

            var thumbPath: String? = null
            if (thumbnail != null && !thumbnail.isRecycled) {
                runCatching {
                    val tf = thumbFile(intDir, slot)
                    val tmpThumb = File(intDir, "slot_$slot.png.tmp")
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
                val existingThumb = thumbFile(intDir, slot)
                if (existingThumb.exists() && existingThumb.length() > 0L) {
                    thumbPath = existingThumb.absolutePath
                }
            }

            // Mirror automatically to persistent external folder so APK updates/reinstalls keep saves!
            val mirrored = runCatching {
                val directRoot = findWritableDirectRoot().first
                if (directRoot != null) {
                    copySlotFiles(intDir, File(directRoot, romId), slot)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    mirrorSlotViaMediaStore(intDir, romId, slot).first
                } else {
                    false
                }
            }.getOrDefault(false)

            SaveSlotInfo(
                slot = slot,
                exists = true,
                savedAtMillis = now,
                sizeBytes = target.length(),
                hasBackup = backup.exists() && backup.length() > 0L,
                thumbnailPath = thumbPath,
                isCompatible = true,
                storedExternally = mirrored
            )
        }
    }

    suspend fun readSlot(
        romId: String,
        slot: Int,
        expectedRomSha256: String? = null
    ): Result<LoadedSaveState> = withContext(Dispatchers.IO) {
        runCatching {
            val intDir = internalDirForRom(romId)
            val extDir = externalDirForRom(romId)

            val metaRaw = runCatching {
                when {
                    metaFile(intDir, slot).exists() -> metaFile(intDir, slot).readText()
                    metaFile(extDir, slot).exists() -> metaFile(extDir, slot).readText()
                    else -> null
                }
            }.getOrNull()
            val meta = SaveSlotMetaCodec.decode(metaRaw)
            if (!SaveSlotMetaCodec.isCompatible(meta, expectedRomSha256)) {
                error("Spielstand gehört zu einer anderen ROM-Version")
            }

            // 1. Primary internal copy
            val primary = stateFile(intDir, slot)
            if (primary.exists() && primary.length() > 0L) {
                val bytes = runCatching { primary.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    return@runCatching LoadedSaveState(bytes = bytes, recoveredFromBackup = false)
                }
            }

            // 2. Persistent external copy (survives APK reinstall!)
            val external = stateFile(extDir, slot)
            if (runCatching { external.exists() && external.length() > 0L }.getOrDefault(false)) {
                val bytes = runCatching { external.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    copySlotFiles(extDir, intDir, slot)
                    return@runCatching LoadedSaveState(
                        bytes = bytes,
                        recoveredFromBackup = false,
                        restoredFromExternal = true
                    )
                }
            }

            // 3. Internal .bak recovery copy
            val backup = backupFile(intDir, slot)
            if (backup.exists() && backup.length() > 0L) {
                val bytes = backup.readBytes()
                if (bytes.isNotEmpty()) {
                    return@runCatching LoadedSaveState(bytes = bytes, recoveredFromBackup = true)
                }
            }

            error("Spielstand ist leer")
        }
    }

    /**
     * Copies all internal save states to Documents/FireNES-TV/Saves (or Download/FireNES-TV/Saves / MediaStore fallback).
     */
    suspend fun backupAllToExternal(): BackupSummary = withContext(Dispatchers.IO) {
        val romDirs = runCatching {
            internalRoot.listFiles()?.filter { it.isDirectory }.orEmpty()
        }.getOrDefault(emptyList<File>())

        val hasAnyInternalSlot = romDirs.any { romDir ->
            slotRange.any { slot ->
                val f = stateFile(romDir, slot)
                f.exists() && f.length() > 0L
            }
        }

        // 1. Direct filesystem write (works on Fire OS 6/7 with WRITE_EXTERNAL_STORAGE and Fire OS 8 with All Files Access)
        val (directRoot, directError) = findWritableDirectRoot()
        if (directRoot != null) {
            var count = 0
            runCatching {
                romDirs.forEach { romDir ->
                    val extDir = File(directRoot, romDir.name)
                    for (slot in slotRange) {
                        if (copySlotFiles(romDir, extDir, slot)) count++
                    }
                }
            }
            return@withContext BackupSummary(
                filesProcessed = count,
                backupDirPath = directRoot.absolutePath,
                writable = true,
                errorMessage = if (!hasAnyInternalSlot) {
                    "✓ Speicherzugriff funktioniert (${directRoot.name}), aber es gibt noch keine gespeicherten Spielstände."
                } else null
            )
        }

        // 2. Android 10+ (API 29+) MediaStore fallback (works on Fire OS 8 even WITHOUT MANAGE_EXTERNAL_STORAGE!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!hasAnyInternalSlot) {
                val probeFile = File(context.cacheDir, "firenes_ms_probe.tmp")
                var probeErr: String? = null
                val probeOk = runCatching {
                    probeFile.writeText("ok")
                    val res = writeFileViaMediaStore(
                        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        "Documents/FireNES-TV/Saves/",
                        "firenes_backup_check.txt",
                        "text/plain",
                        probeFile
                    )
                    runCatching { probeFile.delete() }
                    if (res.isFailure) {
                        val err = res.exceptionOrNull()
                        probeErr = "${err?.javaClass?.simpleName}: ${err?.message ?: "Fehler"}"
                    }
                    res.isSuccess
                }.getOrElse { err ->
                    probeErr = "${err.javaClass.simpleName}: ${err.message ?: "Fehler"}"
                    false
                }
                return@withContext if (probeOk) {
                    BackupSummary(
                        filesProcessed = 0,
                        backupDirPath = "Documents/FireNES-TV/Saves",
                        writable = true,
                        errorMessage = "✓ Schreibzugriff funktioniert (Documents/FireNES-TV/Saves), aber es gibt noch keine Spielstände."
                    )
                } else {
                    BackupSummary(
                        filesProcessed = 0,
                        backupDirPath = persistentExternalRoot.absolutePath,
                        writable = false,
                        errorMessage = "Kein Schreibzugriff (${probeErr ?: directError ?: "Unbekannt"}). Tippe auf „Speicherzugriff prüfen“."
                    )
                }
            }

            var count = 0
            var usedPath = "Documents/FireNES-TV/Saves"
            var lastMsError: String? = null
            var anyFailed = false

            romDirs.forEach { romDir ->
                for (slot in slotRange) {
                    val state = stateFile(romDir, slot)
                    if (!state.exists() || state.length() <= 0L) continue
                    val (ok, info) = mirrorSlotViaMediaStore(romDir, romDir.name, slot)
                    if (ok) {
                        count++
                        if (info != null) usedPath = info
                    } else {
                        anyFailed = true
                        if (info != null) lastMsError = info
                    }
                }
            }

            if (count > 0 || !anyFailed) {
                return@withContext BackupSummary(
                    filesProcessed = count,
                    backupDirPath = usedPath,
                    writable = true
                )
            }

            return@withContext BackupSummary(
                filesProcessed = count,
                backupDirPath = persistentExternalRoot.absolutePath,
                writable = false,
                errorMessage = "Kein Schreibzugriff (${lastMsError ?: directError ?: "Unbekannt"}). Tippe auf „Speicherzugriff prüfen“."
            )
        }

        BackupSummary(
            filesProcessed = 0,
            backupDirPath = persistentExternalRoot.absolutePath,
            writable = false,
            errorMessage = "Kein Schreibzugriff (${directError ?: "Berechtigung fehlt"}). Tippe auf „Speicherzugriff prüfen“."
        )
    }

    /**
     * Restores all save states from Documents/FireNES-TV/Saves, Download/FireNES-TV/Saves, or MediaStore (API 29+).
     */
    suspend fun restoreAllFromExternal(): BackupSummary = withContext(Dispatchers.IO) {
        var count = 0
        var usedPath = persistentExternalRoot.absolutePath
        val candidates = listOf(persistentExternalRoot, fallbackDownloadRoot)
        var anyReadable = false

        for (root in candidates) {
            if (runCatching { root.exists() && root.canRead() }.getOrDefault(false)) {
                anyReadable = true
                var rootCount = 0
                runCatching {
                    root.listFiles()?.filter { it.isDirectory }?.forEach { romDir ->
                        val intDir = internalDirForRom(romDir.name)
                        for (slot in slotRange) {
                            if (copySlotFiles(romDir, intDir, slot)) rootCount++
                        }
                    }
                }
                if (rootCount > 0) {
                    count += rootCount
                    usedPath = root.absolutePath
                }
            }
        }

        if (count == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val msCount = restoreAllViaMediaStore()
            if (msCount > 0) {
                return@withContext BackupSummary(
                    filesProcessed = msCount,
                    backupDirPath = "Documents/FireNES-TV/Saves",
                    writable = true
                )
            }
        }

        if (!anyReadable && count == 0 && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext BackupSummary(
                filesProcessed = 0,
                backupDirPath = persistentExternalRoot.absolutePath,
                writable = false,
                errorMessage = "Kein Backup-Ordner lesbar. Tippe auf „Speicherzugriff prüfen“."
            )
        }

        BackupSummary(
            filesProcessed = count,
            backupDirPath = usedPath,
            writable = true
        )
    }

    fun loadThumbnailBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val f = File(path)
            if (f.exists() && f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath) else null
        }.getOrNull()
    }

    fun deleteSlot(romId: String, slot: Int): Boolean {
        val intDir = internalDirForRom(romId)
        val extDir = externalDirForRom(romId)
        val okState = runCatching { stateFile(intDir, slot).delete() }.getOrDefault(false)
        runCatching { backupFile(intDir, slot).delete() }
        runCatching { metaFile(intDir, slot).delete() }
        runCatching { thumbFile(intDir, slot).delete() }
        runCatching { stateFile(extDir, slot).delete() }
        runCatching { metaFile(extDir, slot).delete() }
        runCatching { thumbFile(extDir, slot).delete() }
        return okState
    }

    fun deleteAllForRom(romId: String, keepExternalBackup: Boolean = true) {
        runCatching { internalDirForRom(romId).deleteRecursively() }
        if (!keepExternalBackup) {
            runCatching { externalDirForRom(romId).deleteRecursively() }
        }
    }
}
