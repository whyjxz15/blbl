package blbl.cat3399.feature.player

import android.os.SystemClock
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.video.VideoDetail
import blbl.cat3399.core.api.video.VideoPlayStream
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.ui.popup.PopupHost
import blbl.cat3399.feature.player.engine.BlblPlayerEngine
import blbl.cat3399.feature.player.engine.PlaybackSource
import blbl.cat3399.feature.player.engine.PreloadedVodSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface AutoNextTarget {
    val rawTitle: String?
    val fallbackTitle: String

    data class Page(
        val index: Int,
        override val rawTitle: String?,
    ) : AutoNextTarget {
        override val fallbackTitle: String = "下一个视频"
    }

    data class Parts(
        val index: Int,
        override val rawTitle: String?,
    ) : AutoNextTarget {
        override val fallbackTitle: String = "下一个视频"
    }

    data class Recommend(
        val bvid: String,
        val cid: Long?,
        val aid: Long?,
        override val rawTitle: String?,
    ) : AutoNextTarget {
        override val fallbackTitle: String = "推荐视频"
    }
}

/** Result of warming the next auto-next media before the current video ends. */
internal data class PrefetchedAutoNextMedia(
    val bvid: String,
    val cid: Long,
    val epId: Long?,
    val qn: Int,
    val fnval: Int,
    val seamless: Boolean,
    val fetchedAtMs: Long,
    val result: PlayerActivity.PlayFetchResult,
    val preloaded: PreloadedVodSource? = null,
)

/** What the start-playback path takes out of the prefetch cache. */
internal data class TakenPrefetchedAutoNext(
    val result: PlayerActivity.PlayFetchResult,
    val preloaded: PreloadedVodSource?,
)

/** Video detail fetched ahead of the transition, keyed by bvid. */
internal data class PrefetchedVideoDetail(
    val bvid: String,
    val detail: VideoDetail,
    val fetchedAtMs: Long,
)

/** A part that was appended to the player's playlist for a seamless parts transition. */
internal data class AppendedPlaylistPart(
    val partIndex: Int,
    val stream: VideoPlayStream,
    val playable: Playable,
    val cid: Long,
    val subtitle: MediaItem.SubtitleConfiguration?,
    val subtitleItems: List<SubtitleItem> = emptyList(),
)

internal data class PrefetchMedia(
    val bvid: String,
    val aid: Long?,
    val cid: Long,
    val epId: Long?,
)

// Warm the next media a few seconds before it is needed: the playurl API round trip plus the
// CDN/TLS handshake is the bulk of the gap between two videos.
private const val AUTO_NEXT_PREFETCH_WINDOW_MS = 20_000L
private const val AUTO_NEXT_PREFETCH_TTL_MS = 120_000L
private const val AUTO_NEXT_PREFETCH_TIMEOUT_MS = 20_000L
private const val AUTO_NEXT_PRELOAD_MS = 8_000L

private fun autoNextModeAllowsNext(mode: String): Boolean {
    return when (mode) {
        AppPrefs.PLAYER_PLAYBACK_MODE_PAGE_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND,
        AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND,
        -> true

        else -> false
    }
}

internal fun PlayerActivity.isPartsListAllowedByPlaybackMode(mode: String = resolvedPlaybackMode()): Boolean {
    return when (mode) {
        AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST ->
            partsListItems.isNotEmpty() && partsListSource != "MultiPage"

        AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST ->
            partsListItems.isNotEmpty() && partsListSource == "MultiPage"

        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND,
        -> partsListItems.isNotEmpty()

        else -> false
    }
}

private fun autoNextFallbackTitleForMode(mode: String): String {
    return when (mode) {
        AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND -> "推荐视频"
        else -> "下一个视频"
    }
}

private fun PlayerActivity.hasPendingPartsAutoNextResolution(): Boolean {
    return partsListFetchJob?.isActive == true
}

private fun PlayerActivity.hasPendingRecommendAutoNextResolution(): Boolean {
    val requestBvid = currentBvid.trim()
    if (requestBvid.isBlank()) return false
    if (relatedVideosCache?.bvid == requestBvid) return false
    return relatedVideosFetchJob?.isActive == true
}

private fun PlayerActivity.shouldShowAutoNextHintFallback(mode: String): Boolean {
    val hasPendingPartsResolution = hasPendingPartsAutoNextResolution()
    val hasPendingRecommendResolution = hasPendingRecommendAutoNextResolution()
    return when (mode) {
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST -> hasPendingPartsResolution
        AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
        -> hasPendingPartsResolution
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND ->
            hasPendingPartsResolution || hasPendingRecommendResolution
        AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND -> hasPendingRecommendResolution
        else -> false
    }
}

