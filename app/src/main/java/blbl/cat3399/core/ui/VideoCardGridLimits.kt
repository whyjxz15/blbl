package blbl.cat3399.core.ui

/** 首页显示侧栏时的保守估算：封面至少 90dp，给 18dp 图标两侧留空间。 */
object VideoCardGridLimits {
    const val MIN_COVER_WIDTH_DP = 90f
    private const val SIDEBAR_WIDTH_DP = 77f
    private const val LIST_PADDING_DP = 16f

    /** 每侧边距：列数 x 为 1 至 6 时，分别为 8 至 3dp。 */
    fun cardHorizontalMarginDp(columns: Int): Int = 9 - columns.coerceIn(1, 6)

    /** 返回设置弹窗可选的最大列数；可用宽度不足一列时返回 0。 */
    fun maxColumns(screenWidthDp: Float, uiScale: Float): Int {
        if (!screenWidthDp.isFinite() || !uiScale.isFinite() || screenWidthDp <= 0f || uiScale <= 0f) return 0
        val available = screenWidthDp - SIDEBAR_WIDTH_DP * uiScale - LIST_PADDING_DP
        return (1..6).lastOrNull { columns ->
            val itemWidth = (MIN_COVER_WIDTH_DP + 2 * cardHorizontalMarginDp(columns)) * uiScale
            columns * itemWidth <= available
        } ?: 0
    }
}
