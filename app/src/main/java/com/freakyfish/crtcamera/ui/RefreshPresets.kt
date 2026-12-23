package com.freakyfish.crtcamera.ui

import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.RefreshPreset

data class RefreshGroup(val title: Int, val presets: List<RefreshPreset>)

/**
 * Known refresh rates. Most are worked out from the pixel clock and the total picture size, including
 * the hidden part, as given by VESA timings, chip manuals and MAME's drivers.
 */
object RefreshPresets {
    private fun raster(label: String, clockHz: Double, totalWidth: Double, totalLines: Int) =
        RefreshPreset(label, clockHz / (totalWidth * totalLines))

    private const val NTSC_CRYSTAL = 315e6 / 22
    private const val NTSC_COLOR = NTSC_CRYSTAL / 4
    private const val NTSC = 60_000.0 / 1001

    /** Shown as buttons, without opening the list. */
    val quick = listOf(
        RefreshPreset("PAL 50", 50.0),
        RefreshPreset("NTSC 59.94", NTSC),
        RefreshPreset("NES/SNES 60.10", 60.0988),
        RefreshPreset("VGA text 70.09", 25.175e6 / (800 * 449)),
    )

    val groups = listOf(
        RefreshGroup(
            R.string.group_tv,
            listOf(
                RefreshPreset("PAL, SECAM", 50.0),
                RefreshPreset("NTSC", NTSC),
                RefreshPreset("100 Hz PAL TV", 100.0),
            ),
        ),
        RefreshGroup(
            R.string.group_consoles,
            listOf(
                RefreshPreset("NES, Famicom, SNES (NTSC)", 60.0988),
                RefreshPreset("NES, SNES (PAL)", 50.0070),
                raster("Mega Drive, Master System (NTSC)", NTSC_CRYSTAL * 15 / 4, 3420.0, 262),
                raster("Mega Drive, Master System (PAL)", 53_203_424.0, 3420.0, 313),
                RefreshPreset("PlayStation 240p (NTSC)", 59.826),
                RefreshPreset("PlayStation 288p (PAL)", 49.761),
                RefreshPreset("Nintendo 64, Saturn 240p (NTSC)", 59.83),
                RefreshPreset("PS2, GameCube, Xbox 480i (NTSC)", NTSC),
                raster("Atari 2600 (NTSC)", NTSC_COLOR, 228.0, 262),
                raster("ColecoVision (NTSC)", NTSC_COLOR * 1.5, 342.0, 262),
            ),
        ),
        RefreshGroup(
            R.string.group_computers,
            listOf(
                raster("Commodore 64 (PAL)", 17_734_472.0 / 18, 63.0, 312),
                raster("Commodore 64 (NTSC)", NTSC_COLOR / 3.5, 65.0, 263),
                raster("VIC-20 (PAL)", 4_433_618.75 / 4, 71.0, 312),
                raster("VIC-20 (NTSC)", NTSC_COLOR / 3.5, 65.0, 261),
                raster("Amiga (PAL)", 28_375_160.0 / 8, 227.0, 313),
                raster("Amiga (NTSC)", NTSC_COLOR, 227.5, 263),
                raster("ZX Spectrum 48K", 3_500_000.0, 224.0, 312),
                raster("ZX Spectrum 128K", 3_546_900.0, 228.0, 311),
                raster("Amstrad CPC", 16e6, 1024.0, 312),
                raster("MSX (50 Hz)", NTSC_COLOR * 1.5, 342.0, 313),
                raster("MSX (60 Hz)", NTSC_COLOR * 1.5, 342.0, 262),
                raster("Atari 8-bit (PAL)", 1_773_447.0, 114.0, 312),
                raster("Atari 8-bit (NTSC)", NTSC_COLOR / 2, 114.0, 262),
                raster("Atari ST color (PAL)", 32_084_988.0 / 4, 512.0, 313),
                raster("Apple II (NTSC)", NTSC_CRYSTAL, 912.0, 262),
                raster("Classic Mac, built-in screen", 15.6672e6, 704.0, 370),
                raster("Mac 13-inch, 640×480", 30.24e6, 864.0, 525),
                raster("Mac 16-inch, 832×624", 57.2832e6, 1152.0, 667),
                raster("PC-98, 24 kHz", 21.0526e6, 848.0, 440),
                RefreshPreset("X68000, 31 kHz", 55.46),
            ),
        ),
        RefreshGroup(
            R.string.group_pc,
            listOf(
                raster("MDA text", 16.257e6, 882.0, 370),
                raster("CGA", NTSC_CRYSTAL, 912.0, 262),
                raster("VGA text and 320×200 games", 25.175e6, 800.0, 449),
                raster("640×480, 60 Hz", 25.175e6, 800.0, 525),
                raster("640×480, 72 Hz", 31.5e6, 832.0, 520),
                raster("640×480, 75 Hz", 31.5e6, 840.0, 500),
                raster("640×480, 85 Hz", 36e6, 832.0, 509),
                raster("800×600, 56 Hz", 36e6, 1024.0, 625),
                raster("800×600, 60 Hz", 40e6, 1056.0, 628),
                raster("800×600, 72 Hz", 50e6, 1040.0, 666),
                raster("800×600, 75 Hz", 49.5e6, 1056.0, 625),
                raster("800×600, 85 Hz", 56.25e6, 1048.0, 631),
                raster("1024×768, 60 Hz", 65e6, 1344.0, 806),
                raster("1024×768, 70 Hz", 75e6, 1328.0, 806),
                raster("1024×768, 75 Hz", 78.75e6, 1312.0, 800),
                raster("1024×768, 85 Hz", 94.5e6, 1376.0, 808),
                raster("1280×1024, 60 Hz", 108e6, 1688.0, 1066),
                raster("1280×1024, 75 Hz", 135e6, 1688.0, 1066),
                raster("1280×1024, 85 Hz", 157.5e6, 1728.0, 1072),
                raster("1600×1200, 60 Hz", 162e6, 2160.0, 1250),
            ),
        ),
        RefreshGroup(
            R.string.group_arcade,
            listOf(
                raster("Capcom CPS-1, CPS-2", 8e6, 512.0, 262),
                raster("Neo Geo arcade", 6e6, 384.0, 264),
                raster("Mortal Kombat 1 and 2, NBA Jam", 8e6, 506.0, 289),
                raster("Pac-Man, Galaga, Donkey Kong", 6.144e6, 384.0, 264),
                raster("Space Invaders", 4.992e6, 320.0, 262),
                raster("Defender, Robotron, Joust", 8e6, 512.0, 260),
                raster("R-Type (Irem M72)", 8e6, 512.0, 284),
                raster("OutRun, Sega System 16B", 25.1748e6 / 4, 400.0, 262),
                raster("Daytona USA (Sega Model 2)", 16e6, 656.0, 424),
                raster("TMNT, The Simpsons, Bubble Bobble", 6e6, 384.0, 264),
                raster("Double Dragon", 6e6, 384.0, 272),
                raster("Marble Madness (Atari System 1)", NTSC_CRYSTAL / 2, 456.0, 262),
                RefreshPreset("DoDonPachi (Cave)", 15_625 / 271.5),
            ),
        ),
    )
}