internal fun PlayerActivity.isAutoNextUiBlocked(): Boolean {
    if (osdMode != PlayerActivity.OsdMode.Hidden) return true
    if (transientSeekOsdVisible) return true
    if (isSidePanelVisible()) return true
    if (isBottomCardPanelVisible() || binding.recommendScrim.visibility == View.VISIBLE) return true
    if (isCommentImageViewerVisible()) return true
    val popupHost = PopupHost.peek(this)
    if (popupHost?.hasModalView() == true) return true
    return false
}

internal fun formatAutoNextHintTitle(rawTitle: String?, fallbackTitle: String): String {
    val normalized =
        rawTitle
            .orEmpty()
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { fallbackTitle }
    val codePointCount = normalized.codePointCount(0, normalized.length)
    if (codePointCount <= PlayerActivity.AUTO_NEXT_TITLE_MAX_CHARS) return normalized
    val endExclusive = normalized.offsetByCodePoints(0, PlayerActivity.AUTO_NEXT_TITLE_MAX_CHARS)
    return normalized.substring(0, endExclusive) + "..."
}

internal fun PlayerActivity.clearAutoNextPreviewState(reason: String, resetUserCancellation: Boolean) {
    val hadPending = autoNextPending != null
    val hadHint = autoNextHintVisible
    val wasCancelled = autoNextCancelledByUser
    autoNextPending = null
    dismissAutoNextHint()
    if (resetUserCancellation) autoNextCancelledByUser = false
    if (hadPending || hadHint || wasCancelled) {
        trace?.log(
            "autonext:clear_preview",
            "reason=$reason pending=${if (hadPending) 1 else 0} hint=${if (hadHint) 1 else 0} cancelled=${if (wasCancelled) 1 else 0} reset=${if (resetUserCancellation) 1 else 0}",
        )
    }
}

internal fun PlayerActivity.clearAutoNextState(reason: String, resetUserCancellation: Boolean) {
    val hadPending = autoNextPending != null
    val hadHint = autoNextHintVisible
    val wasCancelled = autoNextCancelledByUser
    val wasArmed = autoNextAfterEndedArmed
    val hadJob = autoNextAfterEndedJob != null
    autoNextPending = null
    dismissAutoNextHint()
    if (resetUserCancellation) autoNextCancelledByUser = false
    autoNextAfterEndedArmed = false
    autoNextAfterEndedToken = 0L
    autoNextAfterEndedJob?.cancel()
    autoNextAfterEndedJob = null
    if (hadPending || hadHint || wasCancelled || wasArmed || hadJob) {
        trace?.log(
            "autonext:clear",
            "reason=$reason pending=${if (hadPending) 1 else 0} hint=${if (hadHint) 1 else 0} cancelled=${if (wasCancelled) 1 else 0} armed=${if (wasArmed) 1 else 0} job=${if (hadJob) 1 else 0} reset=${if (resetUserCancellation) 1 else 0}",
        )
    }
}

internal fun PlayerActivity.cancelPendingAutoNext(reason: String, markCancelledByUser: Boolean) {
    val hadPending = autoNextPending != null
    val hadHint = autoNextHintVisible
    val wasArmed = autoNextAfterEndedArmed
    val hadJob = autoNextAfterEndedJob != null
    autoNextPending = null
    dismissAutoNextHint()
    if (markCancelledByUser) {
        autoNextCancelledByUser = true
        // A part may already be queued in the player's playlist; do not let it advance silently.
        if (appendedPlaylistPart != null) {
            player?.setPauseAtEndOfMediaItems(true)
            trace?.log("playlist:pauseAtEnd", "part=${appendedPlaylistPart?.partIndex}")
        }
    }
    autoNextAfterEndedArmed = false
    autoNextAfterEndedToken = 0L
    autoNextAfterEndedJob?.cancel()
    autoNextAfterEndedJob = null
    if (hadPending || hadHint || wasArmed || hadJob || markCancelledByUser) {
        trace?.log(
            "autonext:cancel",
            "reason=$reason pending=${if (hadPending) 1 else 0} hint=${if (hadHint) 1 else 0} armed=${if (wasArmed) 1 else 0} job=${if (hadJob) 1 else 0} user=${if (markCancelledByUser) 1 else 0}",
        )
    }
}

internal fun PlayerActivity.showAutoNextHint(target: AutoNextTarget) {
    autoNextPending = target
    autoNextHintVisible = true
    val title = formatAutoNextHintTitle(target.rawTitle, fallbackTitle = target.fallbackTitle)
    val msg = "即将播放 $title"
    autoNextHintText = msg
    // Reuse the existing bottom "seek hint" component for consistent look & feel.
    showSeekHint(msg, hold = true)
}

internal fun PlayerActivity.showAutoNextHintFallback(fallbackTitle: String) {
    autoNextPending = null
    autoNextHintVisible = true
    val title = formatAutoNextHintTitle(rawTitle = null, fallbackTitle = fallbackTitle)
    val msg = "即将播放 $title"
    autoNextHintText = msg
    showSeekHint(msg, hold = true)
}

