package com.freakyfish.crtcamera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshPresetsTest {
    private val all = RefreshPresets.groups.flatMap { it.presets }

    /** Published figures, to catch a slip in the clocks and line counts. */
    @Test
    fun matchPublishedRates() {
        val published = mapOf(
            "Mega Drive, Master System (NTSC)" to 59.92,
            "Mega Drive, Master System (PAL)" to 49.70,
            "Commodore 64 (PAL)" to 50.125,
            "Commodore 64 (NTSC)" to 59.826,
            "VIC-20 (PAL)" to 50.04,
            "Amiga (PAL)" to 49.92,
            "Amiga (NTSC)" to 59.83,
            "ZX Spectrum 48K" to 50.08,
            "ZX Spectrum 128K" to 50.02,
            "Amstrad CPC" to 50.08,
            "MSX (50 Hz)" to 50.16,
            "Atari 8-bit (PAL)" to 49.86,
            "Atari ST color (PAL)" to 50.05,
            "Classic Mac, built-in screen" to 60.15,
            "Mac 13-inch, 640×480" to 66.67,
            "Mac 16-inch, 832×624" to 74.55,
            "PC-98, 24 kHz" to 56.42,
            "MDA text" to 49.82,
            "CGA" to 59.92,
            "VGA text and 320×200 games" to 70.09,
            "800×600, 56 Hz" to 56.25,
            "800×600, 60 Hz" to 60.32,
            "800×600, 72 Hz" to 72.19,
            "1024×768, 85 Hz" to 85.0,
            "Capcom CPS-1, CPS-2" to 59.637,
            "Neo Geo arcade" to 59.19,
            "Mortal Kombat 1 and 2, NBA Jam" to 54.71,
            "Pac-Man, Galaga, Donkey Kong" to 60.61,
            "Space Invaders" to 59.54,
            "R-Type (Irem M72)" to 55.02,
            "OutRun, Sega System 16B" to 60.05,
            "Daytona USA (Sega Model 2)" to 57.52,
            "Double Dragon" to 57.44,
        )
        for ((label, hz) in published) assertEquals(label, hz, all.single { it.label == label }.hz, 0.006)
    }

    @Test
    fun namesAreUniqueAndRatesCanBeSet() {
        assertEquals(all.size, all.map { it.label }.toSet().size)
        for (preset in all + RefreshPresets.quick) assertTrue(preset.label, preset.hz in MIN_REFRESH_HZ..MAX_REFRESH_HZ)
    }
}
