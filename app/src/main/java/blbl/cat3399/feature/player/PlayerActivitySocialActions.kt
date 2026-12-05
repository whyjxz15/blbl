package blbl.cat3399.feature.player

import blbl.cat3399.core.log.AppLog
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import blbl.cat3399.R
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.BiliApiException
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.ui.AppToast
import blbl.cat3399.core.ui.popup.AppPopup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import blbl.cat3399.core.model.VideoCard

internal fun PlayerActivity.applyOsdButtonsVisibility() {
    val enabled = BiliClient.prefs.playerOsdButtons.toSet()
    val subtitleSupported = player?.capabilities?.subtitlesSupported ?: true

    binding.btnPrev.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_PREV)) View.VISIBLE else View.GONE
    binding.btnPlayPause.visibility = View.VISIBLE
    binding.btnNext.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_NEXT)) View.VISIBLE else View.GONE
    binding.btnSubtitle.visibility = if (subtitleSupported && enabled.contains(AppPrefs.PLAYER_OSD_BTN_SUBTITLE)) View.VISIBLE else View.GONE
    binding.btnDanmaku.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_DANMAKU)) View.VISIBLE else View.GONE
    binding.btnComments.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_COMMENTS)) View.VISIBLE else View.GONE
    binding.btnDetail.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_DETAIL)) View.VISIBLE else View.GONE
    binding.btnUp.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_UP)) View.VISIBLE else View.GONE
    binding.btnLike.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_LIKE)) View.VISIBLE else View.GONE
    binding.btnCoin.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_COIN)) View.VISIBLE else View.GONE
    binding.btnFav.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_FAV)) View.VISIBLE else View.GONE
    binding.btnToView.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_TO_VIEW)) View.VISIBLE else View.GONE
    binding.btnListPanel.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_LIST_PANEL)) View.VISIBLE else View.GONE
    binding.btnSponsorSubmit.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_SPONSOR_SUBMIT)) View.VISIBLE else View.GONE
    binding.btnAdvanced.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_ADVANCED)) View.VISIBLE else View.GONE
    binding.btnClosePlayer.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_CLOSE_PLAYER)) View.VISIBLE else View.GONE
    binding.btnAudioOnly.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_AUDIO_ONLY)) View.VISIBLE else View.GONE
    binding.btnInteract.visibility = if (enabled.contains(AppPrefs.PLAYER_OSD_BTN_INTERACT)) View.VISIBLE else View.GONE
    updateOsdSegmentButtonsVisibility()
    reorderOsdButtons()
    if (binding.btnLike.visibility != View.VISIBLE) cancelLikeButtonHoldGesture(resetTriggered = true)

    updateActionButtonsUi()
    updatePlaylistControls()

    // Focus fallback: avoid leaving focus on a hidden control after returning from Settings.
    val focused = currentFocus
    if (focused != null && focused.visibility != View.VISIBLE) {
        binding.btnPlayPause.post { focusFirstControl() }
    }
}

internal fun PlayerActivity.updateActionButtonsUi() {
    updateToViewButtonUi()
    updateLikeButtonUi()
    updateCoinButtonUi()
    updateFavButtonUi()
    updatePlayerInfoActionUi()
}

/**
 * 85 号：控制栏按钮顺序 = playerOsdButtons 存储顺序（「更多设置」锁底）。
 * controls_row 里正好是 20 个 OSD 按钮的平铺 LinearLayout，按存储顺序重新插入即可。
 */