internal fun PlayerActivity.dismissAutoNextHint() {
    if (!autoNextHintVisible) return
    val msg = autoNextHintText
    autoNextHintVisible = false
    autoNextHintText = null
    // tvSeekHint is shared across multiple features (auto-resume/skip/etc). Only hide it if we are still showing our own message.
    if (msg != null && binding.tvSeekHint.text?.toString() == msg) {
        hideSeekHintOrShowSpeedHint()
    }
}

internal fun PlayerActivity.maybeWarmUpAutoNextTarget() {
    when (resolvedPlaybackMode()) {
        AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND,
        -> ensureRecommendCardsLoadedForAutoNext()

        else -> Unit
    }
}

/**
 * Resolves the playurl for the upcoming video ahead of time and keeps the result for
 * [AUTO_NEXT_PREFETCH_TTL_MS]. The actual switch reuses it, so no API round trip is needed.
 */
internal fun PlayerActivity.maybePrefetchAutoNextMedia(target: AutoNextTarget) {
    if (!autoNextModeAllowsNext(resolvedPlaybackMode())) return
    val media = resolvePrefetchMedia(target) ?: return
    val (qn, fnval) = playUrlParamsForSession()
    val now = SystemClock.uptimeMillis()
    val key = "${media.bvid}|${media.cid}|${media.epId ?: 0L}|$qn|$fnval"

    if (prefetchAutoNextKey == key && prefetchAutoNextJob?.isActive == true) return

    prefetchedAutoNextMedia?.let { cached ->
        val fresh = now - cached.fetchedAtMs <= AUTO_NEXT_PREFETCH_TTL_MS
        val sameTarget =
            cached.bvid == media.bvid &&
                cached.cid == media.cid &&
                (cached.epId ?: 0L) == (media.epId ?: 0L) &&
                cached.qn == qn &&
                cached.fnval == fnval
        if (fresh && sameTarget) return
    }

    prefetchAutoNextJob?.cancel()
    prefetchedAutoNextMedia?.preloaded?.let { preloaded -> player?.releasePreloadedVod(preloaded) }
    prefetchedAutoNextMedia = null
    prefetchAutoNextKey = key
    trace?.log("prefetch:start", "bvid=${media.bvid} cid=${media.cid} qn=$qn fnval=$fnval")
    prefetchAutoNextJob =
        lifecycleScope.launch {
            try {
                val result =
                    withTimeoutOrNull(AUTO_NEXT_PREFETCH_TIMEOUT_MS) {
                        loadPlayableWithTryLookFallback(
                            bvid = media.bvid,
                            aid = media.aid,
                            cid = media.cid,
                            epId = media.epId,
                            qn = qn,
                            fnval = fnval,
                            constraints = PlaybackConstraints(),
                        )
                    }
                if (result == null) {
                    trace?.log("prefetch:timeout", "bvid=${media.bvid} cid=${media.cid}")
                    return@launch
                }
                val seamless =
                    session.seamlessQualitySwitchEnabled && !seamlessQualitySwitchDisabledForPlayback
                val appended = tryAppendNextPartToPlaylist(target = target, result = result)
                val preloaded = if (appended) null else maybePreloadNextVideo(result, seamless)
                prefetchedAutoNextMedia =
                    PrefetchedAutoNextMedia(
                        bvid = media.bvid,
                        cid = media.cid,
                        epId = media.epId,
                        qn = qn,
                        fnval = fnval,
                        seamless = seamless,
                        fetchedAtMs = SystemClock.uptimeMillis(),
                        result = result,
                        preloaded = preloaded,
                    )
                trace?.log(
                    "prefetch:done",
                    "bvid=${media.bvid} cid=${media.cid} preloaded=${preloaded != null} appended=$appended",
                )
                warmPlayableCdn(result.playable)
                prefetchVideoDetailIfNeeded(media)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                trace?.log("prefetch:fail", "err=${t.message}")
            } finally {
                if (prefetchAutoNextKey == key) prefetchAutoNextKey = null
            }
        }
}

/** Opens the CDN connections (DNS/TLS/edge) with a tiny ranged request so playback starts faster. */
private suspend fun warmPlayableCdn(playable: Playable) {
    val urls =
        when (playable) {
            is Playable.Dash -> listOf(playable.videoUrl, playable.audioUrl)
            is Playable.VideoOnly -> listOf(playable.videoUrl)
            is Playable.Progressive -> listOf(playable.url)
        }
    withContext(Dispatchers.IO) {
        urls.filter { it.isNotBlank() }.take(2).forEach { url ->
            runCatching {
                val request =
                    okhttp3.Request.Builder()
                        .url(url)
                        .header("Range", "bytes=0-1023")
                        .get()
                        .build()
                BiliClient.cdnOkHttp.newCall(request).execute().use { response ->
                    // Only drain the tiny ranged body; a 200 (range ignored) is closed untouched.
                    if (response.code == 206) {
                        response.body?.byteStream()?.read(ByteArray(1024))
                    }
                }
            }
        }
    }
}

