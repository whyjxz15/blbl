package blbl.cat3399.feature.settings

import android.os.Build
import android.view.KeyEvent
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.BuildConfig
import blbl.cat3399.R
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.PlayerHoldSpeedModes
import blbl.cat3399.core.prefs.VideoFillMode
import blbl.cat3399.core.ui.FocusTreeUtils
import blbl.cat3399.core.ui.requestFocusAdapterPositionReliable
import blbl.cat3399.databinding.ActivitySettingsBinding
import blbl.cat3399.feature.player.AudioBalanceLevel
import blbl.cat3399.feature.player.engine.IjkPlayerPlugin

class SettingsRenderer(
    private val activity: SettingsActivity,
    private val binding: ActivitySettingsBinding,
    private val state: SettingsState,
    private val sections: List<String>,
    private val leftAdapter: SettingsLeftAdapter,
    private val rightAdapter: SettingsEntryAdapter,
    private val onSectionShown: (String) -> Unit,
) {
    private var focusListener: android.view.ViewTreeObserver.OnGlobalFocusChangeListener? = null
    private val deviceCodecSupportValue: String by lazy { SettingsText.hardDecoderSupportText() }

    fun installFocusListener() {
        if (focusListener != null) return
        focusListener =
            android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
                if (newFocus == null) return@OnGlobalFocusChangeListener
                when {
                    newFocus == binding.btnBack -> {
                        state.focusRequestToken++
                        state.pendingRestoreRightId = null
                        state.pendingRestoreBack = false
                    }

                    FocusTreeUtils.isDescendantOf(newFocus, binding.recyclerLeft) -> {
                        state.focusRequestToken++
                        state.pendingRestoreRightId = null
                        val holder = binding.recyclerLeft.findContainingViewHolder(newFocus) ?: return@OnGlobalFocusChangeListener
                        val pos =
                            holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }
                                ?: return@OnGlobalFocusChangeListener
                        state.lastFocusedLeftIndex = pos
                        if (state.pendingRestoreLeftIndex == pos) state.pendingRestoreLeftIndex = null
                    }

                    FocusTreeUtils.isDescendantOf(newFocus, binding.recyclerRight) -> {
                        val itemView = binding.recyclerRight.findContainingItemView(newFocus) ?: newFocus
                        val id = itemView.tag as? SettingId
                        if (id != null && rightAdapter.indexOfId(id) != RecyclerView.NO_POSITION) {
                            state.focusRequestToken++
                            state.rememberFocusedRightId(id)
                            state.pendingRestoreRightId = null
                        }
                    }
                }
            }.also { binding.root.viewTreeObserver.addOnGlobalFocusChangeListener(it) }
    }

    fun uninstallFocusListener() {
        focusListener?.let { binding.root.viewTreeObserver.removeOnGlobalFocusChangeListener(it) }
        focusListener = null
    }

    fun showSection(index: Int, keepScroll: Boolean = index == state.currentSectionIndex, focusId: SettingId? = null) {
        state.focusRequestToken++
        val lm = binding.recyclerRight.layoutManager as? LinearLayoutManager
        val scrollAnchor =
            if (keepScroll && lm != null) {
                val firstVisible = lm.findFirstVisibleItemPosition()
                if (firstVisible != RecyclerView.NO_POSITION) {
                    val anchorView = lm.findViewByPosition(firstVisible) ?: binding.recyclerRight.getChildAt(0)
                    if (anchorView != null) {
                        val anchorPos =
                            binding.recyclerRight.getChildAdapterPosition(anchorView).takeIf { it != RecyclerView.NO_POSITION }
                                ?: firstVisible
                        val anchorOffset = lm.getDecoratedTop(anchorView) - binding.recyclerRight.paddingTop
                        anchorPos to anchorOffset
                    } else {
                        null
                    }
                } else {
                    null
                }
            } else {
                null
            }

        state.currentSectionIndex = index
        if (index in 0 until leftAdapter.itemCount) {
            state.lastFocusedLeftIndex = index
            leftAdapter.setSelected(index)
        }
        val sectionName = sections.getOrNull(index)
        val entries = buildEntriesForSection(sectionName)
        rightAdapter.submit(entries)
        onSectionShown(sectionName.orEmpty())

        state.pendingRestoreRightId = focusId
        val token = ++state.sectionRenderToken
        binding.recyclerRight.post {
            if (token != state.sectionRenderToken) return@post
            if (keepScroll && lm != null) {
                scrollAnchor?.let { (position, offset) ->
                    lm.scrollToPositionWithOffset(position, offset)
                }
            }
            restorePendingFocus()
        }
    }

    fun refreshSection(focusId: SettingId? = null) {
        showSection(state.currentSectionIndex, focusId = focusId)
    }

    fun refreshAboutSectionKeepPosition() {
        if (sections.getOrNull(state.currentSectionIndex) != "关于应用") return
        showSection(
            state.currentSectionIndex,
            keepScroll = true,
            focusId = state.lastFocusedRightIdForCurrentSection(),
        )
    }

    fun ensureInitialFocus() {
        if (activity.currentFocus != null) return
        if (restorePendingFocus()) return
        focusLeftAt(state.lastFocusedLeftIndex.coerceAtLeast(0))
    }

    fun restorePendingFocus(): Boolean {
        if (state.pendingRestoreBack) {
            state.pendingRestoreBack = false
            binding.btnBack.requestFocus()
            return true
        }

        state.pendingRestoreRightId?.let { pendingRightId ->
            if (focusRightById(pendingRightId)) return true
            state.pendingRestoreRightId = null
        }

        val currentFocus = activity.currentFocus
        if (currentFocus?.isAttachedToWindow == true) {
            when {
                currentFocus == binding.btnBack -> return true
                FocusTreeUtils.isDescendantOf(currentFocus, binding.recyclerLeft) -> return true
                FocusTreeUtils.isDescendantOf(currentFocus, binding.recyclerRight) -> return true
            }
        }

        val rightId = state.lastFocusedRightIdForCurrentSection()
        if (rightId != null) {
            if (focusRightById(rightId)) return true
        }

        val leftIndex = state.pendingRestoreLeftIndex ?: state.lastFocusedLeftIndex
        if (focusLeftAt(leftIndex)) {
            return true
        }

        binding.btnBack.requestFocus()
        return true
    }

    fun focusActiveSectionTab(): Boolean {
        val count = leftAdapter.itemCount
        if (count <= 0) return false
        val safeIndex =
            state.currentSectionIndex.takeIf { it in 0 until count }
                ?: state.lastFocusedLeftIndex.takeIf { it in 0 until count }
                ?: 0
        return focusLeftAt(safeIndex)
    }

    fun focusLastSectionTab(): Boolean {
        val count = leftAdapter.itemCount
        if (count <= 0) return false
        val safeIndex =
            state.lastFocusedLeftIndex.takeIf { it in 0 until count }
                ?: state.currentSectionIndex.takeIf { it in 0 until count }
                ?: 0
        return focusLeftAt(safeIndex)
    }

    fun focusActiveSectionContent(): Boolean {
        if (state.currentSectionIndex !in 0 until leftAdapter.itemCount) return false
        if (rightAdapter.itemCount <= 0) return false

        val rememberedId = state.lastFocusedRightIdForCurrentSection()
        val targetPosition =
            rememberedId
                ?.let(rightAdapter::indexOfId)
                ?.takeIf { it != RecyclerView.NO_POSITION }
                ?: 0
        val targetId = rightAdapter.idAt(targetPosition) ?: return false
        state.pendingRestoreRightId = targetId
        return focusRightById(targetId)
    }

    fun isNavKey(keyCode: Int): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_TAB,
            -> true

            else -> false
        }
    }

    internal fun buildEntriesForSection(sectionName: String?): List<SettingEntry> {
        val prefs = BiliClient.prefs
        return when (sectionName) {
            "通用设置" ->
                listOf(
                    SettingEntry(SettingId.ImageQuality, "图片质量", prefs.imageQuality, null),
                    SettingEntry(SettingId.ThemePreset, "主题", SettingsText.themePresetText(prefs.themePreset), null),
                    SettingEntry(SettingId.ApiSource, "接口类别", SettingsText.apiSourceText(prefs.apiSource), null),
                    SettingEntry(SettingId.ToastShowAppIcon, "提示条图标", if (prefs.toastShowAppIcon) "开" else "关", "弹出提示左侧的应用小图标"),
                    SettingEntry(SettingId.UserAgent, "User-Agent", prefs.userAgent.take(60), null),
                    SettingEntry(SettingId.Ipv4OnlyEnabled, "仅使用 IPv4", if (prefs.ipv4OnlyEnabled) "开" else "关", null),
                    SettingEntry(SettingId.GaiaVgate, "风控验证", gaiaVgateStatusText(), "播放被拦截后可在此手动完成人机验证"),
                    SettingEntry(SettingId.ResetDeviceFingerprint, "重置设备指纹", "", "播放被限速（持续卡顿、网速只有几十 KB）时重置本机指纹"),
                    SettingEntry(SettingId.ClearCache, "清理缓存", cacheSizeText(), null),
                    SettingEntry(SettingId.ConfigTransfer, "导入/导出配置", "打开", null),
                    SettingEntry(SettingId.LanConfigTransfer, "局域网导入/导出配置", "打开", "同一 WiFi 下用手机或电脑扫码传配置文件，电视上没有文件选择器时用"),
                    SettingEntry(SettingId.ClearLogin, "清除登录", loginStatusText(), null),
                    SettingEntry(SettingId.GlobalBlacklistEnabled, "全站拉黑", if (prefs.globalBlacklistEnabled) "开" else "关", "屏蔽黑名单UP主在推荐/热点/动态中的视频"),
                    SettingEntry(SettingId.ContentFilterEnabled, "推荐页内容过滤", if (prefs.contentFilterEnabled) "开" else "关", "按下面的标题词/正则/最低播放/最低弹幕过滤推荐视频"),
                    SettingEntry(SettingId.ContentFilterKeywords, "过滤·标题词", "${prefs.contentFilterKeywords.lines().count { it.isNotBlank() }} 条", "每行一个关键词，标题包含即过滤（不区分大小写）"),
                    SettingEntry(SettingId.ContentFilterRegex, "过滤·正则", "${prefs.contentFilterRegex.lines().count { it.isNotBlank() }} 条", "每行一条正则表达式，匹配标题即过滤；非法正则会被跳过"),
                    SettingEntry(SettingId.ContentFilterMinPlayCount, "过滤·最低播放", if (prefs.contentFilterMinPlayCount > 0) prefs.contentFilterMinPlayCount.toString() else "不限", "播放量低于该值的推荐视频被过滤，0=不限"),
                    SettingEntry(SettingId.ContentFilterMinDanmaku, "过滤·最低弹幕", if (prefs.contentFilterMinDanmaku > 0) prefs.contentFilterMinDanmaku.toString() else "不限", "弹幕数低于该值的推荐视频被过滤，0=不限"),
                    SettingEntry(SettingId.SleepTimerMinutes, "定时关闭", sleepTimerText(prefs.sleepTimerMinutes), "到点后停止播放并退出，仅生效一次"),
                    SettingEntry(SettingId.StartupPassword, "开机密码", if (prefs.startupPassword.isBlank()) "未设置" else "已设置", null),
                    SettingEntry(SettingId.PlayerSpeedFollowUp, "默认倍速跟随UP", if (prefs.playerSpeedFollowUp) "按UP" else String.format(java.util.Locale.US, "%.2fx", prefs.playerSpeed), null),
                )

            "页面设置" ->
                listOf(
                    SettingEntry(SettingId.StartupPage, "启动页面", SettingsText.startupPageText(activity, prefs.startupPage), null),
                    SettingEntry(SettingId.GridSpanCount, "每行卡片数量", SettingsText.gridSpanText(prefs.gridSpanCount), null),
                    SettingEntry(
                        SettingId.DynamicGridSpanCount,
                        "动态页每行卡片数量",
                        SettingsText.gridSpanText(prefs.dynamicGridSpanCount),
                        null,
                    ),
                    SettingEntry(SettingId.PgcGridSpanCount, "番剧/电视剧每行卡片数量", SettingsText.gridSpanText(prefs.pgcGridSpanCount), null),
                    SettingEntry(SettingId.UiScaleFactor, "界面大小", SettingsText.uiScaleFactorText(prefs.uiScaleFactor), null),
                    SettingEntry(SettingId.FullscreenEnabled, "全屏显示", if (prefs.fullscreenEnabled) "开" else "关", null),
                    SettingEntry(SettingId.AvoidDisplayCutout, "避开挖孔/圆角区域", if (prefs.avoidDisplayCutout) "开" else "关", null),
                    SettingEntry(SettingId.TabSwitchFollowsFocus, "标签页随焦点切换", if (prefs.tabSwitchFollowsFocus) "开" else "关", null),
                    SettingEntry(
                        SettingId.MainAutoHideSidebarOnEnterContent,
                        "进入内容区后关闭侧边栏",
                        if (prefs.mainAutoHideSidebarOnEnterContent) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainBackFocusScheme,
                        "返回键焦点策略",
                        SettingsText.mainBackFocusSchemeText(prefs.mainBackFocusScheme),
                        null,
                    ),
                    SettingEntry(
                        SettingId.VideoCardLongPressAction,
                        "长按视频卡片",
                        SettingsText.videoCardLongPressActionText(prefs.videoCardLongPressAction),
                        null,
                    ),
                    SettingEntry(
                        SettingId.CardLongPressActions,
                        "普通视频卡片长按菜单按钮",
                        SettingsText.cardLongPressActionsText(prefs.cardLongPressActions),
                        "选择和排序长按视频卡片时显示的按钮，最多 8 项。",
                    ),
                    SettingEntry(
                        SettingId.ToViewCardLongPressActions,
                        "稍后再看页长按菜单按钮",
                        SettingsText.cardLongPressActionsText(prefs.toViewCardLongPressActions, isToView = true),
                        "选择和排序稍后再看页的长按菜单按钮，最多 8 项。",
                    ),
                    SettingEntry(
                        SettingId.ListCardLongPressActions,
                        "历史收藏播放器长按菜单按钮",
                        SettingsText.cardLongPressActionsText(prefs.listCardLongPressActions),
                        "选择和排序历史、收藏和播放器列表的长按菜单按钮，最多 8 项。",
                    ),
                    SettingEntry(SettingId.CustomPageEnabled, "自定义页", if (prefs.customPageConfig.enabled) "开" else "关", "打开后侧边栏多出一页，放什么标签页你自己挑；增删在「自定义页内容」"),
                    SettingEntry(
                        SettingId.CustomPageContent,
                        "自定义页内容",
                        SettingsText.customPageContentText(prefs.customPageConfig),
                        null,
                    ),
                    SettingEntry(
                        SettingId.DynamicFollowingRecentUpdateDotEnabled,
                        "动态页小红点",
                        if (prefs.dynamicFollowingRecentUpdateDotEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.FollowingListOrder,
                        "关注列表排序",
                        SettingsText.followingListOrderText(prefs.followingListOrder),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainHomeVisibleTabs,
                        "主页显示页面",
                        SettingsText.mainHomeVisibleTabsText(activity, prefs.mainHomeVisibleTabs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainCategoryVisibleTabs,
                        "分类页显示与排序",
                        SettingsText.mainCategoryVisibleTabsText(prefs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainLiveVisibleTabs,
                        "直播页显示页面",
                        SettingsText.mainLiveVisibleTabsText(prefs.mainLiveVisibleTabs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainMyVisibleTabs,
                        "我的页显示页面",
                        SettingsText.mainMyVisibleTabsText(activity, prefs.mainMyVisibleTabs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.HideNoScoreMedia,
                        "隐藏无评分条目",
                        if (prefs.hideNoScoreMedia) "开" else "关",
                        "新番表等 Bangumi 页面不显示没有评分的条目（改动后重新拉取）",
                    ),
                )

            "播放设置" ->
                listOf(
                    SettingEntry(SettingId.PlayerPreferredQn, "默认画质", SettingsText.qnText(prefs.playerPreferredQn), null),
                    SettingEntry(
                        SettingId.PlayerPreferredQnPortrait,
                        "默认画质（竖屏）",
                        SettingsText.qnText(prefs.playerPreferredQnPortrait),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerPreferredQnPgc,
                        "番剧/影视默认画质",
                        SettingsText.qnText(prefs.playerPreferredQnPgc),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerPreferredAudioId, "默认音质", SettingsText.audioText(prefs.playerPreferredAudioId), null),
                    SettingEntry(
                        SettingId.PlayerSeamlessQualitySwitchEnabled,
                        "无缝切换画质",
                        if (prefs.playerSeamlessQualitySwitchEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerPreloadNextVideo,
                        "预加载下一个视频",
                        if (prefs.playerPreloadNextVideo) "开" else "关",
                        "快播完时提前加载下一个视频，切换更快；分 P 之间直接接着播",
                    ),
                    SettingEntry(SettingId.PlayerSpeed, "默认播放速度", String.format(java.util.Locale.US, "%.2fx", prefs.playerSpeed), null),
                    SettingEntry(
                        SettingId.PlayerShortSeekStepSeconds,
                        "点按快进秒数",
                        SettingsText.seekStepSecondsText(prefs.playerShortSeekStepSeconds),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerHoldSeekSpeed,
                        "长按快进倍率",
                        String.format(java.util.Locale.US, "%.2fx", prefs.playerHoldSeekSpeed),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerHoldSeekMode, "长按快进模式", SettingsText.holdSeekModeText(prefs.playerHoldSeekMode), null),
                    SettingEntry(
                        SettingId.PlayerHoldSpeedReleaseMode,
                        activity.getString(R.string.player_hold_speed_release_mode_title),
                        activity.getString(
                            if (prefs.playerHoldSpeedReleaseMode == PlayerHoldSpeedModes.KEEP_UNTIL_LEFT) {
                                R.string.player_hold_speed_release_keep
                            } else {
                                R.string.player_hold_speed_release_restore
                            },
                        ),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerHoldScrubTraverseSeconds,
                        "拖完整个视频所需时间",
                        SettingsText.seekStepSecondsText(prefs.playerHoldScrubTraverseSeconds),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerHoldScrubFixedStepSeconds,
                        "固定时间拖动进度条间隔",
                        SettingsText.seekStepSecondsText(prefs.playerHoldScrubFixedStepSeconds),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerAutoResumeEnabled, "自动跳到上次播放位置", if (prefs.playerAutoResumeEnabled) "开" else "关", null),
                    SettingEntry(
                        SettingId.PlaybackHistoryPrivacy,
                        "播放记录与隐私",
                        SettingsText.playbackHistoryModeText(prefs.playbackHistoryMode),
                        "控制播放进度和搜索词是否保存到本机或哔哩哔哩",
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipSegmentsEnabled,
                        "自动跳过片段（空降助手）",
                        if (prefs.playerAutoSkipSegmentsEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipCategoryActions,
                        "空降片段处理方式",
                        SettingsText.playerAutoSkipCategoryActionsText(prefs.playerAutoSkipCategoryActions),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipMinSegmentSeconds,
                        "最短片段时长",
                        SettingsText.playerAutoSkipMinSecondsText(prefs.playerAutoSkipMinSegmentSeconds),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipSkipHintEnabled,
                        "跳过后提示",
                        if (prefs.playerAutoSkipSkipHintEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipReportViewed,
                        "上报跳过次数",
                        if (prefs.playerAutoSkipReportViewed) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipSegmentColors,
                        "空降片段颜色",
                        SettingsText.playerAutoSkipSegmentColorsText(prefs.playerAutoSkipCategoryColors),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipServerBaseUrl,
                        "空降助手服务器地址",
                        prefs.playerAutoSkipServerBaseUrl,
                        null,
                    ),
                    SettingEntry(
                        SettingId.SponsorBlockPrivateUserId,
                        "空降助手用户ID",
                        prefs.sponsorBlockPrivateUserId,
                        null,
                    ),
                    SettingEntry(
                        SettingId.SponsorBlockYourInfo,
                        "空降助手 · 您的信息",
                        "查看",
                        null,
                    ),
                    SettingEntry(SettingId.PlayerOpenDetailBeforePlay, "播放前打开详情页", if (prefs.playerOpenDetailBeforePlay) "开" else "关", null),
                    SettingEntry(SettingId.PlayerPlaybackMode, "播放模式", SettingsText.playbackModeText(prefs.playerPlaybackMode), null),
                    SettingEntry(
                        SettingId.PlayerVideoFillMode,
                        "默认画面填充",
                        VideoFillMode.fromPrefValue(prefs.playerVideoFillMode).label,
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerSettingsApplyToGlobal,
                        "播放器设置应用到全局",
                        if (prefs.playerSettingsApplyToGlobal) "开" else "关",
                        null,
                    ),
                    SettingEntry(SettingId.SubtitlePreferredLang, "字幕语言", SettingsText.subtitleLangText(prefs.subtitlePreferredLang), null),
                    SettingEntry(SettingId.SubtitleTextSizeSp, "字幕字体大小", prefs.subtitleTextSizeSp.toInt().toString(), null),
                    SettingEntry(
                        SettingId.SubtitleBottomPaddingFraction,
                        "字幕底部间距",
                        SettingsText.subtitleBottomPaddingText(prefs.subtitleBottomPaddingFraction),
                        null,
                    ),
                    SettingEntry(
                        SettingId.SubtitleBackgroundOpacity,
                        "字幕背景不透明度",
                        SettingsText.subtitleBackgroundOpacityText(prefs.subtitleBackgroundOpacity),
                        null,
                    ),
                    SettingEntry(SettingId.SubtitleEnabledDefault, "默认开启字幕", if (prefs.subtitleEnabledDefault) "开" else "关", null),
                    SettingEntry(SettingId.PlayerPreferredCodec, "视频编码", prefs.playerPreferredCodec, null),
                    SettingEntry(SettingId.PlayerStyle, "播放器样式", SettingsText.playerStyleText(prefs.playerStyle), "HD 模式会在播放器右侧显示视频信息面板"),
                    SettingEntry(SettingId.PlayerOsdButtons, "控制栏按钮", SettingsText.playerOsdButtonsText(prefs.playerOsdButtons), null),
                    SettingEntry(SettingId.PlayerUpQuickCardEnabled, "UP关注卡片", if (prefs.playerUpQuickCardEnabled) "开" else "关", null),
                    SettingEntry(SettingId.PlayerDoubleBackToExit, "按两次退出键才退出播放器", if (prefs.playerDoubleBackToExit) "开" else "关", null),
                    SettingEntry(SettingId.ScreenOrientationMode, "屏幕方向", screenOrientationNameOf(prefs.screenOrientationMode), null),
                    SettingEntry(SettingId.TunnelPlaybackEnabled, "隧道播放模式", if (prefs.tunnelPlaybackEnabled) "开" else "关", "绕过 SurfaceFlinger 合成路径直送解码器帧到显示。部分设备起播瞬间可能有轻微杂音。切换后需重新进入播放生效。"),
                    SettingEntry(SettingId.PlayerHighEnergyProgressEnabled, "高能进度条", if (prefs.playerHighEnergyProgressEnabled) "开" else "关", "进度条上显示弹幕峰值"),
                    SettingEntry(SettingId.PlayerHighEnergyProgressColored, "高能进度条着色", if (prefs.playerHighEnergyProgressColored) "开" else "关", "按弹幕密度着色"),
                    SettingEntry(SettingId.PlayerSkipOpeningEnding, "跳过片头片尾", if (prefs.playerSkipOpeningEnding) "开" else "关", "仅番剧：使用官方标记自动跳过片头片尾"),
                    SettingEntry(SettingId.PlayerPerfMonitorEnabled, "性能监控", if (prefs.playerPerfMonitorEnabled) "开" else "关", "左下角显示 CPU/内存/网速"),
                    SettingEntry(SettingId.InputDiagnosticsEnabled, "输入诊断", if (prefs.inputDiagnosticsEnabled) "开" else "关", "实时显示按键 keycode 和摇杆轴值"),
                    SettingEntry(SettingId.CustomCdnEnabled, "自定义CDN", if (prefs.customCdnEnabled) "开" else "关", "为普通视频/番剧固定一个 upos 节点。切换后重新进播放生效。"),
                    SettingEntry(SettingId.CustomCdnUpos, "固定节点", prefs.customCdnUpos.ifBlank { "未设置" }, "域名或完整 URL，留空不替换"),
                    SettingEntry(SettingId.CdnFullOverride, "完全覆盖", if (prefs.cdnFullOverride) "开" else "关", "开=所有候选地址都换成固定节点；关=只替换主源并保留原地址兜底"),
                    SettingEntry(SettingId.CdnAllowHouse, "允许家用 CDN", if (prefs.cdnAllowHouse) "开" else "关", "默认屏蔽家用反代（PCDN/mcdn）节点，开启后不再屏蔽"),
                    SettingEntry(SettingId.CustomCdnNodes, "自定义节点", "${prefs.cdnCustomNodes.lines().count { it.isNotBlank() }} 个", "每行一个节点（域名或完整 URL），原地址保留在候选末尾兜底"),
                    SettingEntry(
                        SettingId.PlayerDownKeyOsdFocusTarget,
                        "下键呼出控制栏后的焦点",
                        SettingsText.downKeyOsdFocusTargetText(prefs.playerDownKeyOsdFocusTarget),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerTogglePlayStateShowOsd,
                        "全屏下暂停/继续时弹出控制栏",
                        if (prefs.playerTogglePlayStateShowOsd) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerPersistentBottomProgressEnabled,
                        "底部常驻进度条",
                        if (prefs.playerPersistentBottomProgressEnabled) "${prefs.playerPersistentBottomProgressHeightDp}dp" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerPersistentClockEnabled,
                        "常驻时间显示",
                        if (prefs.playerPersistentClockEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerTouchGesturesEnabled,
                        "触摸手势",
                        if (prefs.playerTouchGesturesEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerVideoShotPreviewSize,
                        "缩略图显示",
                        SettingsText.videoShotPreviewSizeText(prefs.playerVideoShotPreviewSize),
                        null,
                    ),
                )

            "其他设置" ->
                listOf(
                    SettingEntry(SettingId.PlayerRenderView, "渲染视图", SettingsText.renderViewText(prefs.playerRenderViewType), null),
                    SettingEntry(SettingId.PlayerRenderViewLive, "渲染视图（直播）", SettingsText.renderViewText(prefs.playerRenderViewTypeLive), null),
                    SettingEntry(SettingId.LiveFollowingOnlyLive, "关注页只看正在直播", if (prefs.liveFollowingOnlyLive) "开" else "关", "直播页「关注」标签页过滤没开播的主播"),
                    SettingEntry(SettingId.PlayerEngineKind, "播放器内核", SettingsText.playerEngineText(prefs.playerEngineKind), null),
                    SettingEntry(
                        SettingId.PlayerCustomShortcuts,
                        "自定义播放快捷键",
                        prefs.playerCustomShortcuts.let { if (it.isEmpty()) "未设置" else "已设置 ${it.size} 个" },
                        "播放时按指定按键执行动作或切换播放设置（再按一次切回上次值）",
                    ),
                    SettingEntry(
                        SettingId.PlayerAudioBalance,
                        "音量均衡",
                        AudioBalanceLevel.fromPrefValue(prefs.playerAudioBalanceLevel).label,
                        null,
                    ),
                    SettingEntry(SettingId.PlayerCdnPreference, "CDN线路", SettingsText.cdnText(prefs.playerCdnPreference), null),
                    SettingEntry(
                        SettingId.LiveHighBitrateEnabled,
                        "直播流获取方式",
                        SettingsText.liveStreamModeText(prefs.liveStreamMode),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerDebugEnabled, "显示视频调试信息", if (prefs.playerDebugEnabled) "开" else "关", null),
                )

            "弹幕设置" ->
                listOf(
                    SettingEntry(SettingId.DanmakuEnabled, "弹幕开关", if (prefs.danmakuEnabled) "开" else "关", null),
                    SettingEntry(
                        SettingId.DanmakuOpacity,
                        "弹幕不透明度",
                        SettingsText.opacityText(prefs.danmakuOpacity),
                        null,
                    ),
                    SettingEntry(SettingId.DanmakuTextSizeSp, "弹幕字体大小", prefs.danmakuTextSizeSp.toInt().toString(), null),
                    SettingEntry(SettingId.DanmakuFontWeight, "字体粗细", SettingsText.danmakuFontWeightText(prefs.danmakuFontWeight), null),
                    SettingEntry(SettingId.DanmakuStrokeWidthPx, "弹幕文字描边粗细", prefs.danmakuStrokeWidthPx.toString(), null),
                    SettingEntry(SettingId.DanmakuArea, "弹幕占屏比", SettingsText.areaText(prefs.danmakuArea), null),
                    SettingEntry(SettingId.DanmakuLaneDensity, "轨道密度", SettingsText.danmakuLaneDensityText(prefs.danmakuLaneDensity), null),
                    SettingEntry(SettingId.DanmakuSpeed, "弹幕速度", prefs.danmakuSpeed.toString(), null),
                    SettingEntry(SettingId.DanmakuShowHighLikeIcon, "显示高赞弹幕图标", if (prefs.danmakuShowHighLikeIcon) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuMergeDuplicate, "合并弹幕", SettingsText.danmakuMergeWindowText(prefs.danmakuMergeWindowSeconds), null),
                    SettingEntry(SettingId.DanmakuAllowScroll, "允许滚动弹幕", if (prefs.danmakuAllowScroll) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowTop, "允许顶部悬停弹幕", if (prefs.danmakuAllowTop) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowBottom, "允许底部悬停弹幕", if (prefs.danmakuAllowBottom) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowColor, "允许彩色弹幕", if (prefs.danmakuAllowColor) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowSpecial, "允许特殊弹幕", if (prefs.danmakuAllowSpecial) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAiShieldEnabled, "智能云屏蔽", if (prefs.danmakuAiShieldEnabled) "${prefs.danmakuAiShieldLevel.coerceIn(1, 10)}" else "0", "由下项决定网页端弹幕屏蔽（关键词、正则、用户ID、智能屏蔽）是否叠加进本机，取两边等级更大的生效"),
                    SettingEntry(SettingId.DanmakuFollowBiliShield, "跟随B站网页端弹幕屏蔽", if (prefs.danmakuFollowBiliShield) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuKeywordShieldEnabled, "弹幕关键词屏蔽", if (prefs.danmakuKeywordShieldEnabled) "开" else "关", "包含=含词即屏蔽；完全匹配=整条相同才屏蔽；词表在下面三项编辑，视频直播生效"),
                    SettingEntry(SettingId.DanmakuKeywordInclude, "屏蔽词·包含", "${prefs.danmakuKeywordInclude.lines().count { it.isNotBlank() }} 条", "每行一个关键词，弹幕包含即屏蔽（不区分大小写）"),
                    SettingEntry(SettingId.DanmakuKeywordExact, "屏蔽词·完全匹配", "${prefs.danmakuKeywordExact.lines().count { it.isNotBlank() }} 条", "每行一个关键词，弹幕整条相同才屏蔽（不区分大小写）"),
                    SettingEntry(SettingId.DanmakuKeywordRegex, "屏蔽词·正则", "${prefs.danmakuKeywordRegex.lines().count { it.isNotBlank() }} 条", "每行一条正则表达式，非法正则会被跳过"),
                    SettingEntry(SettingId.DanmakuShieldStatsEnabled, "屏蔽统计", if (prefs.danmakuShieldStatsEnabled) "开" else "关", "开启后屏蔽发生时提示被屏蔽数量"),
                    SettingEntry(SettingId.DanmakuSpeedSyncPlayback, "弹幕速度跟随倍速", if (prefs.danmakuSpeedSyncPlayback) "开" else "关", null),
                )

            "关于应用" ->
                listOf(
                    SettingEntry(SettingId.AppVersion, "版本", BuildConfig.VERSION_NAME, null),
                    SettingEntry(SettingId.ProjectUrl, "项目地址", SettingsConstants.PROJECT_URL, null),
                    SettingEntry(SettingId.IssuesUrl, "问题反馈", SettingsConstants.ISSUES_URL, null),
                    SettingEntry(SettingId.QqGroup, "上游QQ交流群", SettingsConstants.QQ_GROUP, "上游作者的交流群，合并版的问题请到「问题反馈」"),
                    SettingEntry(SettingId.LogTag, "日志标签", "BLBL", "用于 Logcat 过滤"),
                    SettingEntry(SettingId.ExportLogs, "导出日志", "保存文件", null),
                    SettingEntry(SettingId.LanShareLogs, "局域网导出日志", "", "同一 WiFi 下用手机或电脑扫码下载日志压缩包，不依赖外网"),
                    playerKernelEntry(),
                    SettingEntry(
                        SettingId.AutoUpdateCheckEnabled,
                        "自动检查更新",
                        if (prefs.autoUpdateCheckEnabled) "开" else "关",
                        "启动时后台检查，有新版本才提示",
                    ),
                    aboutUpdateEntry(),
                )

            "设备信息" ->
                listOf(
                    SettingEntry(SettingId.DeviceCpu, "CPU", Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), null),
                    SettingEntry(SettingId.DeviceModel, "设备", "${Build.MANUFACTURER} ${Build.MODEL}", null),
                    SettingEntry(SettingId.DeviceSystem, "系统", "Android ${Build.VERSION.RELEASE} API${Build.VERSION.SDK_INT}", null),
                    SettingEntry(SettingId.DeviceScreen, "屏幕", SettingsText.screenText(activity.resources), null),
                    SettingEntry(SettingId.DeviceRam, "RAM", SettingsText.ramText(activity), null),
                    SettingEntry(SettingId.DeviceDecoder, "硬件解码器", deviceCodecSupportValue, null),
                )

            else -> emptyList()
        }
    }

    private fun playerKernelEntry(): SettingEntry {
        return when (IjkPlayerPlugin.status(activity)) {
            IjkPlayerPlugin.InstallStatus.Unsupported ->
                SettingEntry(SettingId.PlayerKernelCheck, "播放器内核检测", "不支持", null, available = false)

            IjkPlayerPlugin.InstallStatus.NotInstalled ->
                SettingEntry(SettingId.PlayerKernelCheck, "播放器内核检测", "未安装", null)

            IjkPlayerPlugin.InstallStatus.NeedsUpdate ->
                SettingEntry(SettingId.PlayerKernelCheck, "播放器内核检测", "需要更新", null)

            IjkPlayerPlugin.InstallStatus.Installed ->
                SettingEntry(SettingId.PlayerKernelCheck, "播放器内核检测", "已就绪", null)
        }
    }

    private fun gaiaVgateStatusText(): String {
        val now = System.currentTimeMillis()
        val tokenCookie = BiliClient.cookies.getCookie("x-bili-gaia-vtoken")
        val tokenOk = tokenCookie != null && tokenCookie.expiresAt > now
        val voucherOk = !BiliClient.prefs.gaiaVgateVVoucher.isNullOrBlank()
        return when {
            tokenOk -> "已通过"
            voucherOk -> "待验证"
            else -> "无"
        }
    }

    private fun loginStatusText(): String {
        val count = BiliClient.accounts.accounts().size
        return when {
            count > 1 -> "已登录 ${count} 个帐号"
            BiliClient.cookies.hasSessData() -> "已登录"
            else -> "未登录"
        }
    }

    private fun cacheSizeText(): String {
        val size = state.cacheSizeBytes ?: return "-"
        return SettingsText.formatBytes(size)
    }

    private fun sleepTimerText(minutes: Int): String {
        if (minutes <= 0) return "关"
        return if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分".replace(" 0 分", "") else "$minutes 分钟"
    }

    private fun screenOrientationNameOf(key: String): String =
        blbl.cat3399.core.prefs.AppPrefs.SCREEN_ORIENTATION_OPTIONS.firstOrNull { it.first == key }?.second ?: key

    private fun aboutUpdateEntry(): SettingEntry {
        val currentVersion = BuildConfig.VERSION_NAME
        val title = "检查更新"
        val defaultDesc = "检查新版本并下载安装"
        return when (val checkState = state.testUpdateCheckState) {
            TestUpdateCheckState.Idle -> SettingEntry(SettingId.CheckUpdate, title, "点击检查", defaultDesc)
            TestUpdateCheckState.Checking -> SettingEntry(SettingId.CheckUpdate, title, "检查中…", "正在获取更新日志…")

            is TestUpdateCheckState.Latest ->
                SettingEntry(
                    SettingId.CheckUpdate,
                    title,
                    "已是最新版",
                    "当前：$currentVersion / 最新：${checkState.latestVersion}",
                )

            is TestUpdateCheckState.UpdateAvailable ->
                SettingEntry(SettingId.CheckUpdate, title, "新版本 ${checkState.latestVersion}", "当前：$currentVersion，点击更新")

            is TestUpdateCheckState.Error -> {
                val msg = checkState.message.trim().take(80)
                val desc = if (msg.isBlank()) "检查失败，点击重试" else "检查失败，点击重试（$msg）"
                SettingEntry(SettingId.CheckUpdate, title, "检查失败", desc)
            }
        }
    }

    private fun focusRightById(id: SettingId): Boolean {
        val pos = rightAdapter.indexOfId(id)
        if (pos == RecyclerView.NO_POSITION) return false
        return focusRightAt(pos, id)
    }

    private fun focusRightAt(position: Int, expectedId: SettingId): Boolean {
        if (position < 0 || position >= rightAdapter.itemCount) return false
        return focusRecyclerItemAt(
            recyclerView = binding.recyclerRight,
            position = position,
            onFocused = {
                if (rightAdapter.idAt(position) == expectedId) {
                    state.rememberFocusedRightId(expectedId)
                    state.pendingRestoreRightId = null
                }
            },
        )
    }

    private fun focusLeftAt(position: Int): Boolean {
        if (position < 0 || position >= leftAdapter.itemCount) return false
        return focusRecyclerItemAt(
            recyclerView = binding.recyclerLeft,
            position = position,
            onFocused = {},
        )
    }

    private fun focusRecyclerItemAt(
        recyclerView: RecyclerView,
        position: Int,
        onFocused: () -> Unit,
    ): Boolean {
        val token = ++state.focusRequestToken
        return recyclerView.requestFocusAdapterPositionReliable(
            position = position,
            smoothScroll = false,
            isAlive = {
                token == state.focusRequestToken &&
                    !activity.isFinishing &&
                    !activity.isDestroyed
            },
            onFocused = onFocused,
        )
    }
}
