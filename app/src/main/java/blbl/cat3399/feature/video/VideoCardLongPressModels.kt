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

enum class VideoCardQuickActionId {
    CLEAR_PROGRESS,
    WATCH_LATER,
    VIDEO_DISLIKE,
    UP_DISLIKE,
    DISMISS,
}

data class VideoCardQuickAction(
    val id: VideoCardQuickActionId,
    @DrawableRes val iconResId: Int,
    val contentDescription: CharSequence,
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
                iconResId = R.drawable.ic_video_card_not_interested,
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