/** Consumes the prefetched result when it matches the media that is about to start. */
internal fun PlayerActivity.takePrefetchedAutoNextMedia(
    bvid: String,
    cid: Long,
    epId: Long?,
    qn: Int,
    fnval: Int,
    seamless: Boolean,
): TakenPrefetchedAutoNext? {
    val cached = prefetchedAutoNextMedia ?: return null
    prefetchedAutoNextMedia = null
    prefetchAutoNextJob?.cancel()
    prefetchAutoNextJob = null
    prefetchAutoNextKey = null

    val fresh = SystemClock.uptimeMillis() - cached.fetchedAtMs <= AUTO_NEXT_PREFETCH_TTL_MS
    val matches =
        fresh &&
            cached.bvid == bvid.trim() &&
            cached.cid == cid &&
            (cached.epId ?: 0L) == (epId?.takeIf { it > 0L } ?: 0L) &&
            cached.qn == qn &&
            cached.fnval == fnval
    if (!matches) {
        cached.preloaded?.let { preloaded -> player?.releasePreloadedVod(preloaded) }
        trace?.log("prefetch:miss", "bvid=${bvid.trim()} cid=$cid qn=$qn fnval=$fnval")
        return null
    }
    val usablePreload =
        cached.preloaded
            ?.takeIf { preloaded -> !preloaded.released }
            ?.takeIf { cached.seamless == seamless }
    if (cached.preloaded != null && usablePreload == null) {
        player?.releasePreloadedVod(cached.preloaded)
    }
    trace?.log(
        "prefetch:hit",
        "bvid=${cached.bvid} cid=${cached.cid} preloaded=${usablePreload != null}",
    )
    return TakenPrefetchedAutoNext(result = cached.result, preloaded = usablePreload)
}

/**
 * Preloads the next video's media source into a [PreloadMediaSource]. It only warms loader buffers
 * (manifest + first segments), never creates renderers, so it cannot fight the current video for a
 * hardware decoder.
 */
private fun PlayerActivity.maybePreloadNextVideo(
    result: PlayerActivity.PlayFetchResult,
    seamless: Boolean,
): PreloadedVodSource? {
    if (!BiliClient.prefs.playerPreloadNextVideo) return null
    if (session.subtitleEnabled) return null
    val engine = player ?: return null
    val vod =
        PlaybackSource.Vod(
            playable = result.playable,
            subtitle = null,
            durationMs = result.stream.durationMs,
            initialPositionMs = null,
            seamlessQualitySwitchEnabled = seamless,
        )
    return runCatching {
        engine.preloadVod(vod, AUTO_NEXT_PRELOAD_MS).also { preloaded ->
            if (preloaded != null) trace?.log("preload:ready", "preloadMs=$AUTO_NEXT_PRELOAD_MS")
        }
    }.getOrNull()
}

/**
 * Queues the next part in the player's playlist so the player can advance internally instead of
 * recreating the whole playback session. Only used for parts of the same video (experimental).
 */
private suspend fun PlayerActivity.tryAppendNextPartToPlaylist(
    target: AutoNextTarget,
    result: PlayerActivity.PlayFetchResult,
): Boolean {
    if (!isPlaylistAutoAdvanceEnabled()) return false
    val partsTarget = target as? AutoNextTarget.Parts ?: return false
    val engine = player ?: return false
    if (appendedPlaylistPart != null) return false
    val index = partsTarget.index
    val item = partsListItems.getOrNull(index) ?: return false
    val itemBvid = item.bvid.trim()
    if (itemBvid.isNotBlank() && itemBvid != currentBvid.trim()) return false
    val nextCid = item.cid?.takeIf { it > 0L }
    // Subtitles are prepared on a background thread so the queued part keeps them (never block the
    // main thread on the network). A failure just means the queued part plays without subtitles,
    // exactly like a normal start without them.
    val detail = currentVideoDetail
    // prepareSubtitleConfig() also replaces subtitleItems; keep the current part's list until the
    // player actually advances, and hand the next part's list over with the queued item.
    val currentSubtitleItems = subtitleItems
    var nextSubtitleItems: List<SubtitleItem> = emptyList()
    val subtitle =
        if (session.subtitleEnabled && nextCid != null && detail != null) {
            val bvid = currentBvid
            val aid = currentAid
            val trace = trace
            withContext(Dispatchers.IO) {
                runCatching {
                    prepareSubtitleConfig(
                        detail = detail,
                        bvid = bvid,
                        cid = nextCid,
                        aid = aid,
                        trace = trace,
                    )
                }.getOrNull()
            }.also {
                nextSubtitleItems = subtitleItems
                subtitleItems = currentSubtitleItems
            }
        } else {
            null
        }
    // The player may have moved on while subtitles were loading.
    if (player !== engine || appendedPlaylistPart != null) return false
    if (partsListItems.getOrNull(index)?.cid?.takeIf { it > 0L } != nextCid) return false
    val vod =
        PlaybackSource.Vod(
            playable = result.playable,
            subtitle = subtitle,
            durationMs = result.stream.durationMs,
            initialPositionMs = null,
            // Playlist items use the legacy source; the seamless DASH manifest file belongs to the
            // item that is currently playing.
            seamlessQualitySwitchEnabled = false,
        )
    if (!engine.appendVodSource(vod)) return false
    appendedPlaylistPart =
        AppendedPlaylistPart(
            partIndex = index,
            stream = result.stream,
            playable = result.playable,
            cid = nextCid ?: -1L,
            subtitle = subtitle,
            subtitleItems = nextSubtitleItems,
        )
    trace?.log("playlist:append", "part=$index cid=${nextCid ?: -1} subtitle=${subtitle != null}")
    return true
}

