package com.firenestv.emulator.input

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.firenestv.emulator.data.TvEmulatorSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ConnectedControllerInfo(
    val id: Int,
    val name: String,
    val kind: String,
    val playerSlot: Int = 0 // 0 = Spieler 1, 1 = Spieler 2, -1 = nicht zugewiesen
)

/**
 * Pure Kotlin 2-player controller slot assigner.
 * Routes external gamepad deviceIds cleanly to Libretro port 0 (P1) and port 1 (P2),
 * supports swapping P1/P2, and handles Fire TV Remote fallback to P1.
 */
class PlayerSlotAssigner {
    private var slot0DeviceId: Int? = null
    private var slot1DeviceId: Int? = null

    fun syncDevices(deviceIds: List<Int>) {
        val active = deviceIds.toSet()
        if (slot0DeviceId != null && slot0DeviceId !in active) slot0DeviceId = null
        if (slot1DeviceId != null && slot1DeviceId !in active) slot1DeviceId = null

        for (id in deviceIds) {
            if (id == slot0DeviceId || id == slot1DeviceId) continue
            if (slot0DeviceId == null) {
                slot0DeviceId = id
            } else if (slot1DeviceId == null) {
                slot1DeviceId = id
            }
        }
    }

    /**
     * Returns Libretro player port: 0 for Spieler 1, 1 for Spieler 2.
     * Non-gamepad devices (e.g. Fire TV Remote) default to Spieler 1 (port 0).
     */
    fun portForDevice(deviceId: Int, isExternalGamepad: Boolean): Int {
        if (deviceId == slot0DeviceId) return 0
        if (deviceId == slot1DeviceId) return 1
        if (!isExternalGamepad) return 0

        // Dynamically assign newly seen gamepad during gameplay
        if (slot0DeviceId == null) {
            slot0DeviceId = deviceId
            return 0
        }
        if (slot1DeviceId == null) {
            slot1DeviceId = deviceId
            return 1
        }
        return 0
    }

    fun assignedSlotOf(deviceId: Int): Int = when (deviceId) {
        slot0DeviceId -> 0
        slot1DeviceId -> 1
        else -> -1
    }

    fun onDeviceRemoved(deviceId: Int): Int? {
        return when (deviceId) {
            slot0DeviceId -> {
                slot0DeviceId = null
                0
            }
            slot1DeviceId -> {
                slot1DeviceId = null
                1
            }
            else -> null
        }
    }

    fun swapPlayers() {
        val prev0 = slot0DeviceId
        slot0DeviceId = slot1DeviceId
        slot1DeviceId = prev0
    }

    fun assignments(): Pair<Int?, Int?> = slot0DeviceId to slot1DeviceId
}

/**
 * Global input bridge between MainActivity and the currently active Compose screen.
 * Guarantees that Fire TV Remote keys, Bluetooth/USB Gamepad buttons, D-Pad hat switches,
 * and analog sticks always reach the emulator regardless of Compose focus state.
 */
object EmulatorInputBridge {
    @Volatile
    var onEmulatorKeyEvent: ((KeyEvent) -> Boolean)? = null

    @Volatile
    var onEmulatorMotionEvent: ((MotionEvent) -> Boolean)? = null

    @Volatile
    var onCaptureKey: ((Int) -> Boolean)? = null

    @Volatile
    var onControllerDisconnected: ((deviceId: Int, freedPort: Int?) -> Unit)? = null

    val playerAssigner = PlayerSlotAssigner()

    private val _connectedControllers = MutableStateFlow<List<ConnectedControllerInfo>>(emptyList())
    val connectedControllers: StateFlow<List<ConnectedControllerInfo>> = _connectedControllers.asStateFlow()

    fun updateControllers(list: List<ConnectedControllerInfo>) {
        _connectedControllers.value = list
    }

    fun swapPlayers() {
        playerAssigner.swapPlayers()
        _connectedControllers.value = _connectedControllers.value.map { ctrl ->
            ctrl.copy(playerSlot = playerAssigner.assignedSlotOf(ctrl.id))
        }
    }
}

/**
 * Observes hot-plugged Bluetooth / USB / Xbox / PlayStation gamepads in real time
 * and keeps Spieler 1 / Spieler 2 port assignments synchronized.
 */
