package blbl.cat3399.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoCardGridLimitsTest {
    // 侧栏及列表边距扣除后，每列要容纳 90dp 封面和两侧 9−列数 dp 的卡片外边距，
    // 用户缩放改变侧栏、卡片和封面的大小，列表 padding 不随之改变。
    @Test
    fun choicesRequireEnoughRoomForEachCard() {
        assertEquals(5, VideoCardGridLimits.maxColumns(640f, 1f))
        assertEquals(6, VideoCardGridLimits.maxColumns(1280f, 1f))
        assertEquals(0, VideoCardGridLimits.maxColumns(100f, 1f))
        val thresholdForSix = 77f + 16f + 6f * (90f + 2f * 3f)
        assertEquals(5, VideoCardGridLimits.maxColumns(thresholdForSix - 0.01f, 1f))
        assertEquals(6, VideoCardGridLimits.maxColumns(thresholdForSix, 1f))
    }

    @Test
    fun horizontalMarginsFollowTheNumberOfColumns() {
        assertEquals(listOf(8, 7, 6, 5, 4, 3), (1..6).map(VideoCardGridLimits::cardHorizontalMarginDp))
    }

    @Test
    fun userScaleAndInvalidInputsAreHandled() {
        assertEquals(4, VideoCardGridLimits.maxColumns(640f, 1.2f))
        assertEquals(0, VideoCardGridLimits.maxColumns(Float.NaN, 1f))
        assertEquals(0, VideoCardGridLimits.maxColumns(640f, 0f))
    }
}
