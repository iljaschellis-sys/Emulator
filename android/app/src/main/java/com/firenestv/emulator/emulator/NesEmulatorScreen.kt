package com.firenestv.emulator.emulator

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.firenestv.emulator.data.RomEntity
import com.firenestv.emulator.data.TvEmulatorSettings
import com.firenestv.emulator.data.TvScalingMode
import com.firenestv.emulator.data.TvVideoFilter
import com.firenestv.emulator.input.GamepadMapper
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.ShaderConfig
import java.io.File

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NesEmulatorScreen(
    rom: RomEntity,
    settings: TvEmulatorSettings,
    onUpdateSettings: ((TvEmulatorSettings) -> TvEmulatorSettings) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var paused by remember { mutableStateOf(false) }
    var retroViewRef by remember { mutableStateOf<GLRetroView?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }

    val saveDir = remember(rom.id) {
        File(context.filesDir, "saves/${rom.id}").apply { mkdirs() }
    }

    fun saveSlot(slot: Int) {
        val view = retroViewRef ?: return
        runCatching {
            val state = view.serializeState()
            File(saveDir, "slot_$slot.state").writeBytes(state)
            feedback = if (slot == 0) "Auto-Save gespeichert" else "Slot $slot gespeichert"
        }.onFailure {
            feedback = "Speichern fehlgeschlagen"
        }
    }

    fun loadSlot(slot: Int) {
        val view = retroViewRef ?: return
        val file = File(saveDir, "slot_$slot.state")
        if (!file.exists()) {
            feedback = "Slot $slot ist leer"
            return
        }
        runCatching {
            view.unserializeState(file.readBytes())
            paused = false
            feedback = if (slot == 0) "Auto-Save geladen" else "Slot $slot geladen"
        }.onFailure {
            feedback = "Laden fehlgeschlagen"
        }
    }

    DisposableEffect(rom.id) {
        onDispose {
            if (settings.autoSaveOnExit) {
                saveSlot(0)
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
            .background(Color.Black)
            .onPreviewKeyEvent { composeKeyEvent ->
                val nativeEvent = composeKeyEvent.nativeKeyEvent
                if (GamepadMapper.isPauseMenuTrigger(nativeEvent.keyCode)) {
                    if (composeKeyEvent.type == KeyEventType.KeyDown) {
                        paused = !paused
                        retroViewRef?.frameSpeed = if (paused) 0 else 1
                    }
                    return@onPreviewKeyEvent true
                }
                if (paused) return@onPreviewKeyEvent false

                val mapped = GamepadMapper.mapToRetroKeyCode(nativeEvent.keyCode, settings)
                if (mapped != null) {
                    val action = when (composeKeyEvent.type) {
                        KeyEventType.KeyDown -> KeyEvent.ACTION_DOWN
                        KeyEventType.KeyUp -> KeyEvent.ACTION_UP
                        else -> return@onPreviewKeyEvent false
                    }
                    retroViewRef?.sendKeyEvent(action, mapped, 0)
                    return@onPreviewKeyEvent true
                }
                false
            },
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

        if (paused) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC0B0D11)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .background(Color(0xFF141923), RoundedCornerShape(20.dp))
                        .padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    Text(text = "${rom.title} — Pausenmenü", color = Color.White)
                    feedback?.let { Text(text = it, color = Color(0xFFEF4444)) }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = {
                            paused = false
                            retroViewRef?.frameSpeed = 1
                        }) { Text("Fortsetzen") }

                        Button(onClick = {
                            retroViewRef?.reset()
                            paused = false
                        }) { Text("Neustart") }

                        Button(onClick = {
                            onUpdateSettings { it.copy(audioEnabled = !it.audioEnabled) }
                        }) { Text(if (settings.audioEnabled) "Audio: Ein" else "Audio: Aus") }

                        Button(onClick = {
                            if (settings.autoSaveOnExit) saveSlot(0)
                            onExit()
                        }) { Text("Beenden") }
                    }

                    Text(text = "Save States (Auto-Save & Slots 1–4)", color = Color(0xFFCBD5E1))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        (0..4).forEach { slot ->
                            val label = if (slot == 0) "Auto" else "Slot $slot"
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { saveSlot(slot) }) { Text("$label speichern") }
                                Button(onClick = { loadSlot(slot) }) { Text("$label laden") }
                            }
                        }
                    }
                }
            }
        }
    }
}
