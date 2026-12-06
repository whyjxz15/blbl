@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.live

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.KeyEvent
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.MarginLayoutParams
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import blbl.cat3399.BuildConfig
import blbl.cat3399.R
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.BiliApiException
import blbl.cat3399.core.emote.EmoteBitmapLoader
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.model.Danmaku
import blbl.cat3399.core.model.LiveSuperChat
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.prefs.VideoFillMode
import blbl.cat3399.core.prefs.PlayerCustomShortcutAction
import blbl.cat3399.core.prefs.PlayerCustomShortcutTrigger
import blbl.cat3399.core.prefs.PlayerCustomShortcutsStore
import blbl.cat3399.core.ui.AppToast
import blbl.cat3399.core.ui.BaseActivity
import blbl.cat3399.core.ui.DoubleBackToExitHandler
import blbl.cat3399.core.ui.FocusReturn
import blbl.cat3399.core.ui.Immersive
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.popup.PopupHost
import blbl.cat3399.databinding.ActivityPlayerBinding
import blbl.cat3399.databinding.ViewLiveSuperChatOverlayBinding
import blbl.cat3399.feature.player.AudioBalanceLevel
import blbl.cat3399.feature.player.PlayerBufferingOverlayController
import blbl.cat3399.feature.player.PlayerCustomShortcutBindings
import blbl.cat3399.feature.player.PlayerCustomShortcutDispatchResult
import blbl.cat3399.feature.player.PlayerSleepTimer
import blbl.cat3399.feature.player.PlayerCustomShortcutInputPolicy
import blbl.cat3399.feature.player.PlayerCustomShortcutPressController
import blbl.cat3399.feature.player.PlayerDefaultShortPressDispatcher
import blbl.cat3399.feature.player.PlayerDebugMetrics
import blbl.cat3399.feature.player.PlayerOsdSizing
import blbl.cat3399.feature.player.PlayerSettingsAdapter
import blbl.cat3399.feature.player.PlayerTouchController
import blbl.cat3399.feature.player.PlayerTouchGestureHost
import blbl.cat3399.feature.player.PlayerUpQuickCardController
import blbl.cat3399.feature.player.PlayerUiMode
import blbl.cat3399.feature.player.opacityText
import blbl.cat3399.feature.player.areaText
import blbl.cat3399.feature.player.danmakuFontWeightText
import blbl.cat3399.feature.player.danmakuLaneDensityText
import blbl.cat3399.feature.player.PlaybackSettingChoices
import blbl.cat3399.feature.player.applyVideoFillMode
import blbl.cat3399.feature.player.danmaku.DanmakuSessionSettings
import blbl.cat3399.feature.player.danmaku.DanmakuFontWeight
import blbl.cat3399.feature.player.danmaku.DanmakuLaneDensity
import blbl.cat3399.feature.player.danmaku.DanmakuKeywordFilter
import blbl.cat3399.feature.player.engine.BlblPlayerEngine
import blbl.cat3399.feature.player.engine.ExoPlayerEngine
import blbl.cat3399.feature.player.engine.IjkPlayerPlugin
import blbl.cat3399.feature.player.engine.IjkPlayerPluginUi
import blbl.cat3399.feature.player.engine.IjkPlayerEngine
import blbl.cat3399.feature.player.engine.LiveHlsDebugInfo
import blbl.cat3399.feature.player.engine.PlayerEngineKind
import blbl.cat3399.feature.player.engine.PlaybackSource
import blbl.cat3399.feature.player.requirePlayerTouchOverlayBinding
import blbl.cat3399.feature.player.RECOVERY_SAVED_RECORD
import blbl.cat3399.feature.player.recovery.PlaybackRecoveryRecord
import blbl.cat3399.feature.player.recovery.PlaybackRecoveryStore
import blbl.cat3399.feature.player.recovery.PlayerRecoveryController
import blbl.cat3399.feature.player.recovery.PlaybackStartReason
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

private object LivePlayerSettingKeys {
    const val QUALITY = "quality"
    const val LINE = "line"
    const val HIGH_BITRATE = "high_bitrate"
    const val AUDIO_BALANCE = "audio_balance"
    const val PLAYER_ENGINE = "player_engine"
    const val VIDEO_FILL_MODE = "video_fill_mode"
    const val DEBUG_INFO = "debug_info"
    const val COMMENT_AS_DANMAKU = "comment_as_danmaku"
    const val SLEEP_TIMER = "sleep_timer"
    const val DANMAKU_MENU = "danmaku_menu"
    const val DANMAKU_ENABLED = "danmaku_enabled"
    const val DANMAKU_SPEED = "danmaku_speed"
    const val DANMAKU_OPACITY = "danmaku_opacity"
    const val DANMAKU_TEXT_SIZE = "danmaku_text_size"
    const val DANMAKU_AREA = "danmaku_area"
    const val DANMAKU_STROKE_WIDTH = "danmaku_stroke_width"
    const val DANMAKU_FONT_WEIGHT = "danmaku_font_weight"
    const val DANMAKU_LANE_DENSITY = "danmaku_lane_density"
    const val DANMAKU_ALLOW_SCROLL = "danmaku_allow_scroll"
    const val DANMAKU_ALLOW_TOP = "danmaku_allow_top"
    const val DANMAKU_ALLOW_BOTTOM = "danmaku_allow_bottom"
    const val DANMAKU_ALLOW_COLOR = "danmaku_allow_color"
    const val DANMAKU_KEYWORD_SHIELD = "danmaku_keyword_shield"
    const val DANMAKU_EMOJI = "danmaku_emoji"
}

/** 直播设置面板只有一层子菜单：弹幕设置。 */
private enum class LiveSettingsMenu { ROOT, DANMAKU }

private fun Boolean.liveOnOff(): String = if (this) "开" else "关"

class LivePlayerActivity : BaseActivity() {
    override fun shouldRecreateOnUiScaleChange(): Boolean = true

    internal lateinit var binding: ActivityPlayerBinding
    private lateinit var upQuickCard: PlayerUpQuickCardController
    private lateinit var superChatOverlay: LiveSuperChatOverlayController

    private var player: BlblPlayerEngine? = null
    private var ijkRenderView: View? = null
    private var ijkTextureSurface: Surface? = null
    private val settingsPanelReturnFocus = FocusReturn()
    private val liveDanmakuPanelReturnFocus = FocusReturn()
    private val osdFocusReturn = FocusReturn()
    private val liveDanmakuListAdapter = LiveDanmakuListAdapter()
    private val liveDanmakuHistory = ArrayDeque<LiveDanmakuListItem>()
    private var liveDanmakuTotalCount: Int = 0
    private var autoHideJob: Job? = null
    private var seekHintJob: Job? = null
    private var superChatLoadJob: Job? = null
    private var touchController: PlayerTouchController? = null
    private val shortcutPrevDanmakuOpacityByKey = HashMap<Int, Float>()
    private val shortcutPrevDanmakuTextSizeByKey = HashMap<Int, Float>()
    private val shortcutPrevDanmakuSpeedLevelByKey = HashMap<Int, Int>()
    private val shortcutPrevDanmakuAreaByKey = HashMap<Int, Float>()
    private val shortcutPressController by lazy {
        PlayerCustomShortcutPressController<PlayerCustomShortcutAction, KeyEvent>(
            scope = lifecycleScope,
            longPressTimeoutMillis = ViewConfiguration.getLongPressTimeout().toLong(),
            isEligibleKey = { keyCode ->
                keyCode > 0 &&
                    keyCode != KeyEvent.KEYCODE_UNKNOWN &&
                    !PlayerCustomShortcutsStore.isForbiddenKeyCode(keyCode)
            },
            bindingsForKey = { keyCode ->
                val bindings = BiliClient.prefs.playerCustomShortcuts.filter { it.keyCode == keyCode }
                PlayerCustomShortcutBindings(
                    shortAction =
                        bindings.firstOrNull { it.trigger == PlayerCustomShortcutTrigger.SHORT_PRESS }
                            ?.action
                            ?.takeIf(::isLiveCustomShortcutActionSupported),
                    longAction =
                        bindings.firstOrNull { it.trigger == PlayerCustomShortcutTrigger.LONG_PRESS }
                            ?.action
                            ?.takeIf(::isLiveCustomShortcutActionSupported),
                )
            },
            canDispatch = ::canDispatchLiveCustomShortcut,
            copyEventToken = { source -> KeyEvent(source) },
            executeAction = { keyCode, trigger, action ->
                applyLiveCustomShortcut(
                    keyCode = shortcutMemoryKey(keyCode, trigger),
                    action = action,
                )
            },
        )
    }
    private var debugJob: Job? = null
    private var autoFailoverJob: Job? = null
    private var autoFailoverStablePlaybackJob: Job? = null
    private var playbackHealthJob: Job? = null
    private val bufferingTransferBytes = AtomicLong()
    private var playbackHealthGraceUntilMs: Long = 0L
    private var liveEnded: Boolean = false
    private var fatalPlaybackError: Boolean = false
    private var offlineReconnectChecks: Int = 0
    private var liveEntryReportedRoomId: Long = 0L
    private var finishOnBackKeyUp: Boolean = false
    private var controlsVisible: Boolean = false
    private var lastInteractionAtMs: Long = 0L
    private var autoFailoverSwitchCount: Int = 0
    private var autoFailoverInFlight: Boolean = false
    private var behindLiveWindowWindowStartAtMs: Long = 0L
    private var behindLiveWindowRecoverCount: Int = 0
    private var behindLiveWindowLastRecoverAtMs: Long = 0L
    private var exitRequested: Boolean = false
    private val bufferingOverlayController: PlayerBufferingOverlayController by lazy {
        PlayerBufferingOverlayController(
            context = this,
            bindingProvider = { if (::binding.isInitialized) binding else null },
            scope = lifecycleScope,
            playbackStateProvider = { player?.playbackState },
            suppressedProvider = { playbackRecovery?.suppressBufferingOverlay == true },
        )
    }

    private val doubleBackToExit by lazy {
        DoubleBackToExitHandler(context = this, windowMs = BACK_DOUBLE_PRESS_WINDOW_MS) {
            if (controlsVisible) setControlsVisible(false)
        }
    }

    private var roomId: Long = 0L
    private var realRoomId: Long = 0L
    private var roomUid: Long = 0L
    private var roomTitle: String = ""
    private var roomUname: String = ""
    private var roomFace: String? = null

    internal var session: LiveSession = LiveSession()
    private val debug = PlayerDebugMetrics()
    @Volatile private var liveHlsDebugInfo: LiveHlsDebugInfo? = null
    @Volatile private var liveHlsAwaitingPlaylistRef: Boolean = false
    @Volatile private var liveHlsPlaylistRefSeq: Long? = null
    @Volatile private var liveHlsLastEdgeSeq: Long? = null
    @Volatile private var liveHlsSeqAdvancedAtMs: Long = 0L
    @Volatile private var liveHlsStaleEdge: Boolean = false
    @Volatile private var liveLagMs: Long? = null
    /** Progressive live only: last time the backlog was trimmed, keeps catch-up from nagging. */
    private var lastProgressiveLagCatchUpAtMs: Long = 0L
    /** Set once playback really started for the current source; startup buffering is not a rebuffer. */
    private var livePlaybackStarted: Boolean = false
    private var rebufferWindowStartMs: Long = 0L
    private var rebufferWindowCount: Int = 0
    private var stormSwitchWindowStartMs: Long = 0L
    private var stormSwitchCount: Int = 0
    private var stormHintShown: Boolean = false
    /** Learned segment cadence (ms) for the current cdn, used to estimate the live edge. */
    @Volatile private var liveHlsSegmentMs: Long = 0L
    /** Newest segment sequence seen per cdn host, kept across reconnects to spot stale edges. */
    private val liveHlsEdgeSeqByHost = HashMap<String, Long>()
    private var lastLiveEdgeSeekAtMs: Long = 0L
    /** Transport of the url being played: hls / flv / fmp4 / stream. */
    @Volatile private var liveStreamFormat: String = "-"

    private var lastPlay: BiliApi.LivePlayUrl? = null
    private var lastLiveStatus: Int = 0
    private var transientPlaybackResumeRequested: Boolean? = null
    private var playbackRecovery: PlayerRecoveryController? = null
    private var recoveryResumePending = false
    private var streamLoadJob: Job? = null
    private var streamLoadGeneration = 0L

    private var messageClient: LiveMessageClient? = null
    private var liveDanmakuBaseUptimeMs: Long = 0L
    private var liveSettingsMenu = LiveSettingsMenu.ROOT
    private var sleepTimer: PlayerSleepTimer? = null
    private var liveKeywordBlockedPending = 0
    private var liveKeywordStatsLastToastMs = 0L
    private var liveDanmakuLastAppendMs: Int = Int.MIN_VALUE
    private var temporarySuperChatPreviewStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerOsdSizing.applyTheme(this)
        val prefs = BiliClient.prefs
        val playerInflater = PlayerOsdSizing.cloneInflater(this, layoutInflater)
        val root =
            playerInflater.inflate(
                if (prefs.playerRenderViewTypeLive == AppPrefs.PLAYER_RENDER_VIEW_TEXTURE_VIEW) blbl.cat3399.R.layout.activity_player_texture else blbl.cat3399.R.layout.activity_player,
                null,
            )
        binding = ActivityPlayerBinding.bind(root)
        upQuickCard =
            PlayerUpQuickCardController(
                activity = this,
                binding = binding,
                isCardVisible = { controlsVisible },
                keepControlsVisible = { setControlsVisible(true) },
                beforeOpenUpDetail = { prepareTransientPlaybackExit() },
            )
        setContentView(binding.root)
        Immersive.apply(this, prefs.fullscreenEnabled)
        PlayerUiMode.applyLive(this, binding)
        resetBufferingOverlayState()

        roomId = intent.getLongExtra(EXTRA_ROOM_ID, 0L)
        val savedRecord = PlaybackRecoveryRecord.fromJson(savedInstanceState?.getString(RECOVERY_SAVED_RECORD))
            ?.takeIf { it.live && it.roomId == roomId }
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val restored = savedRecord ?: if (fromHistory) PlaybackRecoveryStore(this).load("live:$roomId") else null
        val startReason = when {
            restored?.hasRenderedFrame == true -> PlaybackStartReason.ForegroundRestore
            savedRecord == null && intent.hasExtra(EXTRA_ENGINE_SWITCH_SESSION_JSON) -> PlaybackStartReason.EngineSwitch
            else -> PlaybackStartReason.Initial
        }
        roomTitle = restored?.title ?: intent.getStringExtra(EXTRA_TITLE).orEmpty()
        roomUname = intent.getStringExtra(EXTRA_UNAME).orEmpty()
        if (roomId <= 0L) {
            AppToast.show(this, "缺少 room_id")
            finish()
            return
        }
        binding.tvTitle.text = roomTitle.ifBlank { "直播间 $roomId" }

        val sessionOverrideJson =
            savedRecord?.settingsJson ?: intent.getStringExtra(EXTRA_ENGINE_SWITCH_SESSION_JSON)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: restored?.settingsJson
        session =
            LiveSession(
                videoFillMode = VideoFillMode.fromPrefValue(prefs.playerVideoFillMode),
                engineKind = PlayerEngineKind.fromPrefValue(prefs.playerEngineKind),
                streamMode =
                    BiliApi.LiveStreamMode.values().firstOrNull { it.name == prefs.liveStreamMode }
                        ?: BiliApi.LiveStreamMode.SIGNED_FLV_FIRST,
                danmaku = DanmakuSessionSettings(
                    enabled = prefs.danmakuEnabled,
                    opacity = prefs.danmakuOpacity,
                    textSizeSp = prefs.danmakuTextSizeSp,
                    fontWeight = DanmakuFontWeight.fromPrefValue(prefs.danmakuFontWeight),
                    strokeWidthPx = prefs.danmakuStrokeWidthPx,
                    speedLevel = prefs.danmakuSpeed,
                    area = prefs.danmakuArea,
                    laneDensity = DanmakuLaneDensity.fromPrefValue(prefs.danmakuLaneDensity),
                    allowScroll = prefs.danmakuAllowScroll,
                    allowTop = prefs.danmakuAllowTop,
                    allowBottom = prefs.danmakuAllowBottom,
                    allowColor = prefs.danmakuAllowColor,
                ),
                debugEnabled = prefs.playerDebugEnabled,
            )
        if (sessionOverrideJson != null) {
            session = session.restoreFromEngineSwitchJsonString(sessionOverrideJson)
        }
        superChatOverlay =
            LiveSuperChatOverlayController(
                binding = ViewLiveSuperChatOverlayBinding.bind(binding.liveSuperChatStub.inflate()),
                scope = lifecycleScope,
            ).also {
                it.setEnabled(session.danmaku.enabled)
            }

        // Live: no seek bar.
        binding.seekProgress.visibility = View.GONE
        binding.tvTime.visibility = View.GONE
        binding.btnSubtitle.visibility = View.GONE
        binding.tvSeekHint.visibility = View.GONE
        binding.btnPrev.visibility = View.GONE
        binding.btnNext.visibility = View.GONE
        binding.tvOnline.visibility = View.GONE
        binding.llTitleMeta.visibility = View.GONE
        binding.btnUp.visibility = View.GONE
        binding.btnLike.visibility = View.GONE
        binding.btnCoin.visibility = View.GONE
        binding.btnFav.visibility = View.GONE
        binding.btnListPanel.visibility = View.GONE
        binding.btnClosePlayer.visibility = View.GONE
        setupUpQuickCard()
        setupLiveDanmakuPanel()
        binding.btnBack.setOnClickListener { finish() }

