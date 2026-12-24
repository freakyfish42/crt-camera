package com.freakyfish.crtcamera

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedSetupsTest {
    private val full = SavedSetup(
        "BeoVision 3-28", 49.7614, OutputRate.FPS_25, 320, WhiteBalance.MANUAL, 7250,
        Look(-0.1f, 0.2f, 0.3f, -0.4f, 0.5f, -0.6f, 0.7f, Phosphor.AMBER, 0.8f, 0.9f), LookPreset.VHS, isoAuto = false, whiteTint = -7,
        screenColors = ScreenColors(listOf(1.1f, -0.1f, 0f, 0f, 1f, 0f, 0.02f, -0.12f, 1.1f)),
    )
    private val plain =
        SavedSetup("BVM", 60_000.0 / 1001, OutputRate.FPS_60, 100, WhiteBalance.AUTO, 6500, Look(), null)

    @Test
    fun everythingComesBack() {
        assertEquals(listOf(full, plain), decodeSetups(encodeSetups(listOf(full, plain))))
        assertEquals(emptyList<SavedSetup>(), decodeSetups(encodeSetups(emptyList())))
    }

    @Test
    fun oddNamesComeBack() {
        val names = listOf(
            "a;b=c", "100%", "%0041", "two\nlines\r\n\ttab", "  spaces  ", "Køkken-TV", "日本の画面", "📺 CRT", "\uD83D half",
            "\u0000\u0001", "\"<&'>", "=", "null", "x".repeat(5000),
        )
        val setups = names.map { plain.copy(name = it) }
        val text = encodeSetups(setups)
        assertEquals(setups, decodeSetups(text))
        assertTrue(text.all { it == '\n' || it in ' '..'~' })
    }

    @Test
    fun damagedLinesDontHarmTheOthers() {
        val good = encodeSetups(listOf(full))
        val bad = listOf(
            "", "garbage", "name=;hz=50", "name=No rate", "hz=50", "name=x;hz=fifty", "name=x;hz=NaN", "name=x;hz=0",
            "name=x;hz=1e99", ";;==;", "[{\"name\":\"x\"}]", good.take(20),
        )
        assertEquals(listOf(full, plain), decodeSetups((listOf(good) + bad + encodeSetups(listOf(plain))).joinToString("\n")))
    }

    @Test
    fun missingAndStrangeValuesGetDefaults() {
        val expected = SavedSetup("TV", 50.0, OutputRate.FPS_30, 200, WhiteBalance.MANUAL, 6500, Look(), null)
        assertEquals(listOf(expected), decodeSetups("name=TV;hz=50"))
        assertEquals(
            listOf(expected),
            decodeSetups("future=1;name=TV;hz=50.0;rate=FPS_99;iso=-3;wb=;kelvin=warm;tint=NaN;phosphor=BLUE;preset=NEW"),
        )
        assertEquals(1f, decodeSetups("name=TV;hz=50;contrast=7").single().look.contrast)
        assertEquals(0f, decodeSetups("name=TV;hz=50;soften=-1").single().look.soften)
    }

    @Test
    fun newestIsFirstAndSameNameReplaces() {
        val prefs = FakePreferences()
        val setups = SavedSetups(prefs)
        assertEquals(emptyList<SavedSetup>(), setups.all())
        setups.save(full)
        assertEquals(listOf(plain, full), setups.save(plain))
        val changed = full.copy(iso = 800)
        assertEquals(listOf(changed, plain), setups.save(changed))
        assertEquals(listOf(changed, plain), SavedSetups(prefs).all())
        assertEquals(listOf(plain), setups.delete(full))
        assertEquals(listOf(plain), SavedSetups(prefs).all())
    }

    @Test
    fun survivesAnotherKindOfValue() {
        val prefs = FakePreferences()
        prefs.values["setups"] = 5
        assertEquals(emptyList<SavedSetup>(), SavedSetups(prefs).all())
        assertEquals(listOf(full), SavedSetups(prefs).save(full))
    }

    private class FakePreferences : SharedPreferences, SharedPreferences.Editor {
        val values = HashMap<String, Any?>()

        override fun getString(key: String, default: String?) = if (key in values) values[key] as String? else default
        override fun edit() = this
        override fun putString(key: String, value: String?) = apply { values[key] = value }
        override fun apply() = Unit
        override fun commit() = true

        override fun getAll() = values
        override fun contains(key: String) = key in values
        override fun getStringSet(key: String, default: MutableSet<String>?) = default
        override fun getInt(key: String, default: Int) = default
        override fun getLong(key: String, default: Long) = default
        override fun getFloat(key: String, default: Float) = default
        override fun getBoolean(key: String, default: Boolean) = default
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
        override fun putStringSet(key: String, value: MutableSet<String>?) = this
        override fun putInt(key: String, value: Int) = this
        override fun putLong(key: String, value: Long) = this
        override fun putFloat(key: String, value: Float) = this
        override fun putBoolean(key: String, value: Boolean) = this
        override fun remove(key: String) = this
        override fun clear() = this
    }
}
