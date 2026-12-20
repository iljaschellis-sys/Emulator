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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import kotlinx.coroutines.delay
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

private enum class TvSortOrder(val label: String) {
    NAME("A–Z"),
    RECENT("Zuletzt gespielt"),
    ADDED("Neueste")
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
    var sortOrder by remember { mutableStateOf(TvSortOrder.NAME) }
    var pendingDeleteRom by remember { mutableStateOf<RomEntity?>(null) }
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

    // Built-in Fire TV File Browser state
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
                "Kein System-Dateiauswahldialog vorhanden – nutze direkt den integrierten Datei-Browser unten."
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
            .background(TvColors.Canvas)
    ) {
        // Sleek Obsidian & Crimson TV Sidebar
        Column(
            modifier = Modifier
                .width(276.dp)
                .fillMaxHeight()
                .background(TvColors.Sidebar)
                .padding(horizontal = 20.dp, vertical = 26.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(TvColors.Accent, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "FN",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column {
                        Text(
                            text = "FireNES TV",
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            color = TvColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                TvMenuSection.entries.forEach { section ->
                    val countSuffix = when (section) {
                        TvMenuSection.LIBRARY -> if (allRoms.isNotEmpty()) " (${allRoms.size})" else ""
                        TvMenuSection.RECENT -> if (recentRoms.isNotEmpty()) " (${recentRoms.size})" else ""
                        TvMenuSection.FAVORITES -> if (favoriteRoms.isNotEmpty()) " (${favoriteRoms.size})" else ""
                        else -> ""
                    }
                    TvActionButton(
                        text = "${section.title}$countSuffix",
                        isPrimary = activeSection == section,
                        fontSizeSp = 15,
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
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TvColors.CardSubtle, RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(text = "Steuerung", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(text = "D-Pad · OK · Zurück", color = TvColors.TextSecondary, fontSize = 11.sp)
                Text(text = "Gamepad: L1 Save · R1 Load", color = TvColors.TextMuted, fontSize = 11.sp)
            }
        }

        // Main 10-Foot TV Stage
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 32.dp, vertical = 26.dp)
        ) {
            when (activeSection) {
                TvMenuSection.LIBRARY, TvMenuSection.RECENT, TvMenuSection.FAVORITES -> {
                    val baseItems = when (activeSection) {
                        TvMenuSection.LIBRARY -> allRoms
                        TvMenuSection.RECENT -> recentRoms
                        else -> favoriteRoms
                    }
                    val sortedItems = remember(baseItems, sortOrder) {
                        when (sortOrder) {
                            TvSortOrder.NAME -> baseItems.sortedBy { it.title.lowercase() }
                            TvSortOrder.RECENT -> baseItems.sortedByDescending { it.lastPlayedAt ?: 0L }
                            TvSortOrder.ADDED -> baseItems.sortedByDescending { it.addedAt }
                        }
                    }

                    val heroRom = remember(recentRoms, allRoms) {
                        recentRoms.firstOrNull() ?: allRoms.firstOrNull()
                    }
                    val heroLatestSave = remember(heroRom?.id, savesRefreshTick) {
                        heroRom?.let { saveManager.getLatestSlot(it.id) }
                    }

                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        // Sleek TV Hero Card on Library Home
                        if (activeSection == TvMenuSection.LIBRARY && heroRom != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF1D151B), Color(0xFF141923))
                                        ),
                                        RoundedCornerShape(18.dp)
                                    )
                                    .border(1.dp, Color(0x33DC2626), RoundedCornerShape(18.dp))
                                    .padding(horizontal = 24.dp, vertical = 18.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = if (heroRom.lastPlayedAt != null) "Zuletzt gespielt" else "Bereit zum Start",
                                        color = Color(0xFFFCA5A5),
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = heroRom.title,
                                        color = Color.White,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (heroLatestSave != null) {
                                            "${heroRom.mapperName} · Spielstand: ${heroLatestSave.label} (${heroLatestSave.formattedTime})"
                                        } else {
                                            "${heroRom.mapperName} · ${(heroRom.sizeBytes / 1024).coerceAtLeast(1)} KB"
                                        },
                                        color = TvColors.TextSecondary,
                                        fontSize = 13.sp
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (heroLatestSave != null) {
                                        TvActionButton(
                                            text = "Fortsetzen",
                                            isPrimary = true,
                                            onClick = {
                                                scope.launch {
                                                    romDao.markPlayed(heroRom.id, System.currentTimeMillis())
                                                    activeAutoLoadSlot = heroLatestSave.slot
                                                    activeRom = heroRom
                                                }
                                            }
                                        )
                                    }
                                    TvActionButton(
                                        text = if (heroLatestSave != null) "Neu starten" else "Jetzt spielen",
                                        isPrimary = heroLatestSave == null,
                                        onClick = {
                                            scope.launch {
                                                romDao.markPlayed(heroRom.id, System.currentTimeMillis())
                                                activeAutoLoadSlot = null
                                                activeRom = heroRom
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        // Header & Sort Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = activeSection.title,
                                    color = Color.White,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${sortedItems.size} Spiele · ${favoriteRoms.size} Favoriten",
                                    color = TvColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }

                            if (sortedItems.size > 1) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvSortOrder.entries.forEach { order ->
                                        TvActionButton(
                                            text = order.label,
                                            isActive = sortOrder == order,
                                            fontSizeSp = 12,
                                            onClick = { sortOrder = order }
                                        )
                                    }
                                }
                            }
                        }

                        if (sortedItems.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TvColors.Card, RoundedCornerShape(18.dp))
                                    .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(18.dp))
                                    .padding(32.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = when (activeSection) {
                                        TvMenuSection.FAVORITES -> "Noch keine Favoriten markiert"
                                        TvMenuSection.RECENT -> "Noch keine Spiele gestartet"
                                        else -> "Deine Spielebibliothek ist noch leer"
                                    },
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Importiere deine eigenen .nes-Dateien oder ZIP-Archive direkt über den integrierten Datei-Browser.",
                                    color = TvColors.TextSecondary,
                                    fontSize = 14.sp
                                )
                                if (activeSection == TvMenuSection.LIBRARY) {
                                    TvActionButton(
                                        text = "ZIP-ROM importieren",
                                        isPrimary = true,
                                        onClick = {
                                            activeSection = TvMenuSection.IMPORT
                                            storageGranted = hasStorageAccess()
                                            browserRefreshTick++
                                        }
                                    )
                                }
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                items(sortedItems, key = { it.id }) { rom ->
                                    val latestSave = remember(rom.id, savesRefreshTick) {
                                        saveManager.getLatestSlot(rom.id)
                                    }

                                    Column(
                                        modifier = Modifier
                                            .background(TvColors.Card, RoundedCornerShape(16.dp))
                                            .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = rom.title,
                                                color = Color.White,
                                                fontSize = 17.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${rom.mapperName} · ${(rom.sizeBytes / 1024).coerceAtLeast(1)} KB",
                                                color = TvColors.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                            Text(
                                                text = if (latestSave != null) {
                                                    "Stand: ${latestSave.label} (${latestSave.formattedTime})"
                                                } else {
                                                    "Kein Spielstand gespeichert"
                                                },
                                                color = if (latestSave != null) TvColors.Success else TvColors.TextMuted,
                                                fontSize = 11.sp
                                            )
                                        }

                                        if (latestSave != null) {
                                            TvActionButton(
                                                text = "Fortsetzen (${latestSave.label})",
                                                isPrimary = true,
                                                fontSizeSp = 13,
                                                onClick = {
                                                    scope.launch {
                                                        romDao.markPlayed(rom.id, System.currentTimeMillis())
                                                        activeAutoLoadSlot = latestSave.slot
                                                        activeRom = rom
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            TvActionButton(
                                                text = if (latestSave != null) "Neu" else "Starten",
                                                isPrimary = latestSave == null,
                                                fontSizeSp = 13,
                                                onClick = {
                                                    scope.launch {
                                                        romDao.markPlayed(rom.id, System.currentTimeMillis())
                                                        activeAutoLoadSlot = null
                                                        activeRom = rom
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                            TvActionButton(
                                                text = if (rom.isFavorite) "★" else "☆",
                                                isActive = rom.isFavorite,
                                                fontSizeSp = 14,
                                                onClick = {
                                                    scope.launch {
                                                        romDao.setFavorite(rom.id, !rom.isFavorite)
                                                    }
                                                }
                                            )
                                            TvActionButton(
                                                text = "✕",
                                                isDanger = true,
                                                fontSizeSp = 13,
                                                onClick = { pendingDeleteRom = rom }
                                            )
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
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "ZIP-ROM importieren",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvActionButton(
                                text = "Aktualisieren",
                                fontSizeSp = 13,
                                onClick = {
                                    storageGranted = hasStorageAccess()
                                    browserRefreshTick++
                                }
                            )
                            if (!storageGranted) {
                                TvActionButton(
                                    text = "Speicherzugriff erlauben",
                                    isPrimary = true,
                                    fontSizeSp = 13,
                                    onClick = { requestStorageAccess() }
                                )
                            }
                            TvActionButton(
                                text = "System-Dialog (optional)",
                                fontSizeSp = 13,
                                onClick = { launchSafeSystemPicker() }
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            quickDirs.take(3).forEach { (label, dir) ->
                                TvActionButton(
                                    text = label,
                                    isActive = currentBrowserDir.absolutePath == dir.absolutePath,
                                    fontSizeSp = 12,
                                    onClick = {
                                        currentBrowserDir = dir
                                        browserRefreshTick++
                                    }
                                )
                            }
                        }

                        importStatusText?.let { msg ->
                            Text(text = msg, color = TvColors.Warning, fontSize = 13.sp)
                        }

                        importSummary?.let { s ->
                            val ok = s.importedCount > 0
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TvColors.Card, RoundedCornerShape(12.dp))
                                    .border(
                                        1.dp,
                                        if (ok) TvColors.Success else TvColors.Danger,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "Importiert: ${s.importedCount} · Duplikate: ${s.duplicateNames.size} · Ungültig: ${s.invalidNames.size}",
                                        color = if (ok) TvColors.Success else TvColors.Danger,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    s.errorMessage?.let { err ->
                                        Text(text = err, color = TvColors.Danger, fontSize = 12.sp)
                                    }
                                }
                                if (ok) {
                                    TvActionButton(
                                        text = "Zur Bibliothek",
                                        isPrimary = true,
                                        fontSizeSp = 13,
                                        onClick = { activeSection = TvMenuSection.LIBRARY }
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Ordner: ${currentBrowserDir.absolutePath}",
                            color = TvColors.TextSecondary,
                            fontSize = 12.sp
                        )

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .background(TvColors.Card, RoundedCornerShape(16.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            currentBrowserDir.parentFile?.let { parent ->
                                item(key = "__parent__") {
                                    TvActionButton(
                                        text = "⬆ .. (Übergeordneter Ordner)",
                                        fontSizeSp = 14,
                                        onClick = {
                                            currentBrowserDir = parent
                                            browserRefreshTick++
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            if (browserEntries.isEmpty()) {
                                item(key = "__empty__") {
                                    Text(
                                        text = if (!storageGranted) {
                                            "Kein Zugriff auf diesen Ordner. Klicke oben auf „Speicherzugriff erlauben“, um ZIP-Dateien aus Downloads anzuzeigen."
                                        } else {
                                            "Keine Ordner oder .zip/.nes-Dateien in diesem Verzeichnis gefunden."
                                        },
                                        color = TvColors.TextSecondary,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            } else {
                                items(browserEntries, key = { it.file.absolutePath }) { entry ->
                                    val prefix = if (entry.isDirectory) "📁 " else "🎮 "
                                    val sizeInfo = if (entry.isDirectory) {
                                        ""
                                    } else {
                                        " (${(entry.sizeBytes / 1024).coerceAtLeast(1)} KB)"
                                    }
                                    TvActionButton(
                                        text = "$prefix${entry.label}$sizeInfo",
                                        fontSizeSp = 14,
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
                                    )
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
                        Text(
                            text = "Einstellungen",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )

                        // Video Settings Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TvColors.Card, RoundedCornerShape(16.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(text = "Bildformat & Filter", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvScalingMode.entries.forEach { mode ->
                                    TvActionButton(
                                        text = mode.label,
                                        isActive = settings.scalingMode == mode,
                                        fontSizeSp = 13,
                                        onClick = { scope.launch { settingsRepo.update { it.copy(scalingMode = mode) } } }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvVideoFilter.entries.forEach { filter ->
                                    TvActionButton(
                                        text = filter.label,
                                        isActive = settings.videoFilter == filter,
                                        fontSizeSp = 13,
                                        onClick = { scope.launch { settingsRepo.update { it.copy(videoFilter = filter) } } }
                                    )
                                }
                            }
                        }

                        // Audio & Auto-Save Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TvColors.Card, RoundedCornerShape(16.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(text = "Audio & Spielstände", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvActionButton(
                                    text = if (settings.audioEnabled) "Audio: Ein" else "Audio: Stumm",
                                    isActive = settings.audioEnabled,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(audioEnabled = !it.audioEnabled) } } }
                                )
                                TvActionButton(
                                    text = if (settings.autoSaveOnExit) "Auto-Save beim Beenden: Ein" else "Auto-Save beim Beenden: Aus",
                                    isActive = settings.autoSaveOnExit,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(autoSaveOnExit = !it.autoSaveOnExit) } } }
                                )
                            }
                        }

                        // Controller & Remote Remapping Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TvColors.Card, RoundedCornerShape(16.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Tastenbelegung (Fernbedienung & Controller)",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Fernbedienung: D-Pad · OK=A · Zurückspulen=B · Play/Pause=Start · Menü/Zurück=Pause  |  Gamepad: L1=Quick-Save · R1=Quick-Load",
                                color = TvColors.TextSecondary,
                                fontSize = 12.sp
                            )

                            capturingTarget?.let { target ->
                                Text(
                                    text = "Drücke jetzt die gewünschte Taste für „${target.label}“ (Zurück = Abbrechen)…",
                                    color = TvColors.Warning,
                                    fontSize = 14.sp
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionButton(
                                    text = "A: ${GamepadMapper.keyCodeLabel(settings.keyA)}",
                                    isActive = capturingTarget == RemapTarget.A,
                                    fontSizeSp = 13,
                                    onClick = { capturingTarget = RemapTarget.A }
                                )
                                TvActionButton(
                                    text = "B: ${GamepadMapper.keyCodeLabel(settings.keyB)}",
                                    isActive = capturingTarget == RemapTarget.B,
                                    fontSizeSp = 13,
                                    onClick = { capturingTarget = RemapTarget.B }
                                )
                                TvActionButton(
                                    text = "Start: ${GamepadMapper.keyCodeLabel(settings.keyStart)}",
                                    isActive = capturingTarget == RemapTarget.START,
                                    fontSizeSp = 13,
                                    onClick = { capturingTarget = RemapTarget.START }
                                )
                                TvActionButton(
                                    text = "Select: ${GamepadMapper.keyCodeLabel(settings.keySelect)}",
                                    isActive = capturingTarget == RemapTarget.SELECT,
                                    fontSizeSp = 13,
                                    onClick = { capturingTarget = RemapTarget.SELECT }
                                )
                            }

                            TvActionButton(
                                text = "Standard-Tastenbelegung wiederherstellen",
                                fontSizeSp = 12,
                                onClick = {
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
                                }
                            )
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
                        Text(
                            text = "Über FireNES TV",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Installierte Version: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            color = TvColors.TextSecondary,
                            fontSize = 14.sp
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TvColors.Card, RoundedCornerShape(16.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "App-Aktualisierung (über APK)",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Prüft GitHub Releases (iljaschellis-sys/Emulator) auf eine neuere Version und startet die Installation direkt auf dem Fire TV.",
                                color = TvColors.TextSecondary,
                                fontSize = 13.sp
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvActionButton(
                                    text = if (isCheckingUpdate) "Prüfe…" else "Nach Update suchen",
                                    isPrimary = updateInfo?.isNewer != true,
                                    onClick = {
                                        if (isCheckingUpdate || isDownloadingUpdate) return@TvActionButton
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
                                    }
                                )

                                val info = updateInfo
                                if (info != null && info.isNewer && !isDownloadingUpdate) {
                                    TvActionButton(
                                        text = "Update ${info.tagName} installieren",
                                        isPrimary = true,
                                        onClick = {
                                            if (!AppUpdater.canRequestPackageInstalls(context)) {
                                                updateStatus = "Bitte erlaube „Unbekannte Apps installieren“ für FireNES TV und klicke danach erneut."
                                                AppUpdater.openInstallPermissionSettings(context)
                                                return@TvActionButton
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
                                        }
                                    )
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
                                Text(text = msg, color = TvColors.Success, fontSize = 14.sp)
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TvColors.Card, RoundedCornerShape(16.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "System & Rechtliches",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Nativer NES-Emulator für Amazon Fire TV und Android TV in Kotlin & Jetpack Compose for TV mit dem Open-Source-Kern LibretroDroid / FCEUmm.",
                                color = TvColors.TextSecondary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "Keine urheberrechtlich geschützten ROMs enthalten. Nutzer importieren ausschließlich eigene legale Sicherheitskopien oder Homebrew-ROMs.",
                                color = TvColors.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // Safe 2-step delete confirmation overlay (prevents accidental deletion via Fire TV Remote)
            pendingDeleteRom?.let { rom ->
                val cancelFocusRequester = remember(rom.id) { FocusRequester() }
                LaunchedEffect(rom.id) {
                    delay(60)
                    runCatching { cancelFocusRequester.requestFocus() }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xD90B0D11)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .background(TvColors.Card, RoundedCornerShape(18.dp))
                            .border(1.dp, TvColors.Danger, RoundedCornerShape(18.dp))
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(text = "Spiel entfernen?", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "„${rom.title}“ und alle zugehörigen Spielstände werden aus der Bibliothek entfernt.",
                            color = TvColors.TextSecondary,
                            fontSize = 14.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvActionButton(
                                text = "Endgültig löschen",
                                isDanger = true,
                                onClick = {
                                    pendingDeleteRom = null
                                    scope.launch {
                                        saveManager.deleteAllForRom(rom.id)
                                        runCatching { File(rom.localPath).delete() }
                                        romDao.delete(rom)
                                        savesRefreshTick++
                                    }
                                }
                            )
                            TvActionButton(
                                text = "Abbrechen",
                                isPrimary = true,
                                modifier = Modifier.focusRequester(cancelFocusRequester),
                                onClick = { pendingDeleteRom = null }
                            )
                        }
                    }
                }
            }
        }
    }
}
