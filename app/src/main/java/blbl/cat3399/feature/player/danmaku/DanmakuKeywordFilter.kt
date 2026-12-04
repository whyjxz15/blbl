package blbl.cat3399.feature.player.danmaku

import blbl.cat3399.core.prefs.AppPrefs

/**
 * 26 号：用户自定义弹幕关键词屏蔽（包含 / 完全匹配 / 正则），来源 y3881811 HEAD 快照。
 *
 * 与「跟随B站网页端弹幕屏蔽」的词表无关：这里是纯本机词表，
 * 由主设置页编辑，视频与直播弹幕共用同一套规则。
 */
internal object DanmakuKeywordFilter {
    class Rules(
        val include: List<String>,
        val exact: List<String>,
        val regexes: List<Regex>,
    ) {
        val isEmpty: Boolean
            get() = include.isEmpty() && exact.isEmpty() && regexes.isEmpty()

        val ruleCount: Int
            get() = include.size + exact.size + regexes.size
    }

    /** 总开关关闭或三份词表全空时返回 null（不过滤）。非法正则静默跳过。 */
    fun rulesFromPrefs(prefs: AppPrefs): Rules? {
        if (!prefs.danmakuKeywordShieldEnabled) return null
        val include =
            prefs.danmakuKeywordInclude
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
        val exact =
            prefs.danmakuKeywordExact
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
        val regexes =
            prefs.danmakuKeywordRegex
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .mapNotNull { runCatching { Regex(it) }.getOrNull() }
        val rules = Rules(include, exact, regexes)
        return if (rules.isEmpty) null else rules
    }

    /** 命中任一规则 = true（屏蔽）。包含/完全匹配不区分大小写，正则按原样。 */
    fun blocks(
        text: String,
        rules: Rules,
    ): Boolean =
        rules.include.any { text.contains(it, ignoreCase = true) } ||
            rules.exact.any { text.equals(it, ignoreCase = true) } ||
            rules.regexes.any { it.containsMatchIn(text) }
}
