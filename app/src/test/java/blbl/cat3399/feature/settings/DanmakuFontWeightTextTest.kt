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

    // 稍后再看的删除名称长于七字宽，摘要只显示数量；其他列表的删除名称可完整显示。
    @Test
    fun contextMenuSummaryUsesTheContextSpecificRemoveName() {
        val remove = listOf(AppPrefs.CARD_ACTION_REMOVE)
        assertEquals("1项", SettingsText.cardLongPressActionsText(remove, isToView = true))
        assertEquals("删除", SettingsText.cardLongPressActionsText(remove))
    }

    // 摘要只取不超过七字宽的最短两个；有隐藏名称时附总数，全超长只显示总数。
    @Test
    fun compactSelectionPrefersShortNamesAndKeepsTotal() {
        assertEquals("无", SettingsText.compactSelectedLabels(emptyList()))
        assertEquals("推荐过 / 无痕模式", SettingsText.compactSelectedLabels(listOf("无痕模式", "推荐过")))
        assertEquals("推荐过 等2项", SettingsText.compactSelectedLabels(listOf("我不想看这个内容", "推荐过")))
        assertEquals("推荐过 / 无痕模式 等3项", SettingsText.compactSelectedLabels(listOf("我不想看这个内容", "无痕模式", "推荐过")))
        assertEquals("2项", SettingsText.compactSelectedLabels(listOf("我不想看这个内容", "这是另一个长名称")))
        assertEquals("12345678901234", SettingsText.compactSelectedLabels(listOf("12345678901234")))
        assertEquals("1项", SettingsText.compactSelectedLabels(listOf("123456789012345")))
        assertEquals("😀😀😀😀😀😀😀", SettingsText.compactSelectedLabels(listOf("😀😀😀😀😀😀😀")))
    }
}
