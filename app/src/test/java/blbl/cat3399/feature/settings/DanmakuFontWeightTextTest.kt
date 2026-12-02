package blbl.cat3399.feature.settings

import blbl.cat3399.core.prefs.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuFontWeightTextTest {
    @Test
    fun eachWeightHasItsOwnLabel() {
        assertEquals("常规", SettingsText.danmakuFontWeightText(AppPrefs.DANMAKU_FONT_WEIGHT_NORMAL))
        assertEquals("加粗", SettingsText.danmakuFontWeightText(AppPrefs.DANMAKU_FONT_WEIGHT_BOLD))
        assertEquals("特粗", SettingsText.danmakuFontWeightText(AppPrefs.DANMAKU_FONT_WEIGHT_BLACK))
    }

    @Test
    fun unknownValueKeepsTheBoldDefault() {
        assertEquals("加粗", SettingsText.danmakuFontWeightText(""))
        assertEquals("加粗", SettingsText.danmakuFontWeightText("heavy"))
    }
}
