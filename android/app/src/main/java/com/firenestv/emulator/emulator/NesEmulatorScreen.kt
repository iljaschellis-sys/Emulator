package com.firenestv.emulator.emulator

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.firenestv.emulator.data.RomEntity
import com.firenestv.emulator.data.SaveSlotInfo
import com.firenestv.emulator.data.SaveStateManager
import com.firenestv.emulator.data.TvEmulatorSettings
import com.firenestv.emulator.data.TvScalingMode
import com.firenestv.emulator.data.TvVideoFilter
import com.firenestv.emulator.input.EmulatorInputBridge
import com.firenestv.emulator.input.GamepadMapper
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.ShaderConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NesEmulatorScreen(
    rom: RomEntity,
    settings: TvEmulatorSettings,
    autoLoadSlot: Int? = null,
    onUpdateSettings: ((TvEmulatorSettings) -> TvEmulatorSettings) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val saveManager = remember(context) { SaveStateManager(context) }

    var paused by remember { mutableStateOf(false) }
    var retroViewRef by remember { mutableStateOf<GLRetroView?>(null) }
    var toastText by remember { mutableStateOf<String?>(null) }
    var toastIsError by remember { mutableStateOf(false) }
    var slots by remember(rom.id) { mutableStateOf(saveManager.listSlots(rom.id)) }
    var pendingAutoLoad by remember(rom.id, autoLoadSlot) { mutableStateOf(autoLoadSlot) }
    var pressedRetroKeys by remember { mutableStateOf(setOf<Int>()) }
    var pressedMotionDirs by remember { mutableStateOf(setOf<Int>()) }

    val resumeFocusRequester = remember { FocusRequester() }

    fun showToast(message: String, isError: Boolean = false) {
        toastText = message
        toastIsError = isError
    }

    LaunchedEffect(toastText) {
        if (toastText != null) {
            delay(2500)
            toastText = null
        }
    }

    fun releaseAllHeldInputs() {
        val view = retroViewRef ?: return
        (pressedRetroKeys + pressedMotionDirs).forEach { code ->
            runCatching { view.sendKeyEvent(KeyEvent.ACTION_UP, code, 0) }
        }
        pressedRetroKeys = emptySet()
        pressedMotionDirs = emptySet()
    }

    fun refreshSlots() {
        slots = saveManager.listSlots(rom.id)
    }

    fun saveSlot(slot: Int, silent: Boolean = false) {
        val view = retroViewRef ?: return
        val label = if (slot == 0) "Auto-Save" else "Slot $slot"
        runCatching {
            val stateBytes = view.serializeState()
            if (stateBytes.isEmpty()) {
                if (!silent) showToast("$label: Kein Spielstand verfügbar", isError = true)
                return
            }
            if (silent) {
                // Use an uncancelled IO scope so Auto-Save completes even as the screen closes
                CoroutineScope(Dispatchers.IO).launch {
                    saveManager.writeSlot(rom.id, slot, stateBytes)
                }
            } else {
                scope.launch {
                    val res = saveManager.writeSlot(rom.id, slot, stateBytes)
                    refreshSlots()
                    res.onSuccess {
                        showToast("✓ Spielstand in $label gespeichert")
                    }.onFailure { err ->
                        showToast("Speichern fehlgeschlagen: ${err.localizedMessage ?: "Fehler"}", isError = true)
                    }
                }
            }
        }.onFailure { err ->
            if (!silent) {
                showToast("Speichern fehlgeschlagen: ${err.localizedMessage ?: "Fehler"}", isError = true)
            }
        }
    }

    fun loadSlot(slot: Int, closeMenu: Boolean = true) {
        val view = retroViewRef ?: return
        val label = if (slot == 0) "Auto-Save" else "Slot $slot"
        scope.launch {
            val res = saveManager.readSlot(rom.id, slot)
            res.onSuccess { bytes ->
                runCatching {
                    view.unserializeState(bytes)
                    if (closeMenu) {
                        paused = false
                        view.frameSpeed = 1
                    }
                    showToast("✓ Spielstand aus $label geladen")
                }.onFailure {
                    showToast("Spielstand konnte nicht geladen werden", isError = true)
                }
            }.onFailure {
                showToast("$label ist leer", isError = true)
            }
        }
    }

    fun deleteSlot(slot: Int) {
        val label = if (slot == 0) "Auto-Save" else "Slot $slot"
        saveManager.deleteSlot(rom.id, slot)
        refreshSlots()
        showToast("$label gelöscht")
    }

    fun setPausedState(nextPaused: Boolean) {
        if (nextPaused) {
            releaseAllHeldInputs()
            refreshSlots()
        }
        paused = nextPaused
        retroViewRef?.frameSpeed = if (nextPaused) 0 else 1
    }

    // Automatically restore requested save slot shortly after core starts
    LaunchedEffect(retroViewRef, pendingAutoLoad) {
        val targetSlot = pendingAutoLoad
        if (retroViewRef != null && targetSlot != null) {
            delay(650)
            loadSlot(targetSlot, closeMenu = true)
            pendingAutoLoad = null
        }
    }

    // Focus the "Fortsetzen" button immediately when opening the Pause menu
    LaunchedEffect(paused) {
        if (paused) {
            delay(80)
            runCatching { resumeFocusRequester.requestFocus() }
        }
    }

    // Register global Fire TV Remote & Bluetooth/USB Gamepad input handlers
    DisposableEffect(rom.id, settings, paused, retroViewRef) {
        EmulatorInputBridge.onEmulatorKeyEvent = { event ->
            val keyCode = event.keyCode

            // Always allow Menu / Back / L2 / R2 to toggle Pause & Save Menu
            if (GamepadMapper.isPauseMenuTrigger(keyCode)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    setPausedState(!paused)
                }
                true
            } else if (paused) {
                // Let Compose TV focus handle D-Pad & OK inside the Pause Menu
                false
            } else if (GamepadMapper.isQuickSaveTrigger(keyCode)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    saveSlot(1)
                }
                true
            } else if (GamepadMapper.isQuickLoadTrigger(keyCode)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    loadSlot(1, closeMenu = true)
                }
                true
            } else {
                val mapped = GamepadMapper.mapToRetroKeyCode(keyCode, settings)
                if (mapped != null) {
                    val view = retroViewRef
                    if (view != null) {
                        when (event.action) {
                            KeyEvent.ACTION_DOWN -> {
                                if (event.repeatCount == 0) {
                                    pressedRetroKeys = pressedRetroKeys + mapped
                                    view.sendKeyEvent(KeyEvent.ACTION_DOWN, mapped, 0)
                                }
                            }
                            KeyEvent.ACTION_UP -> {
                                pressedRetroKeys = pressedRetroKeys - mapped
                                view.sendKeyEvent(KeyEvent.ACTION_UP, mapped, 0)
                            }
                        }
                    }
                    true
                } else {
                    false
                }
            }
        }

        EmulatorInputBridge.onEmulatorMotionEvent = { motionEvent ->
            if (paused) {
                false
            } else {
                val view = retroViewRef
                val activeDirs = GamepadMapper.extractDirections(motionEvent)
                val newlyPressed = activeDirs - pressedMotionDirs
                val newlyReleased = pressedMotionDirs - activeDirs

                if (view != null) {
                    newlyReleased.forEach { dir ->
                        view.sendKeyEvent(KeyEvent.ACTION_UP, dir, 0)
                    }
                    newlyPressed.forEach { dir ->
                        view.sendKeyEvent(KeyEvent.ACTION_DOWN, dir, 0)
                    }
                }
                pressedMotionDirs = activeDirs
                newlyPressed.isNotEmpty() || newlyReleased.isNotEmpty() || activeDirs.isNotEmpty()
            }
        }

        onDispose {
            EmulatorInputBridge.onEmulatorKeyEvent = null
            EmulatorInputBridge.onEmulatorMotionEvent = null
        }
    }

    // Auto-Save when pressing Home / switching app or leaving the game
    DisposableEffect(lifecycleOwner, rom.id, settings.autoSaveOnExit) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && settings.autoSaveOnExit) {
                releaseAllHeldInputs()
                saveSlot(0, silent = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (settings.autoSaveOnExit) {
                saveSlot(0, silent = true)
            }
        }
    }

    val aspectModifier = when (settings.scalingMode) {
        TvScalingMode.FOUR_THREE -> Modifier.fillMaxHeight().aspectRatio(4f / 3f)
        TvScalingMode.PIXEL_PERFECT, TvScalingMode.INTEGER -> Modifier.fillMaxHeight().aspectRatio(256f / 240f)
        TvScalingMode.SIXTEEN_NINE -> Modifier.fillMaxSize()
    }

    val shaderConfig = when (settings.videoFilter) {
        TvVideoFilter.CRISP -> ShaderConfig.Default
        TvVideoFilter.CRT -> ShaderConfig.CRT
        TvVideoFilter.SMOOTH -> ShaderConfig.LCD
        TvVideoFilter.PHOSPHOR -> ShaderConfig.CRT
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = aspectModifier,
            factory = { ctx: Context ->
                val data = GLRetroViewData(ctx).apply {
                    coreFilePath = "libfceumm_libretro_android.so"
                    gameFilePath = rom.localPath
                    shader = shaderConfig
                    rumbleEventsEnabled = false
                    preferLowLatencyAudio = true
                }
                GLRetroView(ctx, data).apply {
                    audioEnabled = settings.audioEnabled
                    lifecycleOwner.lifecycle.addObserver(this)
                    retroViewRef = this
                }
            },
            update = { view ->
                view.audioEnabled = settings.audioEnabled
                view.shader = shaderConfig
                view.frameSpeed = if (paused) 0 else 1
            }
        )

        // Subtle live toast feedback (Quick-Save, Quick-Load, Auto-Save)
        toastText?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp)
                    .background(
                        if (toastIsError) Color(0xE67F1D1D) else Color(0xE6141923),
                        RoundedCornerShape(12.dp)
                    )
                    .border(
                        1.dp,
                        if (toastIsError) Color(0xFFEF4444) else Color(0xFF22C55E),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(text = msg, color = Color.White, fontSize = 15.sp)
            }
        }

        // Fire TV Remote & Gamepad Pause / Save-State Overlay
        if (paused) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD90B0D11)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.88f)
                        .background(Color(0xFF141923), RoundedCornerShape(20.dp))
                        .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(20.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${rom.title} — Pause & Spielstände",
                            color = Color.White,
                            fontSize = 22.sp
                        )
                        Text(
                            text = "Fernbedienung: D-Pad · OK=A · Zurückspulen=B · Play/Pause=Start · Menü/Zurück=Pause  |  Gamepad: L1=Quick-Save · R1=Quick-Load",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { setPausedState(false) },
                            modifier = Modifier.focusRequester(resumeFocusRequester)
                        ) { Text("Fortsetzen") }

                        Button(onClick = {
                            retroViewRef?.reset()
                            setPausedState(false)
                            showToast("Spiel neu gestartet")
                        }) { Text("Neustart") }

                        Button(onClick = {
                            onUpdateSettings { it.copy(audioEnabled = !it.audioEnabled) }
                        }) { Text(if (settings.audioEnabled) "Audio: Ein" else "Audio: Stumm") }

                        Button(onClick = {
                            if (settings.autoSaveOnExit) {
                                saveSlot(0, silent = true)
                            }
                            onExit()
                        }) { Text("Speichern & Beenden") }
                    }

                    Text(
                        text = "Spielstände (Auto-Save & Slots 1–4)",
                        color = Color(0xFFE2E8F0),
                        fontSize = 16.sp
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        slots.forEach { info: SaveSlotInfo ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF0F131B), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(text = info.label, color = Color.White, fontSize = 15.sp)
                                    Text(
                                        text = if (info.exists) {
                                            "Gespeichert: ${info.formattedTime}"
                                        } else {
                                            "Leer"
                                        },
                                        color = if (info.exists) Color(0xFF4ADE80) else Color(0xFF64748B),
                                        fontSize = 12.sp
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { saveSlot(info.slot) }) {
                                        Text("Speichern")
                                    }
                                    if (info.exists) {
                                        Button(onClick = { loadSlot(info.slot) }) {
                                            Text("Laden")
                                        }
                                        Button(onClick = { deleteSlot(info.slot) }) {
                                            Text("Löschen")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvScalingMode.entries.forEach { mode ->
                            val marker = if (settings.scalingMode == mode) "● " else ""
                            Button(onClick = {
                                onUpdateSettings { it.copy(scalingMode = mode) }
                            }) { Text("$marker${mode.label}", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
}
