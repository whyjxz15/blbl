package blbl.cat3399.feature.video

import androidx.annotation.DrawableRes
import blbl.cat3399.R
import blbl.cat3399.core.model.VideoCard
import blbl.cat3399.core.prefs.AppPrefs

enum class VideoCardConfiguredLongPressAction {
    MANUAL,
    WATCH_LATER,
    VIDEO_DISLIKE,
    UP_DISLIKE,
    DISMISS,
    ;

    companion object {
        fun fromPref(value: String): VideoCardConfiguredLongPressAction {
            return when (AppPrefs.normalizeVideoCardLongPressAction(value)) {
                AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_WATCH_LATER -> WATCH_LATER
                AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_VIDEO_DISLIKE -> VIDEO_DISLIKE
                AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_UP_DISLIKE -> UP_DISLIKE
                AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_DISMISS -> DISMISS
                else -> MANUAL
            }
        }
    }
}

/** 直接长按的目标与菜单里是否显示该按钮无关。 */
internal fun VideoCardConfiguredLongPressAction.directActionId(): VideoCardQuickActionId? =
    when (this) {
        VideoCardConfiguredLongPressAction.MANUAL -> null
        VideoCardConfiguredLongPressAction.WATCH_LATER -> VideoCardQuickActionId.WATCH_LATER
        VideoCardConfiguredLongPressAction.VIDEO_DISLIKE -> VideoCardQuickActionId.VIDEO_DISLIKE
        VideoCardConfiguredLongPressAction.UP_DISLIKE -> VideoCardQuickActionId.UP_DISLIKE
        // 直接长按的「不感兴趣」不能复用各列表的删除动作。
        VideoCardConfiguredLongPressAction.DISMISS -> VideoCardQuickActionId.VIDEO_DISLIKE
    }

enum class VideoCardQuickActionId {
    CLEAR_PROGRESS,
    WATCH_LATER,
    VIDEO_DISLIKE,
    UP_DISLIKE,
    DISMISS,
    VISIT_UP,
    TOO_MUCH,
    RECOMMENDED,
    BLOCK_UP,
    INCOGNITO,
    AI_SUMMARY,
    CHANNEL_1,
    CHANNEL_2,
    ;

    /** 84 号：由菜单候选 id 反查（旧四格固定键不受影响）。 */
    companion object {
        fun fromMenuId(menuId: VideoCardMenuActionId): VideoCardQuickActionId =
            when (menuId) {
                VideoCardMenuActionId.WATCH_LATER -> WATCH_LATER
                VideoCardMenuActionId.CONTENT_DISLIKE -> VIDEO_DISLIKE
                VideoCardMenuActionId.UP_DISLIKE -> UP_DISLIKE
                VideoCardMenuActionId.VISIT_UP -> VISIT_UP
                VideoCardMenuActionId.TOO_MUCH -> TOO_MUCH
                VideoCardMenuActionId.RECOMMENDED -> RECOMMENDED
                VideoCardMenuActionId.BLOCK_UP -> BLOCK_UP
                VideoCardMenuActionId.INCOGNITO -> INCOGNITO
                VideoCardMenuActionId.AI_SUMMARY -> AI_SUMMARY
                VideoCardMenuActionId.CHANNEL_1 -> CHANNEL_1
                VideoCardMenuActionId.CHANNEL_2 -> CHANNEL_2
            }
    }
}

internal fun isUnavailableVideoCardAction(id: VideoCardQuickActionId, card: VideoCard): Boolean =
    when (id) {
        VideoCardQuickActionId.TOO_MUCH, VideoCardQuickActionId.RECOMMENDED,
        VideoCardQuickActionId.INCOGNITO, VideoCardQuickActionId.AI_SUMMARY,
        VideoCardQuickActionId.CHANNEL_1, VideoCardQuickActionId.CHANNEL_2 -> true
        VideoCardQuickActionId.VISIT_UP, VideoCardQuickActionId.BLOCK_UP,
        VideoCardQuickActionId.UP_DISLIKE -> (card.ownerMid ?: 0L) <= 0L
        VideoCardQuickActionId.WATCH_LATER -> !card.hasVideoDetailIdentity()
        VideoCardQuickActionId.CLEAR_PROGRESS -> card.bvid.isBlank()
        else -> false
    }

