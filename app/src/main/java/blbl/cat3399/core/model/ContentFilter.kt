package blbl.cat3399.core.model

import blbl.cat3399.core.net.BiliClient

/**
 * 推荐页内容过滤 v1.0：标题词/正则/最低播放/最低弹幕，直读 VideoCard 字段。
 * 字段缺失（null）时跳过该条规则，按通过处理。
 */
object ContentFilter {
    private fun lines(raw: String) = raw.lines().map { it.trim() }.filter { it.isNotBlank() }

    fun apply(items: List<VideoCard>): List<VideoCard> {
        val prefs = BiliClient.prefs
        if (!prefs.contentFilterEnabled) return items

        val keywords = lines(prefs.contentFilterKeywords)
        val regexes = lines(prefs.contentFilterRegex).mapNotNull { runCatching { Regex(it) }.getOrNull() }
        val minPlay = prefs.contentFilterMinPlayCount.takeIf { it > 0 }
        val minDanmaku = prefs.contentFilterMinDanmaku.takeIf { it > 0 }

        if (keywords.isEmpty() && regexes.isEmpty() && minPlay == null && minDanmaku == null) return items

        return items.filter { card ->
            if (keywords.any { card.title.contains(it, ignoreCase = true) }) return@filter false
            if (regexes.any { it.containsMatchIn(card.title) }) return@filter false
            if (minPlay != null && (card.view ?: 0L) < minPlay.toLong()) return@filter false
            if (minDanmaku != null) {
                val dm = card.danmaku ?: return@filter true
                if (dm < minDanmaku.toLong()) return@filter false
            }
            true
        }
    }
}
