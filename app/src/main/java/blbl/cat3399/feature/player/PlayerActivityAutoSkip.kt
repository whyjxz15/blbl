package blbl.cat3399.feature.player

import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.SponsorBlockApi
import blbl.cat3399.core.api.SponsorBlockCategories
import blbl.cat3399.core.api.video.VideoPlayResume
import blbl.cat3399.core.api.video.VideoPlayStream
import blbl.cat3399.core.api.video.VideoResumeTimeUnit
import blbl.cat3399.core.history.PlaybackHistoryMode
import blbl.cat3399.core.history.PlaybackHistoryPolicy
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.prefs.SponsorBlockActionMode
import blbl.cat3399.core.ui.AppToast
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.feature.player.engine.BlblPlayerEngine
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val AUTO_SKIP_LOG_TAG = "PlayerAutoSkip"
private const val AUTO_RESUME_LOG_TAG = "PlayerAutoResume"
private const val AUTO_RESUME_FALLBACK_TIMEOUT_MS = 1_200L

internal fun PlayerActivity.autoSkipCategoryLabel(category: String?): String {
    val c = category?.trim().orEmpty()
    return when (c) {
        "" -> "此"
        "sponsor" -> "赞助/广告"
        "selfpromo" -> "推广"
        "exclusive_access" -> "品牌合作"
        "interaction" -> "三连提醒"
        "poi_highlight" -> "精彩时刻"
        "intro" -> "片头"
        "outro" -> "片尾"
        "preview" -> "预览"
        "padding" -> "填充内容"
        "filler" -> "离题"
        "music_offtopic" -> "非音乐"
        else -> c
    }
}

internal fun PlayerActivity.updateProgressUi() {
    val exo = player ?: return
    playbackRecovery?.updateProgress(exo.currentPosition, session.toEngineSwitchJsonString())
    val duration = exo.duration.takeIf { it > 0 } ?: currentViewDurationMs ?: 0L
    val pos = exo.currentPosition.coerceAtLeast(0L)
    val uiPos = resolvePlayerUiPositionMs(pos, holdScrubPreviewPosMs, keySeekPreviewPosMs)
    val bufPos = resolveSeekUiBufferedPositionMs(exo.bufferedPosition, uiPos)

    val uiScrubbing = scrubbing || holdScrubPreviewPosMs != null || keySeekPreviewPosMs != null
    updateQueueDurationLabel(duration, pos)
    if (!uiScrubbing) {
        val timeText = "${formatHms(pos)} / ${formatHms(duration)}"
        if (binding.tvTime.text != timeText) binding.tvTime.text = timeText
        if (binding.tvSeekOsdTime.text != timeText) binding.tvSeekOsdTime.text = timeText
    }

    val enabled = duration > 0
    binding.seekProgress.isEnabled = enabled
    binding.progressPersistentBottom.isEnabled = enabled
    binding.progressSeekOsd.isEnabled = enabled
    if (enabled) {
        val bufferedProgress =
            ((bufPos.toDouble() / duration.toDouble()) * PlayerActivity.SEEK_MAX)
                .toInt()
                .coerceIn(0, PlayerActivity.SEEK_MAX)
        binding.seekProgress.secondaryProgress = bufferedProgress
        binding.progressSeekOsd.secondaryProgress = bufferedProgress

        val actualProgress =
            ((pos.toDouble() / duration.toDouble()) * PlayerActivity.SEEK_MAX)
                .toInt()
                .coerceIn(0, PlayerActivity.SEEK_MAX)
        if (!uiScrubbing) {
            binding.seekProgress.progress = actualProgress
        }
        val pNow = ((uiPos.toDouble() / duration.toDouble()) * PlayerActivity.SEEK_MAX).toInt().coerceIn(0, PlayerActivity.SEEK_MAX)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            binding.progressPersistentBottom.setProgress(actualProgress, true)
        } else {
            binding.progressPersistentBottom.progress = actualProgress
        }
        binding.progressSeekOsd.progress = pNow
    } else {
        binding.seekProgress.secondaryProgress = 0
        binding.progressPersistentBottom.progress = 0
        binding.progressSeekOsd.secondaryProgress = 0
        binding.progressSeekOsd.progress = 0
    }
    requestDanmakuSegmentsForPosition(pos, immediate = false)
    val markerDurationMs = exo.duration.takeIf { it > 0 } ?: currentViewDurationMs ?: 0L
    maybeUpdateAutoSkipSegmentMarkers(durationMs = markerDurationMs)
    maybeTickAutoSkipSegments(posMs = pos)
    updateOsdSegmentButtonsVisibility()
    maybeUpdateAutoNext(posMs = pos, durationMs = duration)
    updateBufferingOverlay()
}

