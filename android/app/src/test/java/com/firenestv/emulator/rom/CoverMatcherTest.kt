package com.firenestv.emulator.rom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverMatcherTest {
    @Test
    fun parsesLibretroDirectoryHtmlAndPrefersEuropeanCleanBoxart() {
        val html = """
            <a href="../">../</a>
            <a href="Super%20Mario%20Bros.%20%28Japan%29.png">Super Mario Bros. (Japan).png</a>
            <a href="Super%20Mario%20Bros.%20%28Europe%29.png">Super Mario Bros. (Europe).png</a>
            <a href="Super%20Mario%20Bros.%20%28USA%29%5Bb%5D.png">Super Mario Bros. (USA)[b].png</a>
        """.trimIndent()

        val parsed = CoverMatcher.parseDirectoryIndex(html)
        assertEquals(3, parsed.size)

        val map = CoverMatcher.buildIndexMap(parsed)
        val best = CoverMatcher.findBestCover("Super Mario Bros.", "super_mario_bros.nes", map)
        assertEquals("Super Mario Bros. (Europe).png", best)
    }

    @Test
    fun handlesTrailingTheArticleAndRejectsUnrelatedTitles() {
        val entries = listOf(
            "Legend of Zelda, The (Europe).png",
            "10-Yard Fight (USA, Europe).png",
            "Mega Man 2 (Europe).png"
        )
        val map = CoverMatcher.buildIndexMap(entries)

        val zelda = CoverMatcher.findBestCover("The Legend of Zelda", "zelda.nes", map)
        assertEquals("Legend of Zelda, The (Europe).png", zelda)

        val fight = CoverMatcher.findBestCover("10 Yard Fight", "10_yard_fight.nes", map)
        assertEquals("10-Yard Fight (USA, Europe).png", fight)

        // Must NOT match unrelated titles
        val missing = CoverMatcher.findBestCover("My Custom Homebrew Game", "homebrew.nes", map)
        assertNull(missing)
    }

    @Test
    fun encodesSpacesProperlyForRawGithubUrl() {
        val encoded = CoverMatcher.encodePathSegment("Super Mario Bros. (World).png")
        assertNotNull(encoded)
        assertTrue(encoded.contains("Super%20Mario%20Bros."))
        assertTrue(encoded.contains("(World)"))
    }
}