data class VideoCardQuickAction(
    val id: VideoCardQuickActionId,
    /** 84 号：可为空 = 文字格（频道1/频道2；AI总结已改用 ic_piliplus_ai_circle 图标）。 */
    @DrawableRes val iconResId: Int?,
    val contentDescription: CharSequence,
    /** 84 号：文字格显示的文案；图标格为空。 */
    val textLabel: String? = null,
) {
    companion object {
        /** 只在稍后再看页出现：本机隐藏该视频的观看进度（不碰服务端观看记录）。 */
        fun clearProgress(label: CharSequence): VideoCardQuickAction =
            VideoCardQuickAction(
                id = VideoCardQuickActionId.CLEAR_PROGRESS,
                iconResId = R.drawable.ic_video_card_delete_history,
                contentDescription = label,
            )

        fun watchLater(label: CharSequence): VideoCardQuickAction =
            VideoCardQuickAction(
                id = VideoCardQuickActionId.WATCH_LATER,
                iconResId = R.drawable.ic_video_card_watch_later,
                contentDescription = label,
            )

        fun videoDislike(label: CharSequence): VideoCardQuickAction =
            VideoCardQuickAction(
                id = VideoCardQuickActionId.VIDEO_DISLIKE,
                iconResId = R.drawable.ic_mdi_thumb_down_outline,
                contentDescription = label,
            )

        fun upDislike(label: CharSequence): VideoCardQuickAction =
            VideoCardQuickAction(
                id = VideoCardQuickActionId.UP_DISLIKE,
                iconResId = R.drawable.ic_video_card_up_dislike,
                contentDescription = label,
            )

        fun dismiss(label: CharSequence): VideoCardQuickAction =
            VideoCardQuickAction(
                id = VideoCardQuickActionId.DISMISS,
                iconResId = R.drawable.ic_video_card_delete,
                contentDescription = label,
            )
    }
}

interface VideoCardActionDelegate {
    fun resolveLongPressAction(
        card: VideoCard,
        position: Int,
    ): VideoCardConfiguredLongPressAction

    fun manualActions(
        card: VideoCard,
        position: Int,
    ): List<VideoCardQuickAction>

    fun onActionSelected(
        card: VideoCard,
        position: Int,
        action: VideoCardQuickAction,
    )
}

internal fun VideoCard.hasVideoDetailIdentity(): Boolean =
    bvid.isNotBlank() || (aid ?: 0L) > 0L

/**
 * 84 号：长按菜单 2×4 八格的候选动作（11 个，与 prefs 的 CARD_ACTION_* 一一对应）。
 * AI总结使用 PiliPlus 圆圈 AI 图标（ic_piliplus_ai_circle）；频道1/频道2 是文字格。
 */
enum class VideoCardMenuActionId(val prefKey: String) {
    WATCH_LATER(AppPrefs.CARD_ACTION_WATCH_LATER),
    CONTENT_DISLIKE(AppPrefs.CARD_ACTION_CONTENT_DISLIKE),
    UP_DISLIKE(AppPrefs.CARD_ACTION_UP_DISLIKE),
    VISIT_UP(AppPrefs.CARD_ACTION_VISIT_UP),
    TOO_MUCH(AppPrefs.CARD_ACTION_TOO_MUCH),
    RECOMMENDED(AppPrefs.CARD_ACTION_RECOMMENDED),
    BLOCK_UP(AppPrefs.CARD_ACTION_BLOCK_UP),
    INCOGNITO(AppPrefs.CARD_ACTION_INCOGNITO),
    AI_SUMMARY(AppPrefs.CARD_ACTION_AI_SUMMARY),
    CHANNEL_1(AppPrefs.CARD_ACTION_CHANNEL_1),
    CHANNEL_2(AppPrefs.CARD_ACTION_CHANNEL_2),
    ;

    companion object {
        fun fromPrefKey(key: String): VideoCardMenuActionId? = entries.firstOrNull { it.prefKey == key }
    }
}

/** 84 号：八格里的一格。label 显示在格内；iconResId 为空 = 文字格。 */
data class VideoCardMenuAction(
    val id: VideoCardMenuActionId,
    val label: String,
    val iconResId: Int?,
    val contentDescription: CharSequence,
)
