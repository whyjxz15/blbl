package blbl.cat3399.core.api

import java.util.Calendar
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bangumi (bgm.tv) 新番表解析测试（39 号，手动移植自 xmbl4399）。
 * 测试点参照 xiangagou163 的 4 个新番表测试（中文标题优先、无评分不显示、
 * 缓存 key 区分、解析稳定），按本仓库 BangumiApi 的实现改写；
 * 解析函数与缓存 TTL 判断为此从私有拆成 internal。
 */
class BangumiApiParseTest {
    private fun subject(
        id: Long = 101,
        name: String = "Japanese title",
        nameCn: String? = "中文标题",
        coverCommon: String? = "https://lain.bgm.tv/cover/common.jpg",
        coverMedium: String? = null,
        coverLarge: String? = null,
        coverSmall: String? = null,
        score: Double? = 8.5,
        eps: Int = 12,
        aired: Int = 6,
        tags: List<Pair<String, Int>> = listOf("动作" to 30, "动作" to 12, "奇幻" to 9),
        metaTags: List<String> = listOf("日本", "TV"),
        airDate: String? = "2024-01-10",
        date: String? = "2024-01-10",
    ): JSONObject {
        val images = JSONObject()
        coverSmall?.let { images.put("small", it) }
        coverCommon?.let { images.put("common", it) }
        coverMedium?.let { images.put("medium", it) }
        coverLarge?.let { images.put("large", it) }
        val rating = JSONObject().put("score", score ?: JSONObject.NULL)
        val tagsArr = JSONArray()
        tags.forEach { (n, c) -> tagsArr.put(JSONObject().put("name", n).put("count", c)) }
        val metaArr = JSONArray()
        metaTags.forEach { metaArr.put(it) }
        val obj =
            JSONObject()
                .put("id", id)
                .put("name", name)
                .put("name_cn", nameCn ?: JSONObject.NULL)
                .put("images", images)
                .put("rating", rating)
                .put("tags", tagsArr)
                .put("meta_tags", metaArr)
                .put("eps", eps)
                .put("aired", aired)
        airDate?.let { obj.put("air_date", it) } ?: obj.put("air_date", JSONObject.NULL)
        date?.let { obj.put("date", it) } ?: obj.put("date", JSONObject.NULL)
        return obj
    }

    @Test
    fun parseItem_prefersChineseTitleAndMapsScoreAndEps() {
        val item = BangumiApi.parseItem(subject())
        assertEquals("中文标题", item.nameCn)
        assertEquals("Japanese title", item.name)
        assertEquals(8.5, item.score!!, 0.001)
        assertEquals(12, item.totalEpisodes)
        assertEquals(6, item.airedEpisodes)
        assertEquals("6/12集", item.episodeText)
        assertEquals("中文标题", item.searchKeyword)
        // tag 白名单：动作不在词表、奇幻(T1)命中
        assertEquals(listOf("奇幻"), item.tags)
    }

    @Test
    fun parseItem_zeroScoreAndZeroEpsBecomeNull() {
        val item = BangumiApi.parseItem(subject(score = 0.0, eps = 0, aired = 0, nameCn = null))
        assertNull(item.score)
        assertNull(item.totalEpisodes)
        assertNull(item.episodeText)
        // 无中文名时搜索用原名
        assertEquals("Japanese title", item.searchKeyword)
    }

    @Test
    fun parseItem_airDatePreferredOverBrowseDate() {
        val item = BangumiApi.parseItem(subject(airDate = "2024-01-10", date = "2024-01-05"))
        assertEquals("2024-01-10", item.airDate)
        val fallback = BangumiApi.parseItem(subject(airDate = null, date = "2024-02-20"))
        assertEquals("2024-02-20", fallback.airDate)
    }

    @Test
    fun parseItem_coverFallsBackByPrecision_mediumDefault() {
        // 默认（medium）：common 缺失时退 medium，再退 large
        val item = BangumiApi.parseItem(subject(coverCommon = null, coverMedium = "m.jpg", coverLarge = "l.jpg"))
        assertEquals("m.jpg", item.coverUrl)
        val lastResort = BangumiApi.parseItem(subject(coverCommon = null, coverMedium = null, coverLarge = "l.jpg"))
        assertEquals("l.jpg", lastResort.coverUrl)
    }

    @Test
    fun pickTags_tier1FirstThenTier2AtMostTwo() {
        assertEquals(listOf("战斗", "奇幻"), BangumiApi.pickTags(listOf("战斗", "奇幻", "漫画改"), listOf("原创")))
        // Tier1 无命中时 Tier2 兜底
        assertEquals(listOf("漫画改", "原创"), BangumiApi.pickTags(listOf("漫画改", "科幻片", "原创"), emptyList()))
        // tags 与 meta_tags 并集去重；都不命中返回空
        assertTrue(BangumiApi.pickTags(listOf("日本", "科幻片"), listOf("日本")).isEmpty())
    }

    @Test
    fun parseTagNames_sortsByVoteCountDescending() {
        val tags =
            JSONArray()
                .put(JSONObject().put("name", "冷门").put("count", 1))
                .put(JSONObject().put("name", "热门").put("count", 54))
        assertEquals(listOf("热门", "冷门"), BangumiApi.parseTagNames(tags))
        assertNull(BangumiApi.parseTagNames(null).firstOrNull())
    }

    @Test
    fun parseStringArray_deduplicatesKeepingOrder() {
        val arr = JSONArray().put("日本").put("TV").put("日本").put("中国")
        assertEquals(listOf("日本", "TV", "中国"), BangumiApi.parseStringArray(arr))
        assertTrue(BangumiApi.parseStringArray(null).isEmpty())
    }

    @Test
    fun cacheTtl_currentYearTwelveHoursHistoryYearThirtyDays() {
        val now = Calendar.getInstance()
        val twelveHoursMs = 12L * 60 * 60 * 1000
        val thirtyDaysMs = 30L * 24 * 60 * 60 * 1000
        assertEquals(twelveHoursMs, BangumiApi.cacheTtlMs(now.get(Calendar.YEAR), now))
        assertEquals(thirtyDaysMs, BangumiApi.cacheTtlMs(now.get(Calendar.YEAR) - 1, now))
    }

    @Test
    fun parseItems_mapsWholeMonthList() = runBlocking {
        val arr = JSONArray().put(subject(id = 1)).put(subject(id = 2, nameCn = null))
        val items = BangumiApi.parseItems(arr)
        assertEquals(2, items.size)
        assertEquals(1L, items[0].id)
        assertEquals(2L, items[1].id)
    }
}