/** Called when the player advanced to the appended next item by itself. */
internal fun PlayerActivity.onPlaylistItemAutoTransition() {
    val pending = appendedPlaylistPart ?: return
    appendedPlaylistPart = null
    val engine = player ?: return
    trace?.log("playlist:transition", "part=${pending.partIndex}")
    clearAutoNextState(reason = "playlist_transition", resetUserCancellation = true)
    dismissAutoNextHint()
    engine.markCurrentSourceNonSeamless()
    val detail = currentVideoDetail
    resetPlaybackStateForNewMedia(
        engine = engine,
        preservePartsList = true,
        stopEngine = false,
    )
    if (partsListItems.isNotEmpty()) {
        partsListIndex = pending.partIndex.coerceIn(0, partsListItems.lastIndex)
    }
    val item = partsListItems.getOrNull(partsListIndex)
    item?.cid?.takeIf { it > 0L }?.let { currentCid = it }
    item?.aid?.takeIf { it > 0L }?.let { currentAid = it }
    item?.epId?.takeIf { it > 0L }?.let { currentEpId = it }
    pending.stream.durationMs?.let { currentViewDurationMs = it }
    val partTitle = item?.title?.trim().takeIf { !it.isNullOrBlank() }
    if (partTitle != null) currentMainTitle = partTitle
    updateTopTitleUi(placeholder = partTitle ?: currentMainTitle)
    updatePlaylistControls()
    detail?.let { safeDetail ->
        applyUpInfo(safeDetail)
        applyTitleMeta(safeDetail)
        applyPlayerInfoVideoDetail(safeDetail)
        applyPerVideoPreferredQn(safeDetail, cid = currentCid)
    }
    refreshPlayerInfoPanelContent()
    syncPlayerInfoPanelVisibility()
    requestOnlineWatchingText(currentBvid, currentCid)
    // The settings panel must describe the part that just started: which tracks this stream really
    // offers and which one is playing. Without this it keeps the previous part's values (e.g. a
    // Dolby Vision preference the new part does not have).
    syncPlaybackTrackStateForPlaylistTransition(pending)
    if (pending.cid > 0L) currentCid = pending.cid
    // Keep the subtitle state in sync with the part that just started so the settings panel and the
    // subtitle switch still work (they rebuild from subtitleItems for the current cid).
    if (pending.subtitle != null) {
        subtitleConfig = pending.subtitle
        subtitleItems = pending.subtitleItems
        subtitleAvailable = true
        subtitleAvailabilityKnown = true
    } else {
        subtitleConfig = null
        subtitleItems = emptyList()
        subtitleAvailable = false
        subtitleAvailabilityKnown = true
    }
    updateSubtitleButton()
    maybeStartAutoSkipSegments(
        playStream = pending.stream,
        bvid = currentBvid,
        cid = currentCid,
        playbackToken = autoSkipToken,
    )
    lifecycleScope.launch {
        runCatching {
            val dmMeta = prepareDanmakuMeta(currentCid, currentAid, trace)
            applyDanmakuMeta(dmMeta)
            requestDanmakuSegmentsForPosition(engine.currentPosition.coerceAtLeast(0L), immediate = true)
        }
    }
}

/**
 * Rebuilds the track/quality state from the stream of the part the player just advanced to, so the
 * settings panel reflects it (available resolutions, actual qn, audio track).
 */