internal fun PlayerActivity.cancelPendingAutoResume(reason: String) {
    if (reason == "back" || reason == "user_seek") autoResumeCancelledByUser = true
    dismissAutoResumeHint()
    autoResumeJob?.cancel()
    autoResumeJob = null
    trace?.log("resume:cancel", "reason=$reason")
}

internal fun PlayerActivity.showAutoResumeHint(targetMs: Long) {
    dismissAutoResumeHint()
    val timeText = formatHms(targetMs.coerceAtLeast(0L))
    val msg = "已续播到上次播放位置（$timeText），3秒内按返回从头播放"
    autoResumeHintVisible = true
    autoResumeHintText = msg
    autoResumeUndoTargetMs = targetMs.coerceAtLeast(0L)
    autoResumeUndoDeadlineElapsedMs = SystemClock.elapsedRealtime() + PlayerActivity.AUTO_RESUME_BACK_RESTART_WINDOW_MS
    // Reuse the existing bottom "seek hint" component for consistent look & feel.
    showSeekHint(msg, hold = true)
    autoResumeHintTimeoutJob?.cancel()
    autoResumeHintTimeoutJob =
        lifecycleScope.launch {
            delay(PlayerActivity.AUTO_RESUME_BACK_RESTART_WINDOW_MS)
            if (!isActive) return@launch
            if (SystemClock.elapsedRealtime() >= autoResumeUndoDeadlineElapsedMs) {
                dismissAutoResumeHint()
            }
        }
}

internal fun PlayerActivity.dismissAutoResumeHint() {
    if (!autoResumeHintVisible) return
    val msg = autoResumeHintText
    autoResumeHintVisible = false
    autoResumeHintText = null
    autoResumeHintTimeoutJob?.cancel()
    autoResumeHintTimeoutJob = null
    autoResumeUndoDeadlineElapsedMs = 0L
    autoResumeUndoTargetMs = -1L
    // tvSeekHint is shared; only hide it if we are still showing our own message.
    if (msg != null && binding.tvSeekHint.text?.toString() == msg) {
        hideSeekHintOrShowSpeedHint()
    }
}

internal fun PlayerActivity.tryRollbackAutoResumeOnBack(): Boolean {
    if (!autoResumeHintVisible) return false
    val deadline = autoResumeUndoDeadlineElapsedMs
    if (deadline <= 0L) return false
    if (SystemClock.elapsedRealtime() > deadline) return false
    val exo = player ?: return false
    autoResumeCancelledByUser = true
    trace?.log("resume:rollback", "from=${autoResumeUndoTargetMs.coerceAtLeast(0L)}ms")
    dismissAutoResumeHint()
    exo.seekTo(0L)
    showSeekHint("已从头播放", hold = false)
    return true
}

internal fun PlayerActivity.cancelPendingAutoSkip(reason: String, markIgnored: Boolean) {
    autoSkipPending?.let { pending ->
        if (markIgnored) {
            autoSkipHandledSegmentIds.add(pending.segment.id)
        }
    }
    autoSkipPending = null
    dismissAutoSkipHint()
    trace?.log("skipseg:cancel", "reason=$reason ignored=${if (markIgnored) 1 else 0}")
}

internal fun PlayerActivity.showAutoSkipHint(segment: SkipSegment) {
    dismissAutoSkipHint()
    val label = autoSkipCategoryLabel(segment.category)
    val range = "${formatHms(segment.startMs)}→${formatHms(segment.endMs)}"
    val msg = "将要跳过${label}片段（$range），按返回取消"
    autoSkipHintVisible = true
    autoSkipHintText = msg
    showSeekHint(msg, hold = true)
}

internal fun PlayerActivity.dismissAutoSkipHint() {
    if (!autoSkipHintVisible) return
    val msg = autoSkipHintText
    autoSkipHintVisible = false
    autoSkipHintText = null
    // tvSeekHint is shared; only hide it if we are still showing our own message.
    if (msg != null && binding.tvSeekHint.text?.toString() == msg) {
        hideSeekHintOrShowSpeedHint()
    }
}

