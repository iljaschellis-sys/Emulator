package com.firenestv.emulator.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterVersionTest {
    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(AppUpdater.compareVersions("1.0.10", "1.0.4") > 0)
        assertTrue(AppUpdater.compareVersions("1.1.0", "1.0.99") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.4", "1.0.5") < 0)
        assertEquals(0, AppUpdater.compareVersions("1.0.4", "1.0.4"))
    }
}
