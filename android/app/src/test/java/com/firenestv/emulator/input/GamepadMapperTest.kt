package com.firenestv.emulator.input

import android.view.KeyEvent
import com.firenestv.emulator.data.TvEmulatorSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadMapperTest {
    @Test
    fun directionalMergerPreventsDuplicateAndStuckDirections() {
        val merger = DirectionalInputMerger()

        // Press UP via KeyEvent -> should emit DOWN
        val (emit1, down1) = merger.onKey(KeyEvent.KEYCODE_DPAD_UP, true)
        assertTrue(emit1)
        assertTrue(down1)

        // Controller ALSO emits UP via AXIS_HAT_Y -> must NOT emit duplicate DOWN
        val (newDown, newUp) = merger.updateMotion(setOf(KeyEvent.KEYCODE_DPAD_UP))
        assertTrue(newDown.isEmpty())
        assertTrue(newUp.isEmpty())

        // Release KeyEvent while HAT is still held -> must stay pressed (no premature UP)
        val (emit2, down2) = merger.onKey(KeyEvent.KEYCODE_DPAD_UP, false)
        assertFalse(emit2)
        assertTrue(down2)

        // Release HAT -> NOW emit UP
        val (newDown2, newUp2) = merger.updateMotion(emptySet())
        assertTrue(newDown2.isEmpty())
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_UP), newUp2)
    }

    @Test
    fun deadzoneFiltersMinorAnalogDrift() {
        val drift = GamepadMapper.extractDirectionsFromAxes(
            hatX = 0f,
            hatY = 0f,
            stickX = 0.25f,
            stickY = -0.30f,
            deadzone = 0.45f
        )
        assertTrue(drift.isEmpty())

        val active = GamepadMapper.extractDirectionsFromAxes(
            hatX = 0f,
            hatY = 0f,
            stickX = -0.80f,
            stickY = 0.70f,
            deadzone = 0.45f
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN), active)
    }

    @Test
    fun customRemapOverridesDefaultBinding() {
        val custom = TvEmulatorSettings(
            keyA = KeyEvent.KEYCODE_BUTTON_X,
            keyB = KeyEvent.KEYCODE_BUTTON_Y
        )
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, GamepadMapper.mapToRetroKeyCode(KeyEvent.KEYCODE_BUTTON_X, custom))
        assertEquals(KeyEvent.KEYCODE_BUTTON_B, GamepadMapper.mapToRetroKeyCode(KeyEvent.KEYCODE_BUTTON_Y, custom))
        assertTrue(GamepadMapper.isQuickSaveTrigger(KeyEvent.KEYCODE_BUTTON_L1))
        assertTrue(GamepadMapper.isQuickLoadTrigger(KeyEvent.KEYCODE_BUTTON_R1))
    }

    @Test
    fun assignsTwoPlayersSwapsAndReleasesOnDisconnect() {
        val assigner = PlayerSlotAssigner()
        assigner.syncDevices(listOf(10, 20))

        assertEquals(0, assigner.portForDevice(10, isExternalGamepad = true))
        assertEquals(1, assigner.portForDevice(20, isExternalGamepad = true))
        // Non-gamepad (Fire TV remote) always defaults to Spieler 1
        assertEquals(0, assigner.portForDevice(99, isExternalGamepad = false))

        assigner.swapPlayers()
        assertEquals(1, assigner.portForDevice(10, isExternalGamepad = true))
        assertEquals(0, assigner.portForDevice(20, isExternalGamepad = true))

        val freed = assigner.onDeviceRemoved(10)
        assertEquals(1, freed)
        assertEquals(-1, assigner.assignedSlotOf(10))
        // Newly connected pad takes freed P2 slot
        assertEquals(1, assigner.portForDevice(30, isExternalGamepad = true))
    }
}