internal fun PlayerActivity.maybeUpdateAutoSkipSegmentMarkers(durationMs: Long) {
    val enabled = BiliClient.prefs.playerAutoSkipSegmentsEnabled || BiliClient.prefs.playerSkipOpeningEnding
    if (!enabled || durationMs <= 0L || autoSkipSegments.isEmpty()) {
        if (autoSkipMarkersShown) {
            binding.seekProgress.clearSegments()
            binding.progressPersistentBottom.clearSegments()
            binding.progressSeekOsd.clearSegments()
            autoSkipMarkersShown = false
        }
        autoSkipMarkersDirty = false
        autoSkipMarkersDurationMs = durationMs
        return
    }

    if (!autoSkipMarkersDirty && autoSkipMarkersShown && autoSkipMarkersDurationMs == durationMs) return
    autoSkipMarkersDurationMs = durationMs
    autoSkipMarkersDirty = false

    val marks = buildAutoSkipSegmentMarks(autoSkipSegments, durationMs, BiliClient.prefs.playerAutoSkipCategoryColors)
    binding.seekProgress.setSegments(marks)
    binding.progressPersistentBottom.setSegments(marks)
    binding.progressSeekOsd.setSegments(marks)
    autoSkipMarkersShown = marks.isNotEmpty()
}

internal fun PlayerActivity.maybeTickAutoSkipSegments(posMs: Long) {
    if (!BiliClient.prefs.playerAutoSkipSegmentsEnabled && !BiliClient.prefs.playerSkipOpeningEnding) return
    val exo = player ?: return
    if (!exo.playWhenReady) return
    if (scrubbing) return
    if (autoResumeHintVisible) return

    val now = SystemClock.elapsedRealtime()
    autoSkipPending?.let { pending ->
        if (pending.token != autoSkipToken) {
            autoSkipPending = null
            dismissAutoSkipHint()
            return
        }
        if (autoSkipHandledSegmentIds.contains(pending.segment.id)) {
            autoSkipPending = null
            dismissAutoSkipHint()
            return
        }
        if (!pending.segment.isAutoSkipCandidate(autoSkipHandledSegmentIds)) {
            autoSkipPending = null
            dismissAutoSkipHint()
            return
        }
        if (now < pending.dueAtElapsedMs) return

        val seg = pending.segment
        if (posMs < seg.startMs) return
        if (posMs >= seg.endMs) {
            autoSkipPending = null
            dismissAutoSkipHint()
            return
        }

        val durationMs = exo.duration.takeIf { it > 0 }
        autoSkipHandledSegmentIds.add(seg.id)
        autoSkipPending = null
        dismissAutoSkipHint()
        val targetMs = autoSkipForwardTargetMs(posMs, seg.endMs, durationMs) ?: return
        trace?.log("skipseg:seek", "to=${targetMs}ms id=${seg.id} cat=${seg.category ?: ""} src=${seg.source}")
        exo.seekTo(targetMs)
        if (BiliClient.prefs.playerAutoSkipSkipHintEnabled) {
            showSeekHint("已跳过${autoSkipCategoryLabel(seg.category)}片段", hold = false)
        }
        maybeReportSegmentViewed(seg)
        return
    }

    if (autoSkipSegments.isEmpty()) return
    val windowEndMs = posMs + PlayerActivity.AUTO_SKIP_START_WINDOW_MS
    val candidate = findAutoSkipCandidate(autoSkipSegments, autoSkipHandledSegmentIds, posMs, windowEndMs) ?: return

    autoSkipPending = PendingAutoSkip(token = autoSkipToken, segment = candidate, dueAtElapsedMs = now + PlayerActivity.AUTO_SKIP_DELAY_MS)
    trace?.log("skipseg:pending", "id=${candidate.id} cat=${candidate.category ?: ""} src=${candidate.source}")
    showAutoSkipHint(candidate)
}

/** 「上报跳过次数」开着时，跳过带 UUID 的片段后向服务器报一次「看过」。 */
internal fun PlayerActivity.maybeReportSegmentViewed(segment: SkipSegment) {
    if (segment.id.startsWith("sb:")) lastSkippedSbSegment = segment
    updateOsdSegmentButtonsVisibility()
    if (!BiliClient.prefs.playerAutoSkipReportViewed) return
    val uuid = segment.id.removePrefix("sb:").takeIf { it != segment.id && it.isNotBlank() } ?: return
    lifecycleScope.launch {
        SponsorBlockApi.reportSegmentViewed(uuid)
    }
}