private fun PlayerActivity.syncPlaybackTrackStateForPlaylistTransition(pending: AppendedPlaylistPart) {
    val stream = pending.stream
    val constraints = PlaybackConstraints()
    lastAvailableQns = parseDashVideoQnList(stream)
    lastAvailableAudioIds = parseDashAudioIdList(stream, constraints = constraints)
    logPlayUrlTrackSummary(source = "playlist_transition", stream = stream, constraints = constraints)

    val actualQn =
        when (val playable = pending.playable) {
            is Playable.Dash -> playable.qn
            is Playable.VideoOnly -> playable.qn
            is Playable.Progressive -> 0
        }
    val actualAudioId =
        (pending.playable as? Playable.Dash)?.audioId ?: 0

    session = session.copy(actualQn = actualQn, actualAudioId = actualAudioId)
    val preferredQn = session.preferredQn
    val targetQn =
        if (session.targetQn > 0) {
            pickQnByQualityOrder(lastAvailableQns, session.targetQn).takeIf { it > 0 }
                ?: pickQnByQualityOrder(lastAvailableQns, preferredQn).takeIf { it > 0 }
                ?: actualQn
        } else {
            0
        }
    if (targetQn > 0 && targetQn != session.targetQn) {
        session = session.copy(targetQn = targetQn)
    }
    if (session.targetAudioId > 0 && lastAvailableAudioIds.isNotEmpty() &&
        session.targetAudioId !in lastAvailableAudioIds
    ) {
        session = session.copy(targetAudioId = lastAvailableAudioIds.first())
    }
    trace?.log(
        "playlist:tracks",
        "actualQn=$actualQn targetQn=${session.targetQn} audio=$actualAudioId " +
            "available=${lastAvailableQns.joinToString(separator = ",")}",
    )
    (binding.recyclerSettings.adapter as? PlayerSettingsAdapter)?.let { refreshSettings(it) }
}

/**
 * Auto-advance preloading is enabled: parts prefer the in-player playlist transition, everything
 * else falls back to preloading the media source. One switch controls both.
 */
private fun PlayerActivity.isPlaylistAutoAdvanceEnabled(): Boolean = BiliClient.prefs.playerPreloadNextVideo

/** Prefetches the next video's detail when it belongs to a different video (collection/recommend). */
private suspend fun PlayerActivity.prefetchVideoDetailIfNeeded(media: PrefetchMedia) {
    val requestBvid = media.bvid.trim()
    if (requestBvid.isBlank()) return
    // Same video (parts/page switch): the current detail is reused, nothing to fetch.
    if (requestBvid == currentBvid.trim()) return
    val existing = prefetchedVideoDetail
    if (existing != null &&
        existing.bvid == requestBvid &&
        SystemClock.uptimeMillis() - existing.fetchedAtMs <= AUTO_NEXT_PREFETCH_TTL_MS
    ) {
        return
    }
    val detail =
        withTimeoutOrNull(AUTO_NEXT_PREFETCH_TIMEOUT_MS) {
            runCatching { BiliApi.videoDetail(requestBvid) }.getOrNull()
        } ?: return
    prefetchedVideoDetail =
        PrefetchedVideoDetail(
            bvid = requestBvid,
            detail = detail,
            fetchedAtMs = SystemClock.uptimeMillis(),
        )
    trace?.log("prefetch:detail", "bvid=$requestBvid")
}

private fun PlayerActivity.resolvePrefetchMedia(target: AutoNextTarget): PrefetchMedia? {
    return when (target) {
        is AutoNextTarget.Parts -> {
            val item = partsListItems.getOrNull(target.index) ?: return null
            prefetchMediaOf(bvid = item.bvid, aid = item.aid, cid = item.cid, epId = item.epId)
        }

        is AutoNextTarget.Page -> {
            val item = pageListItems.getOrNull(target.index) ?: return null
            prefetchMediaOf(bvid = item.bvid, aid = item.aid, cid = item.cid, epId = item.epId)
        }

        is AutoNextTarget.Recommend ->
            prefetchMediaOf(bvid = target.bvid, aid = target.aid, cid = target.cid, epId = null)
    }
}

internal fun prefetchMediaOf(bvid: String, aid: Long?, cid: Long?, epId: Long?): PrefetchMedia? {
    val safeBvid = bvid.trim()
    val safeCid = cid?.takeIf { it > 0L } ?: return null
    if (safeBvid.isEmpty()) return null
    return PrefetchMedia(
        bvid = safeBvid,
        aid = aid?.takeIf { it > 0L },
        cid = safeCid,
        epId = epId?.takeIf { it > 0L },
    )
}

internal fun PlayerActivity.resolveAutoNextTargetByPlaybackMode(preloadRecommendation: Boolean): AutoNextTarget? {
    return when (resolvedPlaybackMode()) {
        AppPrefs.PLAYER_PLAYBACK_MODE_PAGE_LIST -> resolvePageAutoNextTarget()
        AppPrefs.PLAYER_PLAYBACK_MODE_COLLECTION_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST,
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST -> resolvePartsAutoNextTarget()
        AppPrefs.PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND ->
            resolvePartsAutoNextTarget()
                ?: resolveRecommendedAutoNextTarget(preloadRecommendation = preloadRecommendation)
        AppPrefs.PLAYER_PLAYBACK_MODE_RECOMMEND -> resolveRecommendedAutoNextTarget(preloadRecommendation = preloadRecommendation)
        else -> null
    }
}

private fun PlayerActivity.resolvePageAutoNextTarget(): AutoNextTarget.Page? {
    val list = pageListItems
    if (list.isEmpty() || pageListIndex !in list.indices) return null
    val nextIndex = pageListIndex + 1
    val nextItem = list.getOrNull(nextIndex)
    if (nextItem == null) {
        preloadNextPageForPlaylist(PlayerVideoListKind.PAGE)
        return null
    }
    if (nextItem.bvid.isBlank() && (nextItem.aid ?: 0L) <= 0L) return null
    return AutoNextTarget.Page(index = nextIndex, rawTitle = nextItem.title)
}

