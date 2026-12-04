package blbl.cat3399.feature.player.engine

import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.MediaSource
import blbl.cat3399.feature.player.Playable

internal data class EngineCapabilities(
    val subtitlesSupported: Boolean,
)

/**
 * Outcome of a seamless video-quality switch attempt. The failure reason is surfaced
 * to the user: a qn the server didn't provide and a codec the device can't decode are
 * different problems and deserve different hints (#182).
 */
internal enum class QualitySelectResult {
    ACCEPTED,
    NOT_SEAMLESS,
    NOT_AVAILABLE,
    DECODER_UNSUPPORTED,
}

internal sealed interface PlaybackSource {
    data class Vod(
        val playable: Playable,
        val subtitle: MediaItem.SubtitleConfiguration?,
        val durationMs: Long? = null,
        val initialPositionMs: Long? = null,
        val seamlessQualitySwitchEnabled: Boolean = false,
    ) : PlaybackSource

    data class Live(
        val url: String,
    ) : PlaybackSource
}

/** A media source that has already been prepared/preloaded ahead of playback. */
internal class PreloadedVodSource(
    val mediaSource: MediaSource,
    val createdAtMs: Long,
    val seamless: Boolean,
) {
    var released: Boolean = false
        internal set
}

internal interface BlblPlayerEngine {
    val kind: PlayerEngineKind
    val capabilities: EngineCapabilities

    val playbackState: Int
    val isPlaying: Boolean
    var playWhenReady: Boolean

    val duration: Long
    val currentPosition: Long
    val bufferedPosition: Long

    fun setVideoSurface(surface: Surface?)

    fun seekTo(positionMs: Long)

    val playbackSpeed: Float
    fun setPlaybackSpeed(speed: Float)

    /** 仅音频：禁用视频轨，音频继续播放。 */
    fun setVideoTrackEnabled(enabled: Boolean) {}

    val isSeamlessQualitySource: Boolean
        get() = false

    fun selectVideoQuality(qn: Int): QualitySelectResult = QualitySelectResult.NOT_SEAMLESS

    var repeatMode: Int

    fun setSource(source: PlaybackSource)

    /**
     * Appends the next video to the player's playlist so the player can advance internally instead
     * of recreating the whole playback session. Returns false when the engine cannot do it.
     */
    fun appendVodSource(source: PlaybackSource.Vod): Boolean = false

    /** Pauses at the end of the current playlist item instead of advancing to the next one. */
    fun setPauseAtEndOfMediaItems(enabled: Boolean) {}

    /** Marks the currently playing source as a non-seamless one (playlist items use legacy sources). */
    fun markCurrentSourceNonSeamless() {}

    /** Drops queued playlist items that were appended for an auto-advance that will not happen. */
    fun clearPlaylistQueue() {}

    /** Starts a VOD using [preloaded] when it is available, otherwise falls back to [setSource]. */
    fun setVodSource(source: PlaybackSource.Vod, preloaded: PreloadedVodSource? = null) {
        setSource(source)
    }

    /** Prepares the next video's media source without touching playback. */
    fun preloadVod(source: PlaybackSource.Vod, preloadMs: Long): PreloadedVodSource? = null

    fun releasePreloadedVod(preloaded: PreloadedVodSource?) {}

    fun prepare()
    fun play()
    fun pause()
    fun stop()
    fun release()

    fun addListener(listener: Listener)
    fun removeListener(listener: Listener)

    interface Listener {
        fun onPlayerError(error: Throwable) {}

        fun onIsPlayingChanged(isPlaying: Boolean) {}

        fun onPlayWhenReadyChanged(playWhenReady: Boolean) {}

        fun onPlaybackStateChanged(playbackState: Int) {}

        fun onPositionDiscontinuity(newPositionMs: Long) {}

        fun onVideoSizeChanged(width: Int, height: Int) {}

        fun onVideoTrackChanged(qn: Int, codecid: Int) {}

        fun onRenderedFirstFrame() {}

        /** The player advanced to the next item of its playlist by itself (auto transition). */
        fun onPlaylistItemTransition() {}
    }
}
