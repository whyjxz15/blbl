package blbl.cat3399.feature.player.danmaku

import blbl.cat3399.core.model.Danmaku
import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuMergerTest {
    private fun danmaku(timeMs: Int, text: String, mode: Int = 1) = Danmaku(
        timeMs = timeMs,
        mode = mode,
        text = text,
        color = 0xFFFFFF,
        fontSize = 25,
        weight = 0,
    )

    @Test
    fun merge_collapses_same_text_within_five_seconds_of_the_first_one() {
        val merged = DanmakuMerger.merge(
            listOf(
                danmaku(1_000, "哈哈哈哈"),
                danmaku(3_000, "哈哈哈哈"),
                danmaku(6_000, "哈哈哈哈"),
            ),
        )
        assertEquals(listOf("哈哈哈哈 ×3"), merged.map { it.text })
        // 合并后出现在第一条的时间。
        assertEquals(1_000, merged.single().timeMs)
    }

    @Test
    fun merge_respects_custom_window() {
        val list =
            listOf(
                danmaku(1_000, "233333"),
                danmaku(8_000, "233333"),
                danmaku(12_000, "233333"),
            )
        // 10 秒窗口：1s 与 8s 合并，12s 与组首 1s 差 11s → 新组
        assertEquals(listOf("233333 ×2", "233333"), DanmakuMerger.merge(list, windowMs = 10_000L).map { it.text })
        // 默认 5 秒窗口：1s 与 8s 差 7s 不合并；8s 与 12s 差 4s 合并
        assertEquals(listOf("233333", "233333 ×2"), DanmakuMerger.merge(list).map { it.text })
    }

    @Test
    fun merge_keeps_other_text_between_duplicates() {
        val merged = DanmakuMerger.merge(
            listOf(
                danmaku(0, "前方高能"),
                danmaku(1_000, "无关弹幕"),
                danmaku(2_000, "前方高能"),
            ),
        )
        assertEquals(listOf("前方高能 ×2", "无关弹幕"), merged.map { it.text })
    }

    @Test
    fun merge_does_not_join_across_the_window() {
        val merged = DanmakuMerger.merge(
            listOf(
                danmaku(0, "233333"),
                danmaku(5_001, "233333"),
            ),
        )
        assertEquals(listOf("233333", "233333"), merged.map { it.text })
    }

    @Test
    fun merge_does_not_join_different_modes() {
        val merged = DanmakuMerger.merge(
            listOf(
                danmaku(0, "签到", mode = 1),
                danmaku(1_000, "签到", mode = 4),
            ),
        )
        assertEquals(listOf("签到", "签到"), merged.map { it.text })
    }

    @Test
    fun merge_leaves_single_and_unique_entries_untouched() {
        val input =
            listOf(
                danmaku(0, "只有一条"),
                danmaku(1_000, "另一条"),
            )
        val merged = DanmakuMerger.merge(input)
        assertEquals(input, merged)
    }

    @Test
    fun merge_returns_entries_sorted_by_time() {
        val merged = DanmakuMerger.merge(
            listOf(
                danmaku(9_000, "后"),
                danmaku(1_000, "先"),
                danmaku(2_000, "先"),
            ),
        )
        assertEquals(listOf(1_000, 9_000), merged.map { it.timeMs })
        assertEquals(listOf("先 ×2", "后"), merged.map { it.text })
    }
}