/** 当前播放位置正处在「手动跳过 / 跳过一次已跳过」的片段里时，返回那个片段。 */
internal fun PlayerActivity.findActiveManualSegment(posMs: Long): SkipSegment? =
    autoSkipSegments.firstOrNull { seg ->
        posMs in seg.startMs until seg.endMs &&
            (
                seg.skipMode == SponsorBlockActionMode.MANUAL ||
                    (seg.skipMode == SponsorBlockActionMode.SKIP_ONCE && seg.id in autoSkipHandledSegmentIds)
                )
    }

/** 「跳过片段」按钮的目标：优先当前片段，其次刚自动跳过的片段不用它（那是投票的活）。 */
internal fun PlayerActivity.skipActiveManualSegment() {
    val exo = player ?: return
    val seg = findActiveManualSegment(exo.currentPosition)
    if (seg == null) {
        AppToast.show(this, "当前没有可跳过的片段")
        return
    }
    val durationMs = exo.duration.takeIf { it > 0 }
    val targetMs = autoSkipForwardTargetMs(exo.currentPosition, seg.endMs, durationMs) ?: return
    autoSkipHandledSegmentIds.add(seg.id)
    trace?.log("skipseg:manual", "to=${targetMs}ms id=${seg.id} cat=${seg.category ?: ""}")
    exo.seekTo(targetMs)
    if (BiliClient.prefs.playerAutoSkipSkipHintEnabled) {
        showSeekHint("已跳过${autoSkipCategoryLabel(seg.category)}片段", hold = false)
    }
    maybeReportSegmentViewed(seg)
}

/** 控制栏上「跳过片段 / 投票」两个可选按钮的显隐。 */
internal fun PlayerActivity.updateOsdSegmentButtonsVisibility() {
    val enabled = BiliClient.prefs.playerOsdButtons
    val skipWanted =
        AppPrefs.PLAYER_OSD_BTN_SKIP_SEGMENT in enabled &&
            findActiveManualSegment(player?.currentPosition ?: -1L) != null
    val skipNew = if (skipWanted) View.VISIBLE else View.GONE
    if (binding.btnSkipSegment.visibility != skipNew) {
        binding.btnSkipSegment.visibility = skipNew
    }
    val voteWanted =
        AppPrefs.PLAYER_OSD_BTN_VOTE_SEGMENT in enabled && lastSkippedSbSegment != null
    val voteNew = if (voteWanted) View.VISIBLE else View.GONE
    if (binding.btnVoteSegment.visibility != voteNew) {
        binding.btnVoteSegment.visibility = voteNew
    }
}

/** 给片段投票：默认目标是刚跳过的那个片段。 */
internal fun PlayerActivity.showSegmentVoteDialog() {
    val segment = lastSkippedSbSegment ?: run {
        AppToast.show(this, "还没有可投票的片段")
        return
    }
    val uuid = segment.id.removePrefix("sb:").takeIf { it.isNotBlank() } ?: return
    val options = listOf("赞成票（这个片段有用）", "反对票（这个片段不对）")
    AppPopup.singleChoice(
        context = this,
        title = "给刚跳过的片段投票",
        items = options,
        checkedIndex = -1,
    ) { _, selected ->
        val upvote = selected.startsWith("赞成")
        lifecycleScope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    SponsorBlockApi.voteOnSegment(
                        uuid = uuid,
                        upvote = upvote,
                        userId = BiliClient.prefs.sponsorBlockPrivateUserId,
                    )
                }
            AppToast.show(this@showSegmentVoteDialog, if (ok) "投票成功" else "投票失败")
        }
    }
}

internal fun PlayerActivity.maybeStartAutoSkipSegments(
    playStream: VideoPlayStream,
    bvid: String,
    cid: Long,
    playbackToken: Int,
) {
    if (!BiliClient.prefs.playerAutoSkipSegmentsEnabled && !BiliClient.prefs.playerSkipOpeningEnding) return
    if (playbackToken != autoSkipToken) return
    if (bvid.isBlank() || cid <= 0L) return

    autoSkipFetchJob?.cancel()
    autoSkipFetchJob = null

    val clipSegments =
        if (BiliClient.prefs.playerSkipOpeningEnding) extractClipInfoSegmentsFromPlayStream(playStream) else emptyList()
    setAutoSkipSegments(playbackToken, clipSegments)

    if (!BiliClient.prefs.playerAutoSkipSegmentsEnabled) return

    autoSkipFetchJob =
        lifecycleScope.launch {
            val sbResult =
                withContext(Dispatchers.IO) {
                    SponsorBlockApi.skipSegments(bvid = bvid, cid = cid)
                }
            if (!isActive) return@launch
            if (playbackToken != autoSkipToken) return@launch

            val detail = sbResult.detail?.takeIf { it.isNotBlank() } ?: "-"
            trace?.log("skipseg:fetch", "state=${sbResult.state.name.lowercase()} count=${sbResult.segments.size} detail=$detail")
            if (sbResult.state == SponsorBlockApi.FetchState.ERROR) {
                AppLog.w(AUTO_SKIP_LOG_TAG, "skipSegments failed bvid=$bvid cid=$cid detail=$detail")
            }

            setAutoSkipSegments(playbackToken, mergeAutoSkipSegments(clipSegments, sbResult.segments))
        }
}

