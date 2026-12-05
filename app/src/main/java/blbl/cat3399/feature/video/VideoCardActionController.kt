package blbl.cat3399.feature.video

import android.content.Context
import blbl.cat3399.R
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.BiliApiException
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.model.VideoCard
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.ui.AppToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface VideoCardDismissBehavior {
    data object LocalNotInterested : VideoCardDismissBehavior

    data object DeleteHistory : VideoCardDismissBehavior

    data object DeleteToView : VideoCardDismissBehavior

    data class DeleteFavFolderItem(
        val mediaId: Long,
    ) : VideoCardDismissBehavior

    /**
     * Remove the card from the in-memory play queue only (no server call).
     * Used by the player's playlist panel where "删除" means "remove from this queue".
     */
    data class RemoveFromPlayQueue(
        /** 返回是否真的删掉了。 */
        val onRemoved: (stableKey: String) -> Boolean,
    ) : VideoCardDismissBehavior
}

class VideoCardActionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dismissBehavior: VideoCardDismissBehavior,
    private val onOpenDetail: (VideoCard, Int) -> Unit,
    private val onOpenUp: (VideoCard) -> Unit,
    private val onCardRemoved: (String) -> Unit = {},
    private val onWatchProgressCleared: (String) -> Unit = {},
    private val longPressActionProvider: () -> String = { BiliClient.prefs.videoCardLongPressAction },
) : VideoCardActionDelegate {
    private val inFlightActionKeys = HashSet<String>()

    override fun resolveLongPressAction(
        card: VideoCard,
        position: Int,
    ): VideoCardConfiguredLongPressAction {
        val configured = VideoCardConfiguredLongPressAction.fromPref(longPressActionProvider())
        // 稍后再看页的第一个动作是「清除观看进度」而不是「添加到稍后再看」：
        // 配置为「稍后再看」的长按在该页回退为手动选择（弹出 4 按钮），避免长按变死键。
        if (configured == VideoCardConfiguredLongPressAction.WATCH_LATER &&
            dismissBehavior is VideoCardDismissBehavior.DeleteToView
        ) {
            return VideoCardConfiguredLongPressAction.MANUAL
        }
        return configured
    }

    override fun manualActions(
        card: VideoCard,
        position: Int,
    ): List<VideoCardQuickAction> {
        // 84 号：浮层从 4 格改 2×4 八格，格内容由「页面设置 → 长按菜单按钮」勾选的
        // 有序集合决定（最多 8 格，不足时留现有 4 格兜底）。
        // 稍后再看页第一位仍是「清除观看进度」（只在本机隐藏，不删服务端记录），
        // 不占 11 候选名额，保持原第 1 格行为。
        val configured = BiliClient.prefs.cardLongPressActions
        val menuActions = VideoCardMenuActions.build(context, configured)
        if (menuActions.isEmpty()) {
            // 未配置/全关：回退原 4 格形态，浮层不至于空。
            val firstAction =
                if (dismissBehavior is VideoCardDismissBehavior.DeleteToView) {
                    VideoCardQuickAction.clearProgress(context.getString(R.string.video_card_action_clear_progress))
                } else {
                    VideoCardQuickAction.watchLater(context.getString(R.string.video_card_action_watch_later))
                }
            return listOf(
                firstAction,
                VideoCardQuickAction.videoDislike(context.getString(R.string.video_card_action_video_dislike)),
                VideoCardQuickAction.upDislike(context.getString(R.string.video_card_action_up_dislike)),
                VideoCardQuickAction.dismiss(context.getString(dismissActionLabelRes())),
            )
        }
        val actions = ArrayList<VideoCardQuickAction>(menuActions.size + 1)
        if (dismissBehavior is VideoCardDismissBehavior.DeleteToView) {
            actions.add(VideoCardQuickAction.clearProgress(context.getString(R.string.video_card_action_clear_progress)))
        }
        actions.addAll(menuActions.map { it.toQuickAction() })
        return actions
    }

    private fun VideoCardMenuAction.toQuickAction(): VideoCardQuickAction =
        VideoCardQuickAction(
            id = VideoCardQuickActionId.fromMenuId(this.id),
            iconResId = iconResId,
            textLabel = label,
            contentDescription = contentDescription,
        )

    override fun onActionSelected(
        card: VideoCard,
        position: Int,
        action: VideoCardQuickAction,
    ) {
        when (action.id) {
            VideoCardQuickActionId.CLEAR_PROGRESS -> clearLocalWatchProgress(card)
            VideoCardQuickActionId.WATCH_LATER -> addToWatchLater(card)
            VideoCardQuickActionId.VIDEO_DISLIKE -> dislikeVideo(card)
            VideoCardQuickActionId.UP_DISLIKE -> dislikeUp(card)
            VideoCardQuickActionId.DISMISS -> dismissCard(card)
            VideoCardQuickActionId.VISIT_UP -> visitUp(card)
            VideoCardQuickActionId.TOO_MUCH -> dislikeVideo(card)
            VideoCardQuickActionId.RECOMMENDED -> dislikeVideo(card)
            VideoCardQuickActionId.BLOCK_UP -> blockUp(card)
            VideoCardQuickActionId.INCOGNITO -> incognitoCard(card)
            VideoCardQuickActionId.AI_SUMMARY -> AppToast.show(context, context.getString(R.string.video_card_action_ai_summary_todo))
            VideoCardQuickActionId.CHANNEL_1 -> dislikeChannel(card)
            VideoCardQuickActionId.CHANNEL_2 -> dislikeChannel(card)
        }
    }

    private fun visitUp(card: VideoCard) {
        val upMid = card.ownerMid?.takeIf { it > 0L }
        if (upMid == null) {
            AppToast.show(context, context.getString(R.string.video_card_action_up_dislike_unavailable))
            return
        }
        onOpenUp(card)
    }

    // 84 号：拉黑UP主（B 站关系接口 act=5），成功后本卡片隐藏。
    private fun blockUp(card: VideoCard) {
        val upMid = card.ownerMid?.takeIf { it > 0L }
        if (upMid == null) {
            AppToast.show(context, context.getString(R.string.video_card_action_up_dislike_unavailable))
            return
        }
        val stableKey = card.stableKey()
        val actionKey = buildActionKey(card = card, suffix = "block_up")
        if (!markInFlight(actionKey)) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { BiliApi.modifyRelation(fid = upMid, act = 5) }
                VideoCardVisibilityFilter.hide(stableKey)
                onCardRemoved(stableKey)
                AppToast.show(context, context.getString(R.string.video_card_action_block_up_done))
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                AppLog.w("VideoCardAction", "block up failed mid=$upMid", t)
                AppToast.show(context, errorMessage(t))
            } finally {
                clearInFlight(actionKey)
            }
        }
    }

    // 84 号：单视频无痕——本机隐藏卡片（不上传任何负反馈，不留记录）。
    private fun incognitoCard(card: VideoCard) {
        val stableKey = card.stableKey()
        VideoCardVisibilityFilter.hide(stableKey)
        onCardRemoved(stableKey)
        AppToast.show(context, context.getString(R.string.video_card_action_incognito_done))
    }

    // 84 号：频道1/频道2——按 PiliPlus 语义是对该视频的标签（频道）提交负反馈。
    // 我们的标签长按功能没做、VideoCard 没带标签数据，功能搁置中：先按视频负反馈
    // 接口（reason_id=1）处理并在台账记录，等标签数据接上再换成 feedback_id。
    private fun dislikeChannel(card: VideoCard) {
        dislikeVideo(card)
    }

    private fun addToWatchLater(card: VideoCard) {
        val safeBvid = card.bvid.trim()
        val safeAid = card.aid?.takeIf { it > 0L }
        if (safeBvid.isBlank() && safeAid == null) {
            AppToast.show(context, context.getString(R.string.video_card_action_missing_video_id))
            return
        }
        val actionKey = buildActionKey(card = card, suffix = "watch_later")
        if (!markInFlight(actionKey)) return

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    BiliApi.toViewAdd(
                        bvid = safeBvid.takeIf { it.isNotBlank() },
                        aid = safeAid,
                    )
                }
                AppToast.show(context, context.getString(R.string.video_card_action_watch_later_done))
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                AppLog.w("VideoCardAction", "watch later failed bvid=$safeBvid aid=$safeAid", t)
                AppToast.show(context, errorMessage(t))
            } finally {
                clearInFlight(actionKey)
            }
        }
    }

    // 对视频不感兴趣：本卡片先隐藏，再走推荐反馈接口（reason_id=1 内容不感兴趣）减少同类推荐
    private fun dislikeVideo(card: VideoCard) {
        val stableKey = card.stableKey()
        val actionKey = buildActionKey(card = card, suffix = "dislike_video")
        if (!markInFlight(actionKey)) return
        VideoCardVisibilityFilter.hide(stableKey)
        onCardRemoved(stableKey)
        AppToast.show(context, context.getString(R.string.video_card_action_video_dislike_done))
        scope.launch {
            try {
                withContext(Dispatchers.IO) { BiliApi.videoFeedbackDislike(card) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                AppLog.w("VideoCardAction", "video dislike failed stableKey=$stableKey", t)
            } finally {
                clearInFlight(actionKey)
            }
        }
    }

    // 对 UP 主不感兴趣：同一个推荐反馈接口但 reason_id=4（官方语义「不想看此UP主」），
    // 不走拉黑（bnbn 原实现是拉黑接口，按需求改为反馈接口）
    private fun dislikeUp(card: VideoCard) {
        val upMid = card.ownerMid?.takeIf { it > 0L }
        if (upMid == null) {
            AppToast.show(context, context.getString(R.string.video_card_action_up_dislike_unavailable))
            return
        }
        val stableKey = card.stableKey()
        val actionKey = buildActionKey(card = card, suffix = "dislike_up")
        if (!markInFlight(actionKey)) return
        VideoCardVisibilityFilter.hide(stableKey)
        onCardRemoved(stableKey)
        AppToast.show(context, context.getString(R.string.video_card_action_up_dislike_done))
        scope.launch {
            try {
                withContext(Dispatchers.IO) { BiliApi.videoFeedbackUpDislike(card) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                AppLog.w("VideoCardAction", "up dislike failed mid=$upMid stableKey=$stableKey", t)
            } finally {
                clearInFlight(actionKey)
            }
        }
    }

    /**
     * 只在本机把这视频当成"没看过"（不碰服务端观看记录，B站其它端仍会显示进度）。
     * 记一笔标记让重新进页面也不再显示，点开播放时会自动撤掉标记。
     */
    private fun clearLocalWatchProgress(card: VideoCard) {
        val bvid = card.bvid.trim()
        if (bvid.isBlank()) {
            AppToast.show(context, context.getString(R.string.video_card_action_missing_video_id))
            return
        }
        BiliClient.prefs.markToViewProgressCleared(bvid)
        onWatchProgressCleared(card.stableKey())
        AppToast.show(context, context.getString(R.string.video_card_action_clear_progress_done))
    }

    private fun dismissCard(card: VideoCard) {
        when (dismissBehavior) {
            VideoCardDismissBehavior.LocalNotInterested -> {
                val actionKey = buildActionKey(card = card, suffix = "not_interested")
                if (!markInFlight(actionKey)) return

                val stableKey = card.stableKey()
                VideoCardVisibilityFilter.hide(stableKey)
                onCardRemoved(stableKey)
                AppToast.show(context, context.getString(R.string.video_card_action_not_interested_done))

                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            BiliApi.videoFeedbackDislike(card)
                        }
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        AppLog.w("VideoCardAction", "report not interested failed stableKey=$stableKey", t)
                    } finally {
                        clearInFlight(actionKey)
                    }
                }
            }

            else -> {
                val actionKey = buildActionKey(card = card, suffix = "dismiss")
                if (!markInFlight(actionKey)) return

                // Special case: RemoveFromPlayQueue is pure in-memory, no server call.
                val removeFromPlayQueue = dismissBehavior as? VideoCardDismissBehavior.RemoveFromPlayQueue
                if (removeFromPlayQueue != null) {
                    val stableKey = card.stableKey()
                    if (removeFromPlayQueue.onRemoved(stableKey)) {
                        onCardRemoved(stableKey)
                        AppToast.show(context, context.getString(R.string.video_card_action_remove_from_playlist_done))
                    } else {
                        AppToast.show(context, context.getString(R.string.video_card_action_remove_from_playlist_unavailable))
                    }
                    clearInFlight(actionKey)
                    return
                }

                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            when (val behavior = dismissBehavior) {
                                VideoCardDismissBehavior.DeleteHistory -> {
                                    BiliApi.historyDelete(kid = buildHistoryKid(card))
                                    BiliClient.prefs.markHistoryDeleted(card.bvid)
                                }

                                VideoCardDismissBehavior.DeleteToView -> {
                                    BiliApi.toViewDelete(aid = resolveAid(card))
                                }

                                is VideoCardDismissBehavior.DeleteFavFolderItem -> {
                                    val aid = resolveAid(card)
                                    BiliApi.favResourceDelete(
                                        aid = aid,
                                        mediaId = behavior.mediaId,
                                    )
                                }

                                VideoCardDismissBehavior.LocalNotInterested -> Unit

                                is VideoCardDismissBehavior.RemoveFromPlayQueue -> {
                                    // Already handled above; should not reach here.
                                    Unit
                                }
                            }
                        }
                        onCardRemoved(card.stableKey())
                        AppToast.show(context, context.getString(R.string.video_card_action_delete_done))
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        AppLog.w("VideoCardAction", "delete failed key=${card.stableKey()} behavior=$dismissBehavior", t)
                        AppToast.show(context, errorMessage(t))
                    } finally {
                        clearInFlight(actionKey)
                    }
                }
            }
        }
    }

    private suspend fun resolveAid(card: VideoCard): Long {
        card.aid?.takeIf { it > 0L }?.let { return it }
        val bvid = card.bvid.trim().takeIf { it.isNotBlank() } ?: throw BiliApiException(apiCode = -400, apiMessage = "missing_video_id")
        return BiliApi.videoDetail(bvid).aid?.takeIf { it > 0L }
            ?: throw BiliApiException(apiCode = -400, apiMessage = "missing_video_id")
    }

    private suspend fun buildHistoryKid(card: VideoCard): String {
        return when (card.business?.trim()) {
            "pgc" -> {
                val seasonId = card.seasonId?.takeIf { it > 0L } ?: throw BiliApiException(apiCode = -400, apiMessage = "missing_history_kid")
                "pgc_$seasonId"
            }

            // 历史页的卡片一定带 business；稍后再看等列表解析出的卡片没有该字段，
            // 按普通稿件处理（观看记录 kid 为 archive_<aid>）。
            else -> "archive_${resolveAid(card)}"
        }
    }

    private fun dismissActionLabelRes(): Int {
        return when (dismissBehavior) {
            VideoCardDismissBehavior.LocalNotInterested -> R.string.video_card_action_not_interested
            is VideoCardDismissBehavior.RemoveFromPlayQueue -> R.string.video_card_action_remove_from_playlist
            else -> R.string.video_card_action_delete
        }
    }

    private fun buildActionKey(
        card: VideoCard,
        suffix: String,
    ): String = "${card.stableKey()}|$suffix"

    private fun markInFlight(actionKey: String): Boolean {
        synchronized(inFlightActionKeys) {
            return inFlightActionKeys.add(actionKey)
        }
    }

    private fun clearInFlight(actionKey: String) {
        synchronized(inFlightActionKeys) {
            inFlightActionKeys.remove(actionKey)
        }
    }

    private fun errorMessage(t: Throwable): String {
        val raw = (t as? BiliApiException)?.apiMessage?.trim().orEmpty().ifBlank { t.message.orEmpty().trim() }
        return when {
            raw.isBlank() -> context.getString(R.string.video_card_action_failed)
            raw == "missing_history_kid" -> context.getString(R.string.video_card_action_missing_video_id)
            raw == "missing_video_id" -> context.getString(R.string.video_card_action_missing_video_id)
            else -> raw
        }
    }
}

