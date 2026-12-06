package blbl.cat3399.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoCardGridLimitsTest {
    // 侧栏及列表边距扣除后，每列要容纳按菜单间距计算的封面和两侧 9−列数 dp 的卡片外边距，
    // 用户缩放改变侧栏、卡片和封面的大小，列表 padding 不随之改变。
    @Test
    fun choicesRequireEnoughRoomForEachCard() {
        assertEquals(2, VideoCardGridLimits.maxColumns(635.99f, 1f))
        assertEquals(3, VideoCardGridLimits.maxColumns(636f, 1f))
        assertEquals(3, VideoCardGridLimits.maxColumns(640f, 1f))
        assertEquals(3, VideoCardGridLimits.maxColumns(788.99f, 1f))
        assertEquals(4, VideoCardGridLimits.maxColumns(789f, 1f))
        assertEquals(6, VideoCardGridLimits.maxColumns(1280f, 1f))
        assertEquals(0, VideoCardGridLimits.maxColumns(100f, 1f))
        val thresholdForSix = 77f + 16f + 6f * (154f + 2f * 3f)
        assertEquals(5, VideoCardGridLimits.maxColumns(thresholdForSix - 0.01f, 1f))
        assertEquals(6, VideoCardGridLimits.maxColumns(thresholdForSix, 1f))
    }

    @Test
    fun horizontalMarginsFollowTheNumberOfColumns() {
        assertEquals(listOf(8, 7, 6, 5, 4, 3), (1..6).map(VideoCardGridLimits::cardHorizontalMarginDp))
    }

    // 每行 x 张时，封面同时容纳 4 个 36dp 宽格和 2 个 32dp 高格以及内外间距。
    @Test
    fun menuGapsAndMinimumCoverFitCells() {
        assertEquals(listOf(7, 6, 5, 4, 3, 2), (1..6).map(VideoCardGridLimits::actionHorizontalGapDp))
        assertEquals(listOf(12, 10, 8, 6, 4, 2), (1..6).map(VideoCardGridLimits::actionVerticalGapDp))
        for (columns in 1..6) {
            val width = VideoCardGridLimits.minCoverWidthDp(columns)
            val height = width * 9f / 16f
            val horizontal = VideoCardGridLimits.actionHorizontalGapDp(columns)
            val vertical = VideoCardGridLimits.actionVerticalGapDp(columns)
            assertEquals(true, (width - 5 * horizontal) / 4f >= 35.999f)
            assertEquals(true, (height - 3 * vertical) / 2f >= 31.999f)
        }
        assertEquals(154f, VideoCardGridLimits.minCoverWidthDp(6), 0.001f)
        assertEquals(179f, VideoCardGridLimits.minCoverWidthDp(1), 0.001f)
    }

    @Test
    fun userScaleAndInvalidInputsAreHandled() {
        assertEquals(2, VideoCardGridLimits.maxColumns(640f, 1.2f))
        assertEquals(0, VideoCardGridLimits.maxColumns(Float.NaN, 1f))
        assertEquals(0, VideoCardGridLimits.maxColumns(640f, 0f))
    }
}
