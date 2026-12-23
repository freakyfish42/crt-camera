package com.freakyfish.crtcamera.ui

import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.RefreshPreset
import java.util.Locale
import kotlin.math.abs

data class RefreshGroup(val title: Int, val presets: List<RefreshPreset>)

/**
 * Known refresh rates, worked out from the pixel clock and the total picture size including the hidden
 * part wherever those are documented. The comments name the source of each group; "MAME" means the
 * screen set up in MAME's driver for that machine.
 *
 * Machines that draw 240 or 288 lines leave out the half line that makes TV pictures interlaced,
 * so they run slightly off the TV standard.
 */
object RefreshPresets {
    private fun raster(label: String, clockHz: Double, totalWidth: Double, totalLines: Double) =
        RefreshPreset(label, clockHz / (totalWidth * totalLines))

    private fun raster(label: String, clockHz: Double, totalWidth: Double, totalLines: Int) =
        raster(label, clockHz, totalWidth, totalLines.toDouble())

    private const val NTSC_CRYSTAL = 315e6 / 22
    private const val NTSC_COLOR = NTSC_CRYSTAL / 4
    private const val PAL_COLOR = 4_433_618.75
    private const val NTSC = 60_000.0 / 1001
    /** ITU-R BT.601, which digital video chips from the Dreamcast on follow. */
    private const val SD_CLOCK = 13.5e6
    /** 263 lines of the usual NTSC length. */
    private const val NTSC_240P = SD_CLOCK / (858 * 263)
    /** 313 lines of the usual PAL length. */
    private const val PAL_288P = SD_CLOCK / (864 * 313)
    private const val MEGA_DRIVE_PAL_CLOCK = 53_203_424.0
    private const val SNES_PAL_CLOCK = PAL_COLOR * 24 / 5
    private const val ATARI_ST_CPU = 32_084_988.0 / 4

    /** Shown as buttons, without opening the list. */
    val quick = listOf(
        RefreshPreset("PAL 50", 50.0),
        RefreshPreset("NTSC 59.94", NTSC),
        RefreshPreset("240p 59.83", NTSC_240P),
        RefreshPreset("NES/SNES 60.10", 60.0988),
        RefreshPreset("Mega Drive 59.92", NTSC_CRYSTAL * 15 / 4 / (3420 * 262)),
        RefreshPreset("PS1 PAL 49.76", 49.761),
    )

