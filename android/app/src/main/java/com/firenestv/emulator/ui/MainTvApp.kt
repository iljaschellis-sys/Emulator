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
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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
import com.firenestv.emulator.rom.CoverArtManager
import com.firenestv.emulator.rom.RomImportSummary
import com.firenestv.emulator.rom.RomImporter
import com.firenestv.emulator.update.AppUpdater
import com.firenestv.emulator.update.ReleaseInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    RECENT("Zuletzt"),
    ADDED("Neueste"),
    PLAYTIME("Spielzeit")
}

private fun formatDateShort(ts: Long?): String {
    if (ts == null || ts <= 0L) return "Noch nie"
    return SimpleDateFormat("dd.MM.yyyy · HH:mm", Locale.GERMANY).format(Date(ts))
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MainTvApp(
    lastCrashReport: String? = null,
    onDismissCrashReport: () -> Unit = {},
    onExitApp: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }
    val romDao = remember { db.romDao() }
    val importer = remember { RomImporter(context, romDao) }
    val saveManager = remember { SaveStateManager(context) }
    val coverManager = remember { CoverArtManager(context) }
    val settingsRepo = remember { SettingsRepository(context) }

    val allRoms by romDao.observeAllByName().collectAsState(initial = emptyList())
    val recentRoms by romDao.observeRecent().collectAsState(initial = emptyList())
    val favoriteRoms by romDao.observeFavorites().collectAsState(initial = emptyList())
    val settings by settingsRepo.settingsFlow.collectAsState(initial = TvEmulatorSettings())
    val connectedControllers by EmulatorInputBridge.connectedControllers.collectAsState()

    var activeSection by remember { mutableStateOf(TvMenuSection.LIBRARY) }
    var activeRom by remember { mutableStateOf<RomEntity?>(null) }
    var activeAutoLoadSlot by remember { mutableStateOf<Int?>(null) }
    var sortOrder by remember { mutableStateOf(TvSortOrder.NAME) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedDetailRomId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteRom by remember { mutableStateOf<RomEntity?>(null) }
    var pendingExitApp by remember { mutableStateOf(false) }
    var activeCrashReport by remember(lastCrashReport) { mutableStateOf(lastCrashReport) }
    var savesRefreshTick by remember { mutableStateOf(0) }
    var coverRefreshTick by remember { mutableStateOf(0) }
    var isFetchingCovers by remember { mutableStateOf(false) }
    var coverStatusText by remember { mutableStateOf<String?>(null) }
    var importSummary by remember { mutableStateOf<RomImportSummary?>(null) }
    var importStatusText by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }
    var capturingTarget by remember { mutableStateOf<RemapTarget?>(null) }
    var backupStatusText by remember { mutableStateOf<String?>(null) }
    var isBackingUp by remember { mutableStateOf(false) }

    // In-App GitHub Release Updater state
    var updateInfo by remember { mutableStateOf<ReleaseInfo?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0) }

    // Built-in Fire TV File Browser state
    var currentBrowserDir by remember {
        mutableStateOf<File>(
            runCatching {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    ?: Environment.getExternalStorageDirectory()
            }.getOrNull() ?: importer.appExternalImportDir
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

    fun startRom(rom: RomEntity, explicitSlot: Int? = null) {
        val targetSlot = explicitSlot ?: if (settings.autoLoadLatest) {
            runCatching { saveManager.getLatestSlot(rom.id, rom.sha256)?.slot }.getOrNull()
        } else {
            null
        }
        selectedDetailRomId = null
        scope.launch {
            romDao.markPlayed(rom.id, System.currentTimeMillis())
            activeAutoLoadSlot = targetSlot
            activeRom = rom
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

    // Automatically download missing NES boxart covers for existing & newly imported ROMs
    LaunchedEffect(allRoms.size) {
        if (allRoms.isEmpty() || isFetchingCovers) return@LaunchedEffect
        delay(1200)
        isFetchingCovers = true
        try {
            val summary = coverManager.fetchMissingCovers(
                roms = allRoms,
                forceRetry = false,
                onProgress = { cur, total, title ->
                    coverStatusText = "Lade Cover $cur / $total: $title…"
                },
                onCoverUpdated = {
                    coverRefreshTick++
                }
            )
            coverStatusText = when {
                summary.errorMessage != null -> summary.errorMessage
                summary.downloadedCount > 0 -> "✓ ${summary.downloadedCount} Cover-Bild(er) automatisch geladen"
                else -> null
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            coverStatusText = "Cover-Download pausiert: ${t.localizedMessage ?: "Netzwerkfehler"}"
        } finally {
            isFetchingCovers = false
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

    val playingRom = activeRom
    if (playingRom != null) {
        NesEmulatorScreen(
            rom = playingRom,
            settings = settings,
            autoLoadSlot = activeAutoLoadSlot,
            onUpdateSettings = { transform -> scope.launch { settingsRepo.update(transform) } },
            onExit = { sessionDurationMs ->
                scope.launch {
                    if (sessionDurationMs >= 1000L) {
                        romDao.recordPlaySession(
                            id = playingRom.id,
                            timestamp = System.currentTimeMillis(),
                            durationMs = sessionDurationMs
                        )
                    }
                }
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
        // Obsidian & Crimson Fire TV Sidebar
        Column(
            modifier = Modifier
                .width(276.dp)
                .fillMaxHeight()
                .background(TvColors.Sidebar)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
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

                Spacer(modifier = Modifier.height(4.dp))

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

                Spacer(modifier = Modifier.height(6.dp))

                TvActionButton(
                    text = "App beenden",
                    isDanger = true,
                    fontSizeSp = 15,
                    onClick = { pendingExitApp = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TvColors.CardSubtle, RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val p1Ctrl = connectedControllers.firstOrNull { it.playerSlot == 0 }
                val p2Ctrl = connectedControllers.firstOrNull { it.playerSlot == 1 }
                Text(
                    text = if (p1Ctrl != null) "● P1: ${p1Ctrl.kind}" else "Fernbedienung (P1)",
                    color = if (p1Ctrl != null) TvColors.Success else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (p2Ctrl != null) {
                    Text(
                        text = "● P2: ${p2Ctrl.kind}",
                        color = TvColors.NeonCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(text = "D-Pad · OK · Zurück", color = TvColors.TextSecondary, fontSize = 11.sp)
                Text(text = "Gamepad: L1 Save · R1 Load", color = TvColors.TextMuted, fontSize = 11.sp)
            }
        }

        // Main 10-Foot TV Stage
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 32.dp, vertical = 24.dp)
        ) {
            when (activeSection) {
                TvMenuSection.LIBRARY, TvMenuSection.RECENT, TvMenuSection.FAVORITES -> {
                    val baseItems = when (activeSection) {
                        TvMenuSection.LIBRARY -> allRoms
                        TvMenuSection.RECENT -> recentRoms
                        else -> favoriteRoms
                    }
                    val filteredAndSorted = remember(baseItems, sortOrder, searchQuery) {
                        val q = searchQuery.trim().lowercase()
                        val filtered = if (q.isEmpty()) {
                            baseItems
                        } else {
                            baseItems.filter {
                                it.title.lowercase().contains(q) ||
                                    it.fileName.lowercase().contains(q) ||
                                    it.mapperName.lowercase().contains(q)
                            }
                        }
                        when (sortOrder) {
                            TvSortOrder.NAME -> filtered.sortedBy { it.title.lowercase() }
                            TvSortOrder.RECENT -> filtered.sortedByDescending { it.lastPlayedAt ?: 0L }
                            TvSortOrder.ADDED -> filtered.sortedByDescending { it.addedAt }
                            TvSortOrder.PLAYTIME -> filtered.sortedByDescending { it.totalPlayTimeMs }
                        }
                    }

                    val heroRom = remember(recentRoms, allRoms) {
                        recentRoms.firstOrNull() ?: allRoms.firstOrNull()
                    }
                    val heroLatestSave = remember(heroRom?.id, savesRefreshTick) {
                        heroRom?.let { runCatching { saveManager.getLatestSlot(it.id, it.sha256) }.getOrNull() }
                    }
                    val heroCoverBitmap = remember(heroRom?.id, coverRefreshTick) {
                        heroRom?.let { runCatching { coverManager.loadCoverBitmap(coverManager.getCoverPath(it.id)) }.getOrNull() }
                    }

                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Hero Resume Card on Library Home
                        if (activeSection == TvMenuSection.LIBRARY && heroRom != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF211319), Color(0xFF141923))
                                        ),
                                        RoundedCornerShape(18.dp)
                                    )
                                    .border(1.dp, Color(0x3ADC2626), RoundedCornerShape(18.dp))
                                    .padding(horizontal = 24.dp, vertical = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (heroCoverBitmap != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 76.dp, height = 104.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF0D1118)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Image(
                                            bitmap = heroCoverBitmap.asImageBitmap(),
                                            contentDescription = heroRom.title,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = if (heroRom.lastPlayedAt != null) "Zuletzt gespielt" else "Bereit zum Start",
                                        color = Color(0xFFFCA5A5),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = heroRom.title,
                                        color = Color.White,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val metaParts = buildList {
                                        add(heroRom.mapperName)
                                        if (heroRom.isNes2) add("NES 2.0")
                                        if (heroRom.totalPlayTimeMs >= 60_000L) add(formatPlayTime(heroRom.totalPlayTimeMs))
                                        if (heroLatestSave != null) {
                                            add("${heroLatestSave.label} (${heroLatestSave.formattedTime})")
                                        }
                                    }
                                    Text(
                                        text = metaParts.joinToString(" · "),
                                        color = TvColors.TextSecondary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (heroLatestSave != null) {
                                        TvActionButton(
                                            text = "Fortsetzen",
                                            isPrimary = true,
                                            onClick = { startRom(heroRom, heroLatestSave.slot) }
                                        )
                                    }
                                    TvActionButton(
                                        text = if (heroLatestSave != null) "Neu starten" else "Jetzt spielen",
                                        isPrimary = heroLatestSave == null,
                                        onClick = { startRom(heroRom, null) }
                                    )
                                    TvActionButton(
                                        text = "Details",
                                        onClick = { selectedDetailRomId = heroRom.id }
                                    )
                                }
                            }
                        }

                        // Horizontal Recent Carousel on Library Home when multiple games were played
                        if (activeSection == TvMenuSection.LIBRARY && recentRoms.size >= 2 && searchQuery.isBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Schnellstart · Zuletzt gespielt",
                                    color = TvColors.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(recentRoms.take(8), key = { "carousel_${it.id}" }) { rom ->
                                        val latest = remember(rom.id, savesRefreshTick) {
                                            runCatching { saveManager.getLatestSlot(rom.id, rom.sha256) }.getOrNull()
                                        }
                                        Column(
                                            modifier = Modifier
                                                .width(230.dp)
                                                .background(TvColors.CardElevated, RoundedCornerShape(14.dp))
                                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(14.dp))
                                                .padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = rom.title,
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${rom.mapperName} · ${formatPlayTime(rom.totalPlayTimeMs)}",
                                                color = TvColors.TextMuted,
                                                fontSize = 11.sp
                                            )
                                            TvActionButton(
                                                text = if (latest != null) "Fortsetzen" else "Starten",
                                                isPrimary = latest != null,
                                                fontSizeSp = 12,
                                                onClick = { startRom(rom, latest?.slot) },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Header, Search Box & Sort Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = activeSection.title,
                                    color = Color.White,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${filteredAndSorted.size} Spiele · ${favoriteRoms.size} Favoriten",
                                    color = TvColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Lightweight TV Search Input
                                Box(
                                    modifier = Modifier
                                        .width(200.dp)
                                        .background(TvColors.Card, RoundedCornerShape(10.dp))
                                        .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 9.dp)
                                ) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "Suchen…",
                                            color = TvColors.TextMuted,
                                            fontSize = 13.sp
                                        )
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                                        cursorBrush = SolidColor(TvColors.AccentFocus),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (searchQuery.isNotEmpty()) {
                                    TvActionButton(
                                        text = "✕",
                                        fontSizeSp = 12,
                                        onClick = { searchQuery = "" }
                                    )
                                }

                                if (baseItems.size > 1) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        }

                        if (filteredAndSorted.isEmpty()) {
                            TvSectionCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = when {
                                        searchQuery.isNotBlank() -> "Keine Spiele für „$searchQuery“ gefunden"
                                        activeSection == TvMenuSection.FAVORITES -> "Noch keine Favoriten markiert"
                                        activeSection == TvMenuSection.RECENT -> "Noch keine Spiele gestartet"
                                        else -> "Deine Spielebibliothek ist noch leer"
                                    },
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Importiere deine eigenen .nes-Dateien oder ZIP-Archive direkt über den integrierten Datei-Browser (auch per USB-Speicher).",
                                    color = TvColors.TextSecondary,
                                    fontSize = 14.sp
                                )
                                if (activeSection == TvMenuSection.LIBRARY && searchQuery.isBlank()) {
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
                                gridItems(filteredAndSorted, key = { it.id }) { rom ->
                                    val latestSave = remember(rom.id, savesRefreshTick) {
                                        runCatching { saveManager.getLatestSlot(rom.id, rom.sha256) }.getOrNull()
                                    }
                                    val coverBitmap = remember(rom.id, coverRefreshTick) {
                                        runCatching { coverManager.loadCoverBitmap(coverManager.getCoverPath(rom.id)) }.getOrNull()
                                    }
                                    val latestThumb = remember(latestSave?.thumbnailPath) {
                                        runCatching { saveManager.loadThumbnailBitmap(latestSave?.thumbnailPath) }.getOrNull()
                                    }

                                    Column(
                                        modifier = Modifier
                                            .background(TvColors.Card, RoundedCornerShape(16.dp))
                                            .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        // Cover Preview: online boxart first, then save-state screenshot, then cartridge gradient
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(112.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    Brush.linearGradient(
                                                        listOf(Color(0xFF1F1620), Color(0xFF121A26))
                                                    )
                                                ),
                                            contentAlignment = Alignment.BottomStart
                                        ) {
                                            when {
                                                coverBitmap != null -> {
                                                    Image(
                                                        bitmap = coverBitmap.asImageBitmap(),
                                                        contentDescription = rom.title,
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .padding(4.dp)
                                                    )
                                                }
                                                latestThumb != null -> {
                                                    Image(
                                                        bitmap = latestThumb.asImageBitmap(),
                                                        contentDescription = rom.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        Brush.verticalGradient(
                                                            listOf(Color.Transparent, Color(0xB00B0D11))
                                                        )
                                                    )
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = rom.mapperName,
                                                    color = Color(0xFFE2E8F0),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                if (rom.hasBattery) {
                                                    Text(text = "SRAM", color = TvColors.NeonCyan, fontSize = 10.sp)
                                                }
                                            }
                                        }

                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(
                                                text = rom.title,
                                                color = Color.White,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${(rom.sizeBytes / 1024).coerceAtLeast(1)} KB · ${formatPlayTime(rom.totalPlayTimeMs)}",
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
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            TvActionButton(
                                                text = if (latestSave != null) "Fortsetzen" else "Starten",
                                                isPrimary = true,
                                                fontSizeSp = 12,
                                                onClick = { startRom(rom, latestSave?.slot) },
                                                modifier = Modifier.weight(1f)
                                            )
                                            TvActionButton(
                                                text = "Info",
                                                fontSizeSp = 12,
                                                onClick = { selectedDetailRomId = rom.id }
                                            )
                                            TvActionButton(
                                                text = if (rom.isFavorite) "★" else "☆",
                                                isActive = rom.isFavorite,
                                                fontSizeSp = 13,
                                                onClick = {
                                                    scope.launch {
                                                        romDao.setFavorite(rom.id, !rom.isFavorite)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                TvMenuSection.IMPORT -> {
                    val quickDirs = remember(browserRefreshTick) { importer.getQuickStartDirectories() }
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

                        val romFilesInFolder = remember(browserEntries) {
                            browserEntries.count { !it.isDirectory }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (romFilesInFolder > 0) {
                                TvActionButton(
                                    text = if (isImporting) {
                                        "Importiere…"
                                    } else {
                                        "Alle ZIP/NES im Ordner importieren ($romFilesInFolder)"
                                    },
                                    isPrimary = true,
                                    fontSizeSp = 13,
                                    onClick = {
                                        if (!isImporting) {
                                            scope.launch {
                                                isImporting = true
                                                importStatusText = "Starte Massenimport aus ${currentBrowserDir.name}…"
                                                importSummary = importer.importAllInFolder(currentBrowserDir) { cur, total, name ->
                                                    importStatusText = "Importiere $cur / $total: $name…"
                                                }
                                                importStatusText = null
                                                isImporting = false
                                            }
                                        }
                                    }
                                )
                            }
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
                                    isPrimary = romFilesInFolder == 0,
                                    fontSizeSp = 13,
                                    onClick = { requestStorageAccess() }
                                )
                            }
                            TvActionButton(
                                text = "System-Dialog (SAF)",
                                fontSizeSp = 13,
                                onClick = { launchSafeSystemPicker() }
                            )
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(quickDirs, key = { it.second.absolutePath }) { (label, dir) ->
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
                                    if (s.invalidNames.isNotEmpty()) {
                                        Text(
                                            text = s.invalidNames.take(3).joinToString(" · "),
                                            color = TvColors.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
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
                                            "Kein Zugriff auf diesen Ordner. Klicke oben auf „Speicherzugriff erlauben“, um ZIP-Dateien aus Downloads oder USB anzuzeigen."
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
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "Einstellungen",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )

                        TvSectionCard(modifier = Modifier.fillMaxWidth()) {
                            Text(text = "Bildformat & Filter (1080p / 4K)", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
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
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionButton(
                                    text = if (settings.showFps) "FPS-Zähler: Ein" else "FPS-Zähler: Aus",
                                    isActive = settings.showFps,
                                    fontSizeSp = 13,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(showFps = !it.showFps) } } }
                                )
                                TvActionButton(
                                    text = if (settings.showControlsHint) "Steuerungs-Hinweis: Ein" else "Steuerungs-Hinweis: Aus",
                                    isActive = settings.showControlsHint,
                                    fontSizeSp = 13,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(showControlsHint = !it.showControlsHint) } } }
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TvActionButton(
                                    text = if (isFetchingCovers) "Lade Cover…" else "Cover-Bilder aus Internet aktualisieren",
                                    isActive = true,
                                    fontSizeSp = 12,
                                    onClick = {
                                        if (!isFetchingCovers && allRoms.isNotEmpty()) {
                                            isFetchingCovers = true
                                            coverStatusText = "Suche fehlende NES-Cover…"
                                            scope.launch {
                                                try {
                                                    val res = coverManager.fetchMissingCovers(
                                                        roms = allRoms,
                                                        forceRetry = true,
                                                        onProgress = { cur, total, title ->
                                                            coverStatusText = "Lade Cover $cur / $total: $title…"
                                                        },
                                                        onCoverUpdated = {
                                                            coverRefreshTick++
                                                        }
                                                    )
                                                    coverStatusText = res.errorMessage ?: when {
                                                        res.downloadedCount > 0 -> "✓ ${res.downloadedCount} Cover geladen (${res.notFoundCount} ohne Treffer)"
                                                        res.notFoundCount > 0 -> "Keine passenden Cover gefunden (${res.notFoundCount} ohne Treffer)"
                                                        else -> "Alle Spiele haben bereits ein Cover-Bild"
                                                    }
                                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                                    throw ce
                                                } catch (t: Throwable) {
                                                    coverStatusText = "Cover-Download fehlgeschlagen: ${t.localizedMessage ?: "Netzwerkfehler"}"
                                                } finally {
                                                    isFetchingCovers = false
                                                }
                                            }
                                        }
                                    }
                                )
                                coverStatusText?.let { msg ->
                                    Text(
                                        text = msg,
                                        color = if (msg.startsWith("✓")) TvColors.Success else TvColors.Warning,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        TvSectionCard(modifier = Modifier.fillMaxWidth()) {
                            Text(text = "Audio & Spielstände", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionButton(
                                    text = if (settings.audioEnabled) "Audio: Ein" else "Audio: Stumm",
                                    isActive = settings.audioEnabled,
                                    fontSizeSp = 13,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(audioEnabled = !it.audioEnabled) } } }
                                )
                                TvActionButton(
                                    text = if (settings.lowLatencyAudio) "Niedrige Audio-Latenz: Ein" else "Niedrige Audio-Latenz: Aus",
                                    isActive = settings.lowLatencyAudio,
                                    fontSizeSp = 13,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(lowLatencyAudio = !it.lowLatencyAudio) } } }
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionButton(
                                    text = if (settings.autoSaveOnExit) "Auto-Save beim Beenden: Ein" else "Auto-Save beim Beenden: Aus",
                                    isActive = settings.autoSaveOnExit,
                                    fontSizeSp = 13,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(autoSaveOnExit = !it.autoSaveOnExit) } } }
                                )
                                TvActionButton(
                                    text = if (settings.autoLoadLatest) "Auto-Load beim Start: Ein" else "Auto-Load beim Start: Aus",
                                    isActive = settings.autoLoadLatest,
                                    fontSizeSp = 13,
                                    onClick = { scope.launch { settingsRepo.update { it.copy(autoLoadLatest = !it.autoLoadLatest) } } }
                                )
                            }
                            Text(
                                text = "Lokaler Backup-Ordner (bleibt bei APK-Updates & Neuinstallation erhalten): ${saveManager.persistentExternalRoot.absolutePath}",
                                color = TvColors.TextSecondary,
                                fontSize = 11.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionButton(
                                    text = if (isBackingUp) "Sichere…" else "Alle Spielstände lokal sichern",
                                    isActive = true,
                                    fontSizeSp = 12,
                                    onClick = {
                                        if (!isBackingUp) {
                                            isBackingUp = true
                                            backupStatusText = "Sichere Spielstände…"
                                            scope.launch {
                                                val res = saveManager.backupAllToExternal()
                                                backupStatusText = res.errorMessage
                                                    ?: "✓ ${res.filesProcessed} Spielstände in FireNES-TV/Saves gesichert"
                                                isBackingUp = false
                                            }
                                        }
                                    }
                                )
                                TvActionButton(
                                    text = "Aus lokalem Backup wiederherstellen",
                                    fontSizeSp = 12,
                                    onClick = {
                                        if (!isBackingUp) {
                                            isBackingUp = true
                                            backupStatusText = "Stelle Spielstände wieder her…"
                                            scope.launch {
                                                val res = saveManager.restoreAllFromExternal()
                                                backupStatusText = res.errorMessage
                                                    ?: "✓ ${res.filesProcessed} Spielstände wiederhergestellt"
                                                savesRefreshTick++
                                                isBackingUp = false
                                            }
                                        }
                                    }
                                )
                            }
                            backupStatusText?.let { msg ->
                                Text(
                                    text = msg,
                                    color = if (msg.startsWith("✓")) TvColors.Success else TvColors.Warning,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        TvSectionCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "2-Controller-Unterstützung, Hot-Plug & Tastenbelegung",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (connectedControllers.isNotEmpty()) {
                                    "Verbunden: " + connectedControllers.joinToString(" · ") {
                                        val role = when (it.playerSlot) {
                                            0 -> "P1"
                                            1 -> "P2"
                                            else -> "Ersatz"
                                        }
                                        "$role: ${it.kind} (${it.name})"
                                    }
                                } else {
                                    "Kein externes Gamepad erkannt – verbinde bis zu 2 Bluetooth- oder USB-Controller (Hot-Plug aktiv)."
                                },
                                color = if (connectedControllers.isNotEmpty()) TvColors.Success else TvColors.TextSecondary,
                                fontSize = 12.sp
                            )
                            if (connectedControllers.size >= 2) {
                                TvActionButton(
                                    text = "Spieler 1 ⇄ Spieler 2 tauschen",
                                    isActive = true,
                                    fontSizeSp = 12,
                                    onClick = { EmulatorInputBridge.swapPlayers() }
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(text = "Analogstick-Deadzone", color = TvColors.TextSecondary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(0.25f, 0.35f, 0.45f, 0.60f).forEach { dz ->
                                        TvActionButton(
                                            text = "${(dz * 100).toInt()} %",
                                            isActive = kotlin.math.abs(settings.axisDeadzone - dz) < 0.04f,
                                            fontSizeSp = 12,
                                            onClick = { scope.launch { settingsRepo.update { it.copy(axisDeadzone = dz) } } }
                                        )
                                    }
                                }
                            }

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
                                                axisDeadzone = 0.45f,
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

                        TvSectionCard(modifier = Modifier.fillMaxWidth()) {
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
                                        if (!isCheckingUpdate && !isDownloadingUpdate) {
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
                                            } else {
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
                                        }
                                    )
                                }
                            }

                            if (isDownloadingUpdate) {
                                Text(
                                    text = "Download-Fortschritt: $downloadProgress %",
                                    color = TvColors.NeonCyan,
                                    fontSize = 14.sp
                                )
                            }

                            updateStatus?.let { msg ->
                                Text(text = msg, color = TvColors.Success, fontSize = 14.sp)
                            }
                        }

                        TvSectionCard(modifier = Modifier.fillMaxWidth()) {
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

            // Game Details & Per-Game Video Settings Overlay
            val detailRom = selectedDetailRomId?.let { id -> allRoms.find { it.id == id } }
            detailRom?.let { rom ->
                val detailSlots = remember(rom.id, savesRefreshTick) {
                    runCatching { saveManager.listSlots(rom.id, rom.sha256) }
                        .getOrDefault(emptyList<com.firenestv.emulator.data.SaveSlotInfo>())
                }
                val closeFocus = remember(rom.id) { FocusRequester() }
                LaunchedEffect(rom.id) {
                    delay(60)
                    runCatching { closeFocus.requestFocus() }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xE00B0D11)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .background(TvColors.Card, RoundedCornerShape(20.dp))
                            .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(20.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            val detailCover = remember(rom.id, coverRefreshTick) {
                                runCatching { coverManager.loadCoverBitmap(coverManager.getCoverPath(rom.id)) }.getOrNull()
                            }
                            if (detailCover != null) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 110.dp, height = 150.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF0D1118))
                                        .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        bitmap = detailCover.asImageBitmap(),
                                        contentDescription = rom.title,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize().padding(4.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(text = rom.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Text(text = rom.fileName, color = TvColors.TextMuted, fontSize = 12.sp)
                            }
                            TvActionButton(
                                text = "Schließen",
                                modifier = Modifier.focusRequester(closeFocus),
                                onClick = { selectedDetailRomId = null }
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvInfoRow("Mapper:", "${rom.mapperName} (#${rom.mapperId})")
                                TvInfoRow("Header:", if (rom.isNes2) "NES 2.0" else "iNES 1.0")
                                TvInfoRow("Mirroring:", rom.mirroring)
                                TvInfoRow(
                                    "Battery RAM:",
                                    if (rom.hasBattery) "Ja" else "Nein",
                                    if (rom.hasBattery) TvColors.NeonCyan else TvColors.TextSecondary
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvInfoRow("PRG / CHR:", "${if (rom.prgBytes > 0) "${rom.prgBytes / 1024} KB" else "–"} / ${if (rom.chrBytes > 0) "${rom.chrBytes / 1024} KB" else "CHR-RAM"}")
                                TvInfoRow("Spielzeit:", formatPlayTime(rom.totalPlayTimeMs))
                                TvInfoRow("Starts:", "${rom.playCount}×")
                                TvInfoRow("Zuletzt:", formatDateShort(rom.lastPlayedAt))
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val latest = detailSlots.filter { it.exists && it.isCompatible }.maxByOrNull { it.savedAtMillis }
                            if (latest != null) {
                                TvActionButton(
                                    text = "Fortsetzen (${latest.label})",
                                    isPrimary = true,
                                    onClick = { startRom(rom, latest.slot) }
                                )
                            }
                            TvActionButton(
                                text = "Neu starten",
                                isPrimary = latest == null,
                                onClick = { startRom(rom, null) }
                            )
                            TvActionButton(
                                text = if (rom.isFavorite) "★ Favorit" else "☆ Als Favorit",
                                isActive = rom.isFavorite,
                                onClick = { scope.launch { romDao.setFavorite(rom.id, !rom.isFavorite) } }
                            )
                            TvActionButton(
                                text = "Löschen",
                                isDanger = true,
                                onClick = {
                                    selectedDetailRomId = null
                                    pendingDeleteRom = rom
                                }
                            )
                        }

                        // Per-game video overrides
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(text = "Spielspezifisches Bildformat", color = TvColors.TextSecondary, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvActionButton(
                                    text = "Global",
                                    isActive = rom.overrideScaling == null,
                                    fontSizeSp = 11,
                                    onClick = {
                                        scope.launch { romDao.updateGameOverrides(rom.id, null, rom.overrideFilter) }
                                    }
                                )
                                TvScalingMode.entries.forEach { mode ->
                                    TvActionButton(
                                        text = mode.label,
                                        isActive = rom.overrideScaling == mode.name,
                                        fontSizeSp = 11,
                                        onClick = {
                                            scope.launch { romDao.updateGameOverrides(rom.id, mode.name, rom.overrideFilter) }
                                        }
                                    )
                                }
                            }
                            Text(text = "Spielspezifischer Filter", color = TvColors.TextSecondary, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvActionButton(
                                    text = "Global",
                                    isActive = rom.overrideFilter == null,
                                    fontSizeSp = 11,
                                    onClick = {
                                        scope.launch { romDao.updateGameOverrides(rom.id, rom.overrideScaling, null) }
                                    }
                                )
                                TvVideoFilter.entries.forEach { filter ->
                                    TvActionButton(
                                        text = filter.label,
                                        isActive = rom.overrideFilter == filter.name,
                                        fontSizeSp = 11,
                                        onClick = {
                                            scope.launch { romDao.updateGameOverrides(rom.id, rom.overrideScaling, filter.name) }
                                        }
                                    )
                                }
                            }
                        }

                        // Saved slot list
                        val occupied = detailSlots.filter { it.exists }
                        if (occupied.isNotEmpty()) {
                            Text(text = "Gespeicherte Spielstände (${occupied.size})", color = TvColors.TextSecondary, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                occupied.forEach { slot ->
                                    TvActionButton(
                                        text = "${slot.label} · ${slot.formattedTime}",
                                        fontSizeSp = 11,
                                        onClick = { startRom(rom, slot.slot) }
                                    )
                                }
                            }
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
                            text = "„${rom.title}“ wird aus der Bibliothek entfernt. Lokale Backup-Spielstände in FireNES-TV/Saves bleiben für APK-Updates erhalten.",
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
                                        saveManager.deleteAllForRom(rom.id, keepExternalBackup = true)
                                        coverManager.deleteCoverForRom(rom.id)
                                        runCatching { File(rom.localPath).delete() }
                                        romDao.delete(rom)
                                        savesRefreshTick++
                                        coverRefreshTick++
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

            // Explicit Fire TV App Exit confirmation overlay
            if (pendingExitApp) {
                val exitConfirmFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    delay(60)
                    runCatching { exitConfirmFocus.requestFocus() }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xD90B0D11)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .background(TvColors.Card, RoundedCornerShape(18.dp))
                            .border(1.dp, TvColors.Danger, RoundedCornerShape(18.dp))
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(text = "FireNES TV beenden?", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Die App wird vollständig geschlossen. Alle gespeicherten Spielstände bleiben erhalten.",
                            color = TvColors.TextSecondary,
                            fontSize = 14.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvActionButton(
                                text = "Jetzt beenden",
                                isDanger = true,
                                modifier = Modifier.focusRequester(exitConfirmFocus),
                                onClick = {
                                    pendingExitApp = false
                                    onExitApp()
                                }
                            )
                            TvActionButton(
                                text = "Abbrechen",
                                isPrimary = true,
                                onClick = { pendingExitApp = false }
                            )
                        }
                    }
                }
            }

            // On-screen crash report overlay so any Fire OS crash shows the exact cause on next launch
            activeCrashReport?.let { report ->
                val dismissFocus = remember { FocusRequester() }
                LaunchedEffect(report) {
                    delay(80)
                    runCatching { dismissFocus.requestFocus() }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xEB0B0D11)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .background(TvColors.Card, RoundedCornerShape(18.dp))
                            .border(1.dp, TvColors.Danger, RoundedCornerShape(18.dp))
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Fehlerbericht vom letzten Absturz",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Falls die App erneut geschlossen wurde, sende bitte ein Foto dieser Meldung:",
                            color = TvColors.TextSecondary,
                            fontSize = 13.sp
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .background(Color(0xFF0A0D12), RoundedCornerShape(10.dp))
                                .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(10.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Text(
                                text = report,
                                color = Color(0xFFFCA5A5),
                                fontSize = 11.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvActionButton(
                                text = "Schließen & Weiter",
                                isPrimary = true,
                                modifier = Modifier.focusRequester(dismissFocus),
                                onClick = {
                                    activeCrashReport = null
                                    onDismissCrashReport()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
