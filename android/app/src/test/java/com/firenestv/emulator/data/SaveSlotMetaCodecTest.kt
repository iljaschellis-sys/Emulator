package com.firenestv.emulator.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveSlotMetaCodecTest {
    @Test
    fun roundTripsStructuredMetadataAndValidatesHash() {
        val original = SaveSlotMeta(
            savedAtMillis = 1734700000000L,
            romSha256 = "abcdef1234567890",
            sizeBytes = 48120L
        )
        val encoded = SaveSlotMetaCodec.encode(original)
        val decoded = SaveSlotMetaCodec.decode(encoded)

        assertNotNull(decoded)
        assertEquals(original.savedAtMillis, decoded!!.savedAtMillis)
        assertEquals(original.romSha256, decoded.romSha256)
        assertEquals(original.sizeBytes, decoded.sizeBytes)

        assertTrue(SaveSlotMetaCodec.isCompatible(decoded, "abcdef1234567890"))
        assertTrue(SaveSlotMetaCodec.isCompatible(decoded, "ABCDEF1234567890"))
        assertFalse(SaveSlotMetaCodec.isCompatible(decoded, "0000000000000000"))
    }

    @Test
    fun decodesLegacyTimestampMetaAndKeepsCompatible() {
        val legacy = SaveSlotMetaCodec.decode("1734699999000\n")
        assertNotNull(legacy)
        assertEquals(1734699999000L, legacy!!.savedAtMillis)
        assertNull(legacy.romSha256)
        assertTrue(SaveSlotMetaCodec.isCompatible(legacy, "anyhash"))
    }

    @Test
    fun rejectsEmptyOrInvalidMeta() {
        assertNull(SaveSlotMetaCodec.decode(""))
        assertNull(SaveSlotMetaCodec.decode("corrupted-content"))
    }
}
