package com.firenestv.emulator.input

import android.view.KeyEvent
import com.firenestv.emulator.data.TvEmulatorSettings

/**
 * Translates Fire TV Remote keys and Bluetooth / USB Gamepad events
 * into standardized Libretro NES controller keycodes.
 */
object GamepadMapper {
    fun mapToRetroKeyCode(keyCode: Int, settings: TvEmulatorSettings): Int? {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> KeyEvent.KEYCODE_DPAD_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT

            // Fire TV Remote OK / Select & Custom A Mapping
            settings.keyA,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> KeyEvent.KEYCODE_BUTTON_A

            // Fire TV Remote Rewind / Custom B Mapping
            settings.keyB,
            KeyEvent.KEYCODE_MEDIA_REWIND -> KeyEvent.KEYCODE_BUTTON_B

            // Fire TV Remote Play/Pause & Custom Start Mapping
            settings.keyStart,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> KeyEvent.KEYCODE_BUTTON_START

            // Fire TV Remote Fast-Forward & Custom Select Mapping
            settings.keySelect,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> KeyEvent.KEYCODE_BUTTON_SELECT

            else -> null
        }
    }

    fun isPauseMenuTrigger(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_BACK
    }
}
