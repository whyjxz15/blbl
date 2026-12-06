package blbl.cat3399.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsStateTest {
    // 隐藏后不能少于最小显示数；在最小数量时拒绝，在高于最小数量时允许。
    @Test
    fun hidingShownRowsRespectsMinimum() {
        assertFalse(canHideShownRow(1, 1))
        assertTrue(canHideShownRow(2, 1))
        assertFalse(canHideShownRow(2, 2))
        assertTrue(canHideShownRow(3, 2))
    }

    @Test
    fun contentFocusIsRememberedPerSection() {
        val state = SettingsState()

        state.currentSectionIndex = 0
        state.rememberFocusedRightId(SettingId.ImageQuality)
        state.currentSectionIndex = 1
        state.rememberFocusedRightId(SettingId.GridSpanCount)

        assertEquals(SettingId.GridSpanCount, state.lastFocusedRightIdForCurrentSection())

        state.currentSectionIndex = 0
        assertEquals(SettingId.ImageQuality, state.lastFocusedRightIdForCurrentSection())
    }

    @Test
    fun contentFocusIsNotRememberedBeforeASectionIsActive() {
        val state = SettingsState()

        state.rememberFocusedRightId(SettingId.ImageQuality)

        assertNull(state.lastFocusedRightIdForCurrentSection())
        state.currentSectionIndex = 0
        assertNull(state.lastFocusedRightIdForCurrentSection())
    }
}
