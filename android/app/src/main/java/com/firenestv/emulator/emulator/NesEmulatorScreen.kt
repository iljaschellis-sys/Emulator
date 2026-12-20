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
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import com.firenestv.emulator.ui.TvActionButton
import com.firenestv.emulator.ui.TvColors
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.ShaderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Isolated LifecycleOwner for a single GLRetroView session.
 * Guarantees that native Libretro C++ / OpenGL / Oboe audio resources are cleanly
 * destroyed when closing a ROM (instead of leaking onto MainActivity's lifecycle).
 */
private class ScopedRetroLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    fun moveTo(state: Lifecycle.State) {
        runCatching {
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.currentState = state
            }
        }
    }

    fun destroySafely() {
        runCatching {
            if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                registry.currentState = Lifecycle.State.CREATED
            }
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }
}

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
    val hostLifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val saveManager = remember(context) { SaveStateManager(context) }

    // Isolated lifecycle exclusively for this game session
    val retroLifecycleOwner = remember(rom.id) { ScopedRetroLifecycleOwner() }

    var paused by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var retroViewRef by remember { mutableStateOf<GLRetroView?>(null) }
    val lastAppliedShader = remember(rom.id) { arrayOf<TvVideoFilter?>(null) }
    var toastText by remember { mutableStateOf<String?>(null) }
    var toastIsError by remember { mutableStateOf(false) }
    var slots by remember(rom.id) { mutableStateOf(saveManager.listSlots(rom.id)) }
    var pendingAutoLoad by remember(rom.id, autoLoadSlot) { mutableStateOf(autoLoadSlot) }
    var pressedRetroKeys by remember { mutableStateOf(setOf<Int>()) }
    var pressedMotionDirs by remember { mutableStateOf(setOf<Int>()) }
    var coreError by remember { mutableStateOf<String?>(null) }
    var hasAutoSavedOnExit by remember(rom.id) { mutableStateOf(false) }
    var isDestroyed by remember(rom.id) { mutableStateOf(false) }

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

    fun teardownRetroViewSafely() {
        if (isDestroyed) return
        isDestroyed = true
        EmulatorInputBridge.onEmulatorKeyEvent = null
        EmulatorInputBridge.onEmulatorMotionEvent = null
        releaseAllHeldInputs()
        val view = retroViewRef
        if (view != null) {
            runCatching { view.audioEnabled = false }
            runCatching { view.frameSpeed = 0 }
        }
        retroLifecycleOwner.destroySafely()
        if (view != null) {
            runCatching { retroLifecycleOwner.lifecycle.removeObserver(view) }
        }
        retroViewRef = null
    }

    suspend fun captureStateSafely(view: GLRetroView): ByteArray? {
        return withContext(Dispatchers.IO) {
            runCatching {
                val bytes = view.serializeState()
                if (bytes.isNotEmpty()) bytes else null
            }.getOrNull()
        }
    }

    fun saveSlot(slot: Int) {
        val view = retroViewRef ?: return
        if (isExiting || isDestroyed) return
        val label = if (slot == 0) "Auto-Save" else "Slot $slot"
        scope.launch {
            val bytes = captureStateSafely(view)
            if (bytes == null) {
                showToast("$label: Kein Spielstand verfügbar", isError = true)
                return@launch
            }
            val res = saveManager.writeSlot(rom.id, slot, bytes)
            refreshSlots()
            res.onSuccess {
                showToast("✓ Spielstand in $label gespeichert")
            }.onFailure { err ->
                showToast("Speichern fehlgeschlagen: ${err.localizedMessage ?: "Fehler"}", isError = true)
            }
        }
    }

    fun loadSlot(slot: Int, closeMenu: Boolean = true) {
        val view = retroViewRef ?: return
        if (isExiting || isDestroyed) return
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
        if (isExiting || isDestroyed) return
        if (nextPaused) {
            releaseAllHeldInputs()
            refreshSlots()
        }
        paused = nextPaused
        retroViewRef?.let { v ->
            runCatching { v.frameSpeed = if (nextPaused) 0 else 1 }
        }
    }

    /**
     * Crash-free single-shot exit flow:
     * 1. Guards against double-clicks / Back spam
     * 2. Stops audio and freezes emulation
     * 3. Performs at most ONE safe Auto-Save and waits until written to disk
     * 4. Destroys GLRetroView via its isolated LifecycleRegistry (zero leak onto MainActivity)
     * 5. Returns cleanly to the Fire TV Library
     */
    fun exitGameSafely(saveBeforeExit: Boolean = settings.autoSaveOnExit) {
        if (isExiting) return
        isExiting = true
        paused = true
        EmulatorInputBridge.onEmulatorKeyEvent = null
        EmulatorInputBridge.onEmulatorMotionEvent = null
        releaseAllHeldInputs()

        val view = retroViewRef
        if (view != null) {
            runCatching { view.audioEnabled = false }
            runCatching { view.frameSpeed = 0 }
        }

        scope.launch {
            if (saveBeforeExit && !hasAutoSavedOnExit && view != null && coreError == null) {
                hasAutoSavedOnExit = true
                val bytes = withTimeoutOrNull(1800L) {
                    captureStateSafely(view)
                }
                if (bytes != null) {
                    saveManager.writeSlot(rom.id, 0, bytes)
                }
            }
            // Wait briefly for any pending frame to settle before tearing down GL surface
            delay(80)
            teardownRetroViewSafely()
            onExit()
        }
    }

    // Mirror host Activity pause/resume into the isolated GLRetroView lifecycle
    DisposableEffect(hostLifecycleOwner, rom.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (isExiting || isDestroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> retroLifecycleOwner.moveTo(Lifecycle.State.RESUMED)
                Lifecycle.Event.ON_START -> retroLifecycleOwner.moveTo(Lifecycle.State.STARTED)
                Lifecycle.Event.ON_PAUSE -> {
                    releaseAllHeldInputs()
                    retroLifecycleOwner.moveTo(Lifecycle.State.STARTED)
                }
                Lifecycle.Event.ON_STOP -> retroLifecycleOwner.moveTo(Lifecycle.State.CREATED)
                Lifecycle.Event.ON_DESTROY -> teardownRetroViewSafely()
                else -> Unit
            }
        }
        hostLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            hostLifecycleOwner.lifecycle.removeObserver(observer)
            teardownRetroViewSafely()
        }
    }

    // Automatically restore requested save slot shortly after core starts
    LaunchedEffect(retroViewRef, pendingAutoLoad) {
        val targetSlot = pendingAutoLoad
        if (retroViewRef != null && targetSlot != null && !isExiting) {
            delay(650)
            loadSlot(targetSlot, closeMenu = true)
            pendingAutoLoad = null
        }
    }

    // Focus the "Fortsetzen" button immediately when opening the Pause menu
    LaunchedEffect(paused) {
        if (paused && !isExiting) {
            delay(90)
            runCatching { resumeFocusRequester.requestFocus() }
        }
    }

    // Register global Fire TV Remote & Bluetooth/USB Gamepad input handlers
    DisposableEffect(rom.id, settings, paused, isExiting, retroViewRef) {
        if (isExiting) {
            EmulatorInputBridge.onEmulatorKeyEvent = null
            EmulatorInputBridge.onEmulatorMotionEvent = null
        } else {
            EmulatorInputBridge.onEmulatorKeyEvent = { event ->
                val keyCode = event.keyCode
                if (GamepadMapper.isPauseMenuTrigger(keyCode)) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        setPausedState(!paused)
                    }
                    true
                } else if (paused) {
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
                        if (view != null && !isDestroyed) {
                            when (event.action) {
                                KeyEvent.ACTION_DOWN -> {
                                    if (event.repeatCount == 0) {
                                        pressedRetroKeys = pressedRetroKeys + mapped
                                        runCatching { view.sendKeyEvent(KeyEvent.ACTION_DOWN, mapped, 0) }
                                    }
                                }
                                KeyEvent.ACTION_UP -> {
                                    pressedRetroKeys = pressedRetroKeys - mapped
                                    runCatching { view.sendKeyEvent(KeyEvent.ACTION_UP, mapped, 0) }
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
                if (paused || isDestroyed) {
                    false
                } else {
                    val view = retroViewRef
                    val activeDirs = GamepadMapper.extractDirections(motionEvent)
                    val newlyPressed = activeDirs - pressedMotionDirs
                    val newlyReleased = pressedMotionDirs - activeDirs

                    if (view != null) {
                        newlyReleased.forEach { dir ->
                            runCatching { view.sendKeyEvent(KeyEvent.ACTION_UP, dir, 0) }
                        }
                        newlyPressed.forEach { dir ->
                            runCatching { view.sendKeyEvent(KeyEvent.ACTION_DOWN, dir, 0) }
                        }
                    }
                    pressedMotionDirs = activeDirs
                    newlyPressed.isNotEmpty() || newlyReleased.isNotEmpty() || activeDirs.isNotEmpty()
                }
            }
        }

        onDispose {
            EmulatorInputBridge.onEmulatorKeyEvent = null
            EmulatorInputBridge.onEmulatorMotionEvent = null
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
        if (!isDestroyed && coreError == null) {
            AndroidView(
                modifier = aspectModifier,
                factory = { ctx: Context ->
                    try {
                        val data = GLRetroViewData(ctx).apply {
                            coreFilePath = "libfceumm_libretro_android.so"
                            gameFilePath = rom.localPath
                            shader = shaderConfig
                            rumbleEventsEnabled = false
                            preferLowLatencyAudio = true
                        }
                        GLRetroView(ctx, data).apply {
                            audioEnabled = settings.audioEnabled
                            lastAppliedShader[0] = settings.videoFilter
                            retroLifecycleOwner.lifecycle.addObserver(this)
                            retroLifecycleOwner.moveTo(Lifecycle.State.RESUMED)
                            retroViewRef = this
                        }
                    } catch (t: Throwable) {
                        coreError = t.localizedMessage ?: "ROM konnte nicht gestartet werden."
                        android.view.View(ctx)
                    }
                },
                update = { view ->
                    if (view is GLRetroView && !isDestroyed && !isExiting) {
                        runCatching {
                            view.audioEnabled = settings.audioEnabled
                            view.frameSpeed = if (paused) 0 else 1
                            // Only rebuild OpenGL shader when user actually changes video filter
                            if (lastAppliedShader[0] != settings.videoFilter) {
                                view.shader = shaderConfig
                                lastAppliedShader[0] = settings.videoFilter
                            }
                        }
                    }
                }
            )
        }

        // Core error fallback with safe exit button
        coreError?.let { err ->
            Column(
                modifier = Modifier
                    .background(TvColors.Card, RoundedCornerShape(18.dp))
                    .border(1.dp, TvColors.Danger, RoundedCornerShape(18.dp))
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = "Fehler beim Starten des Spiels", color = Color.White, fontSize = 20.sp)
                Text(text = err, color = TvColors.TextSecondary, fontSize = 14.sp)
                TvActionButton(
                    text = "Zurück zur Bibliothek",
                    isPrimary = true,
                    onClick = { exitGameSafely(saveBeforeExit = false) }
                )
            }
        }

        // Subtle live toast feedback (Quick-Save, Quick-Load, Auto-Save)
        toastText?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp)
                    .background(
                        if (toastIsError) Color(0xE67F1D1D) else Color(0xEB151B26),
                        RoundedCornerShape(12.dp)
                    )
                    .border(
                        1.dp,
                        if (toastIsError) TvColors.Danger else TvColors.Success,
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(text = msg, color = Color.White, fontSize = 14.sp)
            }
        }

        // Clean saving/exiting curtain so teardown never flickers
        if (isExiting) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEE0B0D11)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (settings.autoSaveOnExit) {
                            "Spielstand wird gespeichert…"
                        } else {
                            "Spiel wird beendet…"
                        },
                        color = Color.White,
                        fontSize = 20.sp
                    )
                    Text(
                        text = "Kehre zur Spielebibliothek zurück",
                        color = TvColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        } else if (paused) {
            // Fire TV Remote & Gamepad Pause / Save-State Overlay
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xDF0B0D11)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.90f)
                        .background(TvColors.Card, RoundedCornerShape(22.dp))
                        .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(22.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = rom.title,
                            color = Color.White,
                            fontSize = 24.sp
                        )
                        Text(
                            text = "Pause & Spielstände · ${rom.mapperName} · L1 = Quick-Save · R1 = Quick-Load · Menü/Zurück = Pause",
                            color = TvColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvActionButton(
                            text = "Fortsetzen",
                            isPrimary = true,
                            onClick = { setPausedState(false) },
                            modifier = Modifier.focusRequester(resumeFocusRequester)
                        )

                        TvActionButton(
                            text = "Neustart",
                            onClick = {
                                runCatching { retroViewRef?.reset() }
                                setPausedState(false)
                                showToast("Spiel neu gestartet")
                            }
                        )

                        TvActionButton(
                            text = if (settings.audioEnabled) "Audio: Ein" else "Audio: Stumm",
                            isActive = settings.audioEnabled,
                            onClick = { onUpdateSettings { it.copy(audioEnabled = !it.audioEnabled) } }
                        )

                        TvActionButton(
                            text = if (settings.autoSaveOnExit) "Speichern & Beenden" else "Beenden",
                            isDanger = true,
                            onClick = { exitGameSafely(saveBeforeExit = settings.autoSaveOnExit) }
                        )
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
                                    .background(TvColors.CardSubtle, RoundedCornerShape(12.dp))
                                    .border(1.dp, Color(0x12FFFFFF), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(text = info.label, color = Color.White, fontSize = 15.sp)
                                    Text(
                                        text = if (info.exists) {
                                            "Belegt · ${info.formattedTime}"
                                        } else {
                                            "Leer"
                                        },
                                        color = if (info.exists) TvColors.Success else TvColors.TextMuted,
                                        fontSize = 12.sp
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvActionButton(
                                        text = "Speichern",
                                        fontSizeSp = 13,
                                        onClick = { saveSlot(info.slot) }
                                    )
                                    if (info.exists) {
                                        TvActionButton(
                                            text = "Laden",
                                            isActive = true,
                                            fontSizeSp = 13,
                                            onClick = { loadSlot(info.slot) }
                                        )
                                        TvActionButton(
                                            text = "Löschen",
                                            isDanger = true,
                                            fontSizeSp = 13,
                                            onClick = { deleteSlot(info.slot) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Live Video Scaling & Filter controls inside Pause menu
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvScalingMode.entries.forEach { mode ->
                            TvActionButton(
                                text = mode.label,
                                isActive = settings.scalingMode == mode,
                                fontSizeSp = 12,
                                onClick = { onUpdateSettings { it.copy(scalingMode = mode) } }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvVideoFilter.entries.forEach { filter ->
                            TvActionButton(
                                text = filter.label,
                                isActive = settings.videoFilter == filter,
                                fontSizeSp = 12,
                                onClick = { onUpdateSettings { it.copy(videoFilter = filter) } }
                            )
                        }
                    }
                }
            }
        }
    }
}