private fun PlayerActivity.resolvePartsAutoNextTarget(): AutoNextTarget.Parts? {
    if (!isPartsListAllowedByPlaybackMode()) return null
    val list = partsListItems
    if (list.isEmpty() || partsListIndex !in list.indices) return null
    val nextIndex = partsListIndex + 1
    val nextItem = list.getOrNull(nextIndex)
    if (nextItem == null) {
        preloadNextPageForPlaylist(PlayerVideoListKind.PARTS)
        return null
    }
    if (nextItem.bvid.isBlank() && (nextItem.aid ?: 0L) <= 0L) return null
    return AutoNextTarget.Parts(index = nextIndex, rawTitle = nextItem.title)
}

private fun PlayerActivity.resolveRecommendedAutoNextTarget(preloadRecommendation: Boolean): AutoNextTarget.Recommend? {
    val requestBvid = currentBvid.trim()
    if (requestBvid.isBlank()) return null
    val cached = relatedVideosCache?.takeIf { it.bvid == requestBvid }?.items.orEmpty()
    val picked = pickRecommendedVideo(cached, excludeBvid = requestBvid)
    if (picked == null) {
        if (preloadRecommendation) ensureRecommendCardsLoadedForAutoNext()
        return null
    }
    return AutoNextTarget.Recommend(
        bvid = picked.bvid,
        cid = picked.cid?.takeIf { it > 0 },
        aid = picked.aid?.takeIf { it > 0 },
        rawTitle = picked.title.takeIf { it.isNotBlank() },
    )
}

internal fun PlayerActivity.playAutoNextTarget(target: AutoNextTarget) {
    when (target) {
        is AutoNextTarget.Page -> playPageListIndex(target.index)
        is AutoNextTarget.Parts -> playPartsListIndex(target.index)
        is AutoNextTarget.Recommend ->
            startPlayback(
                bvid = target.bvid,
                cidExtra = target.cid,
                epIdExtra = null,
                aidExtra = target.aid,
                initialTitle = target.rawTitle,
                startedFromList = PlayerVideoListKind.RECOMMEND,
            )
    }
}

internal fun PlayerActivity.armAutoNextAfterEnded(reason: String) {
    if (autoNextAfterEndedArmed) return
    autoNextAfterEndedArmed = true
    trace?.log("autonext:ended", "action=arm reason=$reason")
}

internal fun PlayerActivity.pauseAutoNextAfterEnded(reason: String) {
    val hadHint = autoNextHintVisible
    val hadPending = autoNextPending != null
    val hadJob = autoNextAfterEndedJob != null
    autoNextAfterEndedToken = 0L
    autoNextAfterEndedJob?.cancel()
    autoNextAfterEndedJob = null
    autoNextPending = null
    prefetchAutoNextJob?.cancel()
    prefetchAutoNextJob = null
    prefetchAutoNextKey = null
    prefetchedAutoNextMedia?.preloaded?.let { preloaded -> player?.releasePreloadedVod(preloaded) }
    prefetchedAutoNextMedia = null
    dismissAutoNextHint()
    if (hadHint || hadPending || hadJob) {
        trace?.log(
            "autonext:ended",
            "action=pause reason=$reason hint=${if (hadHint) 1 else 0} pending=${if (hadPending) 1 else 0} job=${if (hadJob) 1 else 0}",
        )
    }
}