private val osdButtonViews: Map<String, (PlayerActivity) -> View> =
    mapOf(
        AppPrefs.PLAYER_OSD_BTN_PREV to { it.binding.btnPrev },
        AppPrefs.PLAYER_OSD_BTN_PLAY_PAUSE to { it.binding.btnPlayPause },
        AppPrefs.PLAYER_OSD_BTN_NEXT to { it.binding.btnNext },
        AppPrefs.PLAYER_OSD_BTN_SUBTITLE to { it.binding.btnSubtitle },
        AppPrefs.PLAYER_OSD_BTN_DANMAKU to { it.binding.btnDanmaku },
        AppPrefs.PLAYER_OSD_BTN_COMMENTS to { it.binding.btnComments },
        AppPrefs.PLAYER_OSD_BTN_DETAIL to { it.binding.btnDetail },
        AppPrefs.PLAYER_OSD_BTN_UP to { it.binding.btnUp },
        AppPrefs.PLAYER_OSD_BTN_LIKE to { it.binding.btnLike },
        AppPrefs.PLAYER_OSD_BTN_COIN to { it.binding.btnCoin },
        AppPrefs.PLAYER_OSD_BTN_FAV to { it.binding.btnFav },
        AppPrefs.PLAYER_OSD_BTN_TO_VIEW to { it.binding.btnToView },
        AppPrefs.PLAYER_OSD_BTN_LIST_PANEL to { it.binding.btnListPanel },
        AppPrefs.PLAYER_OSD_BTN_SPONSOR_SUBMIT to { it.binding.btnSponsorSubmit },
        AppPrefs.PLAYER_OSD_BTN_SKIP_SEGMENT to { it.binding.btnSkipSegment },
        AppPrefs.PLAYER_OSD_BTN_VOTE_SEGMENT to { it.binding.btnVoteSegment },
        AppPrefs.PLAYER_OSD_BTN_CLOSE_PLAYER to { it.binding.btnClosePlayer },
        AppPrefs.PLAYER_OSD_BTN_AUDIO_ONLY to { it.binding.btnAudioOnly },
        AppPrefs.PLAYER_OSD_BTN_INTERACT to { it.binding.btnInteract },
        AppPrefs.PLAYER_OSD_BTN_ADVANCED to { it.binding.btnAdvanced },
    )

internal fun PlayerActivity.reorderOsdButtons() {
    val row = binding.controlsRow as? ViewGroup ?: return
    val order = BiliClient.prefs.playerOsdButtons
    if (order.isEmpty()) return
    val viewsByKey = osdButtonViews.mapValues { it.value(this) }
    val targetOrder = AppPrefs.applyOrder(osdButtonViews.keys.toList(), order) { it }
    var needsReorder = false
    val currentChildren = (0 until row.childCount).map { row.getChildAt(it) }
    val targetChildren = targetOrder.mapNotNull { viewsByKey[it] }
    if (currentChildren.size == targetChildren.size) {
        for (i in currentChildren.indices) {
            if (currentChildren[i] != targetChildren[i]) {
                needsReorder = true
                break
            }
        }
    } else {
        needsReorder = true
    }
    if (!needsReorder) return
    for (view in targetChildren) {
        row.removeView(view)
    }
    for (view in targetChildren) {
        row.addView(view)
    }
}

internal fun PlayerActivity.updateLikeButtonUi() {
    val active = actionLiked
    val colorRes = if (active) R.color.blbl_blue else R.color.blbl_text
    binding.btnLike.imageTintList = ContextCompat.getColorStateList(this, colorRes)
    binding.btnLike.isEnabled = true
    binding.btnLike.alpha = 1.0f
}

internal fun PlayerActivity.updateCoinButtonUi() {
    val active = actionCoinCount > 0
    val colorRes = if (active) R.color.blbl_blue else R.color.blbl_text
    binding.btnCoin.imageTintList = ContextCompat.getColorStateList(this, colorRes)
    binding.btnCoin.isEnabled = true
    binding.btnCoin.alpha = 1.0f
}

internal fun PlayerActivity.updateFavButtonUi() {
    val active = actionFavored
    val colorRes = if (active) R.color.blbl_blue else R.color.blbl_text
    binding.btnFav.imageTintList = ContextCompat.getColorStateList(this, colorRes)
    binding.btnFav.isEnabled = true
    binding.btnFav.alpha = 1.0f
}