internal fun PlayerActivity.extractClipInfoSegmentsFromPlayStream(playStream: VideoPlayStream): List<SkipSegment> {
    val out = ArrayList<SkipSegment>(playStream.clipSegments.size)
    for (segment in playStream.clipSegments) {
        val startMs = segment.startMs.coerceAtLeast(0L)
        val endMs = segment.endMs.coerceAtLeast(0L)
        if (endMs <= startMs) continue
        val category = segment.category.trim().ifBlank { "clip" }
        val id = "pgc:$category:$startMs-$endMs"
        out.add(
            SkipSegment(
                id = id,
                startMs = startMs,
                endMs = endMs,
                category = category,
                source = "pgc_clip",
                actionType = "skip",
            ),
        )
    }
    return out
}

internal fun highlightPositionsMs(segments: List<SkipSegment>, durationMs: Long?): List<Long> =
    segments.filter { it.isPoi() && it.startMs >= 0L && (durationMs == null || it.startMs < durationMs) }
        .map { it.startMs }
        .distinct()
        .sorted()

internal fun autoSkipForwardTargetMs(positionMs: Long, endMs: Long, durationMs: Long?): Long? {
    val latestTarget = durationMs?.let { (it - 500L).coerceAtLeast(0L) } ?: endMs
    return minOf(endMs, latestTarget).takeIf { it > positionMs }
}

internal fun buildAutoSkipSegmentMarks(
    segments: List<SkipSegment>,
    durationMs: Long,
    colorOverrides: Map<String, Int> = emptyMap(),
): List<SegmentMark> {
    val durF = durationMs.toFloat()
    if (durF <= 0f) return emptyList()
    return segments.mapNotNull { seg ->
        val start = seg.startMs.coerceAtLeast(0L)
        val end = seg.endMs.coerceAtLeast(0L)
        val s = (start.toFloat() / durF).coerceIn(0f, 1f)
        if (seg.isPoi()) {
            SegmentMark(startFraction = s, endFraction = s, style = SegmentMarkStyle.POI)
        } else {
            if (end <= start) return@mapNotNull null
            val e = (end.toFloat() / durF).coerceIn(0f, 1f)
            if (e <= s) return@mapNotNull null
            SegmentMark(
                startFraction = s,
                endFraction = e,
                style = SegmentMarkStyle.SKIP,
                color = SponsorBlockCategories.segmentColor(seg.category, colorOverrides),
            )
        }
    }
}

internal fun findAutoSkipCandidate(
    segments: List<SkipSegment>,
    handledSegmentIds: Set<String>,
    posMs: Long,
    windowEndMs: Long,
): SkipSegment? =
    segments.firstOrNull { seg ->
        if (handledSegmentIds.contains(seg.id)) return@firstOrNull false
        if (!seg.isAutoSkipCandidate(handledSegmentIds)) return@firstOrNull false
        when {
            posMs >= seg.startMs && posMs < seg.endMs -> true
            seg.startMs in posMs..windowEndMs -> true
            seg.startMs > windowEndMs -> false
            else -> false
        }
    }

internal fun mergeAutoSkipSegments(
    clipSegments: List<SkipSegment>,
    sponsorBlockSegments: List<SponsorBlockApi.Segment>,
): List<SkipSegment> {
    val merged = LinkedHashMap<String, SkipSegment>(clipSegments.size + sponsorBlockSegments.size)
    for (seg in clipSegments) merged[seg.id] = seg
    for (sb in sponsorBlockSegments) {
        val id =
            sb.uuid?.takeIf { it.isNotBlank() }?.let { "sb:$it" }
                ?: "sb:${sb.category.orEmpty()}:${sb.actionType.orEmpty()}:${sb.startMs}-${sb.endMs}"
        merged[id] =
            SkipSegment(
                id = id,
                startMs = sb.startMs,
                endMs = sb.endMs,
                category = sb.category,
                source = "sponsorblock",
                actionType = sb.actionType,
            )
    }
    return merged.values.toList()
}