internal fun PlayerActivity.maybeStartAutoNextAfterEndedCountdown() {
    if (!autoNextAfterEndedArmed) return
    val engine = player ?: return
    if (engine.playbackState != Player.STATE_ENDED) {
        clearAutoNextState(reason = "ended_left_state", resetUserCancellation = false)
        return
    }
    if (autoNextCancelledByUser) {
        clearAutoNextState(reason = "ended_cancelled", resetUserCancellation = false)
        return
    }

    val mode = resolvedPlaybackMode()
    if (!autoNextModeAllowsNext(mode)) {
        clearAutoNextState(reason = "ended_mode", resetUserCancellation = false)
        return
    }

    if (isAutoNextUiBlocked()) {
        pauseAutoNextAfterEnded(reason = "ui_blocked")
        return
    }

    // Clear stale completed job reference.
    autoNextAfterEndedJob?.let { job ->
        if (!job.isActive) autoNextAfterEndedJob = null
    }
    if (autoNextAfterEndedJob != null) return

    // Proactively warm up recommendations during the countdown window.
    maybeWarmUpAutoNextTarget()

    val target = resolveAutoNextTargetByPlaybackMode(preloadRecommendation = true)
    if (target != null) {
        runCatching { maybePrefetchAutoNextMedia(target) }
        showAutoNextHint(target)
    } else if (shouldShowAutoNextHintFallback(mode)) {
        showAutoNextHintFallback(autoNextFallbackTitleForMode(mode))
    }

    val token = SystemClock.uptimeMillis()
    autoNextAfterEndedToken = token
    autoNextAfterEndedJob =
        lifecycleScope.launch {
            delay(PlayerActivity.AUTO_NEXT_PREVIEW_WINDOW_MS)
            if (autoNextAfterEndedToken != token) return@launch
            autoNextAfterEndedJob = null

            val engineNow = player ?: return@launch
            if (!autoNextAfterEndedArmed) return@launch
            if (engineNow.playbackState != Player.STATE_ENDED) {
                clearAutoNextState(reason = "ended_left_state", resetUserCancellation = false)
                return@launch
            }
            if (autoNextCancelledByUser) {
                clearAutoNextState(reason = "ended_cancelled", resetUserCancellation = false)
                return@launch
            }
            val modeNow = resolvedPlaybackMode()
            if (!autoNextModeAllowsNext(modeNow)) {
                clearAutoNextState(reason = "ended_mode", resetUserCancellation = false)
                return@launch
            }
            if (isAutoNextUiBlocked()) {
                pauseAutoNextAfterEnded(reason = "ui_blocked_fire")
                return@launch
            }

            val targetNow = autoNextPending ?: resolveAutoNextTargetByPlaybackMode(preloadRecommendation = false)
            // Disarm before executing: after the countdown fires, BACK should go back to normal behavior.
            autoNextAfterEndedArmed = false
            autoNextAfterEndedToken = 0L
            autoNextPending = null
            dismissAutoNextHint()
            trace?.log(
                "autonext:ended",
                "action=play mode=$modeNow target=${targetNow?.javaClass?.simpleName ?: "fallback"}",
            )
            if (targetNow != null) {
                playAutoNextTarget(targetNow)
            } else {
                playNextByPlaybackMode(userInitiated = false)
            }
        }
}

internal fun PlayerActivity.maybeUpdateAutoNext(posMs: Long, durationMs: Long) {
    val engine = player ?: return
    if (engine.playbackState == Player.STATE_ENDED) {
        // After END we defer auto-next until all OSD/panels are fully closed.
        maybeStartAutoNextAfterEndedCountdown()
        return
    }

    // If playback resumed (or user restarted), ensure any ended countdown is fully disarmed.
    if (autoNextAfterEndedArmed || autoNextAfterEndedJob != null) {
        clearAutoNextState(reason = "left_ended", resetUserCancellation = false)
    }

    if (durationMs <= 0L) {
        clearAutoNextPreviewState(reason = "no_duration", resetUserCancellation = false)
        return
    }

    val remainingMs = durationMs - posMs
    // Start warming the next media earlier than the hint; the hint itself stays at 5 s.
    if (remainingMs in 1..AUTO_NEXT_PREFETCH_WINDOW_MS) {
        runCatching {
            resolveAutoNextTargetByPlaybackMode(preloadRecommendation = false)
                ?.let { maybePrefetchAutoNextMedia(it) }
        }
    }
    if (remainingMs > PlayerActivity.AUTO_NEXT_PREVIEW_WINDOW_MS) {
        clearAutoNextPreviewState(reason = "outside_window", resetUserCancellation = true)
        return
    }
    // At (or beyond) the end we rely on STATE_ENDED to handle the actual transition; do NOT reset
    // user cancellation here, otherwise a "BACK to cancel" can be accidentally cleared right before ENDED.
    if (remainingMs <= 0L) return

    if (isAutoNextUiBlocked()) {
        clearAutoNextPreviewState(reason = "ui_blocked", resetUserCancellation = false)
        return
    }

    // While the user is scrubbing, suppress auto-next hint to avoid distracting UI jumps.
    if (scrubbing) {
        clearAutoNextPreviewState(reason = "blocked", resetUserCancellation = false)
        return
    }

    if (autoNextCancelledByUser) return

    val target = resolveAutoNextTargetByPlaybackMode(preloadRecommendation = true)
    if (target == null) {
        clearAutoNextPreviewState(reason = "unresolved", resetUserCancellation = false)
        return
    }

    val msg = autoNextHintText
    val showing =
        autoNextHintVisible &&
            msg != null &&
            binding.tvSeekHint.visibility == View.VISIBLE &&
            binding.tvSeekHint.text?.toString() == msg
    if (target == autoNextPending && showing) return
    trace?.log("autonext:pending", "mode=${resolvedPlaybackMode()} target=${target.javaClass.simpleName}")
    showAutoNextHint(target)
}

internal fun PlayerActivity.restartCurrentPlaybackFromBeginning(
    engine: BlblPlayerEngine,
    showControls: Boolean,
    showHint: Boolean,
) {
    clearAutoNextState(reason = "restart", resetUserCancellation = true)
    engine.seekTo(0)
    engine.playWhenReady = true
    engine.play()
    if (showControls) setControlsVisible(true)
    if (showHint) showSeekHint("播放", hold = false)
}
