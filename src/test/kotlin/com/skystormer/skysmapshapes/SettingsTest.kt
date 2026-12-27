package com.skystormer.skysmapshapes

import com.skystormer.skysmapshapes.gui.SettingsScreen.presetRadius
import com.skystormer.skysmapshapes.gui.SettingsScreen.wrongPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** What the settings screen makes of a typed preset. */
class SettingsTest {

    @Test
    fun aPresetNeedsBothItsNameAndItsRadius() {
        assertNull(wrongPreset("", ""))
        assertNull(wrongPreset("Despawn", " 128 "))
        assertNotNull(wrongPreset("Despawn", ""))
        assertNotNull(wrongPreset("", "128"))
    }

    @Test
    fun aPresetThatCouldNotBeKeptHoldsSaveBack() {
        for (radius in listOf("0", "-5", "abc", "NaN", "1e999", "1000001")) {
            assertNull(presetRadius(radius), radius)
            assertNotNull(wrongPreset("Despawn", radius), radius)
        }
        assertNotNull(wrongPreset("a".repeat(Config.MAX_PRESET_NAME + 1), "128"))
        assertEquals(1_000_000.0, presetRadius("1000000"))
    }
}
