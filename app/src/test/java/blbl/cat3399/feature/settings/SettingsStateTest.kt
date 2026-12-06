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

    // 隐藏项不计入启用集合；移动任意行后按新顺序只保存原本启用的行。
    // 未启用项在达到上限时不可启用，低于上限时可启用。
    @Test
    fun menuMaximumAndOrderDoNotEnableHiddenRows() {
        assertTrue(canShowHiddenRow(7, 8))
        assertFalse(canShowHiddenRow(8, 8))
        assertFalse(canShowHiddenRow(9, 8))
        assertEquals(listOf("c", "a"), orderedShownKeys(listOf("c", "hidden", "a"), listOf("a", "c")))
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
