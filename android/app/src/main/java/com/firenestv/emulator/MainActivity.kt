package com.firenestv.emulator

import android.content.Context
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
import java.io.File

object CrashReportStore {
    private const val FILE_NAME = "last_crash.txt"

    fun install(context: Context) {
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val summary = buildString {
                    appendLine("${throwable.javaClass.name}: ${throwable.message ?: "(keine Nachricht)"}")
                    throwable.stackTrace.take(8).forEach { el ->
                        appendLine("  at ${el.className}.${el.methodName}(${el.fileName}:${el.lineNumber})")
                    }
                }
                File(appCtx.filesDir, FILE_NAME).writeText(summary)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun readLastCrash(context: Context): String? {
        return runCatching {
            val f = File(context.filesDir, FILE_NAME)
            if (f.exists() && f.length() > 0L) f.readText().trim().ifEmpty { null } else null
        }.getOrNull()
    }

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }
}

class MainActivity : ComponentActivity() {
    private var controllerMonitor: ControllerMonitor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReportStore.install(this)

        // Keep TV screen awake during gameplay and enable full-screen immersive mode
        runCatching { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        runCatching { WindowCompat.setDecorFitsSystemWindows(window, false) }
        hideSystemBars()

        runCatching {
            controllerMonitor = ControllerMonitor(this).also { it.start() }
        }

        val lastCrash = CrashReportStore.readLastCrash(this)

        setContent {
            MainTvApp(
                lastCrashReport = lastCrash,
                onDismissCrashReport = { CrashReportStore.clear(this) },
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
        runCatching { controllerMonitor?.refresh() }
        hideSystemBars()
    }

    override fun onDestroy() {
        runCatching { controllerMonitor?.stop() }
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
        runCatching {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

