package com.firenestv.emulator.ui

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.firenestv.emulator.data.AppDatabase
import com.firenestv.emulator.data.RomEntity
import com.firenestv.emulator.data.SettingsRepository
import com.firenestv.emulator.data.TvEmulatorSettings
import com.firenestv.emulator.data.TvScalingMode
import com.firenestv.emulator.data.TvVideoFilter
import com.firenestv.emulator.emulator.NesEmulatorScreen
import com.firenestv.emulator.rom.RomImportSummary
import com.firenestv.emulator.rom.RomImporter
import kotlinx.coroutines.launch

enum class TvMenuSection(val title: String) {
    LIBRARY("Spielebibliothek"),
    IMPORT("ZIP-ROM importieren"),
    RECENT("Letzte Spiele"),
    FAVORITES("Favoriten"),
    SETTINGS("Einstellungen"),
    ABOUT("Über die App")
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MainTvApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }
    val romDao = remember { db.romDao() }
    val importer = remember { RomImporter(context, romDao) }
    val settingsRepo = remember { SettingsRepository(context) }

    val allRoms by romDao.observeAllByName().collectAsState(initial = emptyList())
    val recentRoms by romDao.observeRecent().collectAsState(initial = emptyList())
    val favoriteRoms by romDao.observeFavorites().collectAsState(initial = emptyList())
    val settings by settingsRepo.settingsFlow.collectAsState(initial = TvEmulatorSettings())

    var activeSection by remember { mutableStateOf(TvMenuSection.LIBRARY) }
    var activeRom by remember { mutableStateOf<RomEntity?>(null) }
    var importSummary by remember { mutableStateOf<RomImportSummary?>(null) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        scope.launch {
            var imported = 0
            val dupes = mutableListOf<String>()
            val invalid = mutableListOf<String>()
            for (uri in uris) {
                val res = importer.importUri(uri)
                imported += res.importedCount
                dupes.addAll(res.duplicateNames)
                invalid.addAll(res.invalidNames)
            }
            importSummary = RomImportSummary(imported, dupes, invalid)
        }
    }

    if (activeRom != null) {
        NesEmulatorScreen(
            rom = activeRom!!,
            settings = settings,
            onUpdateSettings = { transform -> scope.launch { settingsRepo.update(transform) } },
            onExit = { activeRom = null }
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
                    onClick = { activeSection = section },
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
                                    Column(
                                        modifier = Modifier
                                            .background(Color(0xFF141923), RoundedCornerShape(16.dp))
                                            .padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(text = rom.title, color = Color.White, fontSize = 18.sp)
                                        Text(
                                            text = "${rom.mapperName} · ${rom.sizeBytes / 1024} KB",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 13.sp
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = {
                                                scope.launch {
                                                    romDao.markPlayed(rom.id, System.currentTimeMillis())
                                                    activeRom = rom
                                                }
                                            }) { Text("Starten") }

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
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Text(text = "ZIP-ROM importieren", color = Color.White, fontSize = 28.sp)
                        Text(
                            text = "Wähle einzelne .nes-ROMs oder ZIP-Archive über das Android Storage Access Framework aus. Mehrfache ROMs in einem ZIP werden automatisch erkannt und Duplikate per SHA-256 übersprungen.",
                            color = Color(0xFF94A3B8),
                            fontSize = 16.sp
                        )
                        Button(onClick = {
                            openDocumentLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        }) {
                            Text("ROM-Dateien oder ZIP-Archiv auswählen", fontSize = 16.sp)
                        }
                        importSummary?.let { s ->
                            Text(
                                text = "Importiert: ${s.importedCount} · Duplikate: ${s.duplicateNames.size} · Ungültig: ${s.invalidNames.size}",
                                color = Color(0xFF4ADE80),
                                fontSize = 16.sp
                            )
                        }
                    }
                }

                TvMenuSection.SETTINGS -> {
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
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
                    }
                }

                TvMenuSection.ABOUT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(text = "Über FireNES TV", color = Color.White, fontSize = 28.sp)
                        Text(
                            text = "Nativer NES-Emulator für Amazon Fire TV und Android TV, entwickelt in Kotlin & Jetpack Compose for TV mit dem Open-Source-Kern LibretroDroid / FCEUmm.",
                            color = Color(0xFFCBD5E1),
                            fontSize = 16.sp
                        )
                        Text(
                            text = "Rechtlicher Hinweis: Diese App enthält keine urheberrechtlich geschützten ROMs. Nutzer importieren ausschließlich eigene legale Sicherheitskopien oder Homebrew-ROMs.",
                            color = Color(0xFF94A3B8),
                            fontSize = 15.sp
                        )
                    }
                }
            }
        }
    }
}
