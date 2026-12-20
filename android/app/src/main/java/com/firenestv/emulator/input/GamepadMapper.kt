package com.firenestv.emulator.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.firenestv.emulator.data.TvEmulatorSettings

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
}

/**
 * Translates Fire TV Remote keys, Bluetooth/USB Gamepad buttons, and MotionEvent axes
 * into standardized Libretro NES controller keycodes.
 */
object GamepadMapper {
    private const val AXIS_DEADZONE = 0.45f

    fun isGamepadOrRemoteEvent(event: KeyEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
            (src and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD
    }

    fun mapToRetroKeyCode(keyCode: Int, settings: TvEmulatorSettings): Int? {
        // Check custom user remappings first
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
     * Converts Bluetooth/USB analog stick and D-Pad hat switch axes into
     * discrete NES directional button states.
     */
    fun extractDirections(event: MotionEvent): Set<Int> {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK &&
            (event.source and InputDevice.SOURCE_DPAD) != InputDevice.SOURCE_DPAD
        ) {
            return emptySet()
        }

        val dirs = mutableSetOf<Int>()
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val stickX = event.getAxisValue(MotionEvent.AXIS_X)
        val stickY = event.getAxisValue(MotionEvent.AXIS_Y)

        if (hatX < -AXIS_DEADZONE || stickX < -AXIS_DEADZONE) dirs.add(KeyEvent.KEYCODE_DPAD_LEFT)
        if (hatX > AXIS_DEADZONE || stickX > AXIS_DEADZONE) dirs.add(KeyEvent.KEYCODE_DPAD_RIGHT)
        if (hatY < -AXIS_DEADZONE || stickY < -AXIS_DEADZONE) dirs.add(KeyEvent.KEYCODE_DPAD_UP)
        if (hatY > AXIS_DEADZONE || stickY > AXIS_DEADZONE) dirs.add(KeyEvent.KEYCODE_DPAD_DOWN)

        return dirs
    }

    fun keyCodeLabel(keyCode: Int): String {
        return when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> "Gamepad A"
            KeyEvent.KEYCODE_BUTTON_B -> "Gamepad B"
            KeyEvent.KEYCODE_BUTTON_X -> "Gamepad X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Gamepad Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "Gamepad L1"
            KeyEvent.KEYCODE_BUTTON_R1 -> "Gamepad R1"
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