/**
 * 84 号：11 候选 → 八格动作。标签/描述用自己的措辞；图标：已有 4 个 + MDI 5 个
 * （merge-plan/assets-84 底稿，Apache-2.0）；AI总结/频道1/频道2 = 文字格（iconResId=null）。
 */
internal object VideoCardMenuActions {
    fun build(
        context: Context,
        prefKeys: List<String>,
        maxCount: Int = 8,
    ): List<VideoCardMenuAction> {
        val out = ArrayList<VideoCardMenuAction>(maxCount)
        val seen = HashSet<VideoCardMenuActionId>()
        for (key in prefKeys) {
            if (out.size >= maxCount) break
            val id = VideoCardMenuActionId.fromPrefKey(key) ?: continue
            if (!seen.add(id)) continue
            out.add(actionOf(context, id))
        }
        return out
    }

    fun actionOf(
        context: Context,
        id: VideoCardMenuActionId,
    ): VideoCardMenuAction =
        when (id) {
            VideoCardMenuActionId.WATCH_LATER ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_watch_later),
                    iconResId = R.drawable.ic_mdi_watch_later_outline,
                    contentDescription = context.getString(R.string.video_card_action_watch_later),
                )
            VideoCardMenuActionId.CONTENT_DISLIKE ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_content_dislike),
                    iconResId = R.drawable.ic_video_card_not_interested,
                    contentDescription = context.getString(R.string.video_card_action_content_dislike),
                )
            VideoCardMenuActionId.UP_DISLIKE ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_up_dislike),
                    iconResId = R.drawable.ic_mdi_thumb_down_outline,
                    contentDescription = context.getString(R.string.video_card_action_up_dislike),
                )
            VideoCardMenuActionId.VISIT_UP ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_visit_up),
                    iconResId = R.drawable.ic_mdi_account_circle_outline,
                    contentDescription = context.getString(R.string.video_card_action_visit_up),
                )
            VideoCardMenuActionId.TOO_MUCH ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_too_much),
                    iconResId = R.drawable.ic_mdi_cancel,
                    contentDescription = context.getString(R.string.video_card_action_too_much),
                )
            VideoCardMenuActionId.RECOMMENDED ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_recommended),
                    iconResId = R.drawable.ic_mdi_thumb_down_outline,
                    contentDescription = context.getString(R.string.video_card_action_recommended),
                )
            VideoCardMenuActionId.BLOCK_UP ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_block_up),
                    iconResId = R.drawable.ic_mdi_cancel,
                    contentDescription = context.getString(R.string.video_card_action_block_up),
                )
            VideoCardMenuActionId.INCOGNITO ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_incognito),
                    iconResId = R.drawable.ic_mdi_incognito,
                    contentDescription = context.getString(R.string.video_card_action_incognito),
                )
            VideoCardMenuActionId.AI_SUMMARY ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_ai_summary),
                    iconResId = null,
                    contentDescription = context.getString(R.string.video_card_action_ai_summary),
                )
            VideoCardMenuActionId.CHANNEL_1 ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_channel_1),
                    iconResId = null,
                    contentDescription = context.getString(R.string.video_card_action_channel_1),
                )
            VideoCardMenuActionId.CHANNEL_2 ->
                VideoCardMenuAction(
                    id = id,
                    label = context.getString(R.string.video_card_action_channel_2),
                    iconResId = null,
                    contentDescription = context.getString(R.string.video_card_action_channel_2),
                )
        }
}
