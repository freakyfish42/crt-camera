package com.freakyfish.crtcamera.ui

import com.freakyfish.crtcamera.RefreshPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RefreshPresetsTest {
    private val all = RefreshPresets.groups.flatMap { it.presets }

    private fun hz(label: String) = all.single { it.label == label }.hz

    /** Published figures, to catch a slip in the clocks and line counts. */
    @Test
    fun matchPublishedRates() {
        val published = mapOf(
            "PAL, SECAM (576i)" to 50.0,
            "NTSC, PAL 60 (480i)" to 59.94,
            "NES, Famicom, SNES" to 60.10,
            "Mega Drive, Master System" to 59.92,
            "PlayStation, PS2 240p" to 59.826,
            "Saturn 240p" to 59.826,
            "Nintendo 64 240p" to 59.826,
            "Dreamcast, GameCube, Wii 240p" to 59.826,
            "PC Engine, TurboGrafx-16" to 59.826,
            "Neo Geo AES, Neo Geo CD" to 59.599,
            "Atari 2600" to 59.92,
            "Atari 7800" to 59.96,
            "ColecoVision" to 59.92,
            "NES, SNES PAL" to 50.007,
            "Mega Drive, Master System PAL" to 49.70,
            "PlayStation, PS2 288p" to 49.761,
            "Saturn 288p" to 49.92,
            "Nintendo 64 288p" to 49.92,
            "Dreamcast 288p" to 49.92,
            "GameCube, Wii 288p" to 50.08,
            "PlayStation PAL in 60 Hz mode" to 59.28,
            "Mega Drive PAL, 60 Hz mod" to 59.376,
            "SNES PAL, 60 Hz mod" to 59.55,
            "Atari 2600 PAL" to 49.86,
            "Atari 7800 PAL" to 49.92,
            "Commodore 64 (PAL)" to 50.125,
            "Commodore 64 (NTSC)" to 59.826,
            "Commodore 16, Plus/4 (PAL)" to 49.86,
            "VIC-20 (PAL)" to 50.04,
            "VIC-20 (NTSC)" to 60.28,
            "Amiga, CD32 (PAL)" to 49.92,
            "Amiga, CD32 (NTSC)" to 59.83,
            "ZX Spectrum 48K" to 50.08,
            "ZX Spectrum 128K, +2, +3" to 50.02,
            "Amstrad CPC" to 50.08,
            "BBC Micro, Acorn Electron" to 50.0,
            "MSX, TI-99/4A (50 Hz)" to 50.16,
            "MSX, TI-99/4A (60 Hz)" to 59.92,
            "Atari 8-bit (PAL)" to 49.86,
            "Atari 8-bit (NTSC)" to 59.92,
            "Atari ST color, 50 Hz" to 50.05,
            "Atari ST color, 60 Hz" to 60.04,
            "Atari ST, SM124 mono" to 71.47,
            "Oric-1, Atmos" to 50.08,
            "Dragon 32, 64" to 49.97,
            "Tandy CoCo" to 59.92,
            "Apple II (NTSC)" to 59.92,
            "Classic Mac, built-in screen" to 60.15,
            "Mac 13-inch, 640×480" to 66.67,
            "Mac 16-inch, 832×624" to 74.55,
            "PC-98, 24 kHz" to 56.42,
            "X68000, 31 kHz" to 55.46,
            "MDA text" to 49.82,
            "CGA" to 59.92,
            "VGA text, 320×200 games" to 70.09,
            "640×480, 60 Hz" to 59.94,
            "640×480, 72 Hz" to 72.81,
            "640×480, 75 Hz" to 75.0,
            "640×480, 85 Hz" to 85.01,
            "800×600, 56 Hz" to 56.25,
            "800×600, 60 Hz" to 60.32,
            "800×600, 72 Hz" to 72.19,
            "800×600, 75 Hz" to 75.0,
            "800×600, 85 Hz" to 85.06,
            "1024×768 interlaced" to 86.96,
            "1024×768, 60 Hz" to 60.0,
            "1024×768, 70 Hz" to 70.07,
            "1024×768, 75 Hz" to 75.03,
            "1024×768, 85 Hz" to 85.0,
            "1152×864, 75 Hz" to 75.0,
            "1280×960, 60 Hz" to 60.0,
            "1280×960, 85 Hz" to 85.0,
            "1280×1024, 60 Hz" to 60.02,
            "1280×1024, 75 Hz" to 75.02,
            "1280×1024, 85 Hz" to 85.02,
            "1600×1200, 60 Hz" to 60.0,
            "1600×1200, 75 Hz" to 75.0,
            "1600×1200, 85 Hz" to 85.0,
            "Street Fighter II (CPS-1, CPS-2)" to 59.637,
            "Street Fighter III (CPS-3)" to 59.6,
            "Ghosts 'n Goblins, 1942" to 59.637,
            "Metal Slug (Neo Geo MVS)" to 59.186,
            "Mortal Kombat 1 to 3, NBA Jam" to 54.71,
            "Cruis'n USA" to 57.93,
            "Pac-Man, Galaga, Donkey Kong" to 60.61,
            "Galaxian, Frogger, Dig Dug" to 60.61,
            "Space Invaders" to 59.54,
            "Missile Command" to 61.04,
            "Defender, Robotron, Joust" to 60.10,
            "R-Type (Irem M72)" to 55.02,
            "OutRun, Hang-On, Golden Axe" to 60.05,
            "After Burner (Sega X Board)" to 59.637,
            "Virtua Fighter, Daytona USA" to 57.52,
            "TMNT, The Simpsons, Gradius III" to 59.186,
            "Bubble Bobble, Arkanoid" to 59.186,
            "RayForce, Puzzle Bobble 2 (F3)" to 58.94,
            "Double Dragon, BurgerTime" to 57.44,
            "Marble Madness, Gauntlet" to 59.92,
            "Batsugun, Truxton II" to 59.637,
            "DoDonPachi (Cave)" to 57.55,
        )
        for ((label, hz) in published) assertEquals(label, hz, hz(label), 0.006)
    }

    @Test
    fun namesAreUniqueAndRatesCanBeSet() {
        assertEquals(all.size, all.map { it.label }.toSet().size)
        for (preset in all + RefreshPresets.quick) assertTrue(preset.label, preset.hz in MIN_REFRESH_HZ..MAX_REFRESH_HZ)
    }

    /** The one that is used lights up in the list too. */
    @Test
    fun quickOnesAreInTheList() {
        for (quick in RefreshPresets.quick) {
            assertTrue(quick.label, all.any { sameRefresh(it.hz, quick.hz) })
            assertEquals(quick.label, quick.label.substringAfterLast(' ').toDouble(), quick.hz, 0.005)
        }
    }

    @Test
    fun findsTheNearestRate() {
        assertEquals("PAL 50", RefreshPresets.nearest(49.9995)?.label)
        assertEquals("NTSC 59.94", RefreshPresets.nearest(59.941)?.label)
        assertEquals("R-Type (Irem M72)", RefreshPresets.nearest(55.02)?.label)
        assertNull(RefreshPresets.nearest(53.0))
    }

    private fun find(query: String): List<RefreshPreset> = all.filter { RefreshPresets.matches(query, it.label, it.hz) }

    @Test
    fun searchesNamesAndRates() {
        assertEquals(all, find("  "))
        assertTrue(find("ntsc 64").any { it.label == "Commodore 64 (NTSC)" })
        assertTrue(find("GENESIS").all { "Mega Drive" in it.label } && find("genesis").isNotEmpty())
        assertTrue(find("n64").any { it.label == "Nintendo 64 240p" })
        assertEquals("Mac 16-inch, 832×624", find("832x624").single().label)
        assertEquals(emptyList<RefreshPreset>(), find("toaster"))
    }

    @Test
    fun searchesRatesTheWayTheyAreShown() {
        for (query in listOf("59.83", "59,83", "59.83hz", "59.83 Hz", "59.826")) {
            assertTrue(query, find(query).isNotEmpty() && find(query).all { abs(it.hz - 59.826) < 0.01 })
        }
        assertFalse(find("60").any { it.label == "1280×960, 85 Hz" })
        assertTrue(find("60").any { it.label == "NES, Famicom, SNES" })
    }
}