internal fun PlayerActivity.setAutoSkipSegments(token: Int, segments: List<SkipSegment>) {
    if (token != autoSkipToken) return
    autoSkipSegments =
        applyAutoSkipActionModes(
            segments = segments,
            actions = BiliClient.prefs.playerAutoSkipCategoryActions,
            minSegmentMs = BiliClient.prefs.playerAutoSkipMinSegmentSeconds * 1000L,
        ).sortedBy { it.startMs }
    autoSkipMarkersDirty = true
    if (isSettingsPanelVisible() && settingsPanelMenu == PlayerSettingsMenu.ROOT) {
        (binding.recyclerSettings.adapter as? PlayerSettingsAdapter)?.let { refreshSettings(it) }
    }
    trace?.log("skipseg:set", "count=${autoSkipSegments.size}")
}

/** 按每类处理方式过滤并标记：禁用的丢弃；短于最小时长的按「仅显示」处理。 */
internal fun applyAutoSkipActionModes(
    segments: List<SkipSegment>,
    actions: Map<String, SponsorBlockActionMode>,
    minSegmentMs: Long,
): List<SkipSegment> =
    segments.mapNotNull { segment ->
        if (!segment.isAutoSkippable()) return@mapNotNull segment
        val category = SponsorBlockCategories.normalizeAutoSkipCategory(segment.category)
        when (val mode = actions[category] ?: SponsorBlockActionMode.DISABLED) {
            SponsorBlockActionMode.DISABLED -> null
            else -> {
                val tooShort = minSegmentMs > 0L && (segment.endMs - segment.startMs) < minSegmentMs
                segment.copy(skipMode = if (tooShort) SponsorBlockActionMode.VISUAL_ONLY else mode)
            }
        }
    }

internal fun PlayerActivity.extractResumeCandidateFromPlayStream(playStream: VideoPlayStream): ResumeCandidate? {
    val resume = playStream.resume ?: return null
    return resumeCandidateOf(resume = resume, source = "playurl")
}

internal fun resumeCandidateOf(resume: VideoPlayResume, source: String): ResumeCandidate? {
    val time = resume.rawTime.takeIf { it > 0L } ?: return null
    val hint =
        when (resume.timeUnit) {
            VideoResumeTimeUnit.SECONDS -> RawTimeUnitHint.SECONDS_LIKELY
            VideoResumeTimeUnit.MILLIS -> RawTimeUnitHint.MILLIS_LIKELY
        }
    return ResumeCandidate(rawTime = time, rawTimeUnitHint = hint, source = source)
}

internal fun normalizeResumePositionMs(raw: Long, hint: RawTimeUnitHint, durationMs: Long?): Long? {
    if (raw <= 0) return null
    val dur = durationMs?.takeIf { it > 0 }
    when (hint) {
        RawTimeUnitHint.MILLIS_LIKELY -> return raw
        RawTimeUnitHint.SECONDS_LIKELY -> return raw * 1000
        RawTimeUnitHint.UNKNOWN -> Unit
    }
    if (dur != null) {
        return when {
            raw in 1..dur -> raw
            raw * 1000 in 1..dur -> raw * 1000
            else -> raw
        }
    }
    return if (raw >= 10_000L) raw else raw * 1000
}

internal fun shouldAutoResumeTo(positionMs: Long, durationMs: Long?): Boolean {
    if (positionMs < 5_000L) return false
    val dur = durationMs?.takeIf { it > 0 } ?: return true
    return positionMs < (dur - 10_000L).coerceAtLeast(0L)
}

internal data class InitialResumePosition(
    val positionMs: Long,
    val source: String,
)

internal fun resolveInitialResumePosition(
    candidate: ResumeCandidate,
    durationMs: Long?,
): InitialResumePosition? {
    val targetMs = normalizeResumePositionMs(candidate.rawTime, candidate.rawTimeUnitHint, durationMs) ?: return null
    if (!shouldAutoResumeTo(targetMs, durationMs)) return null
    val clamped = durationMs?.let { duration -> targetMs.coerceIn(0L, (duration - 500L).coerceAtLeast(0L)) } ?: targetMs
    return InitialResumePosition(positionMs = clamped, source = candidate.source)
}

