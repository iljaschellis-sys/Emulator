package com.firenestv.emulator.emulator

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.PixelCopy
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
import com.firenestv.emulator.input.DirectionalInputMerger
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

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

/**
 * Best-effort save-state preview thumbnail capture using Android PixelCopy (API 26+).
 * Returns null cleanly on API 25 or if a GPU driver refuses copyback.
 */
private suspend fun capturePreviewThumbnail(view: GLRetroView): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    if (view.width <= 0 || view.height <= 0) return null

    return withTimeoutOrNull(450L) {
        suspendCancellableCoroutine { cont ->
            runCatching {
                val bmp = Bitmap.createBitmap(160, 150, Bitmap.Config.ARGB_8888)
                val handler = Handler(Looper.getMainLooper())
                PixelCopy.request(view, bmp, { result ->
                    if (cont.isActive) {
                        if (result == PixelCopy.SUCCESS) {
                            cont.resume(bmp)
                        } else {
                            bmp.recycle()
                            cont.resume(null)
                        }
                    } else {
                        bmp.recycle()
                    }
                }, handler)
            }.onFailure {
                if (cont.isActive) cont.resume(null)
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
    onExit: (sessionDurationMs: Long) -> Unit
) {
    val context = LocalContext.current
    val hostLifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val saveManager = remember(context) { SaveStateManager(context) }

    val retroLifecycleOwner = remember(rom.id) { ScopedRetroLifecycleOwner() }
    // Separate direction & button trackers for Spieler 1 (port 0) and Spieler 2 (port 1)
    val directionMergers = remember(rom.id) { arrayOf(DirectionalInputMerger(), DirectionalInputMerger()) }
    val heldNonDirKeys = remember(rom.id) { arrayOf(mutableSetOf<Int>(), mutableSetOf<Int>()) }
    val connectedControllers by EmulatorInputBridge.connectedControllers.collectAsState()

    val effectiveScaling = rom.effectiveScaling(settings.scalingMode)
    val effectiveFilter = rom.effectiveFilter(settings.videoFilter)

    var paused by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var retroViewRef by remember { mutableStateOf<GLRetroView?>(null) }
    val lastAppliedShader = remember(rom.id) { arrayOf<TvVideoFilter?>(null) }
    var toastText by remember { mutableStateOf<String?>(null) }
    var toastIsError by remember { mutableStateOf(false) }
    var slots by remember(rom.id) { mutableStateOf(saveManager.listSlots(rom.id, rom.sha256)) }
    var pendingAutoLoad by remember(rom.id, autoLoadSlot) { mutableStateOf(autoLoadSlot) }
    var coreError by remember { mutableStateOf<String?>(null) }
    var hasAutoSavedOnExit by remember(rom.id) { mutableStateOf(false) }
    var isDestroyed by remember(rom.id) { mutableStateOf(false) }
    var liveFps by remember { mutableStateOf(60) }

    // Active gameplay playtime accumulator (excludes paused time)
    val sessionAccumMs = remember(rom.id) { longArrayOf(0L) }
    val activeSegmentStart = remember(rom.id) { longArrayOf(SystemClock.elapsedRealtime()) }

    val resumeFocusRequester = remember { FocusRequester() }

    fun pauseTimer() {
        val started = activeSegmentStart[0]
        if (started > 0L) {
            sessionAccumMs[0] += (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
            activeSegmentStart[0] = 0L
        }
    }

    fun resumeTimer() {
        if (activeSegmentStart[0] == 0L) {
            activeSegmentStart[0] = SystemClock.elapsedRealtime()
        }
    }

    fun totalSessionDurationMs(): Long {
        val running = activeSegmentStart[0]
        val extra = if (running > 0L) (SystemClock.elapsedRealtime() - running).coerceAtLeast(0L) else 0L
        return sessionAccumMs[0] + extra
    }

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

    // Live FPS monitor using Choreographer when enabled in Settings
    DisposableEffect(settings.showFps, paused, isExiting, isDestroyed) {
        if (!settings.showFps || paused || isExiting || isDestroyed) {
            onDispose { }
        } else {
            val choreographer = Choreographer.getInstance()
            var frameCount = 0
            var windowStartNs = System.nanoTime()
            val callback = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    frameCount++
                    val elapsedNs = frameTimeNanos - windowStartNs
                    if (elapsedNs >= 1_000_000_000L) {
                        liveFps = ((frameCount * 1_000_000_000L) / elapsedNs).toInt().coerceIn(0, 120)
                        frameCount = 0
                        windowStartNs = frameTimeNanos
                    }
                    choreographer.postFrameCallback(this)
                }
            }
            choreographer.postFrameCallback(callback)
            onDispose {
                choreographer.removeFrameCallback(callback)
            }
        }
    }

    fun releasePortInputs(port: Int) {
        val view = retroViewRef
        val safePort = port.coerceIn(0, 1)
        val heldDirs = directionMergers[safePort].clearAll()
        val heldBtns = heldNonDirKeys[safePort].toSet()
        heldNonDirKeys[safePort].clear()
        if (view != null) {
            (heldBtns + heldDirs).forEach { code ->
                runCatching { view.sendKeyEvent(KeyEvent.ACTION_UP, code, safePort) }
            }
        }
    }

    fun releaseAllHeldInputs() {
        releasePortInputs(0)
        releasePortInputs(1)
    }

    fun refreshSlots() {
        slots = saveManager.listSlots(rom.id, rom.sha256)
    }

    fun teardownRetroViewSafely() {
        if (isDestroyed) return
        isDestroyed = true
        pauseTimer()
        EmulatorInputBridge.onEmulatorKeyEvent = null
        EmulatorInputBridge.onEmulatorMotionEvent = null
        EmulatorInputBridge.onControllerDisconnected = null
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
        return withTimeoutOrNull(1800L) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = view.serializeState()
                    if (bytes.isNotEmpty()) bytes else null
                }.getOrNull()
            }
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
            val thumb = capturePreviewThumbnail(view)
            val res = saveManager.writeSlot(
                romId = rom.id,
                slot = slot,
                bytes = bytes,
                romSha256 = rom.sha256,
                thumbnail = thumb
            )
            thumb?.recycle()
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
            val res = saveManager.readSlot(rom.id, slot, rom.sha256)
            res.onSuccess { loaded ->
                runCatching {
                    view.unserializeState(loaded.bytes)
                    if (closeMenu) {
                        paused = false
                        resumeTimer()
                        view.frameSpeed = 1
                    }
                    val suffix = when {
                        loaded.restoredFromExternal -> " (aus lokalem Backup wiederhergestellt)"
                        loaded.recoveredFromBackup -> " (Backup wiederhergestellt)"
                        else -> ""
                    }
                    showToast("✓ $label geladen$suffix")
                }.onFailure {
                    showToast("Spielstand konnte nicht geladen werden", isError = true)
                }
            }.onFailure { err ->
                showToast(err.localizedMessage ?: "$label ist leer", isError = true)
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
            pauseTimer()
            refreshSlots()
        } else {
            resumeTimer()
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
     * 3. Performs at most ONE safe Auto-Save (with backup & timeout guard)
     * 4. Destroys GLRetroView via its isolated LifecycleRegistry (zero leak onto MainActivity)
     * 5. Returns cleanly to the Fire TV Library with session playtime
     */
    fun exitGameSafely(saveBeforeExit: Boolean = settings.autoSaveOnExit) {
        if (isExiting) return
        isExiting = true
        paused = true
        pauseTimer()
        val elapsedMs = totalSessionDurationMs()
        EmulatorInputBridge.onEmulatorKeyEvent = null
        EmulatorInputBridge.onEmulatorMotionEvent = null
        EmulatorInputBridge.onControllerDisconnected = null
        releaseAllHeldInputs()

        val view = retroViewRef
        if (view != null) {
            runCatching { view.audioEnabled = false }
            runCatching { view.frameSpeed = 0 }
        }

        scope.launch {
            if (saveBeforeExit && !hasAutoSavedOnExit && view != null && coreError == null) {
                hasAutoSavedOnExit = true
                val bytes = captureStateSafely(view)
                if (bytes != null) {
                    val thumb = capturePreviewThumbnail(view)
                    saveManager.writeSlot(
                        romId = rom.id,
                        slot = 0,
                        bytes = bytes,
                        romSha256 = rom.sha256,
                        thumbnail = thumb
                    )
                    thumb?.recycle()
                }
            }
            delay(80)
            teardownRetroViewSafely()
            onExit(elapsedMs)
        }
    }

    // Mirror host Activity pause/resume into the isolated GLRetroView lifecycle
    DisposableEffect(hostLifecycleOwner, rom.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (isExiting || isDestroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (!paused) resumeTimer()
                    retroLifecycleOwner.moveTo(Lifecycle.State.RESUMED)
                }
                Lifecycle.Event.ON_START -> retroLifecycleOwner.moveTo(Lifecycle.State.STARTED)
                Lifecycle.Event.ON_PAUSE -> {
                    releaseAllHeldInputs()
                    pauseTimer()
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
            EmulatorInputBridge.onControllerDisconnected = null
        } else {
            EmulatorInputBridge.onControllerDisconnected = { _, freedPort ->
                if (freedPort != null) {
                    releasePortInputs(freedPort)
                    showToast("Spieler ${freedPort + 1} Controller getrennt", isError = true)
                } else {
                    releaseAllHeldInputs()
                    showToast("Controller getrennt – Eingaben zurückgesetzt", isError = true)
                }
            }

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
                        val port = EmulatorInputBridge.playerAssigner.portForDevice(
                            deviceId = event.deviceId,
                            isExternalGamepad = GamepadMapper.isExternalGamepadSource(event.source)
                        ).coerceIn(0, 1)
                        val view = retroViewRef
                        if (view != null && !isDestroyed) {
                            if (GamepadMapper.isDirectional(mapped)) {
                                if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                                    val isDown = event.action == KeyEvent.ACTION_DOWN
                                    val (shouldEmit, emitDown) = directionMergers[port].onKey(mapped, isDown)
                                    if (shouldEmit) {
                                        val act = if (emitDown) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
                                        runCatching { view.sendKeyEvent(act, mapped, port) }
                                    }
                                }
                            } else {
                                when (event.action) {
                                    KeyEvent.ACTION_DOWN -> {
                                        if (event.repeatCount == 0 && heldNonDirKeys[port].add(mapped)) {
                                            runCatching { view.sendKeyEvent(KeyEvent.ACTION_DOWN, mapped, port) }
                                        }
                                    }
                                    KeyEvent.ACTION_UP -> {
                                        if (heldNonDirKeys[port].remove(mapped)) {
                                            runCatching { view.sendKeyEvent(KeyEvent.ACTION_UP, mapped, port) }
                                        }
                                    }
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
                    val port = EmulatorInputBridge.playerAssigner.portForDevice(
                        deviceId = motionEvent.deviceId,
                        isExternalGamepad = GamepadMapper.isExternalGamepadSource(motionEvent.source)
                    ).coerceIn(0, 1)
                    val view = retroViewRef
                    val activeDirs = GamepadMapper.extractDirections(motionEvent, settings.axisDeadzone)
                    val (newlyPressed, newlyReleased) = directionMergers[port].updateMotion(activeDirs)

                    if (view != null) {
                        newlyReleased.forEach { dir ->
                            runCatching { view.sendKeyEvent(KeyEvent.ACTION_UP, dir, port) }
                        }
                        newlyPressed.forEach { dir ->
                            runCatching { view.sendKeyEvent(KeyEvent.ACTION_DOWN, dir, port) }
                        }
                    }
                    newlyPressed.isNotEmpty() || newlyReleased.isNotEmpty() || activeDirs.isNotEmpty()
                }
            }
        }

        onDispose {
            EmulatorInputBridge.onEmulatorKeyEvent = null
            EmulatorInputBridge.onEmulatorMotionEvent = null
            EmulatorInputBridge.onControllerDisconnected = null
        }
    }

    val shaderConfig = when (effectiveFilter) {
        TvVideoFilter.CRISP -> ShaderConfig.Default
        TvVideoFilter.CRT -> ShaderConfig.CRT
        TvVideoFilter.SMOOTH -> ShaderConfig.LCD
        TvVideoFilter.PHOSPHOR -> ShaderConfig.CRT
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val maxWPx = with(density) { maxWidth.toPx() }.toInt().coerceAtLeast(256)
        val maxHPx = with(density) { maxHeight.toPx() }.toInt().coerceAtLeast(240)
        val intScale = minOf(maxWPx / 256, maxHPx / 240).coerceAtLeast(1)

        val viewportModifier = when (effectiveScaling) {
            TvScalingMode.FOUR_THREE -> Modifier.fillMaxHeight().aspectRatio(4f / 3f)
            TvScalingMode.PIXEL_PERFECT -> Modifier.fillMaxHeight().aspectRatio(256f / 240f)
            TvScalingMode.INTEGER -> Modifier.size(
                width = with(density) { (256 * intScale).toDp() },
                height = with(density) { (240 * intScale).toDp() }
            )
            TvScalingMode.SIXTEEN_NINE -> Modifier.fillMaxSize()
        }

        if (!isDestroyed && coreError == null) {
            Box(modifier = viewportModifier) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx: Context ->
                        try {
                            val data = GLRetroViewData(ctx).apply {
                                coreFilePath = "libfceumm_libretro_android.so"
                                gameFilePath = rom.localPath
                                shader = shaderConfig
                                rumbleEventsEnabled = false
                                preferLowLatencyAudio = settings.lowLatencyAudio
                            }
                            GLRetroView(ctx, data).apply {
                                audioEnabled = settings.audioEnabled
                                lastAppliedShader[0] = effectiveFilter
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
                                if (lastAppliedShader[0] != effectiveFilter) {
                                    view.shader = shaderConfig
                                    lastAppliedShader[0] = effectiveFilter
                                }
                            }
                        }
                    }
                )

                // Distinct Phosphor-Röhre radial vignette & warm tube tint over CRT shader
                if (effectiveFilter == TvVideoFilter.PHOSPHOR) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color(0x0DFFB36B),
                                        Color(0x00000000),
                                        Color(0x55000000)
                                    )
                                )
                            )
                    )
                }
            }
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
                Text(text = "Fehler beim Starten des Spiels", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(text = err, color = TvColors.TextSecondary, fontSize = 14.sp)
                TvActionButton(
                    text = "Zurück zur Bibliothek",
                    isPrimary = true,
                    onClick = { exitGameSafely(saveBeforeExit = false) }
                )
            }
        }

        // Live FPS Counter (top-left) when enabled
        if (settings.showFps && !paused && !isExiting && coreError == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(20.dp)
                    .background(Color(0xB80B0D11), RoundedCornerShape(8.dp))
                    .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "$liveFps FPS" + if (effectiveScaling == TvScalingMode.INTEGER) " · ${intScale}×" else "",
                    color = if (liveFps >= 55) TvColors.Success else TvColors.Warning,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Subtle live toast feedback (Quick-Save, Quick-Load, Auto-Save, Controller disconnect)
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

        // Subtle bottom-right hint during active play
        if (settings.showControlsHint && !paused && !isExiting && coreError == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .background(Color(0x880B0D11), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Menü/Zurück: Pause · L1: Quick-Save · R1: Quick-Load",
                    color = Color(0xCCCBD5E1),
                    fontSize = 11.sp
                )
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
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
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
                        .fillMaxWidth(0.92f)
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
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Pause & Spielstände · ${rom.mapperName} · ${if (rom.isNes2) "NES 2.0" else "iNES"} · L1 Save · R1 Load",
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

                    if (connectedControllers.size >= 2) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val p1 = connectedControllers.firstOrNull { it.playerSlot == 0 }?.name ?: "–"
                            val p2 = connectedControllers.firstOrNull { it.playerSlot == 1 }?.name ?: "–"
                            Text(
                                text = "P1: $p1  ·  P2: $p2",
                                color = TvColors.Success,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TvActionButton(
                                text = "P1 ⇄ P2 tauschen",
                                fontSizeSp = 12,
                                onClick = {
                                    releaseAllHeldInputs()
                                    EmulatorInputBridge.swapPlayers()
                                    showToast("Spieler 1 und Spieler 2 getauscht")
                                }
                            )
                        }
                    }

                    Text(
                        text = "Spielstände (Auto-Save & Slots 1–4 · lokal & APK-Update-sicher)",
                        color = Color(0xFFE2E8F0),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        slots.forEach { info: SaveSlotInfo ->
                            val thumbBitmap = remember(info.thumbnailPath) {
                                saveManager.loadThumbnailBitmap(info.thumbnailPath)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TvColors.CardSubtle, RoundedCornerShape(12.dp))
                                    .border(1.dp, Color(0x12FFFFFF), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 64.dp, height = 48.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.Black),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (thumbBitmap != null) {
                                            Image(
                                                bitmap = thumbBitmap.asImageBitmap(),
                                                contentDescription = "Vorschau ${info.label}",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                text = if (info.exists) "OK" else "–",
                                                color = if (info.exists) TvColors.Success else TvColors.TextMuted,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    Column {
                                        Text(text = info.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                        val statusText = when {
                                            !info.exists -> "Leer"
                                            !info.isCompatible -> "Andere ROM-Version"
                                            info.storedExternally -> "${info.formattedTime} · Lokal gesichert"
                                            info.hasBackup -> "${info.formattedTime} · Backup geschützt"
                                            else -> "Belegt · ${info.formattedTime}"
                                        }
                                        val statusColor = when {
                                            !info.exists -> TvColors.TextMuted
                                            !info.isCompatible -> TvColors.Danger
                                            else -> TvColors.Success
                                        }
                                        Text(text = statusText, color = statusColor, fontSize = 12.sp)
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvActionButton(
                                        text = "Speichern",
                                        fontSizeSp = 13,
                                        onClick = { saveSlot(info.slot) }
                                    )
                                    if (info.exists && info.isCompatible) {
                                        TvActionButton(
                                            text = "Laden",
                                            isActive = true,
                                            fontSizeSp = 13,
                                            onClick = { loadSlot(info.slot) }
                                        )
                                    }
                                    if (info.exists) {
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
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = "Bildformat & Filter (global)", color = TvColors.TextSecondary, fontSize = 12.sp)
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
}
