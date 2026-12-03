package blbl.cat3399.core.api

import java.util.Locale

/** SponsorBlock category contract used by settings and playback filtering. */
object SponsorBlockCategories {
    const val SPONSOR = "sponsor"
    const val SELF_PROMO = "selfpromo"
    const val EXCLUSIVE_ACCESS = "exclusive_access"
    const val INTERACTION = "interaction"
    const val INTRO = "intro"
    const val OUTRO = "outro"
    const val PREVIEW = "preview"
    const val FILLER = "filler"
    const val MUSIC_OFF_TOPIC = "music_offtopic"
    const val OTHER = "clip"

    val AUTO_SKIP_KEYS: List<String> =
        listOf(
            SPONSOR,
            SELF_PROMO,
            EXCLUSIVE_ACCESS,
            INTERACTION,
            INTRO,
            OUTRO,
            PREVIEW,
            FILLER,
            MUSIC_OFF_TOPIC,
            OTHER,
        )

    private val autoSkipKeySet = AUTO_SKIP_KEYS.toSet()

    fun normalizeAutoSkipCategory(category: String?): String {
        val key = category?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            key == "padding" -> FILLER
            key in autoSkipKeySet -> key
            else -> OTHER
        }
    }

    fun normalizeSelectedAutoSkipCategories(categories: Collection<String>): List<String> {
        val selected = categories.mapTo(LinkedHashSet()) { normalizeAutoSkipCategory(it) }
        return AUTO_SKIP_KEYS.filter(selected::contains)
    }

    /** 进度条上片段的默认颜色（ARGB，随 SponsorBlock 官方习惯），用户可按类改。 */
    val SEGMENT_DEFAULT_COLORS: Map<String, Int> =
        mapOf(
            SPONSOR to 0xFF00D400.toInt(), // 绿
            SELF_PROMO to 0xFFFFFF00.toInt(), // 黄
            EXCLUSIVE_ACCESS to 0xFF008C98.toInt(), // 青
            INTERACTION to 0xFFCC00FF.toInt(), // 紫
            INTRO to 0xFF00FFFF.toInt(), // 青
            OUTRO to 0xFF0202ED.toInt(), // 深蓝
            PREVIEW to 0xFF008FD5.toInt(), // 蓝
            FILLER to 0xFFCCFF27.toInt(), // 黄绿
            MUSIC_OFF_TOPIC to 0xFFFF9900.toInt(), // 橙
            OTHER to 0xFF00A1D6.toInt(), // B 站蓝（其他片段）
        )

    /** 用户可改的颜色档（ARGB）。 */
    val SEGMENT_COLOR_CHOICES: List<Pair<Int, String>> =
        listOf(
            0xFF00D400.toInt() to "绿",
            0xFFFFFF00.toInt() to "黄",
            0xFF00FFFF.toInt() to "青",
            0xFFFF9900.toInt() to "橙",
            0xFFFF3333.toInt() to "红",
            0xFFCC00FF.toInt() to "紫",
            0xFF008FD5.toInt() to "蓝",
            0xFFFF6699.toInt() to "粉",
            0xFFF2F2F2.toInt() to "白",
            0xFF9E9E9E.toInt() to "灰",
        )

    fun defaultSegmentColor(category: String?): Int =
        SEGMENT_DEFAULT_COLORS[normalizeAutoSkipCategory(category)] ?: 0xFF00A1D6.toInt()

    /** 解析某类片段的实际颜色：用户改过用用户的，没改用默认。 */
    fun segmentColor(category: String?, overrides: Map<String, Int>): Int =
        overrides[normalizeAutoSkipCategory(category)] ?: defaultSegmentColor(category)
}