internal fun resumeIntentMatchesCurrentMedia(
    currentCid: Long,
    currentEpId: Long?,
    expectedCid: Long?,
    expectedEpId: Long?,
): Boolean {
    val cidMatches = expectedCid == null || expectedCid == currentCid
    val epIdMatches = expectedEpId == null || (currentEpId != null && currentEpId == expectedEpId)
    return cidMatches && epIdMatches
}

internal fun resumeHistoryMatchesCurrentCid(
    currentCid: Long,
    lastCid: Long?,
    strictCidMatch: Boolean,
): Boolean =
    when {
        lastCid != null -> lastCid == currentCid
        strictCidMatch -> false
        else -> true
    }

// playurl 指向另一集且不是用户明确选择分 P 时，查找同一视频中第一个匹配的 CID；
// 空 BVID 也允许匹配；少于两项、目标是当前索引或条件不满足时不切集。
// 取消状态在外层和派发前另行检查，派发时重新核对目标。
internal fun findAutoResumePartSwitchIndex(
    parts: List<PlayerPlaylistItem>,
    bvid: String,
    currentCid: Long,
    lastCid: Long?,
    startedFromList: PlayerVideoListKind?,
    currentIndex: Int,
): Int? {
    if (parts.size < 2 || lastCid == null || lastCid == currentCid) return null
    if (startedFromList != null && startedFromList != PlayerVideoListKind.RECOMMEND) return null
    return parts.indexOfFirst { it.cid == lastCid && (it.bvid.isBlank() || it.bvid == bvid) }
        .takeIf { it >= 0 && it != currentIndex }
}

// 派发后再读取状态，避免等待主线程期间取消、切换播放或列表变化后仍切集。
internal fun postAutoResumePartSwitch(
    post: (() -> Unit) -> Unit,
    canSwitch: () -> Boolean,
    switchPart: () -> Unit,
) {
    post { if (canSwitch()) switchPart() }
}

private fun PlayerActivity.consumeIntentResumeCandidate(cid: Long): ResumeCandidate? {
    val candidate = pendingIntentResumeCandidate
    val expectedCid = pendingIntentResumeCid
    val expectedEpId = pendingIntentResumeEpId
    pendingIntentResumeCandidate = null
    pendingIntentResumeCid = null
    pendingIntentResumeEpId = null
    if (candidate == null) return null
    if (
        !resumeIntentMatchesCurrentMedia(
            currentCid = cid,
            currentEpId = currentEpId,
            expectedCid = expectedCid,
            expectedEpId = expectedEpId,
        )
    ) {
        return null
    }
    val expectedWorkId = intent.getStringExtra(PlayerActivity.EXTRA_LOCAL_HISTORY_WORK_ID)
    val expectedEpisodeId = intent.getStringExtra(PlayerActivity.EXTRA_LOCAL_HISTORY_EPISODE_ID)
    if (expectedWorkId == null && expectedEpisodeId == null) return candidate
    if (expectedWorkId.isNullOrBlank() || expectedEpisodeId.isNullOrBlank()) return null
    val currentMedia =
        buildLocalPlaybackHistoryRecord(
            progressMs = 0L,
            durationMs = 0L,
            watchedAtMs = 0L,
        ) ?: return null
    return candidate.takeIf {
        currentMedia.workId == expectedWorkId && currentMedia.episodeId == expectedEpisodeId
    }
}

