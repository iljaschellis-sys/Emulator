package com.firenestv.emulator.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.firenestv.emulator.BuildConfig
import com.firenestv.emulator.data.AppDatabase
import com.firenestv.emulator.data.RomEntity
import com.firenestv.emulator.data.SaveStateManager
import com.firenestv.emulator.data.SettingsRepository
import com.firenestv.emulator.data.TvEmulatorSettings
import com.firenestv.emulator.data.TvScalingMode
import com.firenestv.emulator.data.TvVideoFilter
import com.firenestv.emulator.emulator.NesEmulatorScreen
import com.firenestv.emulator.input.EmulatorInputBridge
import com.firenestv.emulator.input.GamepadMapper
import com.firenestv.emulator.rom.RomImportSummary
import com.firenestv.emulator.rom.RomImporter
import com.firenestv.emulator.update.AppUpdater
import com.firenestv.emulator.update.ReleaseInfo
import kotlinx.coroutines.launch
import java.io.File

enum class TvMenuSection(val title: String) {
    LIBRARY("Spielebibliothek"),
    IMPORT("ZIP-ROM importieren"),
    RECENT("Letzte Spiele"),
    FAVORITES("Favoriten"),
    SETTINGS("Einstellungen"),
    ABOUT("Über die App")
}

private enum class RemapTarget(val label: String) {
    A("Taste A"),
    B("Taste B"),
    START("Start"),
    SELECT("Select")
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MainTvApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }
    val romDao = remember { db.romDao() }
    val importer = remember { RomImporter(context, romDao) }
    val saveManager = remember { SaveStateManager(context) }
    val settingsRepo = remember { SettingsRepository(context) }

    val allRoms by romDao.observeAllByName().collectAsState(initial = emptyList())
    val recentRoms by romDao.observeRecent().collectAsState(initial = emptyList())
    val favoriteRoms by romDao.observeFavorites().collectAsState(initial = emptyList())
    val settings by settingsRepo.settingsFlow.collectAsState(initial = TvEmulatorSettings())

    var activeSection by remember { mutableStateOf(TvMenuSection.LIBRARY) }
    var activeRom by remember { mutableStateOf<RomEntity?>(null) }
    var activeAutoLoadSlot by remember { mutableStateOf<Int?>(null) }
    var savesRefreshTick by remember { mutableStateOf(0) }
    var importSummary by remember { mutableStateOf<RomImportSummary?>(null) }
    var importStatusText by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }
    var capturingTarget by remember { mutableStateOf<RemapTarget?>(null) }

    // In-App GitHub Release Updater state
    var updateInfo by remember { mutableStateOf<ReleaseInfo?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0) }

    // Built-in Fire TV File Browser state (crash-free replacement for missing DocumentsUI on Fire OS)
    var currentBrowserDir by remember {
        mutableStateOf<File>(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: Environment.getExternalStorageDirectory()
                ?: importer.appExternalImportDir
        )
    }
    var browserRefreshTick by remember { mutableStateOf(0) }

    fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    var storageGranted by remember { mutableStateOf(hasStorageAccess()) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageGranted = hasStorageAccess()
                browserRefreshTick++
                savesRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Interactive key remapping capture for Fire TV Remote & Bluetooth/USB Gamepads
    DisposableEffect(capturingTarget) {
        if (capturingTarget == null) {
            EmulatorInputBridge.onCaptureKey = null
        } else {
            EmulatorInputBridge.onCaptureKey = { keyCode ->
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    capturingTarget = null
                    true
                } else {
                    val target = capturingTarget
                    capturingTarget = null
                    if (target != null) {
                        scope.launch {
                            settingsRepo.update { cur ->
                                when (target) {
                                    RemapTarget.A -> cur.copy(keyA = keyCode)
                                    RemapTarget.B -> cur.copy(keyB = keyCode)
                                    RemapTarget.START -> cur.copy(keyStart = keyCode)
                                    RemapTarget.SELECT -> cur.copy(keySelect = keyCode)
                                }
                            }
                        }
                    }
                    true
                }
            }
        }
        onDispose {
            EmulatorInputBridge.onCaptureKey = null
        }
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        storageGranted = granted
        browserRefreshTick++
        importStatusText = if (granted) {
            "Speicherzugriff aktiviert."
        } else {
            "Speicherzugriff abgelehnt. Bitte Berechtigung erlauben, damit Downloads angezeigt werden."
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            isImporting = true
            importStatusText = "Importiere ${uris.size} Datei(en)…"
            var imported = 0
            val dupes = mutableListOf<String>()
            val invalid = mutableListOf<String>()
            var lastError: String? = null
            for (uri in uris) {
                val res = importer.importUri(uri)
                imported += res.importedCount
                dupes.addAll(res.duplicateNames)
                invalid.addAll(res.invalidNames)
                if (res.errorMessage != null) lastError = res.errorMessage
            }
            importSummary = RomImportSummary(imported, dupes, invalid, lastError)
            importStatusText = null
            isImporting = false
        }
    }

    val getContentFallbackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isImporting = true
            importStatusText = "Importiere Datei…"
            importSummary = importer.importUri(uri)
            importStatusText = null
            isImporting = false
        }
    }

    fun launchSafeSystemPicker() {
        importStatusText = null
        val safStarted = runCatching {
            openDocumentLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }.isSuccess

        if (safStarted) return

        val fallbackStarted = runCatching {
            getContentFallbackLauncher.launch("*/*")
        }.isSuccess

        if (!fallbackStarted) {
            importStatusText =
                "Auf diesem Fire TV ist kein System-Dateiauswahldialog vorhanden. Bitte nutze einfach den integrierten Datei-Browser darunter (z. B. Downloads)."
        }
    }

    fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val opened = runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
                context.startActivity(intent)
            }.isSuccess
            if (!opened) {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }.onFailure {
                    importStatusText =
                        "Bitte erlaube den Speicherzugriff unter Fire-TV-Einstellungen → Apps → FireNES TV → Berechtigungen."
                }
            }
        } else {
            runCatching {
                storagePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            }.onFailure {
                importStatusText =
                    "Bitte erlaube den Speicherzugriff unter Fire-TV-Einstellungen → Apps → FireNES TV → Berechtigungen."
            }
        }
    }

    if (activeRom != null) {
        NesEmulatorScreen(
            rom = activeRom!!,
            settings = settings,
            autoLoadSlot = activeAutoLoadSlot,
            onUpdateSettings = { transform -> scope.launch { settingsRepo.update(transform) } },
            onExit = {
                activeRom = null
                activeAutoLoadSlot = null
                savesRefreshTick++
            }
        )
        return
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D11))
    ) {
        // Left Fire TV Navigation Rail (Exact 6-item Menu)
        Column(
            modifier = Modifier
                .width(280.dp)
                .fillMaxHeight()
                .background(Color(0xFF11151C))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "FireNES TV",
                color = Color.White,
                fontSize = 24.sp,
                modifier = Modifier.padding(bottom = 16.dp)
            )
            TvMenuSection.entries.forEach { section ->
                Button(
                    onClick = {
                        capturingTarget = null
                        activeSection = section
                        savesRefreshTick++
                        if (section == TvMenuSection.IMPORT) {
                            storageGranted = hasStorageAccess()
                            browserRefreshTick++
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = section.title, fontSize = 16.sp)
                }
            }
        }

        // Main 10-Foot TV Content Stage
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(32.dp)
        ) {
            when (activeSection) {
                TvMenuSection.LIBRARY, TvMenuSection.RECENT, TvMenuSection.FAVORITES -> {
                    val items = when (activeSection) {
                        TvMenuSection.LIBRARY -> allRoms
                        TvMenuSection.RECENT -> recentRoms
                        else -> favoriteRoms
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        Text(text = activeSection.title, color = Color.White, fontSize = 28.sp)
                        if (items.isEmpty()) {
                            Text(
                                text = "Keine Spiele vorhanden. Importiere eigene .nes- oder .zip-Dateien im Menü „ZIP-ROM importieren“.",
                                color = Color(0xFF94A3B8),
                                fontSize = 16.sp
                            )
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp)
                            ) {
                                items(items, key = { it.id }) { rom ->
                                    val latestSave = remember(rom.id, savesRefreshTick) {
                                        saveManager.getLatestSlot(rom.id)
                                    }

                                    Column(
                                        modifier = Modifier
                                            .background(Color(0xFF141923), RoundedCornerShape(16.dp))
                                            .padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(text = rom.title, color = Color.White, fontSize = 18.sp)
                                        Text(
                                            text = if (latestSave != null) {
                                                "${rom.mapperName} · Stand: ${latestSave.label} (${latestSave.formattedTime})"
                                            } else {
                                                "${rom.mapperName} · ${rom.sizeBytes / 1024} KB"
                                            },
                                            color = if (latestSave != null) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                                            fontSize = 12.sp
                                        )
                                        if (latestSave != null) {
                                            Button(
                                                onClick = {
                                                    scope.launch {
                                                        romDao.markPlayed(rom.id, System.currentTimeMillis())
                                                        activeAutoLoadSlot = latestSave.slot
                                                        activeRom = rom
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            ) { Text("Fortsetzen (${latestSave.label})") }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = {
                                                scope.launch {
                                                    romDao.markPlayed(rom.id, System.currentTimeMillis())
                                                    activeAutoLoadSlot = null
                                                    activeRom = rom
                                                }
                                            }) { Text("Neu starten") }

                                            Button(onClick = {
                                                scope.launch {
                                                    romDao.setFavorite(rom.id, !rom.isFavorite)
                                                }
                                            }) { Text(if (rom.isFavorite) "★" else "☆") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                TvMenuSection.IMPORT -> {
                    val quickDirs = remember { importer.getQuickStartDirectories() }
                    val browserEntries = remember(currentBrowserDir, browserRefreshTick, storageGranted) {
                        importer.listDirectory(currentBrowserDir)
                    }

                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(text = "ZIP-ROM importieren", color = Color.White, fontSize = 26.sp)

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = {
                                storageGranted = hasStorageAccess()
                                browserRefreshTick++
                            }) {
                                Text("Liste aktualisieren")
                            }

                            if (!storageGranted) {
                                Button(onClick = { requestStorageAccess() }) {
                                    Text("Speicherzugriff erlauben")
                                }
                            }

                            Button(onClick = { launchSafeSystemPicker() }) {
                                Text("System-Dateiauswahl (optional)")
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            quickDirs.take(3).forEach { (label, dir) ->
                                Button(onClick = {
                                    currentBrowserDir = dir
                                    browserRefreshTick++
                                }) {
                                    Text(label, fontSize = 13.sp)
                                }
                            }
                        }

                        importStatusText?.let { msg ->
                            Text(text = msg, color = Color(0xFFFBBF24), fontSize = 14.sp)
                        }

                        importSummary?.let { s ->
                            val summaryColor = if (s.importedCount > 0) Color(0xFF4ADE80) else Color(0xFFF87171)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF141923), RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Importiert: ${s.importedCount} · Duplikate: ${s.duplicateNames.size} · Ungültig: ${s.invalidNames.size}",
                                    color = summaryColor,
                                    fontSize = 15.sp
                                )
                                s.errorMessage?.let { err ->
                                    Text(text = "Fehler: $err", color = Color(0xFFFCA5A5), fontSize = 13.sp)
                                }
                                if (s.invalidNames.isNotEmpty()) {
                                    Text(
                                        text = s.invalidNames.joinToString(", "),
                                        color = Color(0xFF94A3B8),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Ordner: ${currentBrowserDir.absolutePath}",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .background(Color(0xFF141923), RoundedCornerShape(16.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            currentBrowserDir.parentFile?.let { parent ->
                                item(key = "__parent__") {
                                    Button(
                                        onClick = {
                                            currentBrowserDir = parent
                                            browserRefreshTick++
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("⬆ .. (Übergeordneter Ordner)", fontSize = 14.sp)
                                    }
                                }
                            }

                            if (browserEntries.isEmpty()) {
                                item(key = "__empty__") {
                                    Text(
                                        text = if (!storageGranted) {
                                            "Kein Zugriff auf diesen Ordner. Klicke oben auf „Speicherzugriff erlauben“, um ZIP-Dateien aus dem Downloads-Ordner anzuzeigen."
                                        } else {
                                            "Keine Ordner oder .zip/.nes-Dateien in diesem Verzeichnis gefunden."
                                        },
                                        color = Color(0xFF94A3B8),
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            } else {
                                items(browserEntries, key = { it.file.absolutePath }) { entry ->
                                    Button(
                                        onClick = {
                                            if (entry.isDirectory) {
                                                currentBrowserDir = entry.file
                                                browserRefreshTick++
                                            } else if (!isImporting) {
                                                scope.launch {
                                                    isImporting = true
                                                    importStatusText = "Importiere ${entry.label}…"
                                                    importSummary = importer.importFile(entry.file)
                                                    importStatusText = null
                                                    isImporting = false
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val prefix = if (entry.isDirectory) "📁 " else "🎮 "
                                        val sizeInfo = if (entry.isDirectory) {
                                            ""
                                        } else {
                                            " (${(entry.sizeBytes / 1024).coerceAtLeast(1)} KB)"
                                        }
                                        Text(text = "$prefix${entry.label}$sizeInfo", fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                TvMenuSection.SETTINGS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Text(text = "Einstellungen", color = Color.White, fontSize = 28.sp)

                        Text(text = "Bildformat: ${settings.scalingMode.label}", color = Color(0xFFCBD5E1))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvScalingMode.entries.forEach { mode ->
                                Button(onClick = {
                                    scope.launch { settingsRepo.update { it.copy(scalingMode = mode) } }
                                }) { Text(mode.label) }
                            }
                        }

                        Text(text = "Bildschirmfilter: ${settings.videoFilter.label}", color = Color(0xFFCBD5E1))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvVideoFilter.entries.forEach { filter ->
                                Button(onClick = {
                                    scope.launch { settingsRepo.update { it.copy(videoFilter = filter) } }
                                }) { Text(filter.label) }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = {
                                scope.launch { settingsRepo.update { it.copy(audioEnabled = !it.audioEnabled) } }
                            }) { Text(if (settings.audioEnabled) "Audio: Aktiv" else "Audio: Stumm") }

                            Button(onClick = {
                                scope.launch { settingsRepo.update { it.copy(autoSaveOnExit = !it.autoSaveOnExit) } }
                            }) { Text(if (settings.autoSaveOnExit) "Auto-Save: Aktiv" else "Auto-Save: Aus") }
                        }

                        // Interactive Fire TV Remote & Bluetooth/USB Gamepad Remapping
                        Text(
                            text = "Tastenbelegung (Fernbedienung & Controller)",
                            color = Color.White,
                            fontSize = 20.sp,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = "Standard-Fernbedienung: D-Pad=Steuern · OK=A · Zurückspulen=B · Play/Pause=Start · Vorspulen=Select · Menü/Zurück=Pause & Speichern",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Standard-Gamepad: D-Pad/Stick=Steuern · A/B/X/Y · L1=Quick-Save · R1=Quick-Load · L2/R2=Pause & Speichern",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )

                        capturingTarget?.let { target ->
                            Text(
                                text = "Drücke jetzt die gewünschte Taste auf Fernbedienung oder Controller für „${target.label}“ (Zurück = Abbrechen)…",
                                color = Color(0xFFFBBF24),
                                fontSize = 15.sp
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { capturingTarget = RemapTarget.A }) {
                                Text("A: ${GamepadMapper.keyCodeLabel(settings.keyA)}")
                            }
                            Button(onClick = { capturingTarget = RemapTarget.B }) {
                                Text("B: ${GamepadMapper.keyCodeLabel(settings.keyB)}")
                            }
                            Button(onClick = { capturingTarget = RemapTarget.START }) {
                                Text("Start: ${GamepadMapper.keyCodeLabel(settings.keyStart)}")
                            }
                            Button(onClick = { capturingTarget = RemapTarget.SELECT }) {
                                Text("Select: ${GamepadMapper.keyCodeLabel(settings.keySelect)}")
                            }
                        }

                        Button(onClick = {
                            capturingTarget = null
                            scope.launch {
                                settingsRepo.update {
                                    it.copy(
                                        keyA = KeyEvent.KEYCODE_BUTTON_A,
                                        keyB = KeyEvent.KEYCODE_BUTTON_B,
                                        keyStart = KeyEvent.KEYCODE_BUTTON_START,
                                        keySelect = KeyEvent.KEYCODE_BUTTON_SELECT
                                    )
                                }
                            }
                        }) {
                            Text("Standard-Tastenbelegung wiederherstellen")
                        }
                    }
                }

                TvMenuSection.ABOUT -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(text = "Über FireNES TV", color = Color.White, fontSize = 28.sp)
                        Text(
                            text = "Installierte Version: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            color = Color(0xFF94A3B8),
                            fontSize = 15.sp
                        )

                        // In-App Update Card (GitHub Releases)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF141923), RoundedCornerShape(16.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(text = "App-Aktualisierung (über APK)", color = Color.White, fontSize = 19.sp)
                            Text(
                                text = "Prüft GitHub Releases (iljaschellis-sys/Emulator) auf eine neuere FireNES-TV-APK und startet die Installation direkt auf dem Fire TV.",
                                color = Color(0xFF94A3B8),
                                fontSize = 14.sp
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = {
                                    if (isCheckingUpdate || isDownloadingUpdate) return@Button
                                    isCheckingUpdate = true
                                    updateStatus = "Suche nach neuer Version auf GitHub…"
                                    scope.launch {
                                        val res = AppUpdater.checkForUpdate()
                                        isCheckingUpdate = false
                                        res.onSuccess { info ->
                                            updateInfo = info
                                            updateStatus = if (info.isNewer) {
                                                "Neue Version verfügbar: ${info.tagName}"
                                            } else {
                                                "Du nutzt bereits die aktuelle Version (${info.tagName})."
                                            }
                                        }.onFailure { err ->
                                            updateStatus = "Update-Prüfung fehlgeschlagen: ${err.localizedMessage ?: "Keine Verbindung"}"
                                        }
                                    }
                                }) {
                                    Text(if (isCheckingUpdate) "Prüfe…" else "Nach Update suchen")
                                }

                                val info = updateInfo
                                if (info != null && info.isNewer && !isDownloadingUpdate) {
                                    Button(onClick = {
                                        if (!AppUpdater.canRequestPackageInstalls(context)) {
                                            updateStatus = "Bitte erlaube „Unbekannte Apps installieren“ für FireNES TV und klicke danach erneut."
                                            AppUpdater.openInstallPermissionSettings(context)
                                            return@Button
                                        }
                                        isDownloadingUpdate = true
                                        downloadProgress = 0
                                        updateStatus = "Lade ${info.tagName} herunter…"
                                        scope.launch {
                                            val dl = AppUpdater.downloadApk(context, info.downloadUrl) { pct ->
                                                downloadProgress = pct
                                            }
                                            isDownloadingUpdate = false
                                            dl.onSuccess { apk ->
                                                updateStatus = "Starte Installation von ${info.tagName}…"
                                                AppUpdater.launchInstaller(context, apk).onFailure { err ->
                                                    updateStatus = "Installer konnte nicht geöffnet werden: ${err.localizedMessage ?: "Fehler"}"
                                                }
                                            }.onFailure { err ->
                                                updateStatus = "Download fehlgeschlagen: ${err.localizedMessage ?: "Fehler"}"
                                            }
                                        }
                                    }) {
                                        Text("Update ${info.tagName} installieren")
                                    }
                                }
                            }

                            if (isDownloadingUpdate) {
                                Text(
                                    text = "Download-Fortschritt: $downloadProgress %",
                                    color = Color(0xFF60A5FA),
                                    fontSize = 14.sp
                                )
                            }

                            updateStatus?.let { msg ->
                                Text(text = msg, color = Color(0xFF4ADE80), fontSize = 14.sp)
                            }
                        }

                        Text(
                            text = "Nativer NES-Emulator für Amazon Fire TV und Android TV, entwickelt in Kotlin & Jetpack Compose for TV mit dem Open-Source-Kern LibretroDroid / FCEUmm.",
                            color = Color(0xFFCBD5E1),
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Rechtlicher Hinweis: Diese App enthält keine urheberrechtlich geschützten ROMs. Nutzer importieren ausschließlich eigene legale Sicherheitskopien oder Homebrew-ROMs.",
                            color = Color(0xFF94A3B8),
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}