    val groups = listOf(
        // ITU-R BT.470 and BT.601, SMPTE 274M and 296M. Sony's manual for the BVM-D series lists the HD
        // formats and counts interlaced ones in fields, so 1080/48i is film at 24 pictures a second.
        RefreshGroup(
            R.string.group_tv,
            listOf(
                RefreshPreset("PAL, SECAM (576i)", 50.0),
                RefreshPreset("NTSC, PAL 60 (480i)", NTSC),
                RefreshPreset("100 Hz PAL TV", 100.0),
                RefreshPreset("576p, 720p, 1080i at 50 Hz", 50.0),
                RefreshPreset("480p, 720p, 1080i at 59.94 Hz", NTSC),
                RefreshPreset("720p, 1080i at 60 Hz", 60.0),
                RefreshPreset("1080/48i film", 48.0),
            ),
        ),
        RefreshGroup(
            R.string.group_consoles_ntsc,
            listOf(
                // NESdev. Both leave out a dot now and then, so clock over size is not exact.
                RefreshPreset("NES, Famicom, SNES", 60.0988),
                // Genesis Plus GX: 3420 clocks a line.
                raster("Mega Drive, Master System", NTSC_CRYSTAL * 15 / 4, 3420.0, 262),
                // psx-spx for the PlayStation, PCSX2 (526 half lines) for the PS2.
                RefreshPreset("PlayStation, PS2 240p", NTSC_240P),
                // Mednafen. MAME has 59.76 as it keeps one clock where the Saturn switches between two.
                raster("Saturn 240p", 1_746_818_182.0 / 61, 1820.0, 263),
                // n64brew's registers and libdragon's clock.
                raster("Nintendo 64 240p", 48_681_818.0, 3094.0, 263),
                // KallistiOS for the Dreamcast, libogc for the other two.
                RefreshPreset("Dreamcast, GameCube, Wii 240p", NTSC_240P),
                RefreshPreset("PlayStation, PS2 480i, 480p", NTSC),
                RefreshPreset("Saturn, Nintendo 64 480i", NTSC),
                RefreshPreset("Dreamcast, GameCube, Wii 480i, 480p", NTSC),
                RefreshPreset("Xbox 480i, 480p, 720p, 1080i", NTSC),
                // MAME.
                raster("PC Engine, TurboGrafx-16", NTSC_CRYSTAL * 3 / 2, 1365.0, 263),
                // The home console has a slower crystal than the arcade board: NeoGeo Development Wiki, Geolith.
                raster("Neo Geo AES, Neo Geo CD", 24_167_829.0 / 4, 384.0, 264),
                // MAME. A few Atari 2600 games choose another number of lines.
                raster("Atari 2600", NTSC_COLOR, 228.0, 262),
                raster("Atari 7800", NTSC_CRYSTAL / 2, 454.0, 263),
                raster("ColecoVision", NTSC_COLOR * 1.5, 342.0, 262),
            ),
        ),
        // Same sources as the group above.
        RefreshGroup(
            R.string.group_consoles_pal,
            listOf(
                raster("NES, SNES PAL", SNES_PAL_CLOCK, 1364.0, 312),
                raster("Mega Drive, Master System PAL", MEGA_DRIVE_PAL_CLOCK, 3420.0, 313),
                // 314 lines, one more than the other consoles.
                RefreshPreset("PlayStation, PS2 288p", 49.761),
                raster("Saturn 288p", 1_734_687_500.0 / 61, 1820.0, 313),
                raster("Nintendo 64 288p", 49_656_530.0, 3178.0, 313),
                RefreshPreset("Dreamcast 288p", PAL_288P),
                raster("GameCube, Wii 288p", SD_CLOCK, 864.0, 312),
                RefreshPreset("PlayStation, PS2, Saturn, N64 576i", 50.0),
                RefreshPreset("Dreamcast, GameCube, Wii, Xbox 576i", 50.0),
                RefreshPreset("Dreamcast, GameCube, PS2, Xbox PAL 60", NTSC),
                // A PAL console that draws 60 Hz pictures keeps its own clock.
                RefreshPreset("PlayStation PAL in 60 Hz mode", 59.280),
                raster("Mega Drive PAL, 60 Hz mod", MEGA_DRIVE_PAL_CLOCK, 3420.0, 262),
                raster("SNES PAL, 60 Hz mod", SNES_PAL_CLOCK, 1364.0, 262),
                raster("Atari 2600 PAL", PAL_COLOR * 4 / 5, 228.0, 312),
                raster("Atari 7800 PAL", PAL_COLOR * 8 / 5, 454.0, 313),
            ),
        ),
        // MAME, except where noted.
        RefreshGroup(
            R.string.group_computers,
            listOf(
                raster("Commodore 64 (PAL)", PAL_COLOR * 2 / 9, 63.0, 312),
                raster("Commodore 64 (NTSC)", NTSC_COLOR / 3.5, 65.0, 263),
                raster("Commodore 16, Plus/4 (PAL)", PAL_COLOR * 8 / 5, 456.0, 312),
                raster("VIC-20 (PAL)", PAL_COLOR / 4, 71.0, 312),
                raster("VIC-20 (NTSC)", NTSC_COLOR / 3.5, 65.0, 261),
                // Lines as in WinUAE. The interlaced modes match the TV standard.
                raster("Amiga, CD32 (PAL)", 28_375_160.0 / 8, 227.0, 313),
                raster("Amiga, CD32 (NTSC)", NTSC_COLOR, 227.5, 263),
                RefreshPreset("Amiga interlaced (PAL)", 50.0),
                raster("ZX Spectrum 48K", 3_500_000.0, 224.0, 312),
                raster("ZX Spectrum 128K, +2, +3", 3_546_900.0, 228.0, 311),
                raster("Amstrad CPC", 16e6, 1024.0, 312),
                // Interlaced sync in every mode, says BeebWiki, so half a line more than the CPC.
                raster("BBC Micro, Acorn Electron", 16e6, 1024.0, 312.5),
                raster("MSX, TI-99/4A (50 Hz)", NTSC_COLOR * 1.5, 342.0, 313),
                raster("MSX, TI-99/4A (60 Hz)", NTSC_COLOR * 1.5, 342.0, 262),
                raster("Atari 8-bit (PAL)", PAL_COLOR * 2 / 5, 114.0, 312),
                raster("Atari 8-bit (NTSC)", NTSC_COLOR / 2, 114.0, 262),
                // Line lengths from Hatari.
                raster("Atari ST color, 50 Hz", ATARI_ST_CPU, 512.0, 313),
                raster("Atari ST color, 60 Hz", ATARI_ST_CPU, 508.0, 263),
                raster("Atari ST, SM124 mono", ATARI_ST_CPU, 224.0, 501),
                raster("Oric-1, Atmos", 6e6, 384.0, 312),
                raster("Dragon 32, 64", 7.109e6, 456.0, 312),
                raster("Tandy CoCo", NTSC_CRYSTAL / 2, 456.0, 262),
                raster("Apple II (NTSC)", NTSC_CRYSTAL, 912.0, 262),
                raster("Classic Mac, built-in screen", 15.6672e6, 704.0, 370),
                // Apple's modes, as listed next to the VESA ones in Linux.
                raster("Mac 13-inch, 640×480", 30.24e6, 864.0, 525),
                raster("Mac 16-inch, 832×624", 57.284e6, 1152.0, 667),
                raster("PC-98, 24 kHz", 21.0526e6, 848.0, 440),
                raster("X68000, 31 kHz", 69.55199e6 / 2, 1104.0, 568),
            ),
        ),
        // VESA DMT, checked against the table in Linux. MDA, CGA and VGA text are IBM's, as in MAME.
        RefreshGroup(
            R.string.group_pc,
            listOf(
                raster("MDA text", 16.257e6, 882.0, 370),
                raster("CGA", NTSC_CRYSTAL, 912.0, 262),
                raster("VGA text, 320×200 games", 25.175e6, 800.0, 449),
                raster("640×480, 60 Hz", 25.175e6, 800.0, 525),
                raster("640×480, 72 Hz", 31.5e6, 832.0, 520),
                raster("640×480, 75 Hz", 31.5e6, 840.0, 500),
                raster("640×480, 85 Hz", 36e6, 832.0, 509),
                raster("800×600, 56 Hz", 36e6, 1024.0, 625),
                raster("800×600, 60 Hz", 40e6, 1056.0, 628),
                raster("800×600, 72 Hz", 50e6, 1040.0, 666),
                raster("800×600, 75 Hz", 49.5e6, 1056.0, 625),
                raster("800×600, 85 Hz", 56.25e6, 1048.0, 631),
                raster("1024×768 interlaced", 44.9e6, 1264.0, 408.5),
                raster("1024×768, 60 Hz", 65e6, 1344.0, 806),
                raster("1024×768, 70 Hz", 75e6, 1328.0, 806),
                raster("1024×768, 75 Hz", 78.75e6, 1312.0, 800),
                raster("1024×768, 85 Hz", 94.5e6, 1376.0, 808),
                raster("1152×864, 75 Hz", 108e6, 1600.0, 900),
                raster("1280×960, 60 Hz", 108e6, 1800.0, 1000),
                raster("1280×960, 85 Hz", 148.5e6, 1728.0, 1011),
                raster("1280×1024, 60 Hz", 108e6, 1688.0, 1066),
                raster("1280×1024, 75 Hz", 135e6, 1688.0, 1066),
                raster("1280×1024, 85 Hz", 157.5e6, 1728.0, 1072),
                raster("1600×1200, 60 Hz", 162e6, 2160.0, 1250),
                raster("1600×1200, 75 Hz", 202.5e6, 2160.0, 1250),
                raster("1600×1200, 85 Hz", 229.5e6, 2160.0, 1250),
            ),
        ),
        // MAME. Boards that it only gives a round 60 Hz for are left out.
        RefreshGroup(
            R.string.group_arcade,
            listOf(
                raster("Street Fighter II (CPS-1, CPS-2)", 8e6, 512.0, 262),
                raster("Street Fighter III (CPS-3)", 42_954_545.0 / 5, 546.0, 264),
                raster("Ghosts 'n Goblins, 1942", 6e6, 384.0, 262),
                raster("Metal Slug (Neo Geo MVS)", 6e6, 384.0, 264),
                raster("Mortal Kombat 1 to 3, NBA Jam", 8e6, 506.0, 289),
                raster("Cruis'n USA", 33_333_333.0 / 2, 666.0, 432),
                raster("Pac-Man, Galaga, Donkey Kong", 6.144e6, 384.0, 264),
                raster("Galaxian, Frogger, Dig Dug", 6.144e6, 384.0, 264),
                raster("Space Invaders", 4.992e6, 320.0, 262),
                raster("Missile Command", 5e6, 320.0, 256),
                raster("Defender, Robotron, Joust", 8e6, 512.0, 260),
                raster("R-Type (Irem M72)", 8e6, 512.0, 284),
                raster("OutRun, Hang-On, Golden Axe", 25.1748e6 / 4, 400.0, 262),
                raster("After Burner (Sega X Board)", 6.25e6, 400.0, 262),
                RefreshPreset("Shadow Dancer (System 18)", 57.23),
                raster("Virtua Fighter, Daytona USA", 16e6, 656.0, 424),
                raster("TMNT, The Simpsons, Gradius III", 6e6, 384.0, 264),
                raster("Bubble Bobble, Arkanoid", 6e6, 384.0, 264),
                raster("RayForce, Puzzle Bobble 2 (F3)", 26.686e6 / 4, 432.0, 262),
                raster("Double Dragon, BurgerTime", 6e6, 384.0, 272),
                raster("Marble Madness, Gauntlet", NTSC_CRYSTAL / 2, 456.0, 262),
                raster("Batsugun, Truxton II", 6.75e6, 432.0, 262),
                RefreshPreset("DoDonPachi (Cave)", 15_625 / 271.5),
            ),
        ),
    )