        val desiredEngineKind = session.engineKind
        val engineKind =
            if (desiredEngineKind == PlayerEngineKind.IjkPlayer && !IjkPlayerPlugin.isInstalled(this)) {
                val status = IjkPlayerPlugin.status(this)
                val text =
                    if (status == IjkPlayerPlugin.InstallStatus.NeedsUpdate) {
                        "IjkPlayer 插件需要更新，已临时使用 ExoPlayer"
                    } else {
                        "IjkPlayer 插件未安装，已临时使用 ExoPlayer"
                    }
                AppToast.showLong(this, text)
                IjkPlayerPluginUi.ensureInstalled(this) {
                    if (!isFinishing && !isDestroyed) recreate()
                }
                PlayerEngineKind.ExoPlayer
            } else {
                desiredEngineKind
            }
        if (session.engineKind != engineKind) {
            session = session.copy(engineKind = engineKind)
        }
        val engine: BlblPlayerEngine =
            when (engineKind) {
                PlayerEngineKind.IjkPlayer -> {
                    IjkPlayerEngine(context = this)
                }
                PlayerEngineKind.ExoPlayer ->
                    ExoPlayerEngine(
                        context = this,
                        onTransferHost = { _, host ->
                            debug.videoTransferHost = host
                        },
                        onBytesTransferred = { _, bytes ->
                            recordBufferingTransferBytes(bytes)
                        },
                        onLiveHlsDebugInfo = { info ->
                            onLivePlaylistParsed(info)
                        },
                        audioBalanceLevel = AudioBalanceLevel.fromPrefValue(prefs.playerAudioBalanceLevel),
                    )
            }
        player = engine
        applyRenderForEngine(engine, prefs)
        startSleepTimerFromPrefs()
        (engine as? ExoPlayerEngine)?.exoPlayer?.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long,
                ) {
                    debug.videoDecoderName = decoderName
                }

                override fun onVideoInputFormatChanged(eventTime: EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
                    debug.videoInputWidth = format.width.takeIf { it > 0 }
                    debug.videoInputHeight = format.height.takeIf { it > 0 }
                    debug.videoInputFps = format.frameRate.takeIf { it > 0f }
                }

                override fun onDroppedVideoFrames(eventTime: EventTime, droppedFrames: Int, elapsedMs: Long) {
                    debug.droppedFramesTotal += droppedFrames.toLong().coerceAtLeast(0L)
                }

                override fun onVideoFrameProcessingOffset(eventTime: EventTime, totalProcessingOffsetUs: Long, frameCount: Int) {
                    val now = eventTime.realtimeMs
                    val last = debug.renderFpsLastAtMs
                    debug.renderFpsLastAtMs = now
                    if (last == null) return
                    val deltaMs = now - last
                    if (deltaMs <= 0L || deltaMs > 60_000L) return
                    val frames = frameCount.coerceAtLeast(0)
                    if (frames == 0) return
                    debug.renderFps = (frames * 1000f) / deltaMs.toFloat()
                }
            },
        )
        liveDanmakuBaseUptimeMs = SystemClock.elapsedRealtime()
        liveDanmakuLastAppendMs = Int.MIN_VALUE
        binding.danmakuView.setPositionProvider { liveDanmakuPositionMs() }
        // Live danmaku follows the wall clock, so it should freeze only for a user pause. Using
        // `isPlaying` would also freeze it on every seek/rebuffer and, worse, leave it frozen until
        // the next comment forces a redraw.
        binding.danmakuView.setIsPlayingProvider { player?.playWhenReady == true }
        binding.danmakuView.setPlaybackSpeedProvider { player?.playbackSpeed ?: 1.0f }
        binding.danmakuView.setConfigProvider { session.danmaku.toConfig() }

        engine.addListener(
            object : BlblPlayerEngine.Listener {
                override fun onPlayerError(error: Throwable) {
                    cancelAutoFailoverStablePlaybackReset()
                    if (recoveryResumePending || playbackRecovery?.foreground == false) return
                    if (shouldSuppressPlayerError(error)) {
                        resetBufferingOverlayState()
                        return
                    }
                    if (autoFailoverInFlight) {
                        // The old player is kept alive (so its last frame stays visible) until the
                        // reconnect job swaps the source; its late failures are not new problems.
                        AppLog.d("LivePlayer", "ignorePlayerError reconnectInFlight")
                        return
                    }
                    AppLog.e("LivePlayer", "onPlayerError", error)
                    val playbackException = error as? PlaybackException
                    if (playbackException != null && tryRecoverBehindLiveWindow(playbackException)) {
                        return
                    }
                    if (tryAutoFailoverOnError(error)) {
                        return
                    }
                    resetBufferingOverlayState()
                    if (playbackRecovery?.waiting == true) {
                        playbackRecovery?.fail()
                        return
                    }
                    if (playbackException != null) {
                        // Not retryable (decoder / DRM / ...): park the stall monitor until the
                        // user asks for a reload instead of hammering the same failing stream.
                        fatalPlaybackError = true
                        AppToast.show(this@LivePlayerActivity, "播放失败：${playbackException.errorCodeName}")
                        return
                    }
                    AppToast.showLong(this@LivePlayerActivity, "播放失败：${error.message ?: "未知错误"}")
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    AppLog.d(
                        "LivePlayer",
                        "isPlaying=$isPlaying pwr=${engine.playWhenReady} state=${playbackStateName(engine.playbackState)}",
                    )
                    updatePlayPauseIcon(playbackRecovery?.desiredPlaying ?: isPlaying)
                    if (isPlaying) {
                        livePlaybackStarted = true
                        binding.danmakuView.startIfNeeded()
                        scheduleAutoFailoverStablePlaybackReset()
                    } else {
                        cancelAutoFailoverStablePlaybackReset()
                    }
                    noteUserInteraction()
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean) {
                    playbackRecovery?.onPlayIntentChanged(playWhenReady, fromPlayer = true)
                    updatePlayPauseIcon(playbackRecovery?.desiredPlaying ?: playWhenReady)
                }

                override fun onRenderedFirstFrame() {
                    playbackRecovery?.onFirstFrame()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    AppLog.d(
                        "LivePlayer",
                        "state=${playbackStateName(playbackState)} playing=${engine.isPlaying} pwr=${engine.playWhenReady}",
                    )
                    if (playbackState == Player.STATE_BUFFERING && debug.lastPlaybackState != Player.STATE_BUFFERING && engine.playWhenReady) {
                        debug.rebufferCount++
                        noteRebufferForStorm()
                    }
                    when (playbackState) {
                        Player.STATE_BUFFERING -> {
                            showBufferingOverlay(
                                resetSpeedSample = debug.lastPlaybackState != Player.STATE_BUFFERING,
                            )
                        }
                        Player.STATE_READY,
                        Player.STATE_IDLE,
                        Player.STATE_ENDED -> resetBufferingOverlayState()
                    }
                    // A live HLS stream that stops publishing ends up here (ENDED) instead of
                    // reporting an error, so the stall monitor alone cannot cover it.
                    if (playbackState == Player.STATE_ENDED) {
                        AppLog.w("LivePlayer", "playbackEnded liveStatus=$lastLiveStatus")
                        tryAutoFailoverOnError(LiveStreamEndedException)
                    }
                    debug.lastPlaybackState = playbackState
                }

                override fun onVideoSizeChanged(width: Int, height: Int) {
                    if (engine.kind != PlayerEngineKind.IjkPlayer) return
                    if (width <= 0 || height <= 0) return
                    debug.videoInputWidth = width
                    debug.videoInputHeight = height
                    binding.ijkAspect.setAspectRatio(width.toFloat() / height.toFloat())
                }
            },
        )
        startPlaybackHealthMonitor()

        binding.btnPlayPause.setOnClickListener {
            togglePlaybackIntent()
            setControlsVisible(true)
        }
        binding.btnAdvanced.setOnClickListener {
            val willShow = binding.settingsPanel.visibility != View.VISIBLE
            setControlsVisible(true)
            if (willShow) {
                if (isLiveDanmakuPanelVisible()) {
                    liveDanmakuPanelReturnFocus.clear()
                    binding.liveDanmakuPanel.visibility = View.GONE
                }
                settingsPanelReturnFocus.capture(currentFocus)
                binding.settingsPanel.visibility = View.VISIBLE
                onTouchOverlayStateChanged()
                focusSettingsPanel()
            } else {
                // Restore focus before hiding the panel to avoid a visible focus "double jump".
                settingsPanelReturnFocus.restoreAndClear(fallback = binding.btnAdvanced, postOnFail = false)
                binding.settingsPanel.visibility = View.GONE
                onTouchOverlayStateChanged()
            }
        }
        binding.btnDanmaku.setOnClickListener {
            session = session.copy(danmaku = session.danmaku.copy(enabled = !session.danmaku.enabled))
            binding.danmakuView.invalidate()
            superChatOverlay.setEnabled(session.danmaku.enabled)
            updateDanmakuButton()
            setControlsVisible(true)
        }

        binding.playerView.setOnClickListener {
            if (closeSidePanels()) return@setOnClickListener
            toggleControls()
        }
        initTouchGestures()

        binding.root.isFocusableInTouchMode = true
        binding.root.requestFocus()

        setupSettingsPanel()
        // Live default: keep OSD hidden. User brings it up via D-pad / OK / Menu keys.
        binding.settingsPanel.visibility = View.GONE
        setControlsVisible(false)
        updateDanmakuButton()

        playbackRecovery = PlayerRecoveryController(
            context = this,
            binding = binding,
            scope = lifecycleScope,
            surfaceView = { if (player?.kind == PlayerEngineKind.IjkPlayer) ijkRenderView else binding.playerView.videoSurfaceView },
            showControls = { setControlsVisible(true) },
            onRecovered = { restartAutoHideTimer() },
            onRetry = { requestStreamReload(initial = true, recovering = true) },
            onExit = { finish() },
        )
        playbackRecovery?.begin((restored ?: PlaybackRecoveryRecord(
            entryKey = "live:$roomId",
            live = true,
            roomId = roomId,
            title = roomTitle,
            coverUrl = intent.getStringExtra(EXTRA_COVER).orEmpty(),
        )).copy(
            playWhenReady = savedRecord?.playWhenReady ?: intent.getBooleanExtra(EXTRA_RESUME_PLAY_WHEN_READY, restored?.playWhenReady ?: true),
            settingsJson = session.toEngineSwitchJsonString(),
        ), startReason)
        updatePlayPauseIcon(playbackRecovery!!.desiredPlaying)
        requestStreamReload(initial = true)
    }

    private fun prepareTransientPlaybackExit() {
        val engine = player ?: return
        val shouldResume = engine.isPlaying || engine.playWhenReady
        transientPlaybackResumeRequested = shouldResume
        engine.pause()
    }

    private fun consumeTransientPlaybackResumeIfNeeded() {
        val shouldResume = transientPlaybackResumeRequested ?: return
        transientPlaybackResumeRequested = null
        if (exitRequested || isFinishing || isDestroyed || isChangingConfigurations) return
        val engine = player ?: return
        if (shouldResume) {
            engine.playWhenReady = true
            binding.danmakuView.startIfNeeded()
        }
    }

    override fun onResume() {
        super.onResume()
        PlayerOsdSizing.applyTheme(this)
        PlayerUiMode.applyLive(this, binding)
        initTouchGestures()
        val needsReload = playbackRecovery?.resume() == true
        if (recoveryResumePending) {
            recoveryResumePending = false
            transientPlaybackResumeRequested = null
            if (needsReload) requestStreamReload(initial = true, recovering = true)
        } else {
            consumeTransientPlaybackResumeIfNeeded()
        }
        // Returning to the foreground is a fresh start for the retry budget.
        if (!autoFailoverInFlight && autoFailoverSwitchCount > 0) {
            autoFailoverSwitchCount = 0
            AppLog.i("LivePlayer", "autoReconnect counter reset onResume")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        playbackRecovery?.checkpoint(0, session.toEngineSwitchJsonString())
            ?.let { outState.putString(RECOVERY_SAVED_RECORD, it.toJson()) }
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        if (!isFinishing && !exitRequested) {
            playbackRecovery?.let { recovery ->
                recovery.pause(0, transientPlaybackResumeRequested ?: recovery.desiredPlaying, session.toEngineSwitchJsonString())
            }
            recoveryResumePending = true
            streamLoadGeneration++
            streamLoadJob?.cancel()
            autoFailoverJob?.cancel()
            autoFailoverInFlight = false
        }
        player?.pause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Immersive.apply(this, BiliClient.prefs.fullscreenEnabled)
    }

    private fun setupUpQuickCard() {
        binding.btnUpQuickProfile.nextFocusDownId = R.id.btn_play_pause
        binding.btnUpQuickFollow.nextFocusDownId = R.id.btn_play_pause
        listOf(
            binding.btnPlayPause,
            binding.btnDanmaku,
            binding.btnAdvanced,
        ).forEach { it.nextFocusUpId = R.id.btn_up_quick_profile }
        upQuickCard.setupActions()
        upQuickCard.setOwner(mid = roomUid, name = roomUname, avatar = roomFace)
        upQuickCard.refreshFollowStateIfNeeded(force = false)
    }

    private fun updateLiveUpQuickCardOwner(info: BiliApi.LiveRoomInfo) {
        roomUid = info.uid.takeIf { it > 0L } ?: roomUid
        roomUname =
            info.uname
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: roomUname
        roomFace =
            info.faceUrl
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: roomFace
        upQuickCard.setOwner(mid = roomUid, name = roomUname, avatar = roomFace)
        upQuickCard.refreshFollowStateIfNeeded(force = false)
    }

    override fun onStop() {
        touchController?.onStop()
        clearLiveCustomShortcutPending()
        super.onStop()
    }

    override fun onDestroy() {
        sleepTimer?.cancel()
        sleepTimer = null
        playbackRecovery?.release(exit = isFinishing)
        streamLoadJob?.cancel()
        val t0 = SystemClock.elapsedRealtime()
        AppLog.i("LivePlayer", "activity:onDestroy:start")
        transientPlaybackResumeRequested = null
        messageClient?.close()
        messageClient = null
        superChatLoadJob?.cancel()
        if (::superChatOverlay.isInitialized) superChatOverlay.release()
        releaseTouchGestures()
        seekHintJob?.cancel()
        debugJob?.cancel()
        autoFailoverJob?.cancel()
        autoFailoverStablePlaybackJob?.cancel()
        stopPlaybackHealthMonitor()
        autoFailoverInFlight = false
        autoHideJob?.cancel()
        upQuickCard.release()
        resetBufferingOverlayState()
        binding.playerView.player = null
        player?.setVideoSurface(null)
        ijkTextureSurface?.release()
        ijkTextureSurface = null
        val releaseStart = SystemClock.elapsedRealtime()
        player?.release()
        val releaseCostMs = SystemClock.elapsedRealtime() - releaseStart
        AppLog.i("LivePlayer", "player:release:done cost=${releaseCostMs}ms")
        player = null
        val totalCostMs = SystemClock.elapsedRealtime() - t0
        AppLog.i("LivePlayer", "activity:onDestroy:beforeSuper cost=${totalCostMs}ms")
        super.onDestroy()
    }

    override fun finish() {
        playbackRecovery?.release(exit = true)
        streamLoadGeneration++
        streamLoadJob?.cancel()
        exitRequested = true
        transientPlaybackResumeRequested = null
        autoFailoverJob?.cancel()
        autoFailoverStablePlaybackJob?.cancel()
        autoFailoverInFlight = false
        runCatching { player?.pause() }
        if (::binding.isInitialized) {
            binding.playerView.player = null
        }
        super.finish()
        applyCloseTransitionNoAnim()
    }

    private fun applyRenderForEngine(engine: BlblPlayerEngine, prefs: AppPrefs) {
        applyVideoFillMode(binding.playerView, binding.ijkAspect, session.videoFillMode)
        // Reset any previous IJK render state.
        binding.ijkAspect.visibility = View.GONE
        binding.ijkContainer.removeAllViews()
        ijkRenderView = null
        ijkTextureSurface?.release()
        ijkTextureSurface = null
        engine.setVideoSurface(null)

        val exo = (engine as? ExoPlayerEngine)?.exoPlayer
        if (engine.kind == PlayerEngineKind.ExoPlayer) {
            // Keep the last decoded frame on screen while a reconnect swaps the live source,
            // otherwise the surface is cleared and the user sees black until the new stream starts.
            runCatching { binding.playerView.setKeepContentOnPlayerReset(true) }
            binding.playerView.player = exo
            return
        }

        // IJK mode: render via our own Surface/Texture.
        binding.playerView.player = null
        binding.ijkAspect.visibility = View.VISIBLE
        binding.ijkAspect.setAspectRatio(0f)

        val renderView: View =
            if (prefs.playerRenderViewTypeLive == AppPrefs.PLAYER_RENDER_VIEW_TEXTURE_VIEW) {
                TextureView(this).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    isClickable = false
                    isLongClickable = false
                }
            } else {
                SurfaceView(this).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    isClickable = false
                    isLongClickable = false
                }
            }

        binding.ijkContainer.addView(
            renderView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        ijkRenderView = renderView

        when (renderView) {
            is SurfaceView -> {
                val callback =
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            engine.setVideoSurface(holder.surface)
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            engine.setVideoSurface(holder.surface)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            engine.setVideoSurface(null)
                        }
                    }
                renderView.holder.addCallback(callback)
            }

            is TextureView -> {
                fun setSurface(surfaceTexture: SurfaceTexture?) {
                    ijkTextureSurface?.release()
                    ijkTextureSurface = null
                    if (surfaceTexture == null) {
                        engine.setVideoSurface(null)
                        return
                    }
                    val surface = Surface(surfaceTexture)
                    ijkTextureSurface = surface
                    engine.setVideoSurface(surface)
                }

                renderView.surfaceTextureListener =
                    object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                            setSurface(surface)
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            setSurface(null)
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                    }
                if (renderView.isAvailable) {
                    setSurface(renderView.surfaceTexture)
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (::binding.isInitialized && binding.playbackRecovery.root.hasFocus() &&
            keyCode in setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) return super.dispatchKeyEvent(event)

        // LivePlayerActivity uses global exit shortcuts (BACK/ESC/B).
        // When a modal popup is showing, bypass these shortcuts and let the popup consume keys first.
        val popupHost = PopupHost.peek(this)
        if (popupHost != null) {
            if (popupHost.consumeBackLikeKeyEventIfNeeded(event)) {
                finishOnBackKeyUp = false
                return true
            }
            if (popupHost.hasModalView()) {
                return super.dispatchKeyEvent(event)
            }
        }

        if (event.action == KeyEvent.ACTION_DOWN && isInteractionKey(keyCode)) noteUserInteraction()

        when (val shortcutResult = dispatchLiveCustomShortcutIfNeeded(event)) {
            PlayerCustomShortcutDispatchResult.NotHandled -> Unit
            PlayerCustomShortcutDispatchResult.Consumed -> return true
            is PlayerCustomShortcutDispatchResult.RunDefaultShortPress -> {
                return dispatchDefaultLiveShortPress(
                    downEvent = shortcutResult.downEvent,
                    upEvent = shortcutResult.upEvent,
                )
            }
        }

        return dispatchLiveKeyEventWithoutCustomShortcut(event)
    }

    private fun dispatchDefaultLiveShortPress(downEvent: KeyEvent, upEvent: KeyEvent): Boolean {
        return PlayerDefaultShortPressDispatcher.dispatchAndConsume(
            context = this,
            downEvent = downEvent,
            upEvent = upEvent,
            dispatchDefaultEvent = ::dispatchLiveKeyEventWithoutCustomShortcut,
        )
    }

    private fun dispatchLiveKeyEventWithoutCustomShortcut(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) {
            if (isExitKey(keyCode)) {
                if (finishOnBackKeyUp) {
                    finishOnBackKeyUp = false
                    finish()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)

        when (keyCode) {
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_SETTINGS,
            KeyEvent.KEYCODE_INFO,
            KeyEvent.KEYCODE_GUIDE,
            -> {
                if (isSidePanelVisible()) return true
                setControlsVisible(true)
                focusLastOsdControlOrFirst()
                return true
            }

            KeyEvent.KEYCODE_BACK -> {
                // handled below (shared exit logic)
            }
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BUTTON_B,
            -> {
                // handled below (shared exit logic)
            }

            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            -> {
                if (isSidePanelVisible()) return super.dispatchKeyEvent(event)
                setControlsVisible(true)
                if (!hasControlsFocus()) {
                    focusLastOsdControlOrFirst()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            -> {
                if (!isSidePanelVisible() && !hasControlsFocus()) {
                    setControlsVisible(true)
                    focusLastOsdControlOrFirst()
                    return true
                }
                if (!controlsVisible && !isSidePanelVisible()) {
                    setControlsVisible(true)
                    focusLastOsdControlOrFirst()
                    return true
                }
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {                binding.btnPlayPause.performClick()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            -> {
                setPlaybackIntent(keyCode == KeyEvent.KEYCODE_MEDIA_PLAY)
                setControlsVisible(true)
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            -> {
                if (isSidePanelVisible()) return super.dispatchKeyEvent(event)
                if (!controlsVisible) {
                    setControlsVisible(true)
                    // Align with UP/DOWN/CENTER behavior: show OSD and move focus to controls in one press.
                    focusLastOsdControlOrFirst()
                    return true
                }
                if (!hasControlsFocus()) {
                    focusLastOsdControlOrFirst()
                    return true
                }
            }

            KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_CHANNEL_DOWN,
            -> {
                // 频道键循环切换直播线路：上=上一条、下=下一条，到头绕回
                if (isSidePanelVisible()) return super.dispatchKeyEvent(event)
                if (event.repeatCount > 0) return true
                switchLineByChannel(delta = if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP) -1 else 1)
                return true
            }
        }
        if (isExitKey(keyCode)) {
            finishOnBackKeyUp = false
            if (closeSidePanels()) return true
            if (controlsVisible && playbackRecovery?.keepControlsVisible != true) {
                setControlsVisible(false)
                return true
            }
            finishOnBackKeyUp = doubleBackToExit.shouldExit(enabled = BiliClient.prefs.playerDoubleBackToExit)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun dispatchLiveCustomShortcutIfNeeded(
        event: KeyEvent,
    ): PlayerCustomShortcutDispatchResult<KeyEvent> {
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> shortcutPressController.onKeyDown(event.keyCode, event.repeatCount, event)
            KeyEvent.ACTION_UP -> shortcutPressController.onKeyUp(event.keyCode, event)
            else -> PlayerCustomShortcutDispatchResult.NotHandled
        }
    }

    private fun canDispatchLiveCustomShortcut(): Boolean =
        PlayerCustomShortcutInputPolicy.canDispatchInLive(
            hasInteractiveOsd = controlsVisible,
            hasSettingsPanel = isSidePanelVisible(),
        )

    private fun clearLiveCustomShortcutPending() {
        shortcutPressController.clear()
    }

    private fun shortcutMemoryKey(keyCode: Int, trigger: PlayerCustomShortcutTrigger): Int =
        if (trigger == PlayerCustomShortcutTrigger.SHORT_PRESS) keyCode else keyCode xor Int.MIN_VALUE

    private fun isLiveCustomShortcutActionSupported(action: PlayerCustomShortcutAction): Boolean =
        when (action) {
            PlayerCustomShortcutAction.ShowOsd,
            PlayerCustomShortcutAction.OpenSettings,
            PlayerCustomShortcutAction.TogglePlayPause,
            PlayerCustomShortcutAction.ToggleDanmaku,
            is PlayerCustomShortcutAction.SetDanmakuOpacity,
            is PlayerCustomShortcutAction.SetDanmakuTextSize,
            is PlayerCustomShortcutAction.SetDanmakuSpeed,
            is PlayerCustomShortcutAction.SetDanmakuArea,
            PlayerCustomShortcutAction.ToggleDebugOverlay,
            -> true

            else -> false
        }

    private fun applyLiveCustomShortcut(keyCode: Int, action: PlayerCustomShortcutAction): Boolean {
        when (action) {
            PlayerCustomShortcutAction.ShowOsd -> {
                noteUserInteraction()
                setControlsVisible(true)
                focusLastOsdControlOrFirst()
                return true
            }

            PlayerCustomShortcutAction.OpenSettings -> {
                noteUserInteraction()
                setControlsVisible(true)
                if (!isSettingsPanelVisible()) {
                    if (isLiveDanmakuPanelVisible()) {
                        liveDanmakuPanelReturnFocus.clear()
                        this.binding.liveDanmakuPanel.visibility = View.GONE
                    }
                    settingsPanelReturnFocus.capture(currentFocus)
                    this.binding.settingsPanel.visibility = View.VISIBLE
                    onTouchOverlayStateChanged()
                }
                focusSettingsPanel()
                return true
            }

            PlayerCustomShortcutAction.TogglePlayPause -> {
                noteUserInteraction()
                val willPlay = togglePlaybackIntent()
                showSeekHint(if (willPlay) "播放" else "暂停")
                return true
            }

            PlayerCustomShortcutAction.ToggleDanmaku -> {
                noteUserInteraction()
                session = session.copy(danmaku = session.danmaku.copy(enabled = !session.danmaku.enabled))
                this.binding.danmakuView.invalidate()
                superChatOverlay.setEnabled(session.danmaku.enabled)
                updateDanmakuButton()
                val state = if (session.danmaku.enabled) "开" else "关"
                showShortcutHint("弹幕：$state")
                return true
            }

            is PlayerCustomShortcutAction.SetDanmakuOpacity -> {
                noteUserInteraction()
                val target = action.opacity.takeIf { it.isFinite() }?.coerceIn(0.05f, 1.0f) ?: session.danmaku.opacity
                val current = session.danmaku.opacity
                val next =
                    if (sameFloat(current, target)) {
                        shortcutPrevDanmakuOpacityByKey[keyCode] ?: target
                    } else {
                        shortcutPrevDanmakuOpacityByKey[keyCode] = current
                        target
                    }
                session = session.copy(danmaku = session.danmaku.copy(opacity = next))
                this.binding.danmakuView.invalidate()
                showShortcutHint("弹幕不透明度：${opacityText(next)}")
                return true
            }

            is PlayerCustomShortcutAction.SetDanmakuTextSize -> {
                noteUserInteraction()
                val target = action.textSizeSp.takeIf { it.isFinite() }?.coerceIn(10f, 60f) ?: session.danmaku.textSizeSp
                val current = session.danmaku.textSizeSp
                val next =
                    if (sameFloat(current, target)) {
                        shortcutPrevDanmakuTextSizeByKey[keyCode] ?: target
                    } else {
                        shortcutPrevDanmakuTextSizeByKey[keyCode] = current
                        target
                    }
                session = session.copy(danmaku = session.danmaku.copy(textSizeSp = next))
                this.binding.danmakuView.invalidate()
                showShortcutHint("弹幕大小：${next.toInt()}")
                return true
            }

            is PlayerCustomShortcutAction.SetDanmakuSpeed -> {
                noteUserInteraction()
                val target = action.speedLevel.coerceIn(1, 10)
                val current = session.danmaku.speedLevel
                val next =
                    if (current == target) {
                        shortcutPrevDanmakuSpeedLevelByKey[keyCode] ?: target
                    } else {
                        shortcutPrevDanmakuSpeedLevelByKey[keyCode] = current
                        target
                    }
                session = session.copy(danmaku = session.danmaku.copy(speedLevel = next))
                this.binding.danmakuView.invalidate()
                showShortcutHint("弹幕速度：$next")
                return true
            }

            is PlayerCustomShortcutAction.SetDanmakuArea -> {
                noteUserInteraction()
                val target = action.area.takeIf { it.isFinite() }?.let(AppPrefs::normalizeLegacyDanmakuAreaCompat) ?: session.danmaku.area
                val current = session.danmaku.area
                val next =
                    if (sameFloat(current, target)) {
                        shortcutPrevDanmakuAreaByKey[keyCode] ?: target
                    } else {
                        shortcutPrevDanmakuAreaByKey[keyCode] = current
                        target
                    }
                session = session.copy(danmaku = session.danmaku.copy(area = next))
                this.binding.danmakuView.invalidate()
                showShortcutHint("弹幕区域：${areaText(next)}")
                return true
            }

            PlayerCustomShortcutAction.ToggleDebugOverlay -> {
                noteUserInteraction()
                session = session.copy(debugEnabled = !session.debugEnabled)
                updateDebugOverlay()
                refreshSettings()
                val state = if (session.debugEnabled) "开" else "关"
                showShortcutHint("调试信息：$state")
                return true
            }

            else -> return false
        }
    }

    private fun showShortcutHint(text: String) {
        if (!controlsVisible) setControlsVisible(true)
        showSeekHint(text, hold = false)
    }

    private fun showSeekHint(text: String, hold: Boolean = false) {
        binding.tvSeekHint.text = text
        binding.tvSeekHint.visibility = View.VISIBLE
        seekHintJob?.cancel()
        if (!hold) scheduleHideSeekHint()
    }

    private fun scheduleHideSeekHint() {
        seekHintJob?.cancel()
        seekHintJob =
            lifecycleScope.launch {
                delay(SEEK_HINT_HIDE_DELAY_MS)
                binding.tvSeekHint.visibility = View.GONE
            }
    }

    private fun sameFloat(a: Float, b: Float): Boolean {
        if (!a.isFinite() || !b.isFinite()) return false
        return kotlin.math.abs(a - b) < 0.0001f
    }

    private fun setupSettingsPanel() {
        val settingsAdapter =
            PlayerSettingsAdapter { item ->
                when (item.key) {
                    LivePlayerSettingKeys.QUALITY -> showQualityDialog()
                    LivePlayerSettingKeys.LINE -> showLineDialog()
                    LivePlayerSettingKeys.HIGH_BITRATE -> showLiveStreamModeDialog()
                    LivePlayerSettingKeys.AUDIO_BALANCE -> showAudioBalanceDialog()
                    LivePlayerSettingKeys.PLAYER_ENGINE -> showPlayerEngineDialog()
                    LivePlayerSettingKeys.VIDEO_FILL_MODE -> showVideoFillModeDialog()
                    LivePlayerSettingKeys.DANMAKU_MENU -> {
                        liveSettingsMenu = LiveSettingsMenu.DANMAKU
                        refreshSettings(LivePlayerSettingKeys.DANMAKU_ENABLED)
                    }
                    LivePlayerSettingKeys.SLEEP_TIMER -> showLiveSleepTimerDialog()
                    LivePlayerSettingKeys.DANMAKU_ENABLED -> {
                        session = session.copy(danmaku = session.danmaku.copy(enabled = !session.danmaku.enabled))
                        BiliClient.prefs.danmakuEnabled = session.danmaku.enabled
                        refreshSettings()
                        binding.danmakuView.invalidate()
                    }
                    LivePlayerSettingKeys.DANMAKU_SPEED -> showLiveDanmakuSpeedDialog()
                    LivePlayerSettingKeys.DANMAKU_OPACITY -> showLiveDanmakuOpacityDialog()
                    LivePlayerSettingKeys.DANMAKU_TEXT_SIZE -> showLiveDanmakuTextSizeDialog()
                    LivePlayerSettingKeys.DANMAKU_AREA -> showLiveDanmakuAreaDialog()
                    LivePlayerSettingKeys.DANMAKU_STROKE_WIDTH -> showLiveDanmakuStrokeWidthDialog()
                    LivePlayerSettingKeys.DANMAKU_FONT_WEIGHT -> showLiveDanmakuFontWeightDialog()
                    LivePlayerSettingKeys.DANMAKU_LANE_DENSITY -> showLiveDanmakuLaneDensityDialog()
                    LivePlayerSettingKeys.DANMAKU_ALLOW_SCROLL -> toggleLiveDanmakuAllow { copy(allowScroll = !allowScroll) }
                    LivePlayerSettingKeys.DANMAKU_ALLOW_TOP -> toggleLiveDanmakuAllow { copy(allowTop = !allowTop) }
                    LivePlayerSettingKeys.DANMAKU_ALLOW_BOTTOM -> toggleLiveDanmakuAllow { copy(allowBottom = !allowBottom) }
                    LivePlayerSettingKeys.DANMAKU_ALLOW_COLOR -> toggleLiveDanmakuAllow { copy(allowColor = !allowColor) }
                    LivePlayerSettingKeys.DANMAKU_KEYWORD_SHIELD -> {
                        BiliClient.prefs.danmakuKeywordShieldEnabled = !BiliClient.prefs.danmakuKeywordShieldEnabled
                        refreshSettings()
                    }
                    LivePlayerSettingKeys.DANMAKU_EMOJI -> {
                        BiliClient.prefs.danmakuLiveRoomEmotes = !BiliClient.prefs.danmakuLiveRoomEmotes
                        refreshSettings()
                    }
                    LivePlayerSettingKeys.DEBUG_INFO -> {
                        session = session.copy(debugEnabled = !session.debugEnabled)
                        updateDebugOverlay()
                        refreshSettings()
                    }

                    LivePlayerSettingKeys.COMMENT_AS_DANMAKU -> {
                        val prefs = BiliClient.prefs
                        prefs.liveCommentAsDanmaku = !prefs.liveCommentAsDanmaku
                        AppToast.show(this, "直播间评论飘屏：${if (prefs.liveCommentAsDanmaku) "开" else "关"}")
                        refreshSettings()
                    }

                    else -> AppToast.show(this, "暂未实现：${item.title}")
                }
            }
        binding.recyclerSettings.adapter = settingsAdapter
        binding.recyclerSettings.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        binding.recyclerSettings.itemAnimator = null
        binding.recyclerSettings.addOnChildAttachStateChangeListener(
            object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    view.setOnKeyListener { v, keyCode, event ->
                        if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                        val holder = binding.recyclerSettings.findContainingViewHolder(v) ?: return@setOnKeyListener false
                        val pos =
                            holder.bindingAdapterPosition.takeIf { it != androidx.recyclerview.widget.RecyclerView.NO_POSITION }
                                ?: return@setOnKeyListener false

                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                if (pos == 0 && !binding.recyclerSettings.canScrollVertically(-1)) return@setOnKeyListener true
                                false
                            }

                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                val last = (binding.recyclerSettings.adapter?.itemCount ?: 0) - 1
                                if (pos == last && !binding.recyclerSettings.canScrollVertically(1)) return@setOnKeyListener true
                                false
                            }

                            else -> false
                        }
                    }
                }

                override fun onChildViewDetachedFromWindow(view: View) {
                    view.setOnKeyListener(null)
                }
            },
        )
        refreshSettings()
        updateDebugOverlay()
    }

    private fun showVideoFillModeDialog() {
        val options = VideoFillMode.ordered
        AppPopup.singleChoice(
            context = this,
            title = "画面填充",
            items = options.map { it.label },
            checkedIndex = options.indexOf(session.videoFillMode),
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            applyVideoFillModeSetting(picked)
        }
    }

    internal fun applyVideoFillModeSetting(mode: VideoFillMode) {
        session = session.copy(videoFillMode = mode)
        val prefs = BiliClient.prefs
        if (prefs.playerSettingsApplyToGlobal) {
            prefs.playerVideoFillMode = mode.prefValue
        }
        applyVideoFillMode(binding.playerView, binding.ijkAspect, mode)
        refreshSettings()
    }

    private fun sleepTimerSubtitleText(): String {
        val minutes = BiliClient.prefs.sleepTimerMinutes
        if (minutes <= 0) return "关"
        return if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分".replace(" 0 分", "") else "$minutes 分钟"
    }

    /** 进直播页按设置自动启动定时关闭（与点播一致：到点停止播放并退出播放器，仅生效一次，最后 10 秒逐秒提示）。 */
    private fun startSleepTimerFromPrefs() {
        val minutes = BiliClient.prefs.sleepTimerMinutes
        if (minutes > 0) applyLiveSleepTimer(minutes)
    }

    private fun showLiveSleepTimerDialog() {
        val choices = listOf(0, 15, 30, 45, 60, 90, 120)
        val labels = choices.map { if (it == 0) "关" else if (it >= 60 && it % 60 == 0) "${it / 60} 小时" else "$it 分钟" }
        val currentIndex = choices.indexOf(BiliClient.prefs.sleepTimerMinutes).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "定时关闭",
            items = labels,
            checkedIndex = currentIndex,
            onRestoreFocus = {
                restoreLiveSettingsFocus(LivePlayerSettingKeys.SLEEP_TIMER)
                true
            },
        ) { which, _ ->
            val minutes = choices.getOrNull(which) ?: 0
            BiliClient.prefs.sleepTimerMinutes = minutes
            applyLiveSleepTimer(minutes)
            refreshSettings()
        }
    }

    /** 播放器内改动定时关闭：按新值重启（或取消）本播放器的计时。 */
    private fun applyLiveSleepTimer(minutes: Int) {
        sleepTimer?.cancel()
        sleepTimer = null
        if (minutes <= 0) return
        sleepTimer =
            PlayerSleepTimer(
                onTimeout = {
                    runOnUiThread {
                        AppToast.show(this, "定时关闭已到，停止播放")
                        finish()
                    }
                },
                onTick = { remaining ->
                    if (remaining <= 10L) {
                        runOnUiThread { AppToast.show(this, "还剩 ${remaining} 秒停止播放") }
                    }
                },
            ).also { it.start(minutes) }
    }

    private fun showAudioBalanceDialog() {
        if (player !is ExoPlayerEngine) {
            AppToast.show(this, if (player == null) "播放器尚未就绪" else "当前播放器内核不支持音量均衡")
            return
        }
        val prefs = BiliClient.prefs
        val options = AudioBalanceLevel.ordered
        val labels = options.map { it.label }
        val current = AudioBalanceLevel.fromPrefValue(prefs.playerAudioBalanceLevel)
        val checked = options.indexOf(current).takeIf { it >= 0 } ?: 0

        AppPopup.singleChoice(
            context = this,
            title = "音量均衡",
            items = labels,
            checkedIndex = checked,
        ) { which, _ ->
            val engine = player as? ExoPlayerEngine
            if (engine == null) {
                AppToast.show(this, "当前播放器内核不支持音量均衡")
                return@singleChoice
            }
            val picked = options.getOrNull(which) ?: AudioBalanceLevel.Off
            prefs.playerAudioBalanceLevel = picked.prefValue
            engine.setAudioBalanceLevel(picked)
            refreshSettings()
        }
    }

    /**
     * 重建设置面板列表。换菜单（弹幕设置 ↔ 主菜单）时整份列表的 key 都变了，原聚焦行会被回收、
     * 焦点落空，遥控器从此操作不了面板——所以换菜单必须传 [preferredFocusKey]，
     * 列表提交后按 key 把焦点抓回来（与点播播放器设置面板同一套机制）。
     */
    private fun refreshSettings(preferredFocusKey: String? = null) {
        val prefs = BiliClient.prefs
        val p = lastPlay
        val qn = session.targetQn.takeIf { it > 0 } ?: p?.currentQn ?: LIVE_QN_ORIGINAL
        val qLabel = liveQnLabel(qn, p)
        val lineLabel =
            p?.lines
                ?.getOrNull((session.lineOrder - 1).coerceAtLeast(0))
                ?.let { "线路 ${it.order}" }
                ?: "自动"
        val engineLabel =
            when (player?.kind ?: session.engineKind) {
                PlayerEngineKind.IjkPlayer -> "IjkPlayer"
                PlayerEngineKind.ExoPlayer -> "ExoPlayer"
            }
        val balanceLabel = AudioBalanceLevel.fromPrefValue(prefs.playerAudioBalanceLevel).label
        val list =
            when (liveSettingsMenu) {
                LiveSettingsMenu.ROOT ->
                    listOf(
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.QUALITY, title = "画质", subtitle = qLabel),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.VIDEO_FILL_MODE, title = "画面填充", subtitle = session.videoFillMode.label),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.LINE, title = "线路选择", subtitle = lineLabel),
                        PlayerSettingsAdapter.SettingItem(
                            key = LivePlayerSettingKeys.HIGH_BITRATE,
                            title = "直播流获取方式",
                            subtitle = liveStreamModeLabel(session.streamMode),
                        ),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_MENU, title = "弹幕设置", subtitle = ">"),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.SLEEP_TIMER, title = "定时关闭", subtitle = sleepTimerSubtitleText()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.AUDIO_BALANCE, title = "音量均衡", subtitle = balanceLabel, available = player is ExoPlayerEngine),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.PLAYER_ENGINE, title = "播放器内核", subtitle = engineLabel),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DEBUG_INFO, title = "调试信息", subtitle = if (session.debugEnabled) "开" else "关"),
                        PlayerSettingsAdapter.SettingItem(
                            key = LivePlayerSettingKeys.COMMENT_AS_DANMAKU,
                            title = "直播间评论飘屏",
                            subtitle =
                                if (BiliClient.prefs.liveCommentAsDanmaku) {
                                    "开（关=评论只进弹幕列表不上屏）"
                                } else {
                                    "关（评论只进弹幕列表不上屏）"
                                },
                        ),
                    )

                LiveSettingsMenu.DANMAKU -> {
                    val dan = session.danmaku
                    listOf(
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_ENABLED, title = "弹幕开关", subtitle = dan.enabled.liveOnOff()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_SPEED, title = "弹幕速度", subtitle = dan.speedLevel.toString()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_OPACITY, title = "弹幕不透明度", subtitle = opacityText(dan.opacity)),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_TEXT_SIZE, title = "弹幕字体大小", subtitle = dan.textSizeSp.toInt().toString()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_AREA, title = "弹幕占屏比", subtitle = areaText(dan.area)),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_STROKE_WIDTH, title = "弹幕文字描边粗细", subtitle = dan.strokeWidthPx.toString()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_FONT_WEIGHT, title = "字体粗细", subtitle = danmakuFontWeightText(dan.fontWeight)),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_LANE_DENSITY, title = "轨道密度", subtitle = danmakuLaneDensityText(dan.laneDensity)),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_ALLOW_SCROLL, title = "允许滚动弹幕", subtitle = dan.allowScroll.liveOnOff()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_ALLOW_TOP, title = "允许顶部悬停弹幕", subtitle = dan.allowTop.liveOnOff()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_ALLOW_BOTTOM, title = "允许底部悬停弹幕", subtitle = dan.allowBottom.liveOnOff()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_ALLOW_COLOR, title = "允许彩色弹幕", subtitle = dan.allowColor.liveOnOff()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_KEYWORD_SHIELD, title = "弹幕关键词屏蔽", subtitle = liveKeywordShieldSubtitle()),
                        PlayerSettingsAdapter.SettingItem(key = LivePlayerSettingKeys.DANMAKU_EMOJI, title = "直播弹幕表情图", subtitle = BiliClient.prefs.danmakuLiveRoomEmotes.liveOnOff()),
                    )
                }
            }
        (binding.recyclerSettings.adapter as? PlayerSettingsAdapter)?.submit(list) { restoreLiveSettingsFocus(preferredFocusKey) }
    }

    /** 按 key 恢复设置面板焦点；key 不在列表里时退回聚焦第一行（点播版 restoreSettingsPanelFocusByKey 同款）。 */
    private fun restoreLiveSettingsFocus(preferredFocusKey: String?) {
        if (preferredFocusKey == null) return
        if (!isSettingsPanelVisible()) return
        val rv = binding.recyclerSettings
        val adapter = rv.adapter as? PlayerSettingsAdapter ?: return
        val targetPos = adapter.currentList.indexOfFirst { it.key == preferredFocusKey }
        if (targetPos !in 0 until adapter.itemCount) {
            focusSettingsPanel()
            return
        }

        val direct = rv.findViewHolderForAdapterPosition(targetPos)?.itemView
        if (direct != null && direct.isAttachedToWindow && direct.isShown && direct.isEnabled && direct.isFocusable && direct.requestFocus()) return
        rv.scrollToPosition(targetPos)
        rv.post {
            rv.findViewHolderForAdapterPosition(targetPos)?.itemView?.requestFocus()
        }
    }

    private fun toggleLiveDanmakuAllow(update: DanmakuSessionSettings.() -> DanmakuSessionSettings) {
        session = session.copy(danmaku = session.danmaku.update())
        BiliClient.prefs.danmakuAllowScroll = session.danmaku.allowScroll
        BiliClient.prefs.danmakuAllowTop = session.danmaku.allowTop
        BiliClient.prefs.danmakuAllowBottom = session.danmaku.allowBottom
        BiliClient.prefs.danmakuAllowColor = session.danmaku.allowColor
        refreshSettings()
    }

    private fun liveKeywordShieldSubtitle(): String {
        if (!BiliClient.prefs.danmakuKeywordShieldEnabled) return "关"
        val rules = DanmakuKeywordFilter.rulesFromPrefs(BiliClient.prefs) ?: return "开（无规则）"
        return "开（${rules.ruleCount} 条规则）"
    }

    private fun liveStreamModeLabel(mode: BiliApi.LiveStreamMode): String =
        when (mode) {
            BiliApi.LiveStreamMode.SIGNED_FLV_FIRST -> "签名 CDN + FLV 优先"
            BiliApi.LiveStreamMode.SIGNED_HLS_FIRST -> "签名 CDN + HLS 优先"
            BiliApi.LiveStreamMode.ORIGIN_FIRST -> "源站线路排第一 + HLS 优先"
        }

    private fun showLiveStreamModeDialog() {
        val modes = BiliApi.LiveStreamMode.values()
        val labels = modes.map { liveStreamModeLabel(it) }
        val checked = modes.indexOf(session.streamMode).coerceAtLeast(0)

        AppPopup.singleChoice(
            context = this,
            title = "直播流获取方式",
            items = labels,
            checkedIndex = checked,
        ) { which, _ ->
            val picked = modes.getOrNull(which) ?: return@singleChoice
            if (picked == session.streamMode) return@singleChoice
            session = session.copy(streamMode = picked, lineOrder = 1, originFailCount = 0)
            resetPlaybackRecoveryState()
            refreshSettings()
            requestStreamReload(initial = false)
        }
    }

    private fun showLiveDanmakuSpeedDialog() {
        val options = PlaybackSettingChoices.danmakuSpeeds
        val current = options.indexOf(session.danmaku.speedLevel).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "弹幕速度(1~10)",
            items = options.map { it.toString() },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(speedLevel = picked.coerceIn(1, 10)))
            BiliClient.prefs.danmakuSpeed = session.danmaku.speedLevel
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun showLiveDanmakuOpacityDialog() {
        val options = PlaybackSettingChoices.danmakuOpacities
        val current = options.indexOf(session.danmaku.opacity).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "弹幕不透明度",
            items = options.map { opacityText(it) },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(opacity = picked))
            BiliClient.prefs.danmakuOpacity = picked
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun showLiveDanmakuTextSizeDialog() {
        val options = PlaybackSettingChoices.danmakuTextSizes
        val current = options.indexOf(session.danmaku.textSizeSp.toInt()).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "弹幕字体大小",
            items = options.map { it.toString() },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(textSizeSp = picked.toFloat()))
            BiliClient.prefs.danmakuTextSizeSp = picked.toFloat()
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun showLiveDanmakuAreaDialog() {
        val options = PlaybackSettingChoices.danmakuAreas
        val current = options.indexOfFirst { abs(it.first - session.danmaku.area) < 0.005f }.takeIf { it >= 0 } ?: 0
        AppPopup.singleChoice(
            context = this,
            title = "弹幕占屏比",
            items = options.map { it.second },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which)?.first ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(area = picked))
            BiliClient.prefs.danmakuArea = picked
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun showLiveDanmakuStrokeWidthDialog() {
        val options = PlaybackSettingChoices.danmakuStrokeWidths
        val current = options.indexOf(session.danmaku.strokeWidthPx).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "弹幕文字描边粗细",
            items = options.map { it.toString() },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(strokeWidthPx = picked))
            BiliClient.prefs.danmakuStrokeWidthPx = picked
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun showLiveDanmakuFontWeightDialog() {
        val options = PlaybackSettingChoices.danmakuFontWeights
        val current = options.indexOf(session.danmaku.fontWeight).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "字体粗细",
            items = options.map { danmakuFontWeightText(it) },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(fontWeight = picked))
            BiliClient.prefs.danmakuFontWeight = picked.prefValue
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun showLiveDanmakuLaneDensityDialog() {
        val options = PlaybackSettingChoices.danmakuLaneDensities
        val current = options.indexOf(session.danmaku.laneDensity).coerceAtLeast(0)
        AppPopup.singleChoice(
            context = this,
            title = "轨道密度",
            items = options.map { danmakuLaneDensityText(it) },
            checkedIndex = current,
        ) { which, _ ->
            val picked = options.getOrNull(which) ?: return@singleChoice
            session = session.copy(danmaku = session.danmaku.copy(laneDensity = picked))
            BiliClient.prefs.danmakuLaneDensity = picked.prefValue
            refreshSettings()
            binding.danmakuView.invalidate()
        }
    }

    private fun resetPlaybackRecoveryState() {
        autoFailoverJob?.cancel()
        autoFailoverJob = null
        cancelAutoFailoverStablePlaybackReset()
        autoFailoverSwitchCount = 0
        autoFailoverInFlight = false
        liveEnded = false
        fatalPlaybackError = false
        offlineReconnectChecks = 0
        rebufferWindowStartMs = 0L
        rebufferWindowCount = 0
        stormSwitchWindowStartMs = 0L
        stormSwitchCount = 0
        stormHintShown = false
        resetPlaybackHealthBaseline()
        behindLiveWindowWindowStartAtMs = 0L
        behindLiveWindowRecoverCount = 0
        behindLiveWindowLastRecoverAtMs = 0L
    }

    private fun showPlayerEngineDialog() {
        val currentKind = player?.kind ?: session.engineKind
        val items = listOf("ExoPlayer", "IjkPlayer")
        val checked = if (currentKind == PlayerEngineKind.IjkPlayer) 1 else 0
        AppPopup.singleChoice(
            context = this,
            title = "播放器内核",
            items = items,
            checkedIndex = checked,
            isAvailable = { index, _ -> index != 1 || IjkPlayerPlugin.deviceAbi() != null },
            canPick = { index, _ ->
                if (index == 1 && IjkPlayerPlugin.deviceAbi() == null) {
                    AppToast.showLong(this, "当前设备不支持 IjkPlayer（ABI=${android.os.Build.SUPPORTED_ABIS.joinToString()}）")
                    false
                } else true
            },
        ) { which, _ ->
            val picked = if (which == 1) PlayerEngineKind.IjkPlayer else PlayerEngineKind.ExoPlayer
            if (picked == currentKind) return@singleChoice
            fun doSwitch() {
                val sessionJson = session.copy(engineKind = picked).toEngineSwitchJsonString()
                val restart =
                    Intent(this, LivePlayerActivity::class.java).apply {
                        putExtra(EXTRA_ROOM_ID, roomId)
                        putExtra(EXTRA_TITLE, roomTitle)
                        putExtra(EXTRA_UNAME, roomUname)
                        putExtra(EXTRA_COVER, playbackRecovery?.record?.coverUrl)
                        putExtra(EXTRA_RESUME_PLAY_WHEN_READY, playbackRecovery?.desiredPlaying ?: true)
                        putExtra(EXTRA_ENGINE_SWITCH_SESSION_JSON, sessionJson)
                    }
                startActivity(restart)
                finish()
            }

            if (picked == PlayerEngineKind.IjkPlayer) {
                IjkPlayerPluginUi.ensureInstalled(this) {
                    doSwitch()
                }
            } else {
                doSwitch()
            }
        }
    }

    private fun toggleControls() {
        if (isTouchLocked()) return
        val willShow = !controlsVisible
        if (!willShow) {
            binding.settingsPanel.visibility = View.GONE
            binding.liveDanmakuPanel.visibility = View.GONE
        }
        setControlsVisible(willShow)
    }

    private fun setControlsVisible(visible: Boolean) {
        val hadControlsFocus = hasControlsFocus()
        val nextControlsVisible = playbackRecovery?.keepControlsVisible == true || (visible && !isTouchLocked())
        val show = nextControlsVisible || isSidePanelVisible()
        if (!show && controlsVisible) rememberOsdFocusBeforeHide()
        controlsVisible = nextControlsVisible
        binding.topBar.visibility = if (show) View.VISIBLE else View.GONE
        binding.bottomBar.visibility = if (show) View.VISIBLE else View.GONE
        upQuickCard.updateUi()
        if (!show && hadControlsFocus) binding.root.requestFocus()

        onTouchOverlayStateChanged()
        restartAutoHideTimer()
    }

    private fun restartAutoHideTimer() {
        autoHideJob?.cancel()
        if (playbackRecovery?.keepControlsVisible == true) return
        if (isTouchLocked()) return
        if (!controlsVisible) return
        if (isSidePanelVisible()) return
        val token = lastInteractionAtMs
        autoHideJob =
            lifecycleScope.launch {
                delay(AUTO_HIDE_MS)
                if (token != lastInteractionAtMs) return@launch
                if (isSidePanelVisible()) return@launch
                if (controlsVisible) setControlsVisible(false)
            }
    }

    private fun rememberOsdFocusBeforeHide() {
        val focused = currentFocus ?: return
        val focusIsInOsd =
            binding.topBar.hasFocus() ||
                binding.cardUpQuick.hasFocus() ||
                binding.bottomBar.hasFocus()
        if (focusIsInOsd) osdFocusReturn.capture(focused)
    }

    private fun focusLastOsdControlOrFirst() {
        binding.root.post {
            if (!osdFocusReturn.restoreAndClear(postOnFail = false)) focusFirstControl()
        }
    }

    private fun focusFirstControl(): Boolean {
        return requestFocusControlNow(binding.btnPlayPause) || requestFocusControlNow(binding.btnBack)
    }

    private fun requestFocusControlNow(view: View?): Boolean {
        val target = view ?: return false
        if (!target.isShown) return false
        if (!target.isEnabled) return false
        if (!target.isFocusable) return false
        return target.requestFocus()
    }

    private fun focusAdvancedControl(): Boolean {
        return binding.btnAdvanced.requestFocus()
    }

    private fun isSettingsPanelVisible(): Boolean = binding.settingsPanel.visibility == View.VISIBLE

    private fun isLiveDanmakuPanelVisible(): Boolean = binding.liveDanmakuPanel.visibility == View.VISIBLE

    private fun isSidePanelVisible(): Boolean = isSettingsPanelVisible() || isLiveDanmakuPanelVisible()

    /** Closes whichever side panel is open; returns true when it closed one. */
    private fun closeSidePanels(): Boolean {
        if (isLiveDanmakuPanelVisible()) {
            closeLiveDanmakuPanel()
            return true
        }
        if (isSettingsPanelVisible()) {
            if (liveSettingsMenu == LiveSettingsMenu.DANMAKU) {
                liveSettingsMenu = LiveSettingsMenu.ROOT
                refreshSettings(LivePlayerSettingKeys.DANMAKU_MENU)
                return true
            }
            setControlsVisible(true)
            settingsPanelReturnFocus.restoreAndClear(fallback = binding.btnAdvanced, postOnFail = false)
            binding.settingsPanel.visibility = View.GONE
            onTouchOverlayStateChanged()
            return true
        }
        return false
    }

    private fun setupLiveDanmakuPanel() {
        binding.recyclerLiveDanmaku.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        binding.recyclerLiveDanmaku.adapter = liveDanmakuListAdapter
        binding.recyclerLiveDanmaku.itemAnimator = null
        // The list is read-only, so items are not focusable and D-pad scrolls the list itself.
        binding.recyclerLiveDanmaku.setOnKeyListener { view, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val step = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                DANMAKU_LIST_SCROLL_STEP_DP,
                resources.displayMetrics,
            ).toInt()
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    view.scrollBy(0, step)
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    view.scrollBy(0, -step)
                    true
                }
                else -> false
            }
        }
        binding.btnComments.setOnClickListener { toggleLiveDanmakuPanel() }
        binding.btnComments.contentDescription = getString(blbl.cat3399.R.string.live_danmaku_list)
    }

    private fun toggleLiveDanmakuPanel() {
        setControlsVisible(true)
        if (isLiveDanmakuPanelVisible()) {
            closeLiveDanmakuPanel()
            return
        }
        // Only one side panel at a time.
        if (isSettingsPanelVisible()) {
            settingsPanelReturnFocus.clear()
            binding.settingsPanel.visibility = View.GONE
        }
        liveDanmakuPanelReturnFocus.capture(currentFocus ?: binding.btnComments)
        // Chat order: oldest at the top, newest at the bottom.
        liveDanmakuListAdapter.submit(liveDanmakuHistory.toList())
        updateLiveDanmakuPanelTitle()
        binding.liveDanmakuPanel.visibility = View.VISIBLE
        onTouchOverlayStateChanged()
        binding.recyclerLiveDanmaku.post {
            binding.recyclerLiveDanmaku.scrollToPosition(liveDanmakuListAdapter.itemCount - 1)
            if (!binding.recyclerLiveDanmaku.requestFocus()) {
                binding.liveDanmakuPanel.requestFocus()
            }
        }
    }

    private fun closeLiveDanmakuPanel() {
        if (!isLiveDanmakuPanelVisible()) return
        setControlsVisible(true)
        liveDanmakuPanelReturnFocus.restoreAndClear(fallback = binding.btnComments, postOnFail = false)
        binding.liveDanmakuPanel.visibility = View.GONE
        onTouchOverlayStateChanged()
    }

    private fun updateLiveDanmakuPanelTitle() {
        binding.tvLiveDanmakuTitle.text =
            getString(blbl.cat3399.R.string.live_danmaku_list_count, liveDanmakuTotalCount)
    }

    private fun recordLiveDanmaku(ev: LiveMessageClient.LiveDanmakuEvent) {
        val item =
            LiveDanmakuListItem(
                uname = ev.uname,
                text = ev.text,
                color = ev.color,
                faceUrl = ev.faceUrl,
                emoticons = ev.emoticons,
            )
        liveDanmakuTotalCount += 1
        liveDanmakuHistory.addLast(item)
        while (liveDanmakuHistory.size > LIVE_DANMAKU_HISTORY_MAX) {
            liveDanmakuHistory.removeFirst()
        }
        if (!isLiveDanmakuPanelVisible()) return
        val atBottom = !binding.recyclerLiveDanmaku.canScrollVertically(1)
        liveDanmakuListAdapter.addLast(item)
        // Keep the newest comment visible unless the user scrolled up to read history.
        if (atBottom) binding.recyclerLiveDanmaku.scrollToPosition(liveDanmakuListAdapter.itemCount - 1)
        updateLiveDanmakuPanelTitle()
    }

    private fun focusSettingsPanel() {
        binding.recyclerSettings.post {
            val child = binding.recyclerSettings.getChildAt(0)
            if (child != null) {
                child.requestFocus()
                return@post
            }

            binding.recyclerSettings.scrollToPosition(0)
            binding.recyclerSettings.post {
                val first = binding.recyclerSettings.getChildAt(0)
                (first ?: binding.recyclerSettings).requestFocus()
            }
        }
    }

    private fun hasControlsFocus(): Boolean {
        if (isSidePanelVisible()) return true
        return binding.topBar.hasFocus() ||
            binding.cardUpQuick.hasFocus() ||
            binding.bottomBar.hasFocus()
    }

    private fun initTouchGestures() {
        if (!BiliClient.prefs.playerTouchGesturesEnabled) {
            releaseTouchGestures()
            return
        }
        if (touchController != null) return
        touchController =
            PlayerTouchController(createLiveTouchHost(), requirePlayerTouchOverlayBinding(binding)).also { controller ->
                controller.install()
            }
    }

    private fun releaseTouchGestures() {
        touchController?.release()
        touchController = null
    }

    private fun isTouchLocked(): Boolean = touchController?.isTouchLocked() == true

    private fun onTouchOverlayStateChanged() {
        touchController?.onControlsStateChanged()
    }

    private fun createLiveTouchHost(): PlayerTouchGestureHost {
        return object : PlayerTouchGestureHost {
            override val activity: android.app.Activity
                get() = this@LivePlayerActivity
            override val binding: ActivityPlayerBinding
                get() = this@LivePlayerActivity.binding
            override val lifecycleScope: LifecycleCoroutineScope
                get() = this@LivePlayerActivity.lifecycleScope
            override val player: BlblPlayerEngine?
                get() = this@LivePlayerActivity.player
            override val controlsVisibleForTouch: Boolean
                get() = controlsVisible
            override val isSidePanelVisible: Boolean
                get() = this@LivePlayerActivity.isSidePanelVisible()
            override val isBottomCardPanelVisible: Boolean = false
            override val isCommentImageViewerVisible: Boolean = false

            override fun setControlsVisibleFromTouch(visible: Boolean) {
                setControlsVisible(visible)
            }

            override fun closeSidePanelFromTouch(): Boolean = closeSidePanels()

            override fun togglePlayPauseFromTouch() {
                val willPlay = togglePlaybackIntent()
                showSeekHint(if (willPlay) "播放" else "暂停", hold = false)
            }

            override fun noteUserInteractionFromTouch() {
                noteUserInteraction()
            }

            override fun showTouchHint(text: String, hold: Boolean) {
                showSeekHint(text, hold)
            }

            override fun scheduleHideTouchHint() {
                scheduleHideSeekHint()
            }
        }
    }

    private fun noteUserInteraction() {
        lastInteractionAtMs = SystemClock.uptimeMillis()
        restartAutoHideTimer()
    }

    private fun isInteractionKey(keyCode: Int): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_SETTINGS,
            KeyEvent.KEYCODE_INFO,
            KeyEvent.KEYCODE_GUIDE,
            -> true
            else -> false
        }
    }

    private fun isExitKey(keyCode: Int): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE, // some TV remotes map “Exit” to ESC
            KeyEvent.KEYCODE_BUTTON_B, // gamepad B
            -> true
            else -> false
        }
    }

    private fun isPlayerTeardownInProgress(): Boolean {
        return exitRequested || isFinishing || isDestroyed
    }

    private fun shouldSuppressPlayerError(error: Throwable): Boolean {
        if (!isPlayerTeardownInProgress()) return false
        val playbackException = error as? PlaybackException
        val errorLabel = playbackException?.errorCodeName ?: (error.message ?: error::class.java.simpleName)
        AppLog.i(
            "LivePlayer",
            "ignorePlayerError teardown=1 finishing=${if (isFinishing) 1 else 0} destroyed=${if (isDestroyed) 1 else 0} " +
                "exitRequested=${if (exitRequested) 1 else 0} type=$errorLabel",
        )
        return true
    }

    private fun shouldAutoFailoverOnError(error: PlaybackException): Boolean {
        // Limit to errors where switching CDN host (or resetting live edge) is likely to help.
        // Decoding / audio-sink / DRM failures are excluded on purpose: another line will not fix
        // them and retrying would only burn traffic.
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            -> true
            else -> false
        }
    }

    private fun scheduleAutoFailoverStablePlaybackReset() {
        autoFailoverStablePlaybackJob?.cancel()
        if (autoFailoverSwitchCount == 0) return
        autoFailoverStablePlaybackJob =
            lifecycleScope.launch {
                delay(AUTO_RECONNECT_RESET_AFTER_STABLE_PLAYBACK_MS)
                if (player?.isPlaying != true || autoFailoverInFlight) return@launch
                autoFailoverSwitchCount = 0
                stormSwitchWindowStartMs = 0L
                stormSwitchCount = 0
                stormHintShown = false
                AppLog.i("LivePlayer", "autoReconnect reset after stable playback")
            }
    }

    private fun cancelAutoFailoverStablePlaybackReset() {
        autoFailoverStablePlaybackJob?.cancel()
        autoFailoverStablePlaybackJob = null
    }

    private fun tryRecoverBehindLiveWindow(error: PlaybackException): Boolean {
        if (error.errorCode != PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return false
        if (isFinishing || isDestroyed) return false
        if (autoFailoverInFlight) return false

        // BehindLiveWindowException is a timeline/window issue (not necessarily a bad url).
        // Prefer self-heal by jumping back to the default live position before we start switching lines.
        val engine = (player as? ExoPlayerEngine) ?: return false
        val exo = engine.exoPlayer

        val nowMs = SystemClock.elapsedRealtime()
        if (behindLiveWindowWindowStartAtMs <= 0L || nowMs - behindLiveWindowWindowStartAtMs > BEHIND_LIVE_WINDOW_RECOVER_WINDOW_MS) {
            behindLiveWindowWindowStartAtMs = nowMs
            behindLiveWindowRecoverCount = 0
        }
        if (nowMs - behindLiveWindowLastRecoverAtMs < BEHIND_LIVE_WINDOW_RECOVER_MIN_INTERVAL_MS) return false
        if (behindLiveWindowRecoverCount >= BEHIND_LIVE_WINDOW_MAX_RECOVERS) return false

        behindLiveWindowRecoverCount += 1
        behindLiveWindowLastRecoverAtMs = nowMs
        val recoverCount = behindLiveWindowRecoverCount
        AppLog.w("LivePlayer", "behindLiveWindow recover #$recoverCount")

        if (recoverCount <= 1) {
            runCatching { exo.seekToDefaultPosition() }
            exo.prepare()
            exo.playWhenReady = playbackRecovery?.desiredPlaying ?: true
            return true
        }

        val currentIndex = (session.lineOrder - 1).coerceAtLeast(0)
        val url =
            lastPlay?.lines?.getOrNull(currentIndex)?.url
                ?: exo.currentMediaItem?.localConfiguration?.uri?.toString()
        if (url.isNullOrBlank()) return false

        runCatching { exo.stop() }
        runCatching { engine.setSource(PlaybackSource.Live(url = url)) }
        exo.prepare()
        exo.playWhenReady = playbackRecovery?.desiredPlaying ?: true
        return true
    }

    private fun isSignedLiveUrl(url: String): Boolean {
        val u = url.trim()
        // Signed urls always carry query params like expires/sign/trid...
        // Origin urls are normalized to a clean path (no query).
        return u.contains('?')
    }

    private fun tryAutoFailoverOnError(error: Throwable): Boolean {
        if (isFinishing || isDestroyed) return false
        if (autoFailoverInFlight) return false

        // `lastPlay` is still null when the very first room/url request failed; a fresh request is
        // exactly what recovers that case, so an empty line list must not stop the retry.
        val lines = lastPlay?.lines.orEmpty()
        val currentIndex = if (lines.isEmpty()) 0 else (session.lineOrder - 1).coerceIn(0, lines.lastIndex)

        val signedStartIndex =
            lines.indexOfFirst { isSignedLiveUrl(it.url) }.let { idx ->
                if (idx < 0) lines.size else idx.coerceIn(0, lines.size)
            }
        val originCount = signedStartIndex
        val signedCount = (lines.size - signedStartIndex).coerceAtLeast(0)
        val hasOrigin = originCount > 0
        val hasSigned = signedCount > 0

        // Decide whether we should auto failover for this error:
        // - For ExoPlayer errors, only on IO/network failures.
        // - Ijk does not expose a reliable error category; its bounded backoff makes retry safe.
        val shouldFailover =
            when (error) {
                is PlaybackException -> shouldAutoFailoverOnError(error)
                else -> true
            }
        if (!shouldFailover) return false

        // Keep retrying: a live room can drop for minutes. The attempt counter only drives the
        // backoff and how often the user is told about it; it must never stop recovery for good.
        if (liveEnded || fatalPlaybackError) return false

        val inSigned = currentIndex >= signedStartIndex
        val preferSigned = session.originFailCount >= ORIGIN_FAIL_BEFORE_SIGNED
        val phaseSigned = inSigned || !hasOrigin || (preferSigned && hasSigned)

        val nextIndex =
            if (lines.isEmpty()) {
                0
            } else if (!phaseSigned) {
                // Origin phase: count failures; once we hit threshold (or exhaust origin), switch to signed.
                if (originCount <= 1) {
                    if (hasSigned) signedStartIndex else currentIndex
                } else {
                val nextOriginIndex = currentIndex + 1
                val reachEnd = nextOriginIndex >= originCount
                val switchToSigned =
                    hasSigned &&
                        (session.originFailCount + 1 >= ORIGIN_FAIL_BEFORE_SIGNED || reachEnd)
                when {
                    switchToSigned -> signedStartIndex
                    nextOriginIndex in 0 until originCount -> nextOriginIndex
                    else -> 0
                }
                }
            } else {
                // Signed phase: only rotate inside signed urls.
                if (currentIndex < signedStartIndex) {
                    signedStartIndex
                } else {
                    if (signedCount <= 1) {
                        currentIndex
                    } else {
                        val nextSignedIndex = currentIndex + 1
                        if (nextSignedIndex < lines.size) nextSignedIndex else signedStartIndex
                    }
                }
            }

        val fromOrder = lines.getOrNull(currentIndex)?.order ?: session.lineOrder.coerceAtLeast(1)
        val toOrder = lines.getOrNull(nextIndex)?.order ?: fromOrder
        val reconnectSameLine = nextIndex == currentIndex
        val errorLabel =
            when (error) {
                is PlaybackException -> error.errorCodeName
                else -> error::class.java.simpleName
            }
        autoFailoverSwitchCount += 1
        val reconnectAttempt = autoFailoverSwitchCount
        val retryDelayMs = autoReconnectDelayMs(reconnectAttempt)
        // Long outages are common; after the first few attempts stop nagging and retry quietly.
        val silentRetry = reconnectAttempt > AUTO_RECONNECT_MAX_ATTEMPTS
        AppLog.w(
            "LivePlayer",
            "autoReconnect error=$errorLabel line=$fromOrder->$toOrder attempt=$reconnectAttempt " +
                "delayMs=$retryDelayMs sameLine=${if (reconnectSameLine) 1 else 0}",
        )
        autoFailoverInFlight = true
        autoFailoverJob?.cancel()

        // The old player is intentionally left running: stopping it here would clear the video
        // surface and leave a black screen for the whole backoff delay. The reconnect job replaces
        // the source, and duplicate failures are ignored while `autoFailoverInFlight` is set.

        session =
            if (lines.isEmpty()) {
                session
            } else if (!phaseSigned) {
                val nextFail = (session.originFailCount + 1).coerceAtLeast(0)
                val switchedToSigned = nextIndex >= signedStartIndex && hasSigned
                session.copy(
                    lineOrder = nextIndex + 1,
                    originFailCount = if (switchedToSigned) ORIGIN_FAIL_BEFORE_SIGNED else nextFail,
                )
            } else {
                session.copy(lineOrder = nextIndex + 1)
            }
        refreshSettings()
        if (!silentRetry) {
            AppToast.show(
                this,
                if (reconnectSameLine) {
                    "线路 $fromOrder 断流，${retryDelayMs / 1_000L} 秒后重连（$reconnectAttempt/$AUTO_RECONNECT_MAX_ATTEMPTS）"
                } else {
                    "线路 $fromOrder 失败，尝试线路 $toOrder"
                },
            )
        }

        autoFailoverJob =
            lifecycleScope.launch {
                try {
                    delay(retryDelayMs)
                    loadAndPlay(initial = false)
                } finally {
                    autoFailoverInFlight = false
                }
            }
        return true
    }

    private fun autoReconnectDelayMs(attempt: Int): Long {
        return when (attempt) {
            1 -> 1_000L
            2 -> 2_000L
            3 -> 4_000L
            4 -> 8_000L
            5 -> 15_000L
            else -> AUTO_RECONNECT_MAX_DELAY_MS
        }
    }

    private object LivePlaybackStallException : RuntimeException("playback made no progress")

    private object LiveStreamEndedException : RuntimeException("live stream ended")

    private object LivePlaylistStalledException : RuntimeException("live playlist stopped publishing")

    private object LiveStaleEdgeException : RuntimeException("stale cdn edge")

    private object LiveRebufferStormException : RuntimeException("rebuffer storm")

    private fun togglePlaybackIntent(): Boolean {
        val engine = player ?: return false
        val willPlay = playbackRecovery?.failed == true || !(playbackRecovery?.desiredPlaying ?: engine.playWhenReady)
        setPlaybackIntent(willPlay)
        return willPlay
    }

    private fun setPlaybackIntent(playing: Boolean) {
        if (playing && playbackRecovery?.failed == true) {
            playbackRecovery?.onPlayIntentChanged(true)
            updatePlayPauseIcon(true)
            playbackRecovery?.retry()
            return
        }
        playbackRecovery?.onPlayIntentChanged(playing)
        player?.playWhenReady = playing
        updatePlayPauseIcon(playing)
    }

    private fun requestStreamReload(initial: Boolean, recovering: Boolean = false) {
        if (exitRequested || recoveryResumePending) return
        streamLoadJob?.cancel()
        if (recovering) {
            playbackRecovery?.let { recovery ->
                recovery.record?.let { recovery.begin(it.copy(settingsJson = session.toEngineSwitchJsonString()), recovery.startReason) }
            }
        }
        streamLoadJob = lifecycleScope.launch { loadAndPlay(initial) }
    }

    private suspend fun loadAndPlay(initial: Boolean) {
        val engine = player ?: return
        val generation = ++streamLoadGeneration
        fun isCurrent() = generation == streamLoadGeneration && !recoveryResumePending && !exitRequested
        try {
            val info = BiliApi.liveRoomInfo(roomId)
            if (!isCurrent()) return
            realRoomId = info.roomId
            lastLiveStatus = info.liveStatus
            updateLiveUpQuickCardOwner(info)

            if (info.liveStatus == 0) {
                if (!initial) offlineReconnectChecks += 1
                // Ask twice before giving up on a reconnect: a transient room-info hiccup must
                // not lock a still-live room into "ended" for the rest of the session.
                if (initial || offlineReconnectChecks >= OFFLINE_CHECKS_BEFORE_END) {
                    liveEnded = true
                    resetBufferingOverlayState()
                    AppLog.i("LivePlayer", "liveEnded room=$realRoomId status=0 checks=$offlineReconnectChecks")
                    AppToast.showLong(this, "直播已结束")
                    return
                }
            } else {
                offlineReconnectChecks = 0
            }
            liveEnded = false
            fatalPlaybackError = false

            val title = info.title.ifBlank { roomTitle }
            roomTitle = title
            playbackRecovery?.let { recovery ->
                recovery.record?.let { recovery.updateContent(it.copy(title = title, coverUrl = info.coverUrl ?: it.coverUrl)) }
            }
            binding.tvTitle.text =
                buildString {
                    append(title.ifBlank { "直播间 $realRoomId" })
                    if (roomUname.isNotBlank()) append(" · ").append(roomUname)
                }

            val qn = session.targetQn.takeIf { it > 0 } ?: 150
            val play = BiliApi.livePlayUrl(realRoomId, qn, streamMode = session.streamMode)
            if (!isCurrent()) return
            lastPlay = play
            if (play.lines.isNotEmpty()) {
                // If saved lineOrder becomes out of range (API may return fewer lines), fall back to line 1.
                val safeLineOrder = session.lineOrder.takeIf { it in 1..play.lines.size } ?: 1
                if (safeLineOrder != session.lineOrder) session = session.copy(lineOrder = safeLineOrder)
                if (session.originFailCount >= ORIGIN_FAIL_BEFORE_SIGNED) {
                    val signedStartIndex =
                        play.lines.indexOfFirst { isSignedLiveUrl(it.url) }.let { idx ->
                            if (idx < 0) play.lines.size else idx.coerceIn(0, play.lines.size)
                        }
                    val signedStartOrder = signedStartIndex + 1
                    // Keep current signed selection when possible; otherwise jump to the first signed url.
                    if (signedStartIndex in play.lines.indices && session.lineOrder < signedStartOrder) {
                        session = session.copy(lineOrder = signedStartOrder)
                    }
                }
            }
            refreshSettings()

            val pickedLine =
                play.lines.getOrNull((session.lineOrder - 1).coerceAtLeast(0))
                    ?: play.lines.firstOrNull()
            if (pickedLine == null) error("No playable live url")

            debug.reset()
            debug.cdnHost = runCatching { Uri.parse(pickedLine.url).host?.lowercase(Locale.US) }.getOrNull()
            liveStreamFormat = liveStreamFormatOf(pickedLine.url)
            liveHlsDebugInfo = null
            liveHlsPlaylistRefSeq = null
            liveHlsAwaitingPlaylistRef = true
            liveHlsLastEdgeSeq = null
            liveHlsSeqAdvancedAtMs = 0L
            liveHlsStaleEdge = false
            liveLagMs = null
            lastProgressiveLagCatchUpAtMs = 0L
            livePlaybackStarted = false
            rebufferWindowStartMs = 0L
            rebufferWindowCount = 0
            lastLiveEdgeSeekAtMs = 0L
            val shouldPlay = playbackRecovery?.desiredPlaying ?: true
            playbackRecovery?.sourcePreparing()
            engine.setSource(PlaybackSource.Live(url = pickedLine.url))
            engine.playWhenReady = shouldPlay
            engine.prepare()
            resetPlaybackHealthBaseline()
            reportLiveRoomEntry(realRoomId)

            if (initial) {
                connectDanmaku()
                startTemporarySuperChatPreview()
                loadInitialSuperChats(realRoomId)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (!isCurrent()) return
            resetBufferingOverlayState()
            AppLog.e("LivePlayer", "loadAndPlay failed", t)
            if (playbackRecovery?.waiting == true) {
                playbackRecovery?.fail()
                return
            }
            val e = t as? BiliApiException
            if (e != null) {
                // API-level rejections (risk control, bad params, region) will not fix
                // themselves by downloading the same url again.
                fatalPlaybackError = true
                AppToast.showLong(this, "B 站返回：${e.apiCode} / ${e.apiMessage}")
                return
            }
            // Network / timeout: the playback health monitor schedules the next attempt once the
            // reconnect job clears its in-flight flag.
            AppToast.showLong(this, t.message ?: "未知错误")
        }
    }

    private fun recordBufferingTransferBytes(bytes: Long) {
        if (bytes > 0L) bufferingTransferBytes.addAndGet(bytes)
        bufferingOverlayController.recordTransferBytes(bytes)
    }

    private fun resetBufferingOverlayState() {
        bufferingOverlayController.reset()
    }

    private fun showBufferingOverlay(resetSpeedSample: Boolean = true) {
        bufferingOverlayController.onBufferingStarted(resetSpeedSample = resetSpeedSample)
    }

    /**
     * Watches playback health for the whole session instead of only while buffering.
     *
     * A live HLS stream that stops publishing can end up in ENDED, IDLE or a frozen READY state
     * without ever reporting an error, and in those states `isPlaying` is false (which is why the
     * pause button turns into a play button) yet no callback asks for a reconnect. Sampling the
     * progress triple covers all of them, while `playWhenReady` keeps a user pause from looking
     * like a stall.
     */
    private fun startPlaybackHealthMonitor() {
        if (playbackHealthJob?.isActive == true) return
        val engine = player ?: return
        playbackHealthJob =
            lifecycleScope.launch {
                var lastPositionMs = engine.currentPosition
                var lastBufferedPositionMs = engine.bufferedPosition
                var lastTransferBytes = bufferingTransferBytes.get()
                var lastProgressAtMs = SystemClock.elapsedRealtime()
                while (true) {
                    delay(PLAYBACK_HEALTH_SAMPLE_INTERVAL_MS)
                    if (player !== engine) return@launch

                    val positionMs = engine.currentPosition
                    val bufferedPositionMs = engine.bufferedPosition
                    val transferBytes = bufferingTransferBytes.get()
                    val nowMs = SystemClock.elapsedRealtime()
                    val parked =
                        isPlayerTeardownInProgress() ||
                            autoFailoverInFlight ||
                            liveEnded ||
                            fatalPlaybackError ||
                            !engine.playWhenReady
                    if (parked) {
                        // Paused / reconnecting / done: restart the stall clock so the next
                        // healthy stretch is measured from zero.
                        lastPositionMs = positionMs
                        lastBufferedPositionMs = bufferedPositionMs
                        lastTransferBytes = transferBytes
                        lastProgressAtMs = nowMs
                        continue
                    }

                    val progressed =
                        positionMs != lastPositionMs ||
                            bufferedPositionMs != lastBufferedPositionMs ||
                            transferBytes != lastTransferBytes
                    if (progressed) {
                        lastPositionMs = positionMs
                        lastBufferedPositionMs = bufferedPositionMs
                        lastTransferBytes = transferBytes
                        lastProgressAtMs = nowMs
                    } else if (nowMs >= playbackHealthGraceUntilMs) {
                        val stalledForMs = nowMs - lastProgressAtMs
                        if (stalledForMs >= PLAYBACK_STALL_TIMEOUT_MS) {
                            AppLog.w(
                                "LivePlayer",
                                "playbackStall stalledFor=${stalledForMs}ms state=${playbackStateName(engine.playbackState)} " +
                                    "playing=${engine.isPlaying} pwr=${engine.playWhenReady}",
                            )
                            if (!tryAutoFailoverOnError(LivePlaybackStallException)) {
                                // Nothing can be attempted right now; keep the clock moving to
                                // avoid logging the same stall every sample.
                                lastProgressAtMs = nowMs
                            }
                        }
                    }

                    // Runs even while playback advances: a frozen picture with crawling audio, or
                    // a cdn edge that went backwards, look perfectly healthy to the checks above.
                    if (!autoFailoverInFlight) {
                        if (liveStreamFormat == "hls") {
                            checkLivePlaylistHealth(engine = engine, positionMs = positionMs, nowMs = nowMs)
                        } else {
                            checkProgressiveLiveHealth(
                                engine = engine,
                                positionMs = positionMs,
                                bufferedPositionMs = bufferedPositionMs,
                                nowMs = nowMs,
                            )
                        }
                    }
                }
            }
    }

    /**
     * Live-HLS specific corrections, evaluated once per sample while playback is progressing.
     *
     * - a playlist that stops publishing while we keep playing the buffered tail (frozen picture,
     *   audio still running) is caught earlier than the buffering watchdog;
     * - a playlist whose sequence went backwards means we rejoined a stale cdn edge, i.e. we are
     *   about to replay content we already watched, so switch lines right away;
     * - a growing distance from the live edge (lag) is corrected with a jump back to the edge.
     */
    private fun checkLivePlaylistHealth(engine: BlblPlayerEngine, positionMs: Long, nowMs: Long) {
        val info = liveHlsDebugInfo ?: return
        // #EXT-X-ENDLIST means the playlist is not a live window (round-play rooms); nothing to do.
        if (info.playlistEnded) return
        val edgeSeq = info.lastSegmentSequence ?: return
        val segmentMs = resolveLiveSegmentMs(info)
        if (segmentMs <= 0L) return

        val seqAdvancedAtMs = liveHlsSeqAdvancedAtMs
        if (seqAdvancedAtMs > 0L && engine.isPlaying) {
            val stalledForMs = nowMs - seqAdvancedAtMs
            val limitMs = maxOf(PLAYLIST_STALL_SEGMENTS * segmentMs, PLAYLIST_STALL_MIN_MS)
            if (stalledForMs >= limitMs) {
                AppLog.w("LivePlayer", "playlistStalled stalledFor=${stalledForMs}ms seq=$edgeSeq")
                if (tryAutoFailoverOnError(LivePlaylistStalledException)) return
            }
        }

        if (liveHlsStaleEdge) {
            liveHlsStaleEdge = false
            AppLog.w("LivePlayer", "staleEdgeDetected seq=$edgeSeq host=${info.playlistHost}")
            if (tryAutoFailoverOnError(LiveStaleEdgeException)) return
        }

        val refSeq = liveHlsPlaylistRefSeq
        val lagMs =
            if (refSeq != null) {
                // Sequence values are treated as boundaries: position 0 sits exactly at `refSeq`,
                // and the live edge (the end of the newest segment) is `lastSegmentSequence + 1`.
                val seqAtPosition = refSeq + positionMs.toDouble() / segmentMs.toDouble()
                val elapsedMs = (nowMs - seqAdvancedAtMs).coerceAtLeast(0L)
                val edgeSeqNow = edgeSeq + 1.0 + elapsedMs.toDouble() / segmentMs.toDouble()
                val estimate = ((edgeSeqNow - seqAtPosition) * segmentMs).toLong()
                estimate.takeIf { it >= -segmentMs && it <= LIVE_LAG_MAX_VALID_MS }
            } else {
                null
            }
        liveLagMs = lagMs
        if (
            lagMs != null &&
                lagMs >= LIVE_LAG_CATCH_UP_MS &&
                nowMs - lastLiveEdgeSeekAtMs >= LIVE_LAG_CATCH_UP_COOLDOWN_MS &&
                nowMs >= playbackHealthGraceUntilMs &&
                engine.playbackState == Player.STATE_READY
        ) {
            val exo = (engine as? ExoPlayerEngine)?.exoPlayer ?: return
            lastLiveEdgeSeekAtMs = nowMs
            AppLog.w("LivePlayer", "lagCatchUp lagMs=$lagMs")
            runCatching { exo.seekToDefaultPosition() }
        }
    }

    /**
     * Progressive live (flv/fmp4) has no playlist, so the backlog the cdn sends is played as-is.
     * On some lines that backlog creeps up slowly (the server delivers slightly faster than
     * realtime), so a one-shot correction is not enough: whenever the distance reaches the
     * threshold we jump to just before the buffered edge, then wait for the cooldown.
     */
    private fun checkProgressiveLiveHealth(
        engine: BlblPlayerEngine,
        positionMs: Long,
        bufferedPositionMs: Long,
        nowMs: Long,
    ) {
        if (!engine.isPlaying) return
        val aheadMs = (bufferedPositionMs - positionMs).coerceAtLeast(0L)
        liveLagMs = aheadMs
        if (engine.kind != PlayerEngineKind.ExoPlayer) return
        // Only real live rooms: a round-play / file source would "catch up" to its end.
        if (lastLiveStatus != 1) return
        if (aheadMs < PROGRESSIVE_LAG_CATCH_UP_MS) return
        if (nowMs - lastProgressiveLagCatchUpAtMs < PROGRESSIVE_LAG_CATCH_UP_COOLDOWN_MS) return
        if (engine.playbackState != Player.STATE_READY) return

        val targetMs = (bufferedPositionMs - PROGRESSIVE_LAG_CATCH_UP_CUSHION_MS).coerceAtLeast(0L)
        if (targetMs <= positionMs) return
        lastProgressiveLagCatchUpAtMs = nowMs
        AppLog.w("LivePlayer", "progressiveLagCatchUp aheadMs=$aheadMs target=$targetMs")
        runCatching { engine.seekTo(targetMs) }
    }

    /**
     * A stream that keeps draining and refilling its buffer ("转一下卡一下") never trips the stall
     * watchdog, because every cycle makes a little progress. Treat a burst of rebuffers as "this
     * line cannot keep up" and rotate lines, but only a bounded number of times so a source that is
     * genuinely broken (push side) does not make us hop lines forever.
     */
    private fun noteRebufferForStorm() {
        if (!livePlaybackStarted) return
        val nowMs = SystemClock.elapsedRealtime()
        if (rebufferWindowStartMs <= 0L || nowMs - rebufferWindowStartMs > REBUFFER_STORM_WINDOW_MS) {
            rebufferWindowStartMs = nowMs
            rebufferWindowCount = 0
        }
        rebufferWindowCount += 1
        if (rebufferWindowCount < REBUFFER_STORM_COUNT) return
        rebufferWindowCount = 0
        rebufferWindowStartMs = nowMs
        onRebufferStorm()
    }

    private fun onRebufferStorm() {
        if (autoFailoverInFlight || liveEnded || fatalPlaybackError) return
        val nowMs = SystemClock.elapsedRealtime()
        if (stormSwitchWindowStartMs <= 0L || nowMs - stormSwitchWindowStartMs > REBUFFER_STORM_SWITCH_WINDOW_MS) {
            stormSwitchWindowStartMs = nowMs
            stormSwitchCount = 0
            stormHintShown = false
        }
        if (stormSwitchCount >= REBUFFER_STORM_MAX_SWITCHES) {
            if (!stormHintShown) {
                stormHintShown = true
                AppLog.w("LivePlayer", "rebufferStorm giveUp switches=$stormSwitchCount")
                AppToast.showLong(this, "当前直播源不稳定，已尝试多条线路")
            }
            return
        }
        stormSwitchCount += 1
        AppLog.w(
            "LivePlayer",
            "rebufferStorm count=$REBUFFER_STORM_COUNT/${REBUFFER_STORM_WINDOW_MS / 1000}s " +
                "switch=$stormSwitchCount/$REBUFFER_STORM_MAX_SWITCHES",
        )
        tryAutoFailoverOnError(LiveRebufferStormException)
    }

    private fun resolveLiveSegmentMs(info: LiveHlsDebugInfo): Long {
        val learned = liveHlsSegmentMs
        if (learned in LIVE_SEGMENT_MS_MIN..LIVE_SEGMENT_MS_MAX) return learned
        val targetMs = ((info.targetDurationSec ?: 0.0) * 1000.0).toLong()
        return targetMs.takeIf { it in LIVE_SEGMENT_MS_MIN..LIVE_SEGMENT_MS_MAX } ?: 0L
    }

    /**
     * Called from the HLS loading thread on every playlist refresh.
     *
     * Keeps the reference sequence of the current playback, learns the real segment cadence (used
     * to estimate where the live edge is right now) and remembers the newest sequence per cdn so a
     * later regression can be spotted.
     */
    private fun onLivePlaylistParsed(info: LiveHlsDebugInfo) {
        liveHlsDebugInfo = info
        val nowMs = SystemClock.elapsedRealtime()

        if (liveHlsAwaitingPlaylistRef) {
            liveHlsPlaylistRefSeq = info.mediaSequence
            liveHlsAwaitingPlaylistRef = false
        }

        val edgeSeq = info.lastSegmentSequence ?: return
        val previousEdgeSeq = liveHlsLastEdgeSeq
        if (previousEdgeSeq != null && edgeSeq > previousEdgeSeq) {
            val advance = edgeSeq - previousEdgeSeq
            val advancedAtMs = liveHlsSeqAdvancedAtMs
            if (advance in 1..10 && advancedAtMs > 0L) {
                val perSegmentMs = (nowMs - advancedAtMs) / advance
                if (perSegmentMs in LIVE_SEGMENT_MS_MIN..LIVE_SEGMENT_MS_MAX) {
                    liveHlsSegmentMs =
                        if (liveHlsSegmentMs <= 0L) {
                            perSegmentMs
                        } else {
                            (liveHlsSegmentMs * 7 + perSegmentMs * 3) / 10
                        }
                }
            }
            // Always restart the stall clock, even for a large jump: the playlist is alive.
            liveHlsSeqAdvancedAtMs = nowMs
        } else if (previousEdgeSeq == null) {
            liveHlsSeqAdvancedAtMs = nowMs
        }
        liveHlsLastEdgeSeq = maxOf(previousEdgeSeq ?: edgeSeq, edgeSeq)

        val host = info.playlistHost ?: return
        val knownEdge = liveHlsEdgeSeqByHost[host]
        if (knownEdge == null) {
            liveHlsEdgeSeqByHost[host] = edgeSeq
            return
        }
        if (edgeSeq < knownEdge - STALE_EDGE_REGRESSION_SEGMENTS) {
            if (!liveHlsStaleEdge) {
                AppLog.w("LivePlayer", "staleEdge host=$host seq=$edgeSeq known=$knownEdge")
            }
            liveHlsStaleEdge = true
            return
        }
        if (edgeSeq > knownEdge) liveHlsEdgeSeqByHost[host] = edgeSeq
    }

    private fun stopPlaybackHealthMonitor() {
        playbackHealthJob?.cancel()
        playbackHealthJob = null
    }

    private fun resetPlaybackHealthBaseline() {
        playbackHealthGraceUntilMs = SystemClock.elapsedRealtime() + PLAYBACK_HEALTH_GRACE_AFTER_LOAD_MS
    }

    private fun connectDanmaku() {
        messageClient?.close()
        messageClient = null
        val rid = realRoomId.takeIf { it > 0 } ?: return
        AppLog.i("LiveDanmaku", "connect room=$rid")

        messageClient =
            LiveMessageClient(
                roomId = rid,
                onDanmaku = { ev ->
                    runOnUiThread(
                        Runnable {
                            appendLiveDanmakuEvent(ev)
                        },
                    )
                },
                onSuperChat = { ev ->
                    runOnUiThread(
                        Runnable {
                            superChatOverlay.submit(ev)
                        },
                    )
                },
                onSuperChatDelete = { ids ->
                    runOnUiThread(
                        Runnable {
                            superChatOverlay.delete(ids)
                        },
                    )
                },
                onStatus = { msg ->
                    runOnUiThread(
                        Runnable {
                            AppLog.d("LiveWs", msg)
                        },
                    )
                },
            )

        lifecycleScope.launch {
            runCatching { messageClient?.connect() }
                .onFailure { AppLog.w("LiveWs", "connect failed", it) }
        }
    }

    private fun liveDanmakuPositionMs(): Long {
        val base = liveDanmakuBaseUptimeMs
        if (base <= 0L) return 0L
        val posMs = SystemClock.elapsedRealtime() - base
        return posMs.coerceIn(0L, Int.MAX_VALUE.toLong())
    }

    private fun liveDanmakuAppendTimeMs(): Int {
        val nowMs = liveDanmakuPositionMs().toInt()
        val lastMs = liveDanmakuLastAppendMs
        var safeMs = if (lastMs == Int.MIN_VALUE) nowMs else nowMs.coerceAtLeast(lastMs)
        // The danmaku engine drives rendering from a smooth playback clock which may run
        // ahead of the wall clock during live playback (e.g. media3 live catch-up speeds
        // the player up slightly). The engine never moves its clock backwards and drops
        // items older than now - MAX_CATCH_UP_LAG_MS as stale, so once the smooth clock
        // leads the wall clock, every incoming live danmaku would be silently discarded
        // with no way to recover. Align appended timestamps with the engine clock to
        // keep them inside the spawn window.
        val engineMs =
            runCatching { binding.danmakuView.currentPlaybackPositionMs() }
                .getOrDefault(0L)
                .coerceIn(0L, Int.MAX_VALUE.toLong())
                .toInt()
        if (engineMs > safeMs) safeMs = engineMs
        liveDanmakuLastAppendMs = safeMs
        return safeMs
    }

    private fun appendLiveDanmakuEvent(ev: LiveMessageClient.LiveDanmakuEvent) {
        if (player == null) return
        // The list keeps working even with on-screen danmaku disabled.
        recordLiveDanmaku(ev)
        if (!session.danmaku.enabled) return
        // Live-room chat messages (DANMU_MSG) are only floated as danmaku when the
        // user-enabled "直播间评论飘屏" toggle is on (弹幕列表照常记录，见上方 recordLiveDanmaku)。
        if (!BiliClient.prefs.liveCommentAsDanmaku) return
        val timeMs = liveDanmakuAppendTimeMs()

        val emoteUrls =
            if (!BiliClient.prefs.danmakuLiveRoomEmotes || ev.emoticons.isEmpty()) {
                emptyMap()
            } else {
                val map = HashMap<String, String>(ev.emoticons.size)
                ev.emoticons.forEach { emote ->
                    map[emote.text] = emote.url
                    // Warm the shared emote cache so the drawn comment shows the image right away.
                    EmoteBitmapLoader.prefetch(emote.url)
                }
                map
            }

        val d =
            Danmaku(
                timeMs = timeMs,
                mode = ev.mode,
                text = ev.text,
                color = ev.color,
                fontSize = 25,
                weight = 0,
                attr = 0,
                emoteUrls = emoteUrls,
            )
        val mode = d.mode
        val typeAllowed =
            when (mode) {
                4 -> session.danmaku.allowBottom
                5 -> session.danmaku.allowTop
                else -> session.danmaku.allowScroll
            }
        if (!session.danmaku.enabled || !typeAllowed) return
        if (!session.danmaku.allowColor) {
            val rgb = d.color and 0xFFFFFF
            if (rgb != 0 && rgb != 0xFFFFFF) return
        }
        val keywordRules = DanmakuKeywordFilter.rulesFromPrefs(BiliClient.prefs)
        if (keywordRules != null && DanmakuKeywordFilter.blocks(d.text, keywordRules)) {
            recordLiveKeywordBlocked()
            return
        }
        binding.danmakuView.appendDanmakus(listOf(d), maxItems = 2000, alreadySorted = true)
    }

    private fun recordLiveKeywordBlocked() {
        liveKeywordBlockedPending++
        if (!BiliClient.prefs.danmakuShieldStatsEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (now - liveKeywordStatsLastToastMs >= 5_000L) {
            AppToast.show(this, "已屏蔽弹幕 ${liveKeywordBlockedPending} 条")
            liveKeywordBlockedPending = 0
            liveKeywordStatsLastToastMs = now
        }
    }

    private fun loadInitialSuperChats(roomId: Long) {
        superChatLoadJob?.cancel()
        superChatLoadJob =
            lifecycleScope.launch {
                try {
                    val items =
                        BiliApi.liveSuperChats(roomId)
                            .sortedBy { it.startTimeSeconds ?: Long.MAX_VALUE }
                    items.forEach(superChatOverlay::submit)
                    AppLog.i("LiveSuperChat", "initial room=$roomId count=${items.size}")
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    AppLog.w("LiveSuperChat", "initial fetch failed room=$roomId", t)
                }
            }
    }

    private fun startTemporarySuperChatPreview() {
        if (!BuildConfig.DEBUG || !TEMPORARY_SUPER_CHAT_PREVIEW_ENABLED) return
        if (temporarySuperChatPreviewStarted) return
        temporarySuperChatPreviewStarted = true

        val nowSeconds = System.currentTimeMillis() / 1_000L
        temporarySuperChatPreviewItems(nowSeconds).forEach(superChatOverlay::submit)
        AppLog.i(
            "LiveSuperChat",
            "temporary preview queued count=5 danmakuEnabled=${session.danmaku.enabled}",
        )
    }

    private fun temporarySuperChatPreviewItems(nowSeconds: Long): List<LiveSuperChat> {
        fun preview(
            id: Long,
            user: String,
            price: Long,
            message: String,
            headerColor: String,
            bodyColor: String,
            priceColor: String,
            messageColor: String = "#FFFFFF",
        ) = LiveSuperChat(
            id = id,
            uid = 0L,
            userName = user,
            userFaceUrl = roomFace,
            userNameColor = "#4A4A4A",
            price = price,
            message = message,
            backgroundImageUrl = null,
            backgroundColor = headerColor,
            backgroundBottomColor = bodyColor,
            backgroundPriceColor = priceColor,
            messageFontColor = messageColor,
            startTimeSeconds = nowSeconds,
            endTimeSeconds = nowSeconds + TEMPORARY_SUPER_CHAT_EXPIRY_SECONDS,
            durationSeconds = TEMPORARY_SUPER_CHAT_DURATION_SECONDS,
        )

        return listOf(
            preview(
                id = -1L,
                user = "SC 预览 · 1/5",
                price = 30L,
                message = "第一条：短文本与基础蓝色样式。",
                headerColor = "#EDF5FF",
                bodyColor = "#2A60B2",
                priceColor = "#7497CD",
            ),
            preview(
                id = -2L,
                user = "SC 预览 · 2/5",
                price = 50L,
                message = "第二条：稍长一些的醒目留言，用来观察两行正文的间距和换行效果。",
                headerColor = "#E1F7FF",
                bodyColor = "#287D9B",
                priceColor = "#5B9CB5",
            ),
            preview(
                id = -3L,
                user = "SC 预览 · 3/5",
                price = 100L,
                message = "第三条：测试暖黄色价格档位，以及浅色头部中的昵称、金额对比度。",
                headerColor = "#FFF4D6",
                bodyColor = "#C88A1A",
                priceColor = "#B97B12",
            ),
            preview(
                id = -4L,
                user = "SC 预览 · 4/5",
                price = 500L,
                message = "第四条：这是更长的橙色 SC。它会继续走正式队列，验证卡片切换、正文最多四行以及底部控制栏出现时的避让位置。",
                headerColor = "#FFE8D5",
                bodyColor = "#D75A24",
                priceColor = "#C65324",
            ),
            preview(
                id = -5L,
                user = "SC 预览 · 5/5",
                price = 1_000L,
                message = "第五条：高金额红色样式，预览结束后会自动淡出。",
                headerColor = "#FFE1E6",
                bodyColor = "#A9233D",
                priceColor = "#C54C63",
            ),
        )
    }

    private fun showQualityDialog() {
        val play = lastPlay ?: run {
            AppToast.show(this, "暂无可用画质")
            return
        }
        val available = play.acceptQn.ifEmpty { play.qnDesc.keys.sortedDescending() }.distinct()
        if (available.isEmpty()) {
            AppToast.show(this, "暂无可用画质")
            return
        }
        val optionsAvailable = available.sortedWith(compareBy({ it != LIVE_QN_ORIGINAL }, { -it }))
        val options = optionsAvailable.map { q -> liveQnLabel(q, play) }
        val current = session.targetQn.takeIf { it > 0 } ?: play.currentQn
        val checked =
            optionsAvailable.indexOf(current).takeIf { it >= 0 }
                ?: optionsAvailable.indexOf(LIVE_QN_ORIGINAL).takeIf { it >= 0 }
                ?: 0
        AppPopup.singleChoice(
            context = this,
            title = "画质",
            items = options,
            checkedIndex = checked,
        ) { which, _ ->
            val picked = optionsAvailable.getOrNull(which) ?: return@singleChoice
            session = session.copy(targetQn = picked, lineOrder = 1, originFailCount = 0)
            resetPlaybackRecoveryState()
            refreshSettings()
            requestStreamReload(initial = false)
        }
    }

    private fun switchLineByChannel(delta: Int) {
        val lines = lastPlay?.lines.orEmpty()
        if (lines.size < 2) return
        val current = (session.lineOrder - 1).coerceIn(0, lines.lastIndex)
        val next = (current + delta + lines.size) % lines.size
        val picked = lines[next]
        session =
            if (isSignedLiveUrl(picked.url)) {
                session.copy(lineOrder = picked.order)
            } else {
                // Explicitly picking an origin line allows retrying origin mode.
                session.copy(lineOrder = picked.order, originFailCount = 0)
            }
        resetPlaybackRecoveryState()
        refreshSettings()
        requestStreamReload(initial = false)
        AppToast.show(this, "线路 ${picked.order} / 共 ${lines.size}")
    }

    private fun showLineDialog() {
        val play = lastPlay ?: run {
            AppToast.show(this, "暂无可用线路")
            return
        }
        val lines = play.lines
        if (lines.isEmpty()) {
            AppToast.show(this, "暂无可用线路")
            return
        }
        val options = lines.map { "线路 ${it.order}" }
        val checked = (session.lineOrder - 1).coerceIn(0, lines.size - 1)
        AppPopup.singleChoice(
            context = this,
            title = "线路",
            items = options,
            checkedIndex = checked,
        ) { which, _ ->
            val picked = lines.getOrNull(which) ?: return@singleChoice
            session =
                if (isSignedLiveUrl(picked.url)) {
                    session.copy(lineOrder = picked.order)
                } else {
                    // User explicitly chooses an origin line: allow retrying origin mode.
                    session.copy(lineOrder = picked.order, originFailCount = 0)
                }
            resetPlaybackRecoveryState()
            refreshSettings()
            requestStreamReload(initial = false)
        }
    }

    private fun updatePlayPauseIcon(isPlaying: Boolean) {
        val icon = if (isPlaying) blbl.cat3399.R.drawable.ic_player_pause else blbl.cat3399.R.drawable.ic_player_play
        binding.btnPlayPause.setImageResource(icon)
    }

    private fun playbackStateName(state: Int): String =
        when (state) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> state.toString()
        }

    private fun updateDanmakuButton() {
        binding.btnDanmaku.imageTintList = null
        binding.btnDanmaku.isSelected = session.danmaku.enabled
    }

    private fun updateDebugOverlay() {
        val enabled = session.debugEnabled
        binding.tvDebug.visibility = if (enabled) View.VISIBLE else View.GONE
        binding.danmakuView.setDebugEnabled(enabled)
        debugJob?.cancel()
        if (!enabled) return
        val engine = player ?: return
        debugJob =
            lifecycleScope.launch {
                while (isActive) {
                    binding.tvDebug.text =
                        when (engine) {
                            is ExoPlayerEngine -> buildExoDebugText(engine.exoPlayer)
                            is IjkPlayerEngine -> buildIjkDebugText(engine)
                            else -> "-"
                        }
                    delay(500)
                }
            }
    }

    private fun buildExoDebugText(exo: ExoPlayer): String {
        updateDebugVideoStatsFromCounters(exo)
        val trackFormat = pickSelectedVideoFormat(exo)
        val trackBitrate =
            trackFormat
                ?.let { format ->
                    format.averageBitrate.takeIf { it > 0 }
                        ?: format.bitrate.takeIf { it > 0 }
                        ?: format.peakBitrate.takeIf { it > 0 }
                }?.toLong()
        val brBps = liveHlsDebugInfo?.recentBitrateBps?.takeIf { it > 0L } ?: trackBitrate
        val state =
            when (exo.playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> exo.playbackState.toString()
            }
        return buildString {
            appendLiveDebugHeader(this, state = state, isPlaying = exo.isPlaying, playWhenReady = exo.playWhenReady)
            append("pos=").append(exo.currentPosition).append("ms")
            append(" buf=").append(exo.bufferedPosition).append("ms")
            append(" spd=").append(String.format(Locale.US, "%.2f", exo.playbackParameters.speed))
            append('\n')

            append("res=").append(buildDebugResolutionText(exo, trackFormat))
            append(" fps=").append(formatDebugFps(debug.renderFps) ?: formatDebugFps(debug.videoInputFps ?: trackFormat?.frameRate) ?: "-")
            if (debug.renderFps != null) {
                (debug.videoInputFps ?: trackFormat?.frameRate)?.takeIf { it > 0f }?.let { sourceFps ->
                    append('/').append(formatDebugFps(sourceFps))
                }
            }
            append(" br=").append(formatBitrateKbps(brBps))
            appendCdnHostLine(this)

            buildDebugDisplayText()?.let { disp ->
                append("disp=").append(disp)
                append('\n')
            }

            append("decoder=").append(shortenDebugValue(debug.videoDecoderName ?: "-", maxChars = 64))
            append(" drop=").append(debug.droppedFramesTotal)
            debug.droppedFramesPerSecond?.let { rate ->
                append("(+").append(String.format(Locale.US, "%.1f", rate)).append("/s)")
            }
            append(" rebuffer=").append(debug.rebufferCount)
            liveLagMs?.let { lagMs ->
                append(" lag=").append(String.format(Locale.US, "%.1fs", lagMs / 1000f))
            }
            append('\n')

            appendLiveHlsDebug(this)
            appendDanmakuDebug(this)
        }
    }

    private fun buildIjkDebugText(engine: IjkPlayerEngine): String {
        val snap = engine.debugSnapshot()
        val state =
            when (snap.playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> snap.playbackState.toString()
            }
        val resolution =
            if ((snap.videoWidth ?: 0) > 0 && (snap.videoHeight ?: 0) > 0) {
                "${snap.videoWidth}x${snap.videoHeight}"
            } else {
                "-"
            }
        val decoder =
            when (snap.videoDecoder) {
                tv.danmaku.ijk.media.player.IjkMediaPlayer.FFP_PROPV_DECODER_MEDIACODEC -> "MediaCodec"
                tv.danmaku.ijk.media.player.IjkMediaPlayer.FFP_PROPV_DECODER_AVCODEC -> "avcodec"
                else -> "-"
            }
        return buildString {
            appendLiveDebugHeader(this, state = state, isPlaying = snap.isPlaying, playWhenReady = snap.playWhenReady)
            append("pos=").append(snap.positionMs).append("ms")
            append(" buf=").append(snap.bufferedPositionMs).append("ms")
            append(" spd=").append(String.format(Locale.US, "%.2f", snap.playbackSpeed))
            append('\n')

            append("res=").append(resolution)
            append(" fps=").append(formatDebugFps(snap.fpsOutput ?: snap.fpsDecode) ?: "-")
            append(" br=").append(formatBitrateKbps(snap.bitRate.takeIf { it > 0L }))
            appendCdnHostLine(this)

            buildDebugDisplayText()?.let { disp ->
                append("disp=").append(disp)
                append('\n')
            }

            append("decoder=").append(decoder)
            if (snap.tcpSpeed > 0L) {
                append(" net=").append(String.format(Locale.US, "%.2f", snap.tcpSpeed * 8.0 / 1_000_000.0)).append("Mbps")
            }
            append(" vCache=").append(snap.videoCachedDurationMs.coerceAtLeast(0L)).append("ms")
            append(" aCache=").append(snap.audioCachedDurationMs.coerceAtLeast(0L)).append("ms")
            liveLagMs?.let { lagMs ->
                append(" lag=").append(String.format(Locale.US, "%.1fs", lagMs / 1000f))
            }
            append('\n')

            appendDanmakuDebug(this)
        }
    }

    private fun appendLiveDebugHeader(sb: StringBuilder, state: String, isPlaying: Boolean, playWhenReady: Boolean) {
        val play = lastPlay
        sb.append("room=").append(realRoomId)
        sb.append(" qn=").append(play?.currentQn ?: 0)
        sb.append(" line=").append(session.lineOrder)
        sb.append(" fmt=").append(liveStreamFormat)
        sb.append(" state=").append(state)
        sb.append(" playing=").append(isPlaying)
        sb.append(" pwr=").append(playWhenReady)
        sb.append('\n')
    }

    /** Which transport the current url uses; the HLS-only diagnostics are meaningless otherwise. */
    private fun liveStreamFormatOf(url: String): String {
        val path = url.substringBefore('?').trim().lowercase(Locale.US)
        return when {
            path.endsWith(".m3u8") -> "hls"
            path.endsWith(".flv") -> "flv"
            path.endsWith(".m4s") || path.endsWith(".mp4") -> "fmp4"
            else -> path.substringAfterLast('.', "stream")
        }
    }

    private fun appendCdnHostLine(sb: StringBuilder) {
        val cdnHost = debug.videoTransferHost?.trim().takeIf { !it.isNullOrBlank() } ?: debug.cdnHost?.trim().takeIf { !it.isNullOrBlank() } ?: "-"
        if (cdnHost.length <= 42) {
            sb.append(" cdn=").append(cdnHost)
            sb.append('\n')
        } else {
            sb.append('\n')
            sb.append("cdn=").append(cdnHost)
            sb.append('\n')
        }
    }

    private fun appendLiveHlsDebug(sb: StringBuilder) {
        val info = liveHlsDebugInfo ?: return
        sb.append("hls=")
        var hasField = false
        info.lastSegmentSequence?.let {
            sb.append("seq=").append(it)
            hasField = true
        } ?: info.mediaSequence?.let {
            sb.append("seq=").append(it)
            hasField = true
        }
        info.targetDurationSec?.let {
            if (hasField) sb.append(' ')
            sb.append("td=").append(formatDebugSeconds(it)).append('s')
            hasField = true
        }
        info.lastSegmentUri?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let {
            if (hasField) sb.append(' ')
            sb.append("seg=").append(shortenDebugValue(it, maxChars = 24))
            hasField = true
        }
        if (info.segmentCount > 0) {
            if (hasField) sb.append(' ')
            sb.append("win=").append(info.segmentCount)
            hasField = true
        }
        if (!hasField) sb.append('-')
        sb.append('\n')

        if (!info.lastAuxRaw.isNullOrBlank()) {
            sb.append("aux=").append(shortenDebugValue(info.lastAuxRaw, maxChars = 48)).append('\n')
        }
        if (!info.mapUri.isNullOrBlank()) {
            sb.append("map=").append(shortenDebugValue(info.mapUri.substringAfterLast('/'), maxChars = 32)).append('\n')
        }
    }

    private fun appendDanmakuDebug(sb: StringBuilder) {
        runCatching { binding.danmakuView.getDebugStats() }.getOrNull()?.let { dm ->
            sb.append("dm=").append(if (dm.configEnabled) "on" else "off")
            sb.append(" fps=").append(String.format(Locale.US, "%.1f", dm.drawFps))
            sb.append(" act=").append(dm.lastFrameActive)
            sb.append(" pend=").append(dm.lastFramePending)
            sb.append(" hit=").append(dm.lastFrameCachedDrawn).append('/').append(dm.lastFrameActive)
            sb.append(" fb=").append(dm.lastFrameFallbackDrawn)
            sb.append(" q=").append(dm.queueDepth)
            if (dm.invalidateFull) {
                sb.append(" inv=full")
            } else {
                sb.append(" inv=").append(dm.invalidateTopPx).append('-').append(dm.invalidateBottomPx)
            }
        }
    }

    private fun reportLiveRoomEntry(roomId: Long) {
        if (roomId <= 0L || lastLiveStatus != 1) return
        if (liveEntryReportedRoomId == roomId) return
        liveEntryReportedRoomId = roomId
        lifecycleScope.launch {
            runCatching { BiliApi.liveRoomEntryAction(roomId) }
                .onSuccess { AppLog.d("LiveReport", "entry ok room=$roomId") }
                .onFailure { t ->
                    if (t is CancellationException) throw t
                    if (liveEntryReportedRoomId == roomId) liveEntryReportedRoomId = 0L
                    AppLog.w("LiveReport", "entry failed room=$roomId", t)
                }
        }
    }

    private fun updateDebugVideoStatsFromCounters(exo: ExoPlayer) {
        val nowMs = SystemClock.elapsedRealtime()
        val counters = exo.videoDecoderCounters ?: return
        counters.ensureUpdated()
        val dropped = counters.droppedBufferCount.toLong()
        debug.droppedFramesTotal = maxOf(debug.droppedFramesTotal, dropped)
        val lastDropped = debug.droppedFramesLastCount
        val lastDroppedAt = debug.droppedFramesLastAtMs
        if (lastDropped != null && lastDroppedAt != null) {
            val deltaMs = nowMs - lastDroppedAt
            if (deltaMs in 1..10_000L) {
                val instant = (dropped - lastDropped).coerceAtLeast(0L) * 1000f / deltaMs.toFloat()
                debug.droppedFramesPerSecond =
                    debug.droppedFramesPerSecond?.let { it * 0.6f + instant * 0.4f } ?: instant
            }
        }
        debug.droppedFramesLastCount = dropped
        debug.droppedFramesLastAtMs = nowMs

        val count = counters.renderedOutputBufferCount
        val lastCount = debug.renderedFramesLastCount
        val lastAt = debug.renderedFramesLastAtMs
        debug.renderedFramesLastCount = count
        debug.renderedFramesLastAtMs = nowMs

        if (lastCount == null || lastAt == null) return
        val deltaMs = nowMs - lastAt
        val deltaFrames = count - lastCount
        if (deltaMs <= 0L || deltaMs > 10_000L) return
        if (deltaFrames <= 0) return
        val instantFps = (deltaFrames * 1000f) / deltaMs.toFloat()
        debug.renderFps = debug.renderFps?.let { it * 0.7f + instantFps * 0.3f } ?: instantFps
    }

    private fun buildDebugResolutionText(exo: ExoPlayer, trackFormat: Format?): String {
        val videoSize = exo.videoSize
        val width = videoSize.width.takeIf { it > 0 } ?: debug.videoInputWidth ?: 0
        val height = videoSize.height.takeIf { it > 0 } ?: debug.videoInputHeight ?: 0
        if (width > 0 && height > 0) return "${width}x${height}"
        val trackWidth = trackFormat?.width?.takeIf { it > 0 } ?: 0
        val trackHeight = trackFormat?.height?.takeIf { it > 0 } ?: 0
        return if (trackWidth > 0 && trackHeight > 0) "${trackWidth}x${trackHeight}" else "-"
    }

    private fun pickSelectedVideoFormat(exo: ExoPlayer): Format? {
        val tracks = exo.currentTracks
        for (group in tracks.groups) {
            if (!group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val format = group.getTrackFormat(i)
                val mime = format.sampleMimeType ?: ""
                if (mime.startsWith("video/")) return format
            }
        }
        return null
    }

    private fun formatDebugFps(fps: Float?): String? {
        val value = fps?.takeIf { it > 0f } ?: return null
        val rounded = value.roundToInt().toFloat()
        return if (abs(value - rounded) < 0.05f) rounded.toInt().toString() else String.format(Locale.US, "%.1f", value)
    }

    private fun formatDebugSeconds(seconds: Double): String {
        val rounded = seconds.roundToInt().toDouble()
        return if (abs(seconds - rounded) < 0.01) rounded.toInt().toString() else String.format(Locale.US, "%.2f", seconds)
    }

    private fun formatBitrateKbps(bps: Long?): String {
        val value = bps?.takeIf { it > 0L } ?: return "-"
        return String.format(Locale.US, "%.1fkbps", value / 1000.0)
    }

    private fun shortenDebugValue(value: String, maxChars: Int): String {
        val text = value.trim()
        if (text.length <= maxChars) return text
        return text.take(maxChars - 1) + "…"
    }

    private fun buildDebugDisplayText(): String? {
        val display = binding.root.display ?: return null
        val hz = display.refreshRate.takeIf { it > 0f }
        if (Build.VERSION.SDK_INT < 23) {
            return hz?.let { String.format(Locale.US, "%.0fHz", it) } ?: "-"
        }
        val mode = display.mode
        val w = mode.physicalWidth.takeIf { it > 0 } ?: 0
        val h = mode.physicalHeight.takeIf { it > 0 } ?: 0
        val mhz = mode.refreshRate.takeIf { it > 0f } ?: hz
        val hzText = mhz?.let { String.format(Locale.US, "%.0fHz", it) } ?: "-"
        if (w <= 0 || h <= 0) return hzText
        return "${w}x${h}@${hzText}"
    }

    private fun liveQnLabel(qn: Int, play: BiliApi.LivePlayUrl?): String {
        val fromApi = play?.qnDesc?.get(qn)?.takeIf { it.isNotBlank() }
        if (fromApi != null) return fromApi
        return when (qn) {
            30000 -> "杜比"
            20000 -> "4K"
            10000 -> "原画"
            400 -> "蓝光"
            250 -> "超清"
            150 -> "高清"
            80 -> "流畅"
            else -> qn.toString()
        }
    }

    internal fun LiveSession.toEngineSwitchJsonString(): String {
        return JSONObject().apply {
            put("v", 1)
            put("engineKind", engineKind.prefValue)
            put("videoFillMode", videoFillMode.prefValue)
            put("targetQn", targetQn)
            put("lineOrder", lineOrder)
            put("originFailCount", originFailCount)
            put("streamMode", streamMode.name)
            put("highBitrateEnabled", streamMode == BiliApi.LiveStreamMode.ORIGIN_FIRST)
            put("danmakuEnabled", danmaku.enabled)
            put("danmakuOpacity", danmaku.opacity.toDouble())
            put("danmakuTextSizeSp", danmaku.textSizeSp.toDouble())
            put("danmakuFontWeight", danmaku.fontWeight.prefValue)
            put("danmakuStrokeWidthPx", danmaku.strokeWidthPx)
            put("danmakuSpeedLevel", danmaku.speedLevel)
            put("danmakuArea", danmaku.area.toDouble())
            put("danmakuLaneDensity", danmaku.laneDensity.prefValue)
            put("debugEnabled", debugEnabled)
        }.toString()
    }

    internal fun LiveSession.restoreFromEngineSwitchJsonString(raw: String): LiveSession {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return this

        fun optFloat(key: String, fallback: Float): Float {
            val value = obj.optDouble(key, fallback.toDouble()).toFloat()
            if (!value.isFinite()) return fallback
            return value
        }

        fun optInt(key: String, fallback: Int): Int {
            return obj.optInt(key, fallback)
        }

        fun normalizeDanmakuStrokeWidthPx(value: Int): Int {
            return when {
                value <= 1 -> 0
                value <= 3 -> 2
                value <= 5 -> 4
                else -> 6
            }
        }

        val restoredEngineKind = PlayerEngineKind.fromPrefValue(obj.optString("engineKind", engineKind.prefValue))
        val restoredTargetQn = optInt("targetQn", targetQn).takeIf { it > 0 } ?: targetQn
        val restoredLineOrder = optInt("lineOrder", lineOrder).takeIf { it > 0 } ?: lineOrder
        val restoredOriginFailCount = optInt("originFailCount", originFailCount).coerceAtLeast(0)
        val legacyHighBitrate =
            if (obj.has("highBitrateEnabled") && obj.optBoolean("highBitrateEnabled", false)) {
                BiliApi.LiveStreamMode.ORIGIN_FIRST
            } else {
                null
            }
        val restoredStreamMode =
            BiliApi.LiveStreamMode.values().firstOrNull { it.name == obj.optString("streamMode") }
                ?: legacyHighBitrate
                ?: streamMode
        val restoredDanmakuEnabled = obj.optBoolean("danmakuEnabled", danmaku.enabled)
        val restoredDanmakuOpacity = optFloat("danmakuOpacity", danmaku.opacity).coerceIn(0.05f, 1.0f)
        val restoredDanmakuTextSizeSp = optFloat("danmakuTextSizeSp", danmaku.textSizeSp).coerceIn(10f, 60f)
        val restoredDanmakuFontWeight = DanmakuFontWeight.fromPrefValue(obj.optString("danmakuFontWeight", danmaku.fontWeight.prefValue))
        val restoredDanmakuStrokeWidthPx = normalizeDanmakuStrokeWidthPx(optInt("danmakuStrokeWidthPx", danmaku.strokeWidthPx))
        val restoredDanmakuSpeedLevel = optInt("danmakuSpeedLevel", danmaku.speedLevel).coerceIn(1, 10)
        val restoredDanmakuArea = AppPrefs.normalizeLegacyDanmakuAreaCompat(optFloat("danmakuArea", danmaku.area))
        val restoredDanmakuLaneDensity = DanmakuLaneDensity.fromPrefValue(obj.optString("danmakuLaneDensity", danmaku.laneDensity.prefValue))
        val restoredDebugEnabled = obj.optBoolean("debugEnabled", debugEnabled)

        return copy(
            engineKind = restoredEngineKind,
            videoFillMode = VideoFillMode.fromPrefValue(obj.optString("videoFillMode", videoFillMode.prefValue)),
            targetQn = restoredTargetQn,
            lineOrder = restoredLineOrder,
            originFailCount = restoredOriginFailCount,
            streamMode = restoredStreamMode,
            danmaku =
                danmaku.copy(
                    enabled = restoredDanmakuEnabled,
                    opacity = restoredDanmakuOpacity,
                    textSizeSp = restoredDanmakuTextSizeSp,
                    fontWeight = restoredDanmakuFontWeight,
                    strokeWidthPx = restoredDanmakuStrokeWidthPx,
                    speedLevel = restoredDanmakuSpeedLevel,
                    area = restoredDanmakuArea,
                    laneDensity = restoredDanmakuLaneDensity,
                ),
            debugEnabled = restoredDebugEnabled,
        )
    }

    internal data class LiveSession(
        val videoFillMode: VideoFillMode = VideoFillMode.fromPrefValue(BiliClient.prefs.playerVideoFillMode),
        val engineKind: PlayerEngineKind = PlayerEngineKind.fromPrefValue(BiliClient.prefs.playerEngineKind),
        val targetQn: Int = LIVE_QN_ORIGINAL,
        val lineOrder: Int = 1,
        val originFailCount: Int = 0,
        val streamMode: BiliApi.LiveStreamMode =
            BiliApi.LiveStreamMode.values().firstOrNull { it.name == BiliClient.prefs.liveStreamMode }
                ?: BiliApi.LiveStreamMode.SIGNED_FLV_FIRST,
        val danmaku: DanmakuSessionSettings =
            DanmakuSessionSettings(
                enabled = BiliClient.prefs.danmakuEnabled,
                opacity = BiliClient.prefs.danmakuOpacity,
                textSizeSp = BiliClient.prefs.danmakuTextSizeSp,
                fontWeight = DanmakuFontWeight.fromPrefValue(BiliClient.prefs.danmakuFontWeight),
                strokeWidthPx = BiliClient.prefs.danmakuStrokeWidthPx,
                speedLevel = BiliClient.prefs.danmakuSpeed,
                area = BiliClient.prefs.danmakuArea,
                laneDensity = DanmakuLaneDensity.fromPrefValue(BiliClient.prefs.danmakuLaneDensity),
                allowScroll = BiliClient.prefs.danmakuAllowScroll,
                allowTop = BiliClient.prefs.danmakuAllowTop,
                allowBottom = BiliClient.prefs.danmakuAllowBottom,
                allowColor = BiliClient.prefs.danmakuAllowColor,
            ),
        val debugEnabled: Boolean = BiliClient.prefs.playerDebugEnabled,
    )

    companion object {
        const val EXTRA_ROOM_ID = "room_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_UNAME = "uname"
        const val EXTRA_COVER = "cover"
        private const val EXTRA_RESUME_PLAY_WHEN_READY = "resume_play_when_ready"

        private const val EXTRA_ENGINE_SWITCH_SESSION_JSON = "engine_switch_session_json"
        private const val LIVE_QN_ORIGINAL = 10_000

        private const val AUTO_HIDE_MS = 4_000L
        private const val LIVE_DANMAKU_HISTORY_MAX = 300
        private const val DANMAKU_LIST_SCROLL_STEP_DP = 64f
        private const val SEEK_HINT_HIDE_DELAY_MS = 900L
        // Temporary visual review hook. Remove after the SuperChat design is approved.
        private const val TEMPORARY_SUPER_CHAT_PREVIEW_ENABLED = false
        private const val TEMPORARY_SUPER_CHAT_DURATION_SECONDS = 5L
        private const val TEMPORARY_SUPER_CHAT_EXPIRY_SECONDS = 5 * 60L
        private const val BACK_DOUBLE_PRESS_WINDOW_MS = 2_500L
        private const val AUTO_RECONNECT_MAX_ATTEMPTS = 10
        private const val AUTO_RECONNECT_MAX_DELAY_MS = 30_000L
        private const val AUTO_RECONNECT_RESET_AFTER_STABLE_PLAYBACK_MS = 30_000L
        private const val PLAYBACK_HEALTH_SAMPLE_INTERVAL_MS = 1_000L
        private const val PLAYBACK_STALL_TIMEOUT_MS = 12_000L
        private const val PLAYBACK_HEALTH_GRACE_AFTER_LOAD_MS = 15_000L
        private const val OFFLINE_CHECKS_BEFORE_END = 2
        private const val PLAYLIST_STALL_SEGMENTS = 4L
        private const val PLAYLIST_STALL_MIN_MS = 10_000L
        private const val STALE_EDGE_REGRESSION_SEGMENTS = 2L
        private const val LIVE_SEGMENT_MS_MIN = 300L
        private const val LIVE_SEGMENT_MS_MAX = 20_000L
        private const val LIVE_LAG_CATCH_UP_MS = 20_000L
        private const val LIVE_LAG_CATCH_UP_COOLDOWN_MS = 30_000L
        private const val LIVE_LAG_MAX_VALID_MS = 300_000L
        private const val PROGRESSIVE_LAG_CATCH_UP_MS = 10_000L
        private const val PROGRESSIVE_LAG_CATCH_UP_CUSHION_MS = 2_000L
        private const val PROGRESSIVE_LAG_CATCH_UP_COOLDOWN_MS = 20_000L
        private const val REBUFFER_STORM_WINDOW_MS = 20_000L
        private const val REBUFFER_STORM_COUNT = 4
        private const val REBUFFER_STORM_SWITCH_WINDOW_MS = 120_000L
        private const val REBUFFER_STORM_MAX_SWITCHES = 3
        private const val ORIGIN_FAIL_BEFORE_SIGNED = 5
        private const val BEHIND_LIVE_WINDOW_RECOVER_WINDOW_MS = 15_000L
        private const val BEHIND_LIVE_WINDOW_RECOVER_MIN_INTERVAL_MS = 1_200L
        private const val BEHIND_LIVE_WINDOW_MAX_RECOVERS = 2
    }
}
