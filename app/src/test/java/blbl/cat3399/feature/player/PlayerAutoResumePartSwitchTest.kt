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

    // 实际行为：CID 不同，入口不是 PAGE/PARTS 时，找同视频或空 BVID 的首个匹配项。
    // 不存在、CID 相同、入口为 PAGE/PARTS 时不切集。取消状态由调用方另行检查。
    @Test
    fun anotherPartIsFoundForRecommendationOrNonListEntry() {
        assertEquals(2, findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, null))
        assertEquals(2, findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, PlayerVideoListKind.RECOMMEND))
    }

    @Test
    fun currentMissingOrUnknownHistoryDoesNotSwitch() {
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 100L, null))
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, null, null))
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 999L, null))
        assertNull(findAutoResumePartSwitchIndex(listOf(parts.first()), "bv1", 100L, 300L, null))
    }

    @Test
    fun explicitEpisodeSelectionIsNotOverridden() {
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, PlayerVideoListKind.PAGE))
        assertNull(findAutoResumePartSwitchIndex(parts, "bv1", 100L, 300L, PlayerVideoListKind.PARTS))
    }

    @Test
    fun onlySameVideoOrBlankBvidCanMatch() {
        val mixed = listOf(
            PlayerPlaylistItem(bvid = "other", cid = 300L),
            PlayerPlaylistItem(bvid = "", cid = 300L),
            PlayerPlaylistItem(bvid = "bv1", cid = 300L),
        )
        assertEquals(1, findAutoResumePartSwitchIndex(mixed, "bv1", 100L, 300L, null))
        assertNull(findAutoResumePartSwitchIndex(mixed.take(1), "bv1", 100L, 300L, null))
    }
}