internal suspend fun PlayerActivity.resolveInitialAutoResume(
    playStream: VideoPlayStream,
    bvid: String,
    cid: Long,
    playbackToken: Int,
    startedFromList: PlayerVideoListKind? = null,
): InitialResumePosition? {
    val intentCandidate = consumeIntentResumeCandidate(cid)
    if (!BiliClient.prefs.playerAutoResumeEnabled) return null
    if (autoResumeCancelledByUser) return null
    if (playbackToken != autoResumeToken) return null

    val mode = BiliClient.prefs.playbackHistoryMode
    val durationMs = currentViewDurationMs
    if (mode == PlaybackHistoryMode.PRIVATE) return null
    if (mode == PlaybackHistoryMode.LOCAL_ONLY) {
        if (!intent.hasExtra(PlayerActivity.EXTRA_LOCAL_HISTORY_WORK_ID)) return null
        if (!intent.hasExtra(PlayerActivity.EXTRA_LOCAL_HISTORY_EPISODE_ID)) return null
        val candidate = intentCandidate ?: return null
        return resolveInitialResumePosition(candidate = candidate, durationMs = durationMs)
    }
    intentCandidate?.let { candidate ->
        return resolveInitialResumePosition(candidate = candidate, durationMs = durationMs)
    }
    if (!PlaybackHistoryPolicy.forMode(mode).readRemoteProgress) return null

    val strictCidMatch = isMultiPagePlaylist(partsListItems, currentBvid)
    val playStreamResume = playStream.resume
    if (
        playStreamResume != null &&
        resumeHistoryMatchesCurrentCid(
            currentCid = cid,
            lastCid = playStreamResume.lastCid,
            strictCidMatch = strictCidMatch,
        )
    ) {
        extractResumeCandidateFromPlayStream(playStream)?.let { candidate ->
            return resolveInitialResumePosition(candidate = candidate, durationMs = durationMs)
        }
    } else {
        val targetCid = playStreamResume?.lastCid
        val targetIdx = findAutoResumePartSwitchIndex(partsListItems, bvid, cid, targetCid, startedFromList, partsListIndex)
        if (targetIdx != null) {
            // PAGE/PARTS 是用户明确点选的集，不覆盖；切集后新流正常续播。
            AppLog.i(AUTO_RESUME_LOG_TAG, "auto switch to history part idx=$targetIdx cid=$targetCid bvid=$bvid")
            postAutoResumePartSwitch(
                post = { action -> android.os.Handler(android.os.Looper.getMainLooper()).post { action() } },
                canSwitch = {
                    playbackToken == autoResumeToken && !autoResumeCancelledByUser && !isPlayerTeardownInProgress() &&
                        findAutoResumePartSwitchIndex(partsListItems, bvid, cid, targetCid, startedFromList, partsListIndex) == targetIdx
                },
                switchPart = { playPartsListIndex(targetIdx) },
            )
            return null
        }
    }

    val playerInfo =
        try {
            withTimeout(AUTO_RESUME_FALLBACK_TIMEOUT_MS) {
                withContext(Dispatchers.IO) {
                    BiliApi.videoPlayerInfo(bvid = bvid, cid = cid)
                }
            }
        } catch (_: TimeoutCancellationException) {
            AppLog.w(
                AUTO_RESUME_LOG_TAG,
                "resume fallback timed out bvid=$bvid cid=$cid timeoutMs=$AUTO_RESUME_FALLBACK_TIMEOUT_MS",
            )
            return null
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
            AppLog.w(AUTO_RESUME_LOG_TAG, "load resume fallback failed bvid=$bvid cid=$cid", throwable)
            return null
        }
    if (playbackToken != autoResumeToken || autoResumeCancelledByUser) return null
    val fallbackResume = playerInfo.resume ?: return null
    if (
        !resumeHistoryMatchesCurrentCid(
            currentCid = cid,
            lastCid = fallbackResume.lastCid,
            strictCidMatch = strictCidMatch,
        )
    ) {
        return null
    }
    val fallbackCandidate = resumeCandidateOf(resume = fallbackResume, source = "videoPlayerInfo") ?: return null
    return resolveInitialResumePosition(candidate = fallbackCandidate, durationMs = durationMs)
}

internal fun PlayerActivity.scheduleInitialAutoResumeHint(
    engine: BlblPlayerEngine,
    initialResume: InitialResumePosition,
    playbackToken: Int,
) {
    if (autoResumeCancelledByUser) return
    autoResumeJob?.cancel()
    dismissAutoResumeHint()
    trace?.log("resume:initial", "to=${initialResume.positionMs}ms src=${initialResume.source}")

    autoResumeJob =
        lifecycleScope.launch {
            val readyDeadlineAtMs = SystemClock.elapsedRealtime() + 30_000L
            while (isActive) {
                if (autoResumeCancelledByUser) return@launch
                if (playbackToken != autoResumeToken) return@launch
                val p = player ?: return@launch
                if (p !== engine) return@launch
                val state = p.playbackState
                if (state == Player.STATE_READY) break
                if (state == Player.STATE_ENDED) return@launch
                if (SystemClock.elapsedRealtime() >= readyDeadlineAtMs) return@launch
                delay(50L)
            }
            if (!isActive) return@launch
            if (autoResumeCancelledByUser) return@launch
            if (playbackToken != autoResumeToken) return@launch
            val p = player ?: return@launch
            if (p !== engine) return@launch
            trace?.log("resume:ready", "at=${p.currentPosition}ms src=${initialResume.source}")
            showAutoResumeHint(targetMs = initialResume.positionMs)
        }
}
