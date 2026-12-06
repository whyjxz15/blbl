package blbl.cat3399.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 参考 bnbn fd068ab 的切集测试，按本仓库的入口与视频匹配条件适配。 */
class PlayerAutoResumePartSwitchTest {
    private val parts = listOf(
        PlayerPlaylistItem(bvid = "bv1", cid = 100L),
        PlayerPlaylistItem(bvid = "bv1", cid = 200L),
        PlayerPlaylistItem(bvid = "bv1", cid = 300L),
    )

    // 实际行为：至少两项，CID 不同且入口不是 PAGE/PARTS 时，找同视频或空 BVID
    // 的首个匹配项；没有匹配项或匹配项是当前索引时不切集。取消状态由调用方检查。
    @Test
    fun anotherPartIsFoundForRecommendationOrNonListEntry() {
        assertEquals(2, findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, null, 0))
        assertEquals(2, findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, PlayerVideoListKind.RECOMMEND, 0))
    }

    @Test
    fun currentMissingOrUnknownHistoryDoesNotSwitch() {
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 100L, null, 0))
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, null, null, 0))
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 999L, null, 0))
        assertNull(findAutoResumePartSwitchIndex(listOf(parts.first()), "bv1", 100L, 300L, null, 0))
    }

    @Test
    fun singleMatchingPartDoesNotSwitch() {
        // 即使历史 CID 与当前 CID 不同、唯一条目能匹配，也不能切集。
        assertNull(findAutoResumePartSwitchIndex(listOf(parts[1]), "bv1", 100L, 200L, null, -1))
        assertNull(findAutoResumePartSwitchIndex(emptyList(), "bv1", 100L, 200L, null, -1))
    }

    @Test
    fun matchingCurrentIndexDoesNotRestartCurrentPart() {
        // 列表索引与当前 CID 不一致时，匹配到当前索引也不能调用切集。
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 200L, null, 1))
        assertEquals(1, findAutoResumePartSwitchIndex(parts, "bv1", 100L, 200L, null, 0))
        assertEquals(1, findAutoResumePartSwitchIndex(parts, "bv1", 100L, 200L, null, -1))
    }

    @Test
    fun explicitEpisodeSelectionIsNotOverridden() {
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, PlayerVideoListKind.PAGE, 0))
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, PlayerVideoListKind.PARTS, 0))
    }

    @Test
    fun onlySameVideoOrBlankBvidCanMatch() {
        val mixed = listOf(
            PlayerPlaylistItem(bvid = "other", cid = 300L),
            PlayerPlaylistItem(bvid = "", cid = 300L),
            PlayerPlaylistItem(bvid = "bv1", cid = 300L),
        )
        assertEquals(1, findAutoResumePartSwitchIndex(mixed, "bv1", 100L, 300L, null, 0))
        assertNull(findAutoResumePartSwitchIndex(listOf(parts[0], mixed[0]), "bv1", 100L, 300L, null, 0))
    }
}