internal fun PlayerActivity.refreshActionButtonStatesFromServer(
    bvid: String,
    aid: Long?,
) {
    val enabled = BiliClient.prefs.playerOsdButtons.toSet()
    if (
        !enabled.contains(AppPrefs.PLAYER_OSD_BTN_TO_VIEW) &&
        !enabled.contains(AppPrefs.PLAYER_OSD_BTN_LIKE) &&
        !enabled.contains(AppPrefs.PLAYER_OSD_BTN_COIN) &&
        !enabled.contains(AppPrefs.PLAYER_OSD_BTN_FAV)
    ) {
        return
    }

    if (!BiliClient.cookies.hasSessData()) return
    val requestBvid = bvid.trim()
    val requestAid = aid?.takeIf { it > 0L }
    if (requestBvid.isBlank() && requestAid == null) return

    socialStateFetchJob?.cancel()
    val token = ++socialStateFetchToken
    val baselineToViewAdded = actionToViewAdded
    val baselineLiked = actionLiked
    val baselineCoinCount = actionCoinCount
    val baselineFavored = actionFavored

    socialStateFetchJob =
        lifecycleScope.launch {
            try {
                val result =
                    withContext(Dispatchers.IO) {
                        coroutineScope {
                            val toViewJob =
                                async {
                                    runCatching {
                                        BiliApi.toViewList().any { item ->
                                            val itemBvid = item.bvid.trim()
                                            val itemAid = item.aid?.takeIf { it > 0L }
                                            (requestBvid.isNotBlank() && itemBvid == requestBvid) ||
                                                (requestAid != null && itemAid == requestAid)
                                        }
                                    }.getOrNull()
                                }
                            val likedJob =
                                async {
                                    runCatching { BiliApi.archiveHasLike(bvid = requestBvid, aid = requestAid) }.getOrNull()
                                }
                            val coinsJob =
                                async {
                                    runCatching { BiliApi.archiveCoins(bvid = requestBvid, aid = requestAid) }.getOrNull()
                                }
                            val favouredJob =
                                async {
                                    runCatching { BiliApi.archiveFavoured(bvid = requestBvid, aid = requestAid) }.getOrNull()
                                }
                            SocialActionStateResult(
                                toViewAdded = toViewJob.await(),
                                liked = likedJob.await(),
                                coinCount = coinsJob.await(),
                                favored = favouredJob.await(),
                            )
                        }
                    }

                if (token != socialStateFetchToken) return@launch
                if (requestBvid.isNotBlank() && currentBvid != requestBvid) return@launch
                if (requestAid != null && currentAid != requestAid) return@launch

                var changed = false
                result.toViewAdded?.let { value ->
                    if (toViewActionJob?.isActive != true && actionToViewAdded == baselineToViewAdded) {
                        actionToViewAdded = value
                        changed = true
                    }
                }
                result.liked?.let { value ->
                    if (tripleActionJob?.isActive != true && likeActionJob?.isActive != true && actionLiked == baselineLiked) {
                        actionLiked = value
                        changed = true
                    }
                }
                result.coinCount?.let { value ->
                    if (tripleActionJob?.isActive != true && coinActionJob?.isActive != true && actionCoinCount == baselineCoinCount) {
                        actionCoinCount = value.coerceIn(0, 2)
                        changed = true
                    }
                }
                result.favored?.let { value ->
                    if (
                        tripleActionJob?.isActive != true &&
                        favDialogJob?.isActive != true &&
                        favApplyJob?.isActive != true &&
                        actionFavored == baselineFavored
                    ) {
                        actionFavored = value
                        changed = true
                    }
                }
                if (changed) updateActionButtonsUi()
            } finally {
                if (token == socialStateFetchToken) socialStateFetchJob = null
            }
        }
}

private data class SocialActionStateResult(
    val toViewAdded: Boolean?,
    val liked: Boolean?,
    val coinCount: Int?,
    val favored: Boolean?,
)

internal fun PlayerActivity.updateToViewButtonUi() {
    val hasVideoId = currentBvid.isNotBlank() || (currentAid ?: 0L) > 0L
    val active = actionToViewAdded
    val colorRes = if (active) R.color.blbl_blue else R.color.blbl_text
    binding.btnToView.imageTintList = ContextCompat.getColorStateList(this, colorRes)
    binding.btnToView.isEnabled = hasVideoId
    binding.btnToView.alpha = if (hasVideoId) 1.0f else 0.35f
}

internal fun PlayerActivity.onToViewButtonClicked(showControls: Boolean = true) {
    if (tripleActionJob?.isActive == true) return
    if (toViewActionJob?.isActive == true) return
    if (!BiliClient.cookies.hasSessData()) {
        AppToast.show(this, "请先登录后再添加")
        return
    }
    if (actionToViewAdded) {
        AppToast.show(this, "已添加到稍后再看")
        return
    }

    val requestBvid = currentBvid.trim().takeIf { it.isNotBlank() }
    val requestAid = currentAid?.takeIf { it > 0L }
    if (requestBvid == null && requestAid == null) {
        AppToast.show(this, "未获取到 bvid/aid，暂不支持稍后再看")
        return
    }
    if (showControls) setControlsVisible(true)

    toViewActionJob =
        lifecycleScope.launch {
            try {
                updateToViewButtonUi()
                BiliApi.toViewAdd(bvid = requestBvid, aid = requestAid)
                if (requestBvid != null && currentBvid != requestBvid) return@launch
                if (requestAid != null && currentAid != requestAid) return@launch
                actionToViewAdded = true
                AppToast.show(this@onToViewButtonClicked, "已添加到稍后再看")
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                val e = t as? BiliApiException
                val apiMessage = e?.apiMessage?.trim().orEmpty()
                val alreadyAdded =
                    apiMessage.contains("已在稍后再看") ||
                        apiMessage.contains("已添加") ||
                        apiMessage.contains("已存在") ||
                        apiMessage.contains("already", ignoreCase = true)
                if (alreadyAdded) {
                    if (requestBvid != null && currentBvid != requestBvid) return@launch
                    if (requestAid != null && currentAid != requestAid) return@launch
                    actionToViewAdded = true
                    AppToast.show(this@onToViewButtonClicked, "已添加到稍后再看")
                } else {
                    val msg = e?.apiMessage?.takeIf { it.isNotBlank() } ?: (t.message ?: "操作失败")
                    AppToast.show(this@onToViewButtonClicked, msg)
                }
            } finally {
                toViewActionJob = null
                updateToViewButtonUi()
            }
        }
}

