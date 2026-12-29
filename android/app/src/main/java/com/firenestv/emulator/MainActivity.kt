package com.firenestv.emulator

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.firenestv.emulator.input.ControllerMonitor
import com.firenestv.emulator.input.EmulatorInputBridge
import com.firenestv.emulator.ui.MainTvApp

class MainActivity : ComponentActivity() {
    private var controllerMonitor: ControllerMonitor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep TV screen awake during gameplay and enable full-screen immersive mode
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        controllerMonitor = ControllerMonitor(this).also { it.start() }

        setContent {
            MainTvApp(
                onExitApp = {
                    runCatching {
                        finishAndRemoveTask()
                    }.onFailure {
                        finishAffinity()
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        controllerMonitor?.refresh()
        hideSystemBars()
    }

    override fun onDestroy() {
        controllerMonitor?.stop()
        controllerMonitor = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 1. Key-remapping capture mode in Settings
        val captureHandler = EmulatorInputBridge.onCaptureKey
        if (captureHandler != null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (captureHandler(event.keyCode)) {
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }

        // 2. Active emulator gameplay (bypasses Compose focus pitfalls on Fire TV)
        val emuKeyHandler = EmulatorInputBridge.onEmulatorKeyEvent
        if (emuKeyHandler != null && emuKeyHandler(event)) {
            return true
        }

        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        // Analog sticks and D-Pad hat switches from Bluetooth / USB gamepads
        val emuMotionHandler = EmulatorInputBridge.onEmulatorMotionEvent
        if (emuMotionHandler != null && emuMotionHandler(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