class ControllerMonitor(context: Context) {
    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager

    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refresh()
        override fun onInputDeviceRemoved(deviceId: Int) {
            val freedPort = EmulatorInputBridge.playerAssigner.onDeviceRemoved(deviceId)
            EmulatorInputBridge.onControllerDisconnected?.invoke(deviceId, freedPort)
            refresh()
        }
        override fun onInputDeviceChanged(deviceId: Int) = refresh()
    }

    fun start() {
        runCatching { refresh() }
        runCatching { inputManager?.registerInputDeviceListener(listener, null) }
    }

    fun stop() {
        runCatching { inputManager?.unregisterInputDeviceListener(listener) }
    }

    fun refresh() {
        runCatching {
            val mgr = inputManager ?: return@runCatching
            val devices: List<InputDevice> = runCatching {
                mgr.inputDeviceIds
                    .toList()
                    .mapNotNull { id: Int -> mgr.getInputDevice(id) }
                    .filter { device: InputDevice ->
                        !device.isVirtual &&
                            device.id > 0 &&
                            (
                                (device.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                                    (device.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                                )
                    }
            }.getOrDefault(emptyList<InputDevice>())

            EmulatorInputBridge.playerAssigner.syncDevices(devices.map { it.id })

            val detected = devices.map { device ->
                ConnectedControllerInfo(
                    id = device.id,
                    name = device.name?.trim().orEmpty().ifEmpty { "Gamepad #${device.id}" },
                    kind = classifyController(device.name.orEmpty()),
                    playerSlot = EmulatorInputBridge.playerAssigner.assignedSlotOf(device.id)
                )
            }.sortedBy { if (it.playerSlot >= 0) it.playerSlot else 99 }

            EmulatorInputBridge.updateControllers(detected)
        }
    }

    private fun classifyController(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.contains("xbox") || lower.contains("x-box") -> "Xbox"
            lower.contains("playstation") || lower.contains("dualshock") ||
                lower.contains("dualsense") || lower.contains("sony") -> "PlayStation"
            lower.contains("8bitdo") -> "8BitDo"
            lower.contains("amazon") || lower.contains("fire") -> "Fire TV"
            else -> "Gamepad"
        }
    }
}

/**
 * Pure Kotlin direction state merger.
 * Prevents duplicate / flickering / stuck NES directions when a Bluetooth controller
 * emits BOTH KeyEvent.KEYCODE_DPAD_* AND MotionEvent.AXIS_HAT_X/Y for the same press.
 */
class DirectionalInputMerger {
    private val keyHeld = mutableSetOf<Int>()
    private val motionHeld = mutableSetOf<Int>()

    private fun combined(): Set<Int> = keyHeld + motionHeld

    fun onKey(retroDir: Int, isDown: Boolean): Pair<Boolean, Boolean> {
        val wasActive = combined().contains(retroDir)
        if (isDown) keyHeld.add(retroDir) else keyHeld.remove(retroDir)
        val isActive = combined().contains(retroDir)
        return when {
            !wasActive && isActive -> true to true   // emit DOWN
            wasActive && !isActive -> true to false  // emit UP
            else -> false to isActive                // suppress duplicate
        }
    }

    fun updateMotion(activeDirs: Set<Int>): Pair<Set<Int>, Set<Int>> {
        val before = combined()
        motionHeld.clear()
        motionHeld.addAll(activeDirs)
        val after = combined()
        val newlyPressed = after - before
        val newlyReleased = before - after
        return newlyPressed to newlyReleased
    }

    fun clearAll(): Set<Int> {
        val held = combined()
        keyHeld.clear()
        motionHeld.clear()
        return held
    }
}

/**
 * Translates Fire TV Remote keys, Bluetooth/USB Gamepad buttons, and MotionEvent axes
 * into standardized Libretro NES controller keycodes.
 */
object GamepadMapper {
    private val DIRECTIONAL_KEYCODES = setOf(
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT
    )

    fun isDirectional(retroKeyCode: Int): Boolean = retroKeyCode in DIRECTIONAL_KEYCODES

