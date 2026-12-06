package blbl.cat3399.core.ui

import kotlin.math.floor

/** 首页显示侧栏时的保守估算：封面至少 90dp，给 18dp 图标两侧留空间。 */
object VideoCardGridLimits {
    const val MIN_COVER_WIDTH_DP = 90f
    private const val SIDEBAR_WIDTH_DP = 77f
    private const val LIST_PADDING_DP = 16f
    private const val CARD_MARGINS_DP = 16f

    /** 返回设置弹窗可选的最大列数；可用宽度不足一列时返回 0。 */
    fun maxColumns(screenWidthDp: Float, uiScale: Float): Int {
        if (!screenWidthDp.isFinite() || !uiScale.isFinite() || screenWidthDp <= 0f || uiScale <= 0f) return 0
        val available = screenWidthDp - SIDEBAR_WIDTH_DP * uiScale - LIST_PADDING_DP
        val itemWidth = (MIN_COVER_WIDTH_DP + CARD_MARGINS_DP) * uiScale
        return floor(available / itemWidth).toInt().coerceIn(0, 6)
    }
}
