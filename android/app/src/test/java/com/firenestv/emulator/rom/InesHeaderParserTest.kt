package com.firenestv.emulator.rom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InesHeaderParserTest {
    private fun buildRom(
        prgBanks: Int,
        chrBanks: Int,
        flags6: Int = 0,
        flags7: Int = 0,
        flags8: Int = 0,
        flags9: Int = 0,
        actualBodyBytes: Int? = null
    ): ByteArray {
        val hasTrainer = (flags6 and 0x04) != 0
        val expectedBody = (if (hasTrainer) 512 else 0) + (prgBanks * 16 * 1024) + (chrBanks * 8 * 1024)
        val bodySize = actualBodyBytes ?: expectedBody
        val rom = ByteArray(16 + bodySize)
        rom[0] = 0x4E // N
        rom[1] = 0x45 // E
        rom[2] = 0x53 // S
        rom[3] = 0x1A
        rom[4] = prgBanks.toByte()
        rom[5] = chrBanks.toByte()
        rom[6] = flags6.toByte()
        rom[7] = flags7.toByte()
        rom[8] = flags8.toByte()
        rom[9] = flags9.toByte()
        return rom
    }

    @Test
    fun parsesClassicNromHeader() {
        val bytes = buildRom(prgBanks = 2, chrBanks = 1, flags6 = 0x01)
        val parsed = InesHeaderParser.parse(bytes)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.mapperId)
        assertEquals("NROM", parsed.mapperName)
        assertEquals(32 * 1024, parsed.prgBytes)
        assertEquals(8 * 1024, parsed.chrBytes)
        assertFalse(parsed.isChrRam)
        assertEquals("Vertikal", parsed.mirroring)
        assertFalse(parsed.isNes2)
    }

    @Test
    fun parsesMmc3WithBatteryAndChrRam() {
        // Mapper 4 (MMC3): flags6 upper nibble = 4 (0x40), battery = 0x02, four-screen = 0x08
        val bytes = buildRom(prgBanks = 8, chrBanks = 0, flags6 = 0x4A)
        val parsed = InesHeaderParser.parse(bytes)
        assertNotNull(parsed)
        assertEquals(4, parsed!!.mapperId)
        assertEquals("MMC3 (TxROM)", parsed.mapperName)
        assertTrue(parsed.isChrRam)
        assertTrue(parsed.hasBattery)
        assertEquals("Vier-Screen", parsed.mirroring)
    }

    @Test
    fun parsesNes20ExtendedMapperId() {
        // NES 2.0 marker: flags7 bits 2..3 == 10 (0x08)
        // Mapper 0x123 = flags8 low nibble 0x01, flags7 high nibble 0x20, flags6 high nibble 0x30
        val bytes = buildRom(prgBanks = 2, chrBanks = 1, flags6 = 0x30, flags7 = 0x28, flags8 = 0x01)
        val parsed = InesHeaderParser.parse(bytes)
        assertNotNull(parsed)
        assertTrue(parsed!!.isNes2)
        assertEquals(0x123, parsed.mapperId)
    }

    @Test
    fun rejectsTruncatedAndCorruptRoms() {
        val truncated = buildRom(prgBanks = 2, chrBanks = 1, actualBodyBytes = 1024)
        assertNull(InesHeaderParser.parse(truncated))
        assertNull(InesHeaderParser.parse(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
    }

    @Test
    fun detectsZipAndCleansRomTitles() {
        assertTrue(InesHeaderParser.looksLikeZip(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertFalse(InesHeaderParser.looksLikeZip(byteArrayOf(0x4E, 0x45, 0x53, 0x1A)))
        assertEquals(
            "Super Homebrew Demo",
            InesHeaderParser.cleanTitle("roms/Super_Homebrew-Demo (Europe) [!].nes")
        )
    }
}