internal fun PlayerActivity.onLikeButtonClicked(showControls: Boolean = true) {
    if (tripleActionJob?.isActive == true) return
    if (likeActionJob?.isActive == true) return
    val requestBvid = currentBvid.trim().takeIf { it.isNotBlank() } ?: return
    val targetLike = !actionLiked
    if (showControls) setControlsVisible(true)

    likeActionJob =
        lifecycleScope.launch {
            try {
                updateLikeButtonUi()
                BiliApi.archiveLike(bvid = requestBvid, aid = currentAid, like = targetLike)
                if (currentBvid != requestBvid) return@launch
                currentPlayerLikeCount =
                    currentPlayerLikeCount?.let { count ->
                        if (targetLike) count + 1 else (count - 1).coerceAtLeast(0L)
                    }
                actionLiked = targetLike
                AppToast.show(this@onLikeButtonClicked, if (targetLike) "点赞成功" else "已取消点赞")
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                val e = t as? BiliApiException
                if (targetLike && e?.apiCode == 65006) {
                    if (currentBvid != requestBvid) return@launch
                    actionLiked = true
                    AppToast.show(this@onLikeButtonClicked, "已点赞")
                } else {
                    AppLog.w("VideoAction", "like failed bvid=$requestBvid wantLike=$targetLike", t)
                    val msg = e?.apiMessage?.takeIf { it.isNotBlank() } ?: (t.message ?: "操作失败")
                    AppToast.show(this@onLikeButtonClicked, msg)
                }
            } finally {
                likeActionJob = null
                updateLikeButtonUi()
            }
        }
}

internal fun PlayerActivity.onCoinButtonClicked(showControls: Boolean = true) {
    if (tripleActionJob?.isActive == true) return
    if (coinActionJob?.isActive == true) return
    if (actionCoinCount >= 2) return
    val requestBvid = currentBvid.trim().takeIf { it.isNotBlank() } ?: return
    if (showControls) setControlsVisible(true)

    coinActionJob =
        lifecycleScope.launch {
            try {
                updateCoinButtonUi()
                BiliApi.coinAdd(bvid = requestBvid, aid = currentAid, multiply = 1, selectLike = false)
                if (currentBvid != requestBvid) return@launch
                currentPlayerCoinCount = currentPlayerCoinCount?.let { it + 1L }
                actionCoinCount = (actionCoinCount + 1).coerceAtMost(2)
                AppToast.show(this@onCoinButtonClicked, "投币成功")
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                val e = t as? BiliApiException
                if (e?.apiCode == 34005) {
                    if (currentBvid != requestBvid) return@launch
                    actionCoinCount = 2
                    AppToast.show(this@onCoinButtonClicked, "已达到投币上限")
                } else {
                    AppLog.w("VideoAction", "coin failed bvid=$requestBvid", t)
                    val msg = e?.apiMessage?.takeIf { it.isNotBlank() } ?: (t.message ?: "操作失败")
                    AppToast.show(this@onCoinButtonClicked, msg)
                }
            } finally {
                coinActionJob = null
                updateCoinButtonUi()
            }
        }
}

