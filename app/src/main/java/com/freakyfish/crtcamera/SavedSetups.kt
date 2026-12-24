package com.freakyfish.crtcamera

import android.content.SharedPreferences
import com.freakyfish.crtcamera.ui.MAX_REFRESH_HZ
import com.freakyfish.crtcamera.ui.MIN_REFRESH_HZ

/** Keeps the saved setups on the phone, newest first. Names are unique. */
class SavedSetups(private val prefs: SharedPreferences) {
    fun all(): List<SavedSetup> {
        val text = try {
            prefs.getString(KEY, null)
        } catch (_: ClassCastException) {
            null
        }
        return decodeSetups(text.orEmpty())
    }

    /** Keeps [setup], in place of one with the same name. */
    fun save(setup: SavedSetup): List<SavedSetup> = store(listOf(setup) + all().filter { it.name != setup.name })

    fun delete(setup: SavedSetup): List<SavedSetup> = store(all().filter { it.name != setup.name })

    private fun store(setups: List<SavedSetup>): List<SavedSetup> {
        prefs.edit().putString(KEY, encodeSetups(setups)).apply()
        return setups
    }

    private companion object {
        const val KEY = "setups"
    }
}

/** One line for each setup, made of key=value pairs, so a damaged or newer line can't harm the others. */
internal fun encodeSetups(setups: List<SavedSetup>): String = setups.joinToString("\n") { setup ->
    val look = setup.look
    listOfNotNull(
        "name" to setup.name,
        "hz" to setup.refreshHz,
        "rate" to setup.outputRate.name,
        "iso" to setup.iso,
        "autoiso" to setup.isoAuto,
        "wb" to setup.whiteBalance.name,
        "kelvin" to setup.kelvin,
        "whitetint" to setup.whiteTint,
        "colors" to setup.screenColors.encode(),
        "brightness" to look.brightness,
        "contrast" to look.contrast,
        "saturation" to look.saturation,
        "warmth" to look.warmth,
        "tint" to look.tint,
        "sharpness" to look.sharpness,
        "fade" to look.fade,
        look.phosphor?.let { "phosphor" to it.name },
        "scanlines" to look.scanlineFilter,
        "soften" to look.soften,
        setup.preset?.let { "preset" to it.name },
    ).joinToString(";") { (key, value) -> key + "=" + escape(value.toString()) }
}

/** Leaves out lines without a name or a usable refresh rate. Other missing or strange values get their default. */
internal fun decodeSetups(text: String): List<SavedSetup> =
    text.split('\n').mapNotNull(::decodeSetup).distinctBy { it.name }

private fun decodeSetup(line: String): SavedSetup? {
    val fields = line.split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    fun signed(key: String) = fields[key].toUsableFloat()?.coerceIn(-1f, 1f) ?: 0f
    fun amount(key: String) = fields[key].toUsableFloat()?.coerceIn(0f, 1f) ?: 0f

    val name = fields["name"]?.let(::unescape)?.takeIf { it.isNotBlank() } ?: return null
    val hz = fields["hz"]?.toDoubleOrNull()?.takeIf { it in MIN_REFRESH_HZ..MAX_REFRESH_HZ } ?: return null
    return SavedSetup(
        name = name,
        refreshHz = hz,
        outputRate = fields["rate"].toEnum<OutputRate>() ?: OutputRate.FPS_30,
        iso = fields["iso"]?.toIntOrNull()?.takeIf { it > 0 } ?: 200,
        // Before 0.9 everyone started with the automatic one, which a colorful game misleads.
        whiteBalance = fields["wb"].toEnum<WhiteBalance>()?.takeIf { it != WhiteBalance.AUTO || "whitetint" in fields }
            ?: WhiteBalance.MANUAL,
        kelvin = fields["kelvin"]?.toIntOrNull()?.takeIf { it > 0 } ?: 6500,
        look = Look(
            brightness = signed("brightness"),
            contrast = signed("contrast"),
            saturation = signed("saturation"),
            warmth = signed("warmth"),
            tint = signed("tint"),
            sharpness = signed("sharpness"),
            fade = amount("fade"),
            phosphor = fields["phosphor"].toEnum<Phosphor>(),
            scanlineFilter = amount("scanlines"),
            soften = amount("soften"),
        ),
        preset = fields["preset"].toEnum<LookPreset>(),
        // Setups from before 0.6 have an ISO that was measured on the whole room, which is too bright.
        isoAuto = fields["autoiso"] != "false",
        whiteTint = fields["whitetint"]?.toIntOrNull()?.coerceIn(-WhiteMatcher.MOST_TINT, WhiteMatcher.MOST_TINT) ?: 0,
        screenColors = ScreenColors.decode(fields["colors"]) ?: ScreenColors.USUAL,
    )
}

private fun String?.toUsableFloat(): Float? = this?.toFloatOrNull()?.takeIf { it.isFinite() }

private inline fun <reified T : Enum<T>> String?.toEnum(): T? = enumValues<T>().find { it.name == this }

/**
 * Leaves plain ASCII only. The preferences file is XML, and a control character or half an emoji in it
 * can make the whole file unreadable.
 */
private fun escape(text: String): String = buildString {
    for (c in text) if (c in ' '..'~' && c !in "%;=") append(c) else append('%').append(c.code.toString(16).padStart(4, '0'))
}

private val ESCAPED = Regex("%([0-9a-f]{4})")

private fun unescape(text: String): String = ESCAPED.replace(text) { it.groupValues[1].toInt(16).toChar().toString() }