    /**
     * The known rate that [hz] most likely is, or null when none is near. The quick ones go first, as
     * many machines come within a hair of them.
     */
    fun nearest(hz: Double): RefreshPreset? =
        nearest(hz, quick, 0.01) ?: nearest(hz, groups.flatMap { it.presets }, 0.03)

    private fun nearest(hz: Double, presets: List<RefreshPreset>, limit: Double): RefreshPreset? =
        presets.minByOrNull { abs(it.hz - hz) }?.takeIf { abs(it.hz - hz) < limit }

    /** Other names people type, and the words that the list has for them. */
    private val aliases = mapOf(
        "genesis" to "mega drive", "megadrive" to "mega drive", "sms" to "master system",
        "ps1" to "playstation", "psx" to "playstation", "n64" to "nintendo 64", "ngc" to "gamecube",
        "turbografx" to "pc engine", "aes" to "neo geo aes", "mvs" to "neo geo mvs", "neogeo" to "neo geo",
        "c64" to "commodore 64", "c16" to "commodore 16", "vic20" to "vic-20", "x68k" to "x68000",
        "cps1" to "cps-1", "cps2" to "cps-2", "cps3" to "cps-3", "macintosh" to "mac",
    )

    /** Whether every word of [query] is in [text] or is the beginning of [hz]. */
    fun matches(query: String, text: String, hz: Double): Boolean {
        val name = searchable(text)
        val rates = listOf(formatHz(hz, 2), formatHz(hz, 3))
        return searchable(query).split(' ').filter { it.isNotEmpty() && it != "hz" }.all { word ->
            // Many countries write 59,94.
            val number = word.removeSuffix("hz").replace(',', '.')
            hasWord(name, word) || aliases[word]?.let { it in name } == true ||
                number.isNotEmpty() && rates.any { it.startsWith(number) }
        }
    }

    private fun searchable(text: String) = text.lowercase(Locale.ROOT).replace('×', 'x')

    /** A number must not be found inside a longer one, such as 60 in 960. */
    private fun hasWord(name: String, word: String): Boolean =
        if (word[0].isDigit()) Regex("(?<!\\d)" + Regex.escape(word)).containsMatchIn(name) else word in name
}