internal fun PlayerActivity.onFavButtonClicked(showControls: Boolean = true) {
    if (tripleActionJob?.isActive == true) return
    if (favDialogJob?.isActive == true || favApplyJob?.isActive == true) return
    val selfMid = BiliClient.cookies.getCookieValue("DedeUserID")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
    if (selfMid == null) {
        AppToast.show(this, "请先登录后再收藏")
        return
    }
    val aid = currentAid?.takeIf { it > 0L }
    if (aid == null) {
        AppToast.show(this, "未获取到 aid，暂不支持收藏")
        return
    }

    val requestBvid = currentBvid
    val requestAid = aid
    if (showControls) setControlsVisible(true)
    val restoreFocusView = currentFocus

    fun restoreFocusAfterPopup() {
        val target = if (showControls) binding.btnFav else restoreFocusView
        target?.post { target.requestFocus() }
    }

    favDialogJob =
        lifecycleScope.launch {
            try {
                updateFavButtonUi()
                val folders =
                    withContext(Dispatchers.IO) {
                        BiliApi.favFoldersWithState(upMid = selfMid, rid = requestAid)
                    }
                if (currentBvid != requestBvid) return@launch
                if (folders.isEmpty()) {
                    AppToast.show(this@onFavButtonClicked, "未获取到收藏夹")
                    return@launch
                }

                val initial = folders.filter { it.favState }.map { it.mediaId }.toSet()

                actionFavored = initial.isNotEmpty()
                updateFavButtonUi()

                val labels =
                    folders.map { folder ->
                        if (folder.favState) "${folder.title}（已收藏）" else folder.title
                    }
                AppPopup.singleChoice(
                    context = this@onFavButtonClicked,
                    title = "选择收藏夹",
                    items = labels,
                    checkedIndex = 0,
                    onDismiss = { restoreFocusAfterPopup() },
                ) { index, _ ->
                    val picked = folders.getOrNull(index)
                    if (picked == null) {
                        restoreFocusAfterPopup()
                        return@singleChoice
                    }

                    val nextSelected = initial.toMutableSet()
                    if (nextSelected.contains(picked.mediaId)) nextSelected.remove(picked.mediaId) else nextSelected.add(picked.mediaId)
                    val add = (nextSelected - initial).toList()
                    val del = (initial - nextSelected).toList()
                    if (add.isNotEmpty() || del.isNotEmpty()) {
                        applyFavSelection(rid = requestAid, add = add, del = del, selected = nextSelected.toSet())
                    }
                    restoreFocusAfterPopup()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                val e = t as? BiliApiException
                AppLog.w("VideoAction", "load favorites failed bvid=$requestBvid aid=$requestAid", t)
                val msg = e?.apiMessage?.takeIf { it.isNotBlank() } ?: (t.message ?: "加载收藏夹失败")
                AppToast.show(this@onFavButtonClicked, msg)
            } finally {
                favDialogJob = null
                updateFavButtonUi()
            }
        }
}

internal fun PlayerActivity.applyFavSelection(
    rid: Long,
    add: List<Long>,
    del: List<Long>,
    selected: Set<Long>,
) {
    if (favApplyJob?.isActive == true) return
    favApplyJob =
        lifecycleScope.launch {
            try {
                updateFavButtonUi()
                BiliApi.favResourceDeal(rid = rid, addMediaIds = add, delMediaIds = del)
                val wasFavored = actionFavored
                actionFavored = selected.isNotEmpty()
                if (!wasFavored && actionFavored) {
                    currentPlayerFavCount = currentPlayerFavCount?.let { it + 1L }
                } else if (wasFavored && !actionFavored) {
                    currentPlayerFavCount = currentPlayerFavCount?.let { (it - 1L).coerceAtLeast(0L) }
                }
                updateFavButtonUi()
                AppToast.show(this@applyFavSelection, "收藏已更新")
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                val e = t as? BiliApiException
                AppLog.w("VideoAction", "favorite failed aid=$rid add=$add del=$del", t)
                val msg = e?.apiMessage?.takeIf { it.isNotBlank() } ?: (t.message ?: "操作失败")
                AppToast.show(this@applyFavSelection, msg)
            } finally {
                favApplyJob = null
                updateFavButtonUi()
            }
        }
}

internal fun PlayerActivity.updatePlaylistControls() {
    val hasListPanel =
        partsListItems.isNotEmpty() ||
            (pageListItems.isNotEmpty() && pageListIndex in pageListItems.indices) ||
            currentBvid.isNotBlank()
    val playbackMode = resolvedPlaybackMode()

    fun hasControlContext(kind: PlayerVideoListKind): Boolean {
        return when (kind) {
            PlayerVideoListKind.PAGE -> pageListItems.isNotEmpty() && pageListIndex in pageListItems.indices
            PlayerVideoListKind.PARTS -> partsListItems.isNotEmpty() && partsListIndex in partsListItems.indices
            PlayerVideoListKind.RECOMMEND -> currentBvid.isNotBlank()
        }
    }

    val prevEnabled =
        when (playbackMode) {
            AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
            AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
            AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST,
            -> hasControlContext(PlayerVideoListKind.PARTS) && isPartsListAllowedByPlaybackMode(playbackMode)
            AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND ->
                hasControlContext(PlayerVideoListKind.PARTS) || hasControlContext(PlayerVideoListKind.PAGE)
            else -> hasControlContext(PlayerVideoListKind.PAGE)
        }
    val nextEnabled =
        when (playbackMode) {
            AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND -> hasControlContext(PlayerVideoListKind.RECOMMEND)
            AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
            AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
            AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST,
            -> hasControlContext(PlayerVideoListKind.PARTS) && isPartsListAllowedByPlaybackMode(playbackMode)
            AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND ->
                hasControlContext(PlayerVideoListKind.PARTS) || hasControlContext(PlayerVideoListKind.RECOMMEND)
            AppPrefs.PLAYER_PLAYBACK_MODE_PAGE_LIST -> hasControlContext(PlayerVideoListKind.PAGE)
            else -> hasControlContext(PlayerVideoListKind.PAGE)
        }

    run {
        val enabled = prevEnabled
        binding.btnPrev.isEnabled = enabled
        binding.btnPrev.alpha = if (enabled) 1.0f else 0.35f
    }
    run {
        val enabled = nextEnabled
        binding.btnNext.isEnabled = enabled
        binding.btnNext.alpha = if (enabled) 1.0f else 0.35f
    }

    binding.btnListPanel.isEnabled = hasListPanel
    binding.btnListPanel.alpha = if (hasListPanel) 1.0f else 0.35f
}

internal fun PlayerActivity.updateUpButton() {
    val enabled = currentUpMid > 0L
    val alpha = if (enabled) 1.0f else 0.35f
    binding.btnUp.isEnabled = enabled
    binding.btnUp.alpha = alpha
}

internal fun PlayerActivity.pickRecommendedVideo(items: List<VideoCard>, excludeBvid: String): VideoCard? {
    val safeExclude = excludeBvid.trim()
    return items.firstOrNull { it.bvid.isNotBlank() && it.bvid != safeExclude }
        ?: items.firstOrNull { it.bvid.isNotBlank() }
}

internal fun PlayerActivity.playRecommendedNext(userInitiated: Boolean) {
    val requestBvid = currentBvid.trim()
    if (requestBvid.isBlank()) {
        if (userInitiated) AppToast.show(this, "暂无推荐视频")
        finish()
        return
    }

    val cached = relatedVideosCache?.takeIf { it.bvid == requestBvid }?.items.orEmpty()
    val cachedPicked = pickRecommendedVideo(cached, excludeBvid = requestBvid)
    if (cachedPicked != null) {
        startPlayback(
            bvid = cachedPicked.bvid,
            cidExtra = cachedPicked.cid?.takeIf { it > 0 },
            epIdExtra = null,
            aidExtra = null,
            initialTitle = cachedPicked.title.takeIf { it.isNotBlank() },
            startedFromList = PlayerVideoListKind.RECOMMEND,
            showTitleHint = userInitiated,
        )
        return
    }

    val activeJob = relatedVideosFetchJob
    if (activeJob?.isActive == true) {
        lifecycleScope.launch {
            activeJob.join()
            if (currentBvid.trim() != requestBvid) return@launch

            val refreshed = relatedVideosCache?.takeIf { it.bvid == requestBvid }?.items.orEmpty()
            val picked = pickRecommendedVideo(refreshed, excludeBvid = requestBvid)
            if (picked != null) {
                startPlayback(
                    bvid = picked.bvid,
                    cidExtra = picked.cid?.takeIf { it > 0 },
                    epIdExtra = null,
                    aidExtra = null,
                    initialTitle = picked.title.takeIf { it.isNotBlank() },
                    startedFromList = PlayerVideoListKind.RECOMMEND,
                    showTitleHint = userInitiated,
                )
            } else {
                if (userInitiated) AppToast.show(this@playRecommendedNext, "暂无推荐视频")
                finish()
            }
        }
        return
    }

    val token = ++relatedVideosFetchToken
    relatedVideosFetchJob =
        lifecycleScope.launch {
            try {
                val list =
                    withContext(Dispatchers.IO) {
                        BiliApi.archiveRelated(bvid = requestBvid, aid = currentAid)
                    }
                if (token != relatedVideosFetchToken) return@launch
                if (currentBvid.trim() != requestBvid) return@launch

                relatedVideosCache = PlayerActivity.RelatedVideosCache(bvid = requestBvid, items = list)
                refreshPlayerInfoPanelContent()
                val picked = pickRecommendedVideo(list, excludeBvid = requestBvid)
                if (picked == null) {
                    if (userInitiated) AppToast.show(this@playRecommendedNext, "暂无推荐视频")
                    finish()
                    return@launch
                }

                startPlayback(
                    bvid = picked.bvid,
                    cidExtra = picked.cid?.takeIf { it > 0 },
                    epIdExtra = null,
                    aidExtra = null,
                    initialTitle = picked.title.takeIf { it.isNotBlank() },
                    startedFromList = PlayerVideoListKind.RECOMMEND,
                    showTitleHint = userInitiated,
                )
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                if (userInitiated) {
                    val e = t as? BiliApiException
                    val msg = e?.apiMessage?.takeIf { it.isNotBlank() } ?: (t.message ?: "加载推荐视频失败")
                    AppToast.show(this@playRecommendedNext, msg)
                }
                if (currentBvid.trim() == requestBvid) finish()
            } finally {
                if (token == relatedVideosFetchToken) relatedVideosFetchJob = null
            }
        }
}

internal fun PlayerActivity.playNextByPlaybackMode(userInitiated: Boolean) {
    when (resolvedPlaybackMode()) {
        AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND -> playRecommendedNext(userInitiated = userInitiated)
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND -> playPartsNextThenRecommended(userInitiated = userInitiated)
        AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST,
        -> playPartsNextIfAllowed(userInitiated = userInitiated)
        AppPrefs.PLAYER_PLAYBACK_MODE_PAGE_LIST -> playNext(userInitiated = userInitiated)

        // Special rule: when mode is exit/none/loop-one, manual Next defaults to Page List.
        AppPrefs.PLAYER_PLAYBACK_MODE_EXIT,
        AppPrefs.PLAYER_PLAYBACK_MODE_NONE,
        AppPrefs.PLAYER_PLAYBACK_MODE_LOOP_ONE,
        -> playNext(userInitiated = userInitiated)

        else -> playNext(userInitiated = userInitiated)
    }
}

internal fun PlayerActivity.playPrevByPlaybackMode(userInitiated: Boolean) {
    when (resolvedPlaybackMode()) {
        AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST,
        -> playPartsPrevIfAllowed(userInitiated = userInitiated)
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND ->
            if (partsListItems.isNotEmpty() && partsListIndex in partsListItems.indices) {
                playPartsPrev(userInitiated = userInitiated)
            } else {
                playPrev(userInitiated = userInitiated)
            }
        else -> playPrev(userInitiated = userInitiated)
    }
}

private fun PlayerActivity.playPartsNextIfAllowed(userInitiated: Boolean) {
    if (!isPartsListAllowedByPlaybackMode()) {
        if (resolvedPlaybackMode() == AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST) {
            val loadingJob = partsListFetchJob
            if (loadingJob?.isActive == true) {
                val requestBvid = currentBvid
                lifecycleScope.launch {
                    loadingJob.join()
                    if (currentBvid != requestBvid) return@launch
                    if (resolvedPlaybackMode() != AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST) return@launch
                    playPartsNextIfAllowed(userInitiated)
                }
                return
            }
            if (userInitiated) AppToast.show(this, "无下一个分P，已退出播放器")
            finish()
            return
        }
        if (userInitiated) AppToast.show(this, "当前视频不属于所选播放列表")
        return
    }
    playPartsNext(userInitiated = userInitiated)
}

private fun PlayerActivity.playPartsPrevIfAllowed(userInitiated: Boolean) {
    if (!isPartsListAllowedByPlaybackMode()) {
        if (userInitiated) AppToast.show(this, "当前视频不属于所选播放列表")
        return
    }
    playPartsPrev(userInitiated = userInitiated)
}

internal fun PlayerActivity.playNext(userInitiated: Boolean) {
    val list = pageListItems
    if (list.isEmpty() || pageListIndex !in list.indices) {
        if (userInitiated) AppToast.show(this, "无下一个视频，已退出播放器")
        finish()
        return
    }
    val next = pageListIndex + 1
    if (next in list.indices) {
        playPageListIndex(next, showTitleHint = userInitiated)
        return
    }
    ensurePlaylistIndexLoaded(kind = PlayerVideoListKind.PAGE, index = next) { available ->
        if (available) {
            playPageListIndex(next, showTitleHint = userInitiated)
            return@ensurePlaylistIndexLoaded
        }
        if (userInitiated) AppToast.show(this, "无下一个视频，已退出播放器")
        finish()
    }
}

internal fun PlayerActivity.playPrev(userInitiated: Boolean) {
    val list = pageListItems
    if (list.isEmpty() || pageListIndex !in list.indices) {
        if (userInitiated) AppToast.show(this, "暂无上一个视频")
        return
    }
    val prev = pageListIndex - 1
    if (prev !in list.indices) {
        if (userInitiated) AppToast.show(this, "已是第一个视频")
        return
    }
    playPageListIndex(prev, showTitleHint = userInitiated)
}

internal fun PlayerActivity.playPartsNext(userInitiated: Boolean) {
    val list = partsListItems
    if (list.isEmpty() || partsListIndex !in list.indices) {
        if (userInitiated) AppToast.show(this, "无下一个视频，已退出播放器")
        finish()
        return
    }
    val next = partsListIndex + 1
    if (next in list.indices) {
        playPartsListIndex(next, showTitleHint = userInitiated)
        return
    }
    ensurePlaylistIndexLoaded(kind = PlayerVideoListKind.PARTS, index = next) { available ->
        if (available) {
            playPartsListIndex(next, showTitleHint = userInitiated)
            return@ensurePlaylistIndexLoaded
        }
        if (userInitiated) AppToast.show(this, "无下一个视频，已退出播放器")
        finish()
    }
}

internal fun PlayerActivity.playPartsNextThenRecommended(userInitiated: Boolean) {
    val list = partsListItems
    if (list.isNotEmpty() && partsListIndex in list.indices) {
        val next = partsListIndex + 1
        if (next in list.indices) {
            playPartsListIndex(next, showTitleHint = userInitiated)
            return
        }
        if (hasMorePlaylistItems(PlayerVideoListKind.PARTS)) {
            ensurePlaylistIndexLoaded(kind = PlayerVideoListKind.PARTS, index = next) { available ->
                if (available) {
                    playPartsListIndex(next, showTitleHint = userInitiated)
                } else {
                    playRecommendedNext(userInitiated = userInitiated)
                }
            }
            return
        }
    }
    playRecommendedNext(userInitiated = userInitiated)
}

internal fun PlayerActivity.playPartsPrev(userInitiated: Boolean) {
    val list = partsListItems
    if (list.isEmpty() || partsListIndex !in list.indices) {
        if (userInitiated) AppToast.show(this, "暂无上一个视频")
        return
    }
    val prev = partsListIndex - 1
    if (prev !in list.indices) {
        if (userInitiated) AppToast.show(this, "已是第一个视频")
        return
    }
    playPartsListIndex(prev, showTitleHint = userInitiated)
}

internal fun PlayerActivity.playPageListIndex(index: Int, showTitleHint: Boolean = false) {
    val list = pageListItems
    val item = list.getOrNull(index) ?: return
    if (item.bvid.isBlank() && (item.aid ?: 0L) <= 0L) return

    // Avoid pointless reload when list has only one item.
    if (index == pageListIndex) {
        val exo = player ?: return
        exo.seekTo(0)
        exo.playWhenReady = true
        exo.play()
        return
    }

    pageListIndex = index.coerceIn(0, list.lastIndex)
    pageListToken?.let { PlayerPlaylistStore.updateIndex(it, pageListIndex) }
    updatePlaylistControls()
    startPlayback(
        bvid = item.bvid,
        cidExtra = item.cid?.takeIf { it > 0 },
        epIdExtra = item.epId?.takeIf { it > 0 },
        aidExtra = item.aid?.takeIf { it > 0 },
        seasonIdExtra = item.seasonId?.takeIf { it > 0 },
        initialTitle = item.title,
        startedFromList = PlayerVideoListKind.PAGE,
        showTitleHint = showTitleHint,
    )
}

internal fun PlayerActivity.playPartsListIndex(index: Int, showTitleHint: Boolean = false) {
    val list = partsListItems
    val item = list.getOrNull(index) ?: return
    if (item.bvid.isBlank() && (item.aid ?: 0L) <= 0L) return

    // Avoid pointless reload when list has only one item.
    if (index == partsListIndex) {
        val exo = player ?: return
        exo.seekTo(0)
        exo.playWhenReady = true
        exo.play()
        return
    }

    partsListIndex = index.coerceIn(0, list.lastIndex)
    updatePlaylistControls()
    startPlayback(
        bvid = item.bvid,
        cidExtra = item.cid?.takeIf { it > 0 },
        epIdExtra = item.epId?.takeIf { it > 0 },
        aidExtra = item.aid?.takeIf { it > 0 },
        seasonIdExtra = item.seasonId?.takeIf { it > 0 },
        initialTitle = item.title,
        startedFromList = PlayerVideoListKind.PARTS,
        showTitleHint = showTitleHint,
    )
}