    fun isExternalGamepadSource(source: Int): Boolean {
        return (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    fun mapToRetroKeyCode(keyCode: Int, settings: TvEmulatorSettings): Int? {
        // Explicit user remappings always take highest priority
        return when (keyCode) {
            settings.keyA -> KeyEvent.KEYCODE_BUTTON_A
            settings.keyB -> KeyEvent.KEYCODE_BUTTON_B
            settings.keyStart -> KeyEvent.KEYCODE_BUTTON_START
            settings.keySelect -> KeyEvent.KEYCODE_BUTTON_SELECT

            // D-Pad (Fire TV Remote & Controllers)
            KeyEvent.KEYCODE_DPAD_UP -> KeyEvent.KEYCODE_DPAD_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT

            // Fire TV Remote default NES buttons
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_BUTTON_A

            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_B

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_BUTTON_START -> KeyEvent.KEYCODE_BUTTON_START

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_MODE -> KeyEvent.KEYCODE_BUTTON_SELECT

            // Standard Gamepad face buttons
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_C -> KeyEvent.KEYCODE_BUTTON_A

            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_B

            else -> null
        }
    }

    fun isPauseMenuTrigger(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_MENU ||
            keyCode == KeyEvent.KEYCODE_BACK ||
            keyCode == KeyEvent.KEYCODE_BUTTON_L2 ||
            keyCode == KeyEvent.KEYCODE_BUTTON_R2 ||
            keyCode == KeyEvent.KEYCODE_BUTTON_THUMBL ||
            keyCode == KeyEvent.KEYCODE_BUTTON_THUMBR
    }

    fun isQuickSaveTrigger(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_BUTTON_L1

    fun isQuickLoadTrigger(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_BUTTON_R1

    /**
     * Pure Kotlin axis extraction so deadzone math is unit-testable without MotionEvent mocks.
     */
    fun extractDirectionsFromAxes(
        hatX: Float,
        hatY: Float,
        stickX: Float,
        stickY: Float,
        deadzone: Float
    ): Set<Int> {
        val dz = deadzone.coerceIn(0.15f, 0.80f)
        val dirs = mutableSetOf<Int>()
        if (hatX < -dz || stickX < -dz) dirs.add(KeyEvent.KEYCODE_DPAD_LEFT)
        if (hatX > dz || stickX > dz) dirs.add(KeyEvent.KEYCODE_DPAD_RIGHT)
        if (hatY < -dz || stickY < -dz) dirs.add(KeyEvent.KEYCODE_DPAD_UP)
        if (hatY > dz || stickY > dz) dirs.add(KeyEvent.KEYCODE_DPAD_DOWN)
        return dirs
    }

    fun extractDirections(event: MotionEvent, deadzone: Float = 0.45f): Set<Int> {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK &&
            (event.source and InputDevice.SOURCE_DPAD) != InputDevice.SOURCE_DPAD
        ) {
            return emptySet()
        }
        return extractDirectionsFromAxes(
            hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X),
            hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y),
            stickX = event.getAxisValue(MotionEvent.AXIS_X),
            stickY = event.getAxisValue(MotionEvent.AXIS_Y),
            deadzone = deadzone
        )
    }

    fun keyCodeLabel(keyCode: Int): String {
        return when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> "Gamepad A"
            KeyEvent.KEYCODE_BUTTON_B -> "Gamepad B"
            KeyEvent.KEYCODE_BUTTON_X -> "Gamepad X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Gamepad Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "Gamepad L1"
            KeyEvent.KEYCODE_BUTTON_R1 -> "Gamepad R1"
            KeyEvent.KEYCODE_BUTTON_L2 -> "Gamepad L2"
            KeyEvent.KEYCODE_BUTTON_R2 -> "Gamepad R2"
            KeyEvent.KEYCODE_BUTTON_START -> "Gamepad Start"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "Gamepad Select"
            KeyEvent.KEYCODE_DPAD_CENTER -> "OK / Mitte"
            KeyEvent.KEYCODE_ENTER -> "Enter"
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "Play / Pause"
            KeyEvent.KEYCODE_MEDIA_REWIND -> "Zurückspulen"
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "Vorspulen"
            KeyEvent.KEYCODE_MENU -> "Menü-Taste"
            KeyEvent.KEYCODE_BACK -> "Zurück"
            else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
        }
    }
}
