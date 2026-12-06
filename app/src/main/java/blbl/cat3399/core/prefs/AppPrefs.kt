package blbl.cat3399.core.prefs

import android.content.Context
import android.provider.Settings
import blbl.cat3399.core.api.SponsorBlockCategories
import blbl.cat3399.core.history.LocalPlaybackHistoryRepository
import blbl.cat3399.core.history.PlaybackHistoryMode
import blbl.cat3399.core.history.SharedPreferencesPlaybackHistoryPersistence
import blbl.cat3399.core.tv.isTvDevice
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

class AppPrefs(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("blbl_prefs", Context.MODE_PRIVATE)
    private val playbackStatePrefs = appContext.getSharedPreferences("blbl_playback_state", Context.MODE_PRIVATE)
    private val defaultPlayerTouchGesturesEnabled by lazy(LazyThreadSafetyMode.NONE) { !appContext.isTvDevice() }
    private val localPlaybackHistoryPrefs by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSharedPreferences("blbl_local_playback_history", Context.MODE_PRIVATE)
    }

    val localPlaybackHistory: LocalPlaybackHistoryRepository by lazy(LazyThreadSafetyMode.NONE) {
        LocalPlaybackHistoryRepository(SharedPreferencesPlaybackHistoryPersistence(localPlaybackHistoryPrefs))
    }

    var disclaimerAccepted: Boolean
        get() = prefs.getBoolean(KEY_DISCLAIMER_ACCEPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_DISCLAIMER_ACCEPTED, value).apply()

    var webRefreshToken: String?
        get() = prefs.getString(KEY_WEB_REFRESH_TOKEN, null)?.trim()?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_WEB_REFRESH_TOKEN, value?.trim()).apply()

    var appAuthSession: BiliAppAuthSession?
        get() {
            val raw = prefs.getString(KEY_APP_AUTH_SESSION, null)?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return runCatching { BiliAppAuthSession.fromJson(JSONObject(raw)) }.getOrNull()
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) {
                editor.remove(KEY_APP_AUTH_SESSION)
            } else {
                editor.putString(KEY_APP_AUTH_SESSION, value.toJson().toString())
            }
            editor.apply()
        }

    var webCookieRefreshCheckedEpochDay: Long
        get() = prefs.getLong(KEY_WEB_COOKIE_REFRESH_CHECKED_EPOCH_DAY, -1L)
        set(value) = prefs.edit().putLong(KEY_WEB_COOKIE_REFRESH_CHECKED_EPOCH_DAY, value).apply()

    var biliTicketCheckedEpochDay: Long
        get() = prefs.getLong(KEY_BILI_TICKET_CHECKED_EPOCH_DAY, -1L)
        set(value) = prefs.edit().putLong(KEY_BILI_TICKET_CHECKED_EPOCH_DAY, value).apply()

    var sidebarSize: String
        get() = prefs.getString(KEY_SIDEBAR_SIZE, SIDEBAR_SIZE_MEDIUM) ?: SIDEBAR_SIZE_MEDIUM
        set(value) = prefs.edit().putString(KEY_SIDEBAR_SIZE, value).apply()

    var uiScaleFactor: Float
        get() {
            if (prefs.contains(KEY_UI_SCALE_FACTOR)) {
                return normalizeUiScaleFactor(prefs.getFloat(KEY_UI_SCALE_FACTOR, UI_SCALE_FACTOR_DEFAULT))
            }
            // Legacy fallback (kept for migration): sidebar_size small/medium/large -> 0.90/1.00/1.10.
            return when (sidebarSize) {
                SIDEBAR_SIZE_SMALL -> 0.90f
                SIDEBAR_SIZE_LARGE -> 1.10f
                else -> UI_SCALE_FACTOR_DEFAULT
            }
        }
        set(value) = prefs.edit().putFloat(KEY_UI_SCALE_FACTOR, normalizeUiScaleFactor(value)).apply()

    var themePreset: String
        get() {
            return normalizeThemePreset(prefs.getString(KEY_THEME_PRESET, THEME_PRESET_DEFAULT))
        }
        set(value) {
            prefs.edit().putString(KEY_THEME_PRESET, normalizeThemePreset(value)).apply()
        }

    var startupPage: String
        get() = prefs.getString(KEY_STARTUP_PAGE, STARTUP_PAGE_HOME)?.trim()?.takeIf { it.isNotBlank() } ?: STARTUP_PAGE_HOME
        set(value) {
            val v = value.trim().takeIf { it.isNotBlank() } ?: STARTUP_PAGE_HOME
            prefs.edit().putString(KEY_STARTUP_PAGE, v).apply()
        }

    var customPageConfig: CustomPageConfig
        get() = CustomPageConfigStore.parse(prefs.getString(KEY_CUSTOM_PAGE_CONFIG, null))
        set(value) {
            val normalized = CustomPageConfigStore.normalize(value)
            if (!normalized.enabled && normalized.tabs.isEmpty()) {
                prefs.edit().remove(KEY_CUSTOM_PAGE_CONFIG).apply()
            } else {
                prefs.edit().putString(KEY_CUSTOM_PAGE_CONFIG, CustomPageConfigStore.serialize(normalized)).apply()
            }
        }

    var mainHomeVisibleTabs: List<String>
        get() = loadStringList(KEY_MAIN_HOME_VISIBLE_TABS).ifEmpty { DEFAULT_MAIN_HOME_VISIBLE_TABS }
        set(value) = saveStringList(KEY_MAIN_HOME_VISIBLE_TABS, normalizeStringList(value))

    /** 主页 tab 显示顺序；空 = 默认顺序（85 号统一排序）。 */
    var mainHomeTabOrder: List<String>
        get() = loadStringList(KEY_MAIN_HOME_TAB_ORDER)
        set(value) = saveStringList(KEY_MAIN_HOME_TAB_ORDER, normalizeStringList(value))

    /**
     * 默认主页 tab:推荐/热门/每周必看/TV动画/其他动画;
     * 基础代码的「番剧 / 影视」默认隐藏(可在设置手动勾回)。取自 xmbl4399 的默认值改动(39 号)。
     */
    private val DEFAULT_MAIN_HOME_VISIBLE_TABS =
        listOf(
            "recommend",
            "popular",
            "weekly",
            "bangumi_calendar",
            "anime_movie",
        )

    /** 隐藏无评分条目(全部页面生效):开启后清空全部页面缓存,仅显示有评分的条目;默认开启 */
    var hideNoScoreMedia: Boolean
        get() = prefs.getBoolean(KEY_HIDE_NO_SCORE_MEDIA, true)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_NO_SCORE_MEDIA, value).apply()

    var mainCategoryVisibleTabs: List<String>
        get() = loadStringList(KEY_MAIN_CATEGORY_VISIBLE_TABS)
        set(value) = saveStringList(KEY_MAIN_CATEGORY_VISIBLE_TABS, normalizeStringList(value))

    /** Display order of every category zone (hidden ones included); empty = default order. */
    var mainCategoryTabOrder: List<String>
        get() = loadStringList(KEY_MAIN_CATEGORY_TAB_ORDER)
        set(value) = saveStringList(KEY_MAIN_CATEGORY_TAB_ORDER, normalizeStringList(value))

    var mainLiveVisibleTabs: List<String>
        get() = loadStringList(KEY_MAIN_LIVE_VISIBLE_TABS)
        set(value) = saveStringList(KEY_MAIN_LIVE_VISIBLE_TABS, normalizeStringList(value))

    /** 直播页 tab 显示顺序；空 = 默认顺序（85 号统一排序）。 */
    var mainLiveTabOrder: List<String>
        get() = loadStringList(KEY_MAIN_LIVE_TAB_ORDER)
        set(value) = saveStringList(KEY_MAIN_LIVE_TAB_ORDER, normalizeStringList(value))

    var mainMyVisibleTabs: List<String>
        get() = loadStringList(KEY_MAIN_MY_VISIBLE_TABS)
        set(value) = saveStringList(KEY_MAIN_MY_VISIBLE_TABS, normalizeStringList(value))

    /** 我的页 tab 显示顺序；空 = 默认顺序（85 号统一排序）。 */
    var mainMyTabOrder: List<String>
        get() = loadStringList(KEY_MAIN_MY_TAB_ORDER)
        set(value) = saveStringList(KEY_MAIN_MY_TAB_ORDER, normalizeStringList(value))

    var toViewPlayAllOrder: String
        get() = PlayAllOrder.normalize(prefs.getString(KEY_TO_VIEW_PLAY_ALL_ORDER, null))
        set(value) = prefs.edit().putString(KEY_TO_VIEW_PLAY_ALL_ORDER, PlayAllOrder.normalize(value)).apply()

    /** 每个收藏夹各自记住自己的「播放全部」顺序。 */
    fun favFolderPlayAllOrder(mediaId: Long): String =
        PlayAllOrder.normalize(prefs.getString(favFolderPlayAllOrderKey(mediaId), null))

    fun setFavFolderPlayAllOrder(
        mediaId: Long,
        order: String,
    ) {
        prefs.edit().putString(favFolderPlayAllOrderKey(mediaId), PlayAllOrder.normalize(order)).apply()
    }

    private fun favFolderPlayAllOrderKey(mediaId: Long): String = "$KEY_FAV_FOLDER_PLAY_ALL_ORDER_PREFIX$mediaId"

    /**
     * 本机删除过观看记录的视频（bvid → 删除时刻秒）。「最近播放」排序用它忽略服务端还没清掉的记录。
     */
    fun historyDeletedAtByBvid(): Map<String, Long> = loadLongMap(KEY_HISTORY_DELETED_AT)

    fun markHistoryDeleted(
        bvid: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ) {
        val key = bvid.trim()
        if (key.isBlank()) return
        saveLongMap(KEY_HISTORY_DELETED_AT, HistoryDeleteMarks.mark(historyDeletedAtByBvid(), key, nowSec))
    }

    /** 稍后再看里被「清除观看进度」的视频（只影响本 App 的显示，服务端记录不动）。 */
    fun toViewProgressClearedByBvid(): Map<String, Long> = loadLongMap(KEY_TO_VIEW_PROGRESS_CLEARED)

    fun markToViewProgressCleared(
        bvid: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ) {
        val key = bvid.trim()
        if (key.isBlank()) return
        saveLongMap(KEY_TO_VIEW_PROGRESS_CLEARED, ProgressClearedMarks.mark(toViewProgressClearedByBvid(), key, nowSec))
    }

    fun clearToViewProgressCleared(bvid: String) {
        val updated = ProgressClearedMarks.remove(toViewProgressClearedByBvid(), bvid)
        saveLongMap(KEY_TO_VIEW_PROGRESS_CLEARED, updated)
    }

    private fun loadLongMap(key: String): Map<String, Long> {
        val raw = prefs.getString(key, null)?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                for (name in obj.keys()) {
                    val at = obj.optLong(name)
                    if (at > 0L) put(name, at)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveLongMap(
        key: String,
        value: Map<String, Long>,
    ) {
        if (value.isEmpty()) {
            prefs.edit().remove(key).apply()
            return
        }
        val obj = JSONObject()
        for ((name, at) in value) obj.put(name, at)
        prefs.edit().putString(key, obj.toString()).apply()
    }

    var followingListOrder: String
        get() {
            val raw = prefs.getString(KEY_FOLLOWING_LIST_ORDER, FOLLOWING_LIST_ORDER_RECENT_VISIT) ?: FOLLOWING_LIST_ORDER_RECENT_VISIT
            return when (raw.trim()) {
                FOLLOWING_LIST_ORDER_FOLLOW_TIME -> FOLLOWING_LIST_ORDER_FOLLOW_TIME
                else -> FOLLOWING_LIST_ORDER_RECENT_VISIT
            }
        }
        set(value) {
            val normalized =
                when (value.trim()) {
                    FOLLOWING_LIST_ORDER_FOLLOW_TIME -> FOLLOWING_LIST_ORDER_FOLLOW_TIME
                    else -> FOLLOWING_LIST_ORDER_RECENT_VISIT
                }
            prefs.edit().putString(KEY_FOLLOWING_LIST_ORDER, normalized).apply()
        }

    var dynamicFollowingRecentUpdateDotEnabled: Boolean
        get() = prefs.getBoolean(KEY_DYNAMIC_FOLLOWING_RECENT_UPDATE_DOT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_DYNAMIC_FOLLOWING_RECENT_UPDATE_DOT_ENABLED, value).apply()

    var autoUpdateCheckEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UPDATE_CHECK_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_UPDATE_CHECK_ENABLED, value).apply()

    var autoUpdateIgnoredVersionName: String?
        get() = prefs.getString(KEY_AUTO_UPDATE_IGNORED_VERSION_NAME, null)?.trim()?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_AUTO_UPDATE_IGNORED_VERSION_NAME, value?.trim()).apply()

    var userAgent: String
        get() = prefs.getString(KEY_UA, DEFAULT_UA) ?: DEFAULT_UA
        set(value) = prefs.edit().putString(KEY_UA, value).apply()

    var apiSource: String
        get() = normalizeApiSource(prefs.getString(KEY_API_SOURCE, API_SOURCE_WEB))
        set(value) = prefs.edit().putString(KEY_API_SOURCE, normalizeApiSource(value)).apply()

    var ipv4OnlyEnabled: Boolean
        get() = prefs.getBoolean(KEY_IPV4_ONLY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_IPV4_ONLY_ENABLED, value).apply()

    var deviceBuvid: String
        get() = prefs.getString(KEY_DEVICE_BUVID, null) ?: generateBuvid().also { prefs.edit().putString(KEY_DEVICE_BUVID, it).apply() }
        set(value) = prefs.edit().putString(KEY_DEVICE_BUVID, value.trim()).apply()

    /**
     * 重置设备指纹：重新生成 deviceBuvid 并清除 buvid 激活标记，
     * 让下一次播放用全新身份重新走指纹激活流程（解除被 CDN 风控标记后的播放限速）。
     */
    fun resetFingerprintState() {
        prefs.edit()
            .putString(KEY_DEVICE_BUVID, generateBuvid())
            .remove(KEY_BUVID_ACTIVATED_MID)
            .remove(KEY_BUVID_ACTIVATED_EPOCH_DAY)
            .apply()
    }

    /**
     * Stable per-device UUID for diagnostics (e.g. log uploads).
     *
     * - Pref-backed (memory): once created/derived, keep using it.
     * - Prefer deriving from ANDROID_ID (stable across reinstall on most devices).
     * - Fallback to random UUID when ANDROID_ID is unavailable/invalid.
     */
    var deviceUuid: String
        get() {
            val cached =
                prefs.getString(KEY_DEVICE_UUID, null)
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?.takeIf { isValidUuid(it) }
            if (cached != null) return cached

            val derived = deriveDeviceUuid()
            prefs.edit().putString(KEY_DEVICE_UUID, derived).apply()
            return derived
        }
        set(value) = prefs.edit().putString(KEY_DEVICE_UUID, value.trim()).apply()

    var buvidActivatedMid: Long
        get() = prefs.getLong(KEY_BUVID_ACTIVATED_MID, 0L)
        set(value) = prefs.edit().putLong(KEY_BUVID_ACTIVATED_MID, value).apply()

    var buvidActivatedEpochDay: Long
        get() = prefs.getLong(KEY_BUVID_ACTIVATED_EPOCH_DAY, -1L)
        set(value) = prefs.edit().putLong(KEY_BUVID_ACTIVATED_EPOCH_DAY, value).apply()

    var imageQuality: String
        get() = prefs.getString(KEY_IMAGE_QUALITY, "medium") ?: "medium"
        set(value) = prefs.edit().putString(KEY_IMAGE_QUALITY, value).apply()

    var danmakuEnabled: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_ENABLED, value).apply()

    /**
     * Whether live-room chat messages (B站直播聊天列表里的发言，即 DANMU_MSG) are rendered
     * as floating on-screen danmaku in the live player. When off, live chat is not floated
     * (弹幕列表照常记录).
     */
    var liveCommentAsDanmaku: Boolean
        get() = prefs.getBoolean(KEY_LIVE_COMMENT_AS_DANMAKU, true)
        set(value) = prefs.edit().putBoolean(KEY_LIVE_COMMENT_AS_DANMAKU, value).apply()

    var danmakuAllowTop: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_ALLOW_TOP, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_ALLOW_TOP, value).apply()

    var danmakuAllowBottom: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_ALLOW_BOTTOM, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_ALLOW_BOTTOM, value).apply()

    var danmakuAllowScroll: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_ALLOW_SCROLL, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_ALLOW_SCROLL, value).apply()

    var danmakuAllowColor: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_ALLOW_COLOR, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_ALLOW_COLOR, value).apply()

    var danmakuAllowSpecial: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_ALLOW_SPECIAL, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_ALLOW_SPECIAL, value).apply()

    var danmakuAiShieldEnabled: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_AI_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_AI_ENABLED, value).apply()

    var danmakuAiShieldLevel: Int
        get() = prefs.getInt(KEY_DANMAKU_AI_LEVEL, 0)
        set(value) = prefs.edit().putInt(KEY_DANMAKU_AI_LEVEL, value.coerceIn(0, 10)).apply()

    var danmakuFollowBiliShield: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_FOLLOW_BILI_SHIELD, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_FOLLOW_BILI_SHIELD, value).apply()

    var danmakuKeywordShieldEnabled: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_KEYWORD_SHIELD_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_KEYWORD_SHIELD_ENABLED, value).apply()

    var danmakuKeywordInclude: String
        get() = prefs.getString(KEY_DANMAKU_KEYWORD_INCLUDE, null).orEmpty()
        set(value) = prefs.edit().putString(KEY_DANMAKU_KEYWORD_INCLUDE, value).apply()

    var danmakuKeywordExact: String
        get() = prefs.getString(KEY_DANMAKU_KEYWORD_EXACT, null).orEmpty()
        set(value) = prefs.edit().putString(KEY_DANMAKU_KEYWORD_EXACT, value).apply()

    var danmakuKeywordRegex: String
        get() = prefs.getString(KEY_DANMAKU_KEYWORD_REGEX, null).orEmpty()
        set(value) = prefs.edit().putString(KEY_DANMAKU_KEYWORD_REGEX, value).apply()

    var danmakuShieldStatsEnabled: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_SHIELD_STATS_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_SHIELD_STATS_ENABLED, value).apply()

    var danmakuShowHighLikeIcon: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_SHOW_HIGH_LIKE_ICON, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_SHOW_HIGH_LIKE_ICON, value).apply()

    var danmakuMergeDuplicate: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_MERGE_DUPLICATE, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_MERGE_DUPLICATE, value).apply()

    var danmakuOpacity: Float
        get() = prefs.getFloat(KEY_DANMAKU_OPACITY, 0.45f)
        set(value) = prefs.edit().putFloat(KEY_DANMAKU_OPACITY, value).apply()

    var danmakuTextSizeSp: Float
        get() = prefs.getFloat(KEY_DANMAKU_TEXT_SIZE_SP, 24f)
        set(value) = prefs.edit().putFloat(KEY_DANMAKU_TEXT_SIZE_SP, value).apply()

    var danmakuLaneDensity: String
        get() {
            val raw = prefs.getString(KEY_DANMAKU_LANE_DENSITY, DANMAKU_LANE_DENSITY_STANDARD) ?: DANMAKU_LANE_DENSITY_STANDARD
            val v = raw.trim()
            return when (v) {
                DANMAKU_LANE_DENSITY_SPARSE,
                DANMAKU_LANE_DENSITY_STANDARD,
                DANMAKU_LANE_DENSITY_DENSE,
                -> v

                else -> DANMAKU_LANE_DENSITY_STANDARD
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    DANMAKU_LANE_DENSITY_SPARSE -> DANMAKU_LANE_DENSITY_SPARSE
                    DANMAKU_LANE_DENSITY_DENSE -> DANMAKU_LANE_DENSITY_DENSE
                    else -> DANMAKU_LANE_DENSITY_STANDARD
                }
            prefs.edit().putString(KEY_DANMAKU_LANE_DENSITY, normalized).apply()
        }

    var danmakuStrokeWidthPx: Int
        get() {
            val v = prefs.getInt(KEY_DANMAKU_STROKE_WIDTH_PX, 4)
            return when (v) {
                0, 2, 4, 6 -> v
                else -> 4
            }
        }
        set(value) {
            val v =
                when (value) {
                    0, 2, 4, 6 -> value
                    else -> 4
                }
            prefs.edit().putInt(KEY_DANMAKU_STROKE_WIDTH_PX, v).apply()
        }

    var danmakuFontWeight: String
        get() {
            val raw = prefs.getString(KEY_DANMAKU_FONT_WEIGHT, DANMAKU_FONT_WEIGHT_BOLD) ?: DANMAKU_FONT_WEIGHT_BOLD
            val v = raw.trim()
            return when (v) {
                DANMAKU_FONT_WEIGHT_NORMAL,
                DANMAKU_FONT_WEIGHT_BOLD,
                DANMAKU_FONT_WEIGHT_BLACK,
                -> v

                else -> DANMAKU_FONT_WEIGHT_BOLD
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    DANMAKU_FONT_WEIGHT_NORMAL -> DANMAKU_FONT_WEIGHT_NORMAL
                    DANMAKU_FONT_WEIGHT_BLACK -> DANMAKU_FONT_WEIGHT_BLACK
                    else -> DANMAKU_FONT_WEIGHT_BOLD
                }
            prefs.edit().putString(KEY_DANMAKU_FONT_WEIGHT, normalized).apply()
        }

    var danmakuSpeed: Int
        get() = prefs.getInt(KEY_DANMAKU_SPEED, 4)
        set(value) = prefs.edit().putInt(KEY_DANMAKU_SPEED, value).apply()

    var danmakuArea: Float
        get() {
            val raw = prefs.getFloat(KEY_DANMAKU_AREA, DANMAKU_AREA_DEFAULT)
            val normalized = normalizeLegacyDanmakuAreaCompat(raw)
            if (abs(raw - normalized) > DANMAKU_AREA_COMPAT_EPSILON) {
                prefs.edit().putFloat(KEY_DANMAKU_AREA, normalized).apply()
            }
            return normalized
        }
        set(value) = prefs.edit().putFloat(KEY_DANMAKU_AREA, normalizeDanmakuArea(value)).apply()

    var playerPreferredQn: Int
        get() = prefs.getInt(KEY_PLAYER_PREFERRED_QN, 80)
        set(value) = prefs.edit().putInt(KEY_PLAYER_PREFERRED_QN, value).apply()

    var playerPreferredQnPgc: Int
        get() {
            if (!prefs.contains(KEY_PLAYER_PREFERRED_QN_PGC)) return playerPreferredQn
            return prefs.getInt(KEY_PLAYER_PREFERRED_QN_PGC, playerPreferredQn)
        }
        set(value) = prefs.edit().putInt(KEY_PLAYER_PREFERRED_QN_PGC, value).apply()

    var playerPreferredQnPortrait: Int
        get() {
            if (!prefs.contains(KEY_PLAYER_PREFERRED_QN_PORTRAIT)) return playerPreferredQn
            return prefs.getInt(KEY_PLAYER_PREFERRED_QN_PORTRAIT, playerPreferredQn)
        }
        set(value) = prefs.edit().putInt(KEY_PLAYER_PREFERRED_QN_PORTRAIT, value).apply()

    var playerPreferredCodec: String
        get() = prefs.getString(KEY_PLAYER_CODEC, "AVC") ?: "AVC"
        set(value) = prefs.edit().putString(KEY_PLAYER_CODEC, value).apply()

    var playerSeamlessQualitySwitchEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_SEAMLESS_QUALITY_SWITCH_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_SEAMLESS_QUALITY_SWITCH_ENABLED, value).apply()

    /**
     * 快播完时提前加载下一个视频：同一视频的分 P 追加进播放器的播放列表、由播放器直接接着播；
     * 其他情况（合集、推荐、视频列表）提前取播放地址并预加载开头一段。
     */
    var playerPreloadNextVideo: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_PRELOAD_NEXT_VIDEO, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_PRELOAD_NEXT_VIDEO, value).apply()

    var playerRenderViewType: String
        get() {
            val raw = prefs.getString(KEY_PLAYER_RENDER_VIEW, PLAYER_RENDER_VIEW_SURFACE_VIEW) ?: PLAYER_RENDER_VIEW_SURFACE_VIEW
            val v = raw.trim()
            return when (v) {
                PLAYER_RENDER_VIEW_SURFACE_VIEW,
                PLAYER_RENDER_VIEW_TEXTURE_VIEW,
                -> v

                else -> PLAYER_RENDER_VIEW_SURFACE_VIEW
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    PLAYER_RENDER_VIEW_SURFACE_VIEW,
                    PLAYER_RENDER_VIEW_TEXTURE_VIEW,
                    -> v

                    else -> PLAYER_RENDER_VIEW_SURFACE_VIEW
                }
            prefs.edit().putString(KEY_PLAYER_RENDER_VIEW, normalized).apply()
        }

    var playerEngineKind: String
        get() {
            val raw = prefs.getString(KEY_PLAYER_ENGINE_KIND, PLAYER_ENGINE_EXO) ?: PLAYER_ENGINE_EXO
            val v = raw.trim()
            return when (v) {
                PLAYER_ENGINE_EXO,
                PLAYER_ENGINE_IJK,
                -> v
                else -> PLAYER_ENGINE_EXO
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    PLAYER_ENGINE_IJK -> PLAYER_ENGINE_IJK
                    else -> PLAYER_ENGINE_EXO
                }
            prefs.edit().putString(KEY_PLAYER_ENGINE_KIND, normalized).apply()
        }

    var playerStyle: String
        get() {
            val raw = prefs.getString(KEY_PLAYER_STYLE, PLAYER_STYLE_FULLSCREEN) ?: PLAYER_STYLE_FULLSCREEN
            val v = raw.trim()
            return when (v) {
                PLAYER_STYLE_FULLSCREEN,
                PLAYER_STYLE_HD,
                -> v

                else -> PLAYER_STYLE_FULLSCREEN
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    PLAYER_STYLE_HD -> PLAYER_STYLE_HD
                    else -> PLAYER_STYLE_FULLSCREEN
                }
            prefs.edit().putString(KEY_PLAYER_STYLE, normalized).apply()
        }

    var playerPreferredAudioId: Int
        get() = prefs.getInt(KEY_PLAYER_AUDIO_ID, 30280)
        set(value) = prefs.edit().putInt(KEY_PLAYER_AUDIO_ID, value).apply()

    var playerCdnPreference: String
        get() = prefs.getString(KEY_PLAYER_CDN_PREFERENCE, PLAYER_CDN_BILIVIDEO) ?: PLAYER_CDN_BILIVIDEO
        set(value) = prefs.edit().putString(KEY_PLAYER_CDN_PREFERENCE, value).apply()

    /**
     * When enabled, try to rewrite live m3u8 urls to remove Bilibili's transcoding suffix
     * (e.g. `_2500`, `_bluray`) in order to fetch the origin stream and get higher bitrate.
     *
     * Note: Some rooms/CDNs may reject the rewritten url (403/404) or have unstable playlists.
     */
    var liveStreamMode: String
        get() {
            prefs.getString(KEY_LIVE_STREAM_MODE, null)?.let { return it }
            // 旧「提高直播码率」布尔开关迁移：关→签名 CDN + FLV 优先；开→源站线路排第一
            val migrated =
                if (prefs.contains(KEY_LIVE_HIGH_BITRATE_ENABLED) && prefs.getBoolean(KEY_LIVE_HIGH_BITRATE_ENABLED, false)) {
                    LIVE_STREAM_ORIGIN_FIRST
                } else {
                    LIVE_STREAM_SIGNED_FLV
                }
            prefs.edit().putString(KEY_LIVE_STREAM_MODE, migrated).apply()
            return migrated
        }
        set(value) = prefs.edit().putString(KEY_LIVE_STREAM_MODE, value).apply()

    var danmakuLiveRoomEmotes: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_LIVE_ROOM_EMOTES, true)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_LIVE_ROOM_EMOTES, value).apply()

    var subtitlePreferredLang: String
        get() = prefs.getString(KEY_SUBTITLE_LANG, "auto") ?: "auto"
        set(value) = prefs.edit().putString(KEY_SUBTITLE_LANG, value).apply()

    var subtitleEnabledDefault: Boolean
        get() = prefs.getBoolean(KEY_SUBTITLE_ENABLED_DEFAULT, false)
        set(value) = prefs.edit().putBoolean(KEY_SUBTITLE_ENABLED_DEFAULT, value).apply()

    var subtitleTextSizeSp: Float
        get() {
            val v = prefs.getFloat(KEY_SUBTITLE_TEXT_SIZE_SP, 26f)
            if (!v.isFinite()) return 26f
            return v.coerceIn(10f, 60f)
        }
        set(value) {
            val v = if (value.isFinite()) value.coerceIn(10f, 60f) else 26f
            prefs.edit().putFloat(KEY_SUBTITLE_TEXT_SIZE_SP, v).apply()
        }

    var subtitleBottomPaddingFraction: Float
        get() {
            val v = prefs.getFloat(KEY_SUBTITLE_BOTTOM_PADDING_FRACTION, SUBTITLE_BOTTOM_PADDING_FRACTION_DEFAULT)
            if (!v.isFinite()) return SUBTITLE_BOTTOM_PADDING_FRACTION_DEFAULT
            return v.coerceIn(0f, 0.30f)
        }
        set(value) {
            val v = if (value.isFinite()) value.coerceIn(0f, 0.30f) else SUBTITLE_BOTTOM_PADDING_FRACTION_DEFAULT
            prefs.edit().putFloat(KEY_SUBTITLE_BOTTOM_PADDING_FRACTION, v).apply()
        }

    var subtitleBackgroundOpacity: Float
        get() {
            val v = prefs.getFloat(KEY_SUBTITLE_BACKGROUND_OPACITY, SUBTITLE_BACKGROUND_OPACITY_DEFAULT)
            if (!v.isFinite()) return SUBTITLE_BACKGROUND_OPACITY_DEFAULT
            return v.coerceIn(0f, 1.0f)
        }
        set(value) {
            val v = if (value.isFinite()) value.coerceIn(0f, 1.0f) else SUBTITLE_BACKGROUND_OPACITY_DEFAULT
            prefs.edit().putFloat(KEY_SUBTITLE_BACKGROUND_OPACITY, v).apply()
        }

    // 字幕时间轴整体偏移（毫秒）：正值延后、负值提前，用于个别视频人工校准音字幕不同步
    var subtitleOffsetMs: Int
        get() = prefs.getInt(KEY_SUBTITLE_OFFSET_MS, 0).coerceIn(SUBTITLE_OFFSET_MIN_MS, SUBTITLE_OFFSET_MAX_MS)
        set(value) = prefs.edit().putInt(KEY_SUBTITLE_OFFSET_MS, value.coerceIn(SUBTITLE_OFFSET_MIN_MS, SUBTITLE_OFFSET_MAX_MS)).apply()

    var playerSpeed: Float
        get() = prefs.getFloat(KEY_PLAYER_SPEED, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_PLAYER_SPEED, value).apply()

    var playerShortSeekStepSeconds: Int
        get() =
            normalizePlayerShortSeekStepSeconds(
                prefs.getInt(KEY_PLAYER_SHORT_SEEK_STEP_SECONDS, PLAYER_SHORT_SEEK_STEP_SECONDS_DEFAULT),
            )
        set(value) =
            prefs.edit()
                .putInt(
                    KEY_PLAYER_SHORT_SEEK_STEP_SECONDS,
                    normalizePlayerShortSeekStepSeconds(value),
                ).apply()

    var playerHoldSeekSpeed: Float
        get() {
            val v = prefs.getFloat(KEY_PLAYER_HOLD_SEEK_SPEED, PLAYER_HOLD_SEEK_SPEED_DEFAULT)
            if (!v.isFinite()) return PLAYER_HOLD_SEEK_SPEED_DEFAULT
            return v.coerceIn(1.5f, 4.0f)
        }
        set(value) = prefs.edit().putFloat(KEY_PLAYER_HOLD_SEEK_SPEED, value.coerceIn(1.5f, 4.0f)).apply()

    var playerHoldSeekMode: String
        get() {
            val raw = prefs.getString(KEY_PLAYER_HOLD_SEEK_MODE, PLAYER_HOLD_SEEK_MODE_SPEED) ?: PLAYER_HOLD_SEEK_MODE_SPEED
            val v = raw.trim()
            return when (v) {
                PLAYER_HOLD_SEEK_MODE_SPEED,
                PLAYER_HOLD_SEEK_MODE_SCRUB,
                PLAYER_HOLD_SEEK_MODE_SCRUB_FIXED_TIME,
                -> v

                else -> PLAYER_HOLD_SEEK_MODE_SPEED
            }
        }
        set(value) {
            val v =
                when (value) {
                    PLAYER_HOLD_SEEK_MODE_SPEED,
                    PLAYER_HOLD_SEEK_MODE_SCRUB,
                    PLAYER_HOLD_SEEK_MODE_SCRUB_FIXED_TIME,
                    -> value

                    else -> PLAYER_HOLD_SEEK_MODE_SPEED
                }
            prefs.edit().putString(KEY_PLAYER_HOLD_SEEK_MODE, v).apply()
        }

    var playerHoldSpeedReleaseMode: String
        get() = PlayerHoldSpeedModes.normalize(prefs.getString(KEY_PLAYER_HOLD_SPEED_RELEASE_MODE, null))
        set(value) = prefs.edit().putString(KEY_PLAYER_HOLD_SPEED_RELEASE_MODE, PlayerHoldSpeedModes.normalize(value)).apply()

    var playerHoldScrubTraverseSeconds: Int
        get() =
            normalizePlayerHoldScrubSeconds(
                prefs.getInt(KEY_PLAYER_HOLD_SCRUB_TRAVERSE_SECONDS, PLAYER_HOLD_SCRUB_SECONDS_DEFAULT),
            )
        set(value) =
            prefs.edit()
                .putInt(
                    KEY_PLAYER_HOLD_SCRUB_TRAVERSE_SECONDS,
                    normalizePlayerHoldScrubSeconds(value),
                ).apply()

    var playerHoldScrubFixedStepSeconds: Int
        get() =
            normalizePlayerHoldScrubSeconds(
                prefs.getInt(KEY_PLAYER_HOLD_SCRUB_FIXED_STEP_SECONDS, PLAYER_HOLD_SCRUB_SECONDS_DEFAULT),
            )
        set(value) =
            prefs.edit()
                .putInt(
                    KEY_PLAYER_HOLD_SCRUB_FIXED_STEP_SECONDS,
                    normalizePlayerHoldScrubSeconds(value),
                ).apply()

    var playerAutoResumeEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_AUTO_RESUME_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_AUTO_RESUME_ENABLED, value).apply()

    var playbackHistoryMode: PlaybackHistoryMode
        get() = PlaybackHistoryMode.fromPreferenceValue(prefs.getString(KEY_PLAYBACK_HISTORY_MODE, null))
        set(value) = prefs.edit().putString(KEY_PLAYBACK_HISTORY_MODE, value.preferenceValue).apply()

    var playerAutoSkipSegmentsEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_AUTO_SKIP_SEGMENTS_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_AUTO_SKIP_SEGMENTS_ENABLED, value).apply()

    var playerAutoSkipSegmentCategories: List<String>
        get() {
            if (!prefs.contains(KEY_PLAYER_AUTO_SKIP_SEGMENT_CATEGORIES)) {
                return SponsorBlockCategories.AUTO_SKIP_KEYS
            }
            return SponsorBlockCategories.normalizeSelectedAutoSkipCategories(
                loadStringList(KEY_PLAYER_AUTO_SKIP_SEGMENT_CATEGORIES),
            )
        }
        set(value) {
            saveStringList(
                KEY_PLAYER_AUTO_SKIP_SEGMENT_CATEGORIES,
                SponsorBlockCategories.normalizeSelectedAutoSkipCategories(value),
            )
        }

    /** 每类片段的处理方式；老用户从「自动跳过片段类型」迁移：选中的=总是跳过，没选的=禁用。 */
    var playerAutoSkipCategoryActions: Map<String, SponsorBlockActionMode>
        get() {
            val raw = prefs.getString(KEY_PLAYER_AUTO_SKIP_CATEGORY_ACTIONS, null)?.trim().orEmpty()
            if (raw.isBlank()) {
                // 迁移：老设置里没记录过处理方式
                val legacy =
                    if (prefs.contains(KEY_PLAYER_AUTO_SKIP_SEGMENT_CATEGORIES)) {
                        playerAutoSkipSegmentCategories.toSet()
                    } else {
                        SponsorBlockCategories.AUTO_SKIP_KEYS.toSet()
                    }
                return SponsorBlockCategories.AUTO_SKIP_KEYS.associateWith { key ->
                    if (key in legacy) SponsorBlockActionMode.ALWAYS_SKIP else SponsorBlockActionMode.DISABLED
                }
            }
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            val map = HashMap<String, SponsorBlockActionMode>()
            for (key in SponsorBlockCategories.AUTO_SKIP_KEYS) {
                val mode = SponsorBlockActionMode.fromPrefValue(parsed?.optString(key, ""))
                map[key] = mode
            }
            return map
        }
        set(value) {
            val obj = JSONObject()
            for (key in SponsorBlockCategories.AUTO_SKIP_KEYS) {
                obj.put(key, (value[key] ?: SponsorBlockActionMode.ALWAYS_SKIP).prefValue)
            }
            prefs.edit().putString(KEY_PLAYER_AUTO_SKIP_CATEGORY_ACTIONS, obj.toString()).apply()
            // 兼容旧字段：可自动跳过的分类同步进「自动跳过片段类型」
            playerAutoSkipSegmentCategories =
                SponsorBlockCategories.AUTO_SKIP_KEYS.filter { key ->
                    val mode = value[key] ?: SponsorBlockActionMode.ALWAYS_SKIP
                    mode == SponsorBlockActionMode.ALWAYS_SKIP || mode == SponsorBlockActionMode.SKIP_ONCE
                }
        }

    /** 片段最短时长（秒）：短于它的片段不自动跳过；0 = 不限制。 */
    var playerAutoSkipMinSegmentSeconds: Int
        get() {
            val v = prefs.getInt(KEY_PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS, PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_DEFAULT)
            return if (v in PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_OPTIONS) v else PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_DEFAULT
        }
        set(value) = prefs.edit().putInt(KEY_PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS, value).apply()

    /** 跳过成功后的「已跳过xx片段」提示，可关。 */
    var playerAutoSkipSkipHintEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_AUTO_SKIP_SKIP_HINT, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_AUTO_SKIP_SKIP_HINT, value).apply()

    /** 跳过片段后向服务器上报「看过」（用于统计为大家节省的次数），可关。 */
    var playerAutoSkipReportViewed: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_AUTO_SKIP_REPORT_VIEWED, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_AUTO_SKIP_REPORT_VIEWED, value).apply()

    /** 每类片段在进度条上的颜色（category → ARGB）；没记录的类用默认色。 */
    var playerAutoSkipCategoryColors: Map<String, Int>
        get() {
            val raw = prefs.getString(KEY_PLAYER_AUTO_SKIP_CATEGORY_COLORS, null)?.trim().orEmpty()
            if (raw.isBlank()) return emptyMap()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
            val map = HashMap<String, Int>()
            for (key in SponsorBlockCategories.AUTO_SKIP_KEYS) {
                val color = obj.optLong(key, -1L)
                if (color in 0x01000000L..0xFFFFFFFFL) map[key] = color.toInt()
            }
            return map
        }
        set(value) {
            if (value.isEmpty()) {
                prefs.edit().remove(KEY_PLAYER_AUTO_SKIP_CATEGORY_COLORS).apply()
                return
            }
            val obj = JSONObject()
            for ((key, color) in value) {
                if (key in SponsorBlockCategories.AUTO_SKIP_KEYS) obj.put(key, color.toLong() and 0xFFFFFFFFL)
            }
            prefs.edit().putString(KEY_PLAYER_AUTO_SKIP_CATEGORY_COLORS, obj.toString()).apply()
        }

    var playerAutoSkipServerBaseUrl: String
        get() =
            normalizePlayerAutoSkipServerBaseUrl(prefs.getString(KEY_PLAYER_AUTO_SKIP_SERVER_BASE_URL, null))
                ?: DEFAULT_PLAYER_AUTO_SKIP_SERVER_BASE_URL
        set(value) {
            val normalized = normalizePlayerAutoSkipServerBaseUrl(value) ?: DEFAULT_PLAYER_AUTO_SKIP_SERVER_BASE_URL
            if (normalized == DEFAULT_PLAYER_AUTO_SKIP_SERVER_BASE_URL) {
                prefs.edit().remove(KEY_PLAYER_AUTO_SKIP_SERVER_BASE_URL).apply()
            } else {
                prefs.edit().putString(KEY_PLAYER_AUTO_SKIP_SERVER_BASE_URL, normalized).apply()
            }
        }

    var sponsorBlockPrivateUserId: String
        get() {
            val cached =
                prefs.getString(KEY_SPONSOR_BLOCK_PRIVATE_USER_ID, null)
                    ?.trim()
                    ?.takeIf { isValidSponsorBlockPrivateUserId(it) }
            if (cached != null) return cached
            val generated = generateSponsorBlockPrivateUserId()
            prefs.edit().putString(KEY_SPONSOR_BLOCK_PRIVATE_USER_ID, generated).apply()
            return generated
        }
        set(value) {
            val normalized = value.trim()
            if (isValidSponsorBlockPrivateUserId(normalized)) {
                prefs.edit().putString(KEY_SPONSOR_BLOCK_PRIVATE_USER_ID, normalized).apply()
            }
        }

    var playerOpenDetailBeforePlay: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_OPEN_DETAIL_BEFORE_PLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_OPEN_DETAIL_BEFORE_PLAY, value).apply()

    var fullscreenEnabled: Boolean
        // 默认不全屏（39 号随 xmbl4399 保留的默认值改动）
        get() = prefs.getBoolean(KEY_FULLSCREEN, false)
        set(value) = prefs.edit().putBoolean(KEY_FULLSCREEN, value).apply()

    var avoidDisplayCutout: Boolean
        get() = prefs.getBoolean(KEY_AVOID_DISPLAY_CUTOUT, true)
        set(value) = prefs.edit().putBoolean(KEY_AVOID_DISPLAY_CUTOUT, value).apply()

    var tabSwitchFollowsFocus: Boolean
        get() = prefs.getBoolean(KEY_TAB_SWITCH_FOLLOWS_FOCUS, true)
        set(value) = prefs.edit().putBoolean(KEY_TAB_SWITCH_FOLLOWS_FOCUS, value).apply()

    var mainAutoHideSidebarOnEnterContent: Boolean
        get() = prefs.getBoolean(KEY_MAIN_AUTO_HIDE_SIDEBAR_ON_ENTER_CONTENT, false)
        set(value) = prefs.edit().putBoolean(KEY_MAIN_AUTO_HIDE_SIDEBAR_ON_ENTER_CONTENT, value).apply()

    /**
     * Main page (Home/Category/Live/My) "Back" key focus-return scheme.
     *
     * Applied when focus is inside a page content area:
     * - Tab pages: focus is inside the ViewPager content.
     * - Dynamic page: focus is inside the page root (no tabs).
     *
     * Schemes:
     * - [MAIN_BACK_FOCUS_SCHEME_A] (Default): content -> focus current tab; tab -> focus sidebar.
     * - [MAIN_BACK_FOCUS_SCHEME_B]: content -> go to tab0 content; when already at tab0 content -> focus sidebar.
     * - [MAIN_BACK_FOCUS_SCHEME_C]: content -> focus sidebar.
     *
     * Notes:
     * - Search has its own back behavior (input/results panels).
     * - App-level navigation (return to startup page / exit) is still handled by MainActivity when unconsumed.
     */
    var mainBackFocusScheme: String
        get() {
            val raw = prefs.getString(KEY_MAIN_BACK_FOCUS_SCHEME, MAIN_BACK_FOCUS_SCHEME_A) ?: MAIN_BACK_FOCUS_SCHEME_A
            val v = raw.trim()
            return when (v) {
                MAIN_BACK_FOCUS_SCHEME_A,
                MAIN_BACK_FOCUS_SCHEME_B,
                MAIN_BACK_FOCUS_SCHEME_C,
                -> v
                else -> MAIN_BACK_FOCUS_SCHEME_A
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    MAIN_BACK_FOCUS_SCHEME_A,
                    MAIN_BACK_FOCUS_SCHEME_B,
                    MAIN_BACK_FOCUS_SCHEME_C,
                    -> v
                    else -> MAIN_BACK_FOCUS_SCHEME_A
            }
            prefs.edit().putString(KEY_MAIN_BACK_FOCUS_SCHEME, normalized).apply()
        }

    var videoCardLongPressAction: String
        get() = normalizeVideoCardLongPressAction(prefs.getString(KEY_VIDEO_CARD_LONG_PRESS_ACTION, VIDEO_CARD_LONG_PRESS_ACTION_MANUAL))
        set(value) = prefs.edit().putString(KEY_VIDEO_CARD_LONG_PRESS_ACTION, normalizeVideoCardLongPressAction(value)).apply()

    var playerDebugEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_DEBUG, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_DEBUG, value).apply()

    var globalBlacklistEnabled: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_BLACKLIST_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_GLOBAL_BLACKLIST_ENABLED, value).apply()

    var playerDoubleBackToExit: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_DOUBLE_BACK_TO_EXIT, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_DOUBLE_BACK_TO_EXIT, value).apply()

    var screenOrientationMode: String
        get() = prefs.getString(KEY_SCREEN_ORIENTATION_MODE, SCREEN_ORIENTATION_AUTO) ?: SCREEN_ORIENTATION_AUTO
        set(value) = prefs.edit().putString(KEY_SCREEN_ORIENTATION_MODE, value).apply()

    var tunnelPlaybackEnabled: Boolean
        get() = prefs.getBoolean(KEY_TUNNEL_PLAYBACK_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_TUNNEL_PLAYBACK_ENABLED, value).apply()

    var customCdnEnabled: Boolean
        get() = prefs.getBoolean(KEY_CUSTOM_CDN_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_CUSTOM_CDN_ENABLED, value).apply()

    var customCdnUpos: String
        get() = prefs.getString(KEY_CUSTOM_CDN_UPOS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CUSTOM_CDN_UPOS, value.trim()).apply()

    var cdnFullOverride: Boolean
        get() = prefs.getBoolean(KEY_CDN_FULL_OVERRIDE, false)
        set(value) = prefs.edit().putBoolean(KEY_CDN_FULL_OVERRIDE, value).apply()

    var cdnAllowHouse: Boolean
        get() = prefs.getBoolean(KEY_CDN_ALLOW_HOUSE, false)
        set(value) = prefs.edit().putBoolean(KEY_CDN_ALLOW_HOUSE, value).apply()

    var cdnCustomNodes: String
        get() = prefs.getString(KEY_CDN_CUSTOM_NODES, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CDN_CUSTOM_NODES, value).apply()

    var danmakuSpeedSyncPlayback: Boolean
        get() = prefs.getBoolean(KEY_DANMAKU_SPEED_SYNC_PLAYBACK, false)
        set(value) = prefs.edit().putBoolean(KEY_DANMAKU_SPEED_SYNC_PLAYBACK, value).apply()

    var playerHighEnergyProgressEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_HIGH_ENERGY_PROGRESS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_HIGH_ENERGY_PROGRESS_ENABLED, value).apply()

    var playerHighEnergyProgressColored: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_HIGH_ENERGY_PROGRESS_COLORED, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_HIGH_ENERGY_PROGRESS_COLORED, value).apply()

    var playerSkipOpeningEnding: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_SKIP_OPENING_ENDING, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_SKIP_OPENING_ENDING, value).apply()

    var playerPerfMonitorEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_PERF_MONITOR_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_PERF_MONITOR_ENABLED, value).apply()

    var inputDiagnosticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_INPUT_DIAGNOSTICS_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_INPUT_DIAGNOSTICS_ENABLED, value).apply()

    var startupPassword: String
        get() = prefs.getString(KEY_STARTUP_PASSWORD, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STARTUP_PASSWORD, value).apply()

    var contentFilterEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONTENT_FILTER_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_CONTENT_FILTER_ENABLED, value).apply()

    var contentFilterKeywords: String
        get() = prefs.getString(KEY_CONTENT_FILTER_KEYWORDS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CONTENT_FILTER_KEYWORDS, value).apply()

    var contentFilterRegex: String
        get() = prefs.getString(KEY_CONTENT_FILTER_REGEX, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CONTENT_FILTER_REGEX, value).apply()

    var contentFilterMinPlayCount: Int
        get() = prefs.getInt(KEY_CONTENT_FILTER_MIN_PLAY_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_CONTENT_FILTER_MIN_PLAY_COUNT, value).apply()

    var contentFilterMinDanmaku: Int
        get() = prefs.getInt(KEY_CONTENT_FILTER_MIN_DANMAKU, 0)
        set(value) = prefs.edit().putInt(KEY_CONTENT_FILTER_MIN_DANMAKU, value).apply()

    var sleepTimerMinutes: Int
        get() = prefs.getInt(KEY_SLEEP_TIMER_MINUTES, 0)
        set(value) = prefs.edit().putInt(KEY_SLEEP_TIMER_MINUTES, value).apply()

    var playerSpeedFollowUp: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_SPEED_FOLLOW_UP, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_SPEED_FOLLOW_UP, value).apply()


    var playerDownKeyOsdFocusTarget: String
        get() {
            val raw =
                prefs.getString(KEY_PLAYER_DOWN_KEY_OSD_FOCUS_TARGET, PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE)
                    ?: PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE
            val value = raw.trim()
            val normalized =
                when (value) {
                    PLAYER_DOWN_KEY_OSD_FOCUS_RECOMMEND_LEGACY,
                    PLAYER_DOWN_KEY_OSD_FOCUS_PLAYLIST_LEGACY,
                    -> PLAYER_DOWN_KEY_OSD_FOCUS_LIST_PANEL

                    else -> value
                }
            return when (normalized) {
                PLAYER_DOWN_KEY_OSD_FOCUS_PREV,
                PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE,
                PLAYER_DOWN_KEY_OSD_FOCUS_NEXT,
                PLAYER_DOWN_KEY_OSD_FOCUS_SUBTITLE,
                PLAYER_DOWN_KEY_OSD_FOCUS_DANMAKU,
                PLAYER_DOWN_KEY_OSD_FOCUS_COMMENTS,
                PLAYER_DOWN_KEY_OSD_FOCUS_DETAIL,
                PLAYER_DOWN_KEY_OSD_FOCUS_UP,
                PLAYER_DOWN_KEY_OSD_FOCUS_LIKE,
                PLAYER_DOWN_KEY_OSD_FOCUS_COIN,
                PLAYER_DOWN_KEY_OSD_FOCUS_FAV,
                PLAYER_DOWN_KEY_OSD_FOCUS_LIST_PANEL,
                PLAYER_DOWN_KEY_OSD_FOCUS_SPONSOR_SUBMIT,
                PLAYER_DOWN_KEY_OSD_FOCUS_ADVANCED,
                -> normalized

                else -> PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE
            }
        }
        set(value) {
            val next =
                when (value) {
                    PLAYER_DOWN_KEY_OSD_FOCUS_PREV,
                    PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE,
                    PLAYER_DOWN_KEY_OSD_FOCUS_NEXT,
                    PLAYER_DOWN_KEY_OSD_FOCUS_SUBTITLE,
                    PLAYER_DOWN_KEY_OSD_FOCUS_DANMAKU,
                    PLAYER_DOWN_KEY_OSD_FOCUS_COMMENTS,
                    PLAYER_DOWN_KEY_OSD_FOCUS_DETAIL,
                    PLAYER_DOWN_KEY_OSD_FOCUS_UP,
                    PLAYER_DOWN_KEY_OSD_FOCUS_LIKE,
                    PLAYER_DOWN_KEY_OSD_FOCUS_COIN,
                    PLAYER_DOWN_KEY_OSD_FOCUS_FAV,
                    PLAYER_DOWN_KEY_OSD_FOCUS_LIST_PANEL,
                    PLAYER_DOWN_KEY_OSD_FOCUS_SPONSOR_SUBMIT,
                    PLAYER_DOWN_KEY_OSD_FOCUS_ADVANCED,
                    -> value

                    else -> PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE
                }
            prefs.edit().putString(KEY_PLAYER_DOWN_KEY_OSD_FOCUS_TARGET, next).apply()
        }

    var playerTogglePlayStateShowOsd: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_TOGGLE_PLAY_STATE_SHOW_OSD, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_TOGGLE_PLAY_STATE_SHOW_OSD, value).apply()

    var playerPersistentBottomProgressEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_PERSISTENT_BOTTOM_PROGRESS, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_PERSISTENT_BOTTOM_PROGRESS, value).apply()

    var playerPersistentBottomProgressHeightDp: Int
        get() {
            val v = prefs.getInt(KEY_PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT, PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_DEFAULT)
            return if (PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_OPTIONS.contains(v)) {
                v
            } else {
                PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_DEFAULT
            }
        }
        set(value) = prefs.edit().putInt(KEY_PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT, value).apply()

    var playerPersistentClockEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_PERSISTENT_CLOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_PERSISTENT_CLOCK, value).apply()

    // 提示条卡片左侧是否显示应用图标；隐藏时卡片变窄（窄掉的=图标位+间距），文字排版不变（73 号⑦）
    var toastShowAppIcon: Boolean
        get() = prefs.getBoolean(KEY_TOAST_SHOW_APP_ICON, true)
        set(value) = prefs.edit().putBoolean(KEY_TOAST_SHOW_APP_ICON, value).apply()

    // 播放器底部列表面板的「推荐」标签：false=隐藏（连播模式=推荐时落到分P）（73 号②）
    var playerShowRecommendList: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_SHOW_RECOMMEND_LIST, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_SHOW_RECOMMEND_LIST, value).apply()

    // 遥控上/下键互换：false=原行为（上=列表面板快捷/进度条，下=控制按钮行），true=对调（73 号①）
    var playerDpadUpDownSwapped: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_DPAD_UP_DOWN_SWAP, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_DPAD_UP_DOWN_SWAP, value).apply()

    // 直播关注页只看正在直播：false=原样显示全部关注主播，true=过滤没开播的（73 号⑩）
    var liveFollowingOnlyLive: Boolean
        get() = prefs.getBoolean(KEY_LIVE_FOLLOWING_ONLY_LIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_LIVE_FOLLOWING_ONLY_LIVE, value).apply()

    // 播放器评论卡背景：false=纯黑（原样），true=跟随页面主题底色（73 号⑥）
    var playerCommentCardFollowTheme: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_COMMENT_CARD_FOLLOW_THEME, false)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_COMMENT_CARD_FOLLOW_THEME, value).apply()

    var playerTouchGesturesEnabled: Boolean
        get() {
            if (!prefs.contains(KEY_PLAYER_TOUCH_GESTURES_ENABLED)) return defaultPlayerTouchGesturesEnabled
            return prefs.getBoolean(KEY_PLAYER_TOUCH_GESTURES_ENABLED, defaultPlayerTouchGesturesEnabled)
        }
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_TOUCH_GESTURES_ENABLED, value).apply()

    var playerVideoShotPreviewSize: String
        get() {
            val raw = prefs.getString(KEY_PLAYER_VIDEOSHOT_PREVIEW_SIZE, PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM)
                ?: PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM
            val v = raw.trim()
            return when (v) {
                PLAYER_VIDEOSHOT_PREVIEW_SIZE_OFF,
                PLAYER_VIDEOSHOT_PREVIEW_SIZE_SMALL,
                PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM,
                PLAYER_VIDEOSHOT_PREVIEW_SIZE_LARGE,
                -> v
                else -> PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    PLAYER_VIDEOSHOT_PREVIEW_SIZE_OFF,
                    PLAYER_VIDEOSHOT_PREVIEW_SIZE_SMALL,
                    PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM,
                    PLAYER_VIDEOSHOT_PREVIEW_SIZE_LARGE,
                    -> v
                    else -> PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM
                }
            prefs.edit().putString(KEY_PLAYER_VIDEOSHOT_PREVIEW_SIZE, normalized).apply()
        }

    var playerAudioBalanceLevel: String
        get() {
            val raw = prefs.getString(KEY_PLAYER_AUDIO_BALANCE_LEVEL, PLAYER_AUDIO_BALANCE_OFF) ?: PLAYER_AUDIO_BALANCE_OFF
            val v = raw.trim()
            return when (v) {
                PLAYER_AUDIO_BALANCE_OFF,
                PLAYER_AUDIO_BALANCE_LOW,
                PLAYER_AUDIO_BALANCE_MEDIUM,
                PLAYER_AUDIO_BALANCE_HIGH,
                -> v

                else -> PLAYER_AUDIO_BALANCE_OFF
            }
        }
        set(value) {
            val v = value.trim()
            val normalized =
                when (v) {
                    PLAYER_AUDIO_BALANCE_LOW -> PLAYER_AUDIO_BALANCE_LOW
                    PLAYER_AUDIO_BALANCE_MEDIUM -> PLAYER_AUDIO_BALANCE_MEDIUM
                    PLAYER_AUDIO_BALANCE_HIGH -> PLAYER_AUDIO_BALANCE_HIGH
                    else -> PLAYER_AUDIO_BALANCE_OFF
                }
            prefs.edit().putString(KEY_PLAYER_AUDIO_BALANCE_LEVEL, normalized).apply()
        }

    var playerPlaybackMode: String
        get() = PlayerPlaybackModes.normalize(prefs.getString(KEY_PLAYER_PLAYBACK_MODE, PLAYER_PLAYBACK_MODE_PARTS_LIST))
        set(value) = prefs.edit().putString(KEY_PLAYER_PLAYBACK_MODE, PlayerPlaybackModes.normalize(value)).apply()

    var playerVideoFillMode: String
        get() = VideoFillMode.fromPrefValue(prefs.getString(KEY_PLAYER_VIDEO_FILL_MODE, null)).prefValue
        set(value) = prefs.edit().putString(KEY_PLAYER_VIDEO_FILL_MODE, VideoFillMode.fromPrefValue(value).prefValue).apply()

    var playerSettingsApplyToGlobal: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_SETTINGS_APPLY_TO_GLOBAL, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_SETTINGS_APPLY_TO_GLOBAL, value).apply()

    var playerUpQuickCardEnabled: Boolean
        get() = prefs.getBoolean(KEY_PLAYER_UP_QUICK_CARD_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAYER_UP_QUICK_CARD_ENABLED, value).apply()

    var playerOsdButtons: List<String>
        get() {
            // IMPORTANT:
            // - If the key doesn't exist yet, user never configured OSD -> return our default set.
            // - If the key exists (even if empty), respect it and only normalize (e.g. keep Play/Pause).
            if (!prefs.contains(KEY_PLAYER_OSD_BUTTONS)) return DEFAULT_PLAYER_OSD_BUTTONS
            val stored = loadStringList(KEY_PLAYER_OSD_BUTTONS)
            val normalized = normalizePlayerOsdButtons(stored)
            return migratePlayerOsdDetailButtonIfNeeded(normalized)
        }
        set(value) {
            saveStringList(KEY_PLAYER_OSD_BUTTONS, normalizePlayerOsdButtons(value))
            // Once user manually configures OSD buttons, never force-enable new buttons again.
            prefs.edit().putBoolean(KEY_PLAYER_OSD_BUTTONS_DETAIL_MIGRATED, true).apply()
        }

    var cardLongPressActions: List<String>
        get() {
            // IMPORTANT: 未配置过=默认组合；配置过（哪怕清空）=尊重用户选择，仅做合法性归一。
            if (!prefs.contains(KEY_CARD_LONG_PRESS_ACTIONS)) return DEFAULT_CARD_LONG_PRESS_ACTIONS
            return normalizeCardLongPressActions(loadStringList(KEY_CARD_LONG_PRESS_ACTIONS))
        }
        set(value) {
            saveStringList(KEY_CARD_LONG_PRESS_ACTIONS, normalizeCardLongPressActions(value))
        }

    var toViewCardLongPressActions: List<String>
        get() = if (!prefs.contains(KEY_TO_VIEW_CARD_LONG_PRESS_ACTIONS)) DEFAULT_TO_VIEW_CARD_LONG_PRESS_ACTIONS
            else normalizeContextCardActions(loadStringList(KEY_TO_VIEW_CARD_LONG_PRESS_ACTIONS), isToView = true)
        set(value) { saveStringList(KEY_TO_VIEW_CARD_LONG_PRESS_ACTIONS, normalizeContextCardActions(value, isToView = true)) }

    var listCardLongPressActions: List<String>
        get() = if (!prefs.contains(KEY_LIST_CARD_LONG_PRESS_ACTIONS)) DEFAULT_LIST_CARD_LONG_PRESS_ACTIONS
            else normalizeContextCardActions(loadStringList(KEY_LIST_CARD_LONG_PRESS_ACTIONS), isToView = false)
        set(value) { saveStringList(KEY_LIST_CARD_LONG_PRESS_ACTIONS, normalizeContextCardActions(value, isToView = false)) }

    // Keep hidden rows in the ordering as well as the visible subset. Legacy installs initially
    // use the existing enabled order, with remaining options appended by the dialog.
    var cardLongPressOrder: List<String>
        get() = if (prefs.contains(KEY_CARD_LONG_PRESS_ORDER)) normalizeCardLongPressActions(loadStringList(KEY_CARD_LONG_PRESS_ORDER)) else cardLongPressActions
        set(value) { saveStringList(KEY_CARD_LONG_PRESS_ORDER, normalizeCardLongPressActions(value)) }
    var toViewCardLongPressOrder: List<String>
        get() = if (prefs.contains(KEY_TO_VIEW_CARD_LONG_PRESS_ORDER)) normalizeContextCardActions(loadStringList(KEY_TO_VIEW_CARD_LONG_PRESS_ORDER), true) else toViewCardLongPressActions
        set(value) { saveStringList(KEY_TO_VIEW_CARD_LONG_PRESS_ORDER, normalizeContextCardActions(value, true)) }
    var listCardLongPressOrder: List<String>
        get() = if (prefs.contains(KEY_LIST_CARD_LONG_PRESS_ORDER)) normalizeContextCardActions(loadStringList(KEY_LIST_CARD_LONG_PRESS_ORDER), false) else listCardLongPressActions
        set(value) { saveStringList(KEY_LIST_CARD_LONG_PRESS_ORDER, normalizeContextCardActions(value, false)) }

    fun resetToViewCardLongPressActions() { prefs.edit().remove(KEY_TO_VIEW_CARD_LONG_PRESS_ACTIONS).remove(KEY_TO_VIEW_CARD_LONG_PRESS_ORDER).apply() }
    fun resetListCardLongPressActions() { prefs.edit().remove(KEY_LIST_CARD_LONG_PRESS_ACTIONS).remove(KEY_LIST_CARD_LONG_PRESS_ORDER).apply() }

    private fun normalizeContextCardActions(value: List<String>, isToView: Boolean): List<String> {
        val allowed = if (isToView) (CARD_LONG_PRESS_ACTION_KEYS - CARD_ACTION_WATCH_LATER) + CARD_ACTION_CLEAR_PROGRESS + CARD_ACTION_REMOVE
                      else CARD_LONG_PRESS_ACTION_KEYS + CARD_ACTION_REMOVE
        return value.map { it.trim() }.filter { it in allowed }.distinct()
    }

    /** 85 号：控制栏按钮恢复未配置状态（回到默认组合与顺序）。 */
    fun resetPlayerOsdButtons() {
        prefs.edit().remove(KEY_PLAYER_OSD_BUTTONS).apply()
    }

    /** 85 号：普通视频卡片长按菜单按钮恢复未配置状态（回到默认组合与顺序）。 */
    fun resetCardLongPressActions() {
        prefs.edit().remove(KEY_CARD_LONG_PRESS_ACTIONS).remove(KEY_CARD_LONG_PRESS_ORDER).apply()
    }

    internal var playerCustomShortcuts: List<PlayerCustomShortcut>
        get() = PlayerCustomShortcutsStore.parse(prefs.getString(KEY_PLAYER_CUSTOM_SHORTCUTS, null))
        set(value) {
            if (value.isEmpty()) {
                prefs.edit().remove(KEY_PLAYER_CUSTOM_SHORTCUTS).apply()
            } else {
                prefs.edit().putString(KEY_PLAYER_CUSTOM_SHORTCUTS, PlayerCustomShortcutsStore.serialize(value)).apply()
            }
        }

    var gridSpanCount: Int
        get() {
            val stored = prefs.getInt(KEY_GRID_SPAN, 3)
            val span = if (stored <= 0) 3 else stored
            return span.coerceIn(1, 6)
        }
        set(value) {
            val span = if (value <= 0) 3 else value
            prefs.edit().putInt(KEY_GRID_SPAN, span.coerceIn(1, 6)).apply()
        }

    var dynamicGridSpanCount: Int
        get() = prefs.getInt(KEY_DYNAMIC_GRID_SPAN, 2)
        set(value) = prefs.edit().putInt(KEY_DYNAMIC_GRID_SPAN, value).apply()

    /** 合并重复弹幕的时间窗口秒数；0=不合并。老开关（danmaku_merge_duplicate）关 → 0，开 → 5 秒。 */
    var danmakuMergeWindowSeconds: Int
        get() {
            val stored = prefs.getInt(KEY_DANMAKU_MERGE_SECONDS, -1)
            if (stored >= 0) return stored
            return if (prefs.getBoolean(KEY_DANMAKU_MERGE_DUPLICATE, true)) 5 else 0
        }
        set(value) = prefs.edit().putInt(KEY_DANMAKU_MERGE_SECONDS, value.coerceAtLeast(0)).apply()

    /** 直播页的渲染视图；未单独设置过时跟随「渲染视图」（点播）的值。 */
    var playerRenderViewTypeLive: String
        get() {
            if (!prefs.contains(KEY_PLAYER_RENDER_VIEW_LIVE)) return playerRenderViewType
            val raw = prefs.getString(KEY_PLAYER_RENDER_VIEW_LIVE, null)?.trim().orEmpty()
            return when (raw) {
                PLAYER_RENDER_VIEW_SURFACE_VIEW,
                PLAYER_RENDER_VIEW_TEXTURE_VIEW,
                -> raw

                else -> PLAYER_RENDER_VIEW_SURFACE_VIEW
            }
        }
        set(value) {
            val v =
                when (value.trim()) {
                    PLAYER_RENDER_VIEW_TEXTURE_VIEW -> PLAYER_RENDER_VIEW_TEXTURE_VIEW
                    else -> PLAYER_RENDER_VIEW_SURFACE_VIEW
                }
            prefs.edit().putString(KEY_PLAYER_RENDER_VIEW_LIVE, v).apply()
        }

    var pgcGridSpanCount: Int
        get() {
            // 默认 7（39 号随 xmbl4399 保留的默认值改动；可选上限 1–9）
            val stored = prefs.getInt(KEY_PGC_GRID_SPAN, 7)
            val span = if (stored <= 0) 7 else stored
            return span.coerceIn(1, 9)
        }
        set(value) {
            val span = if (value <= 0) 6 else value
            prefs.edit().putInt(KEY_PGC_GRID_SPAN, span.coerceIn(1, 9)).apply()
        }

    var pgcEpisodeOrderReversed: Boolean
        get() = prefs.getBoolean(KEY_PGC_EPISODE_ORDER_REVERSED, false)
        set(value) = prefs.edit().putBoolean(KEY_PGC_EPISODE_ORDER_REVERSED, value).apply()

    var searchHistory: List<String>
        get() = loadStringList(KEY_SEARCH_HISTORY)
        set(value) = saveStringList(KEY_SEARCH_HISTORY, value)

    fun followedCollectionLastBvid(viewerMid: Long, ownerMid: Long, seasonId: Long): String? {
        if (viewerMid <= 0L || ownerMid <= 0L || seasonId <= 0L) return null
        return playbackStatePrefs
            .getString(followedCollectionResumeKey(viewerMid, ownerMid, seasonId, "bvid"), null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    fun followedCollectionLastTitle(viewerMid: Long, ownerMid: Long, seasonId: Long): String? {
        if (viewerMid <= 0L || ownerMid <= 0L || seasonId <= 0L) return null
        return playbackStatePrefs
            .getString(followedCollectionResumeKey(viewerMid, ownerMid, seasonId, "title"), null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    fun setFollowedCollectionLastPlayback(
        viewerMid: Long,
        ownerMid: Long,
        seasonId: Long,
        bvid: String,
        title: String?,
    ) {
        if (viewerMid <= 0L || ownerMid <= 0L || seasonId <= 0L) return
        val bvidKey = followedCollectionResumeKey(viewerMid, ownerMid, seasonId, "bvid")
        val titleKey = followedCollectionResumeKey(viewerMid, ownerMid, seasonId, "title")
        val normalizedBvid = bvid.trim()
        val normalizedTitle = title?.trim().orEmpty()
        if (normalizedBvid.isBlank()) {
            playbackStatePrefs.edit().remove(bvidKey).remove(titleKey).apply()
        } else {
            playbackStatePrefs.edit()
                .putString(bvidKey, normalizedBvid)
                .putString(titleKey, normalizedTitle)
                .apply()
        }
    }

    private fun followedCollectionResumeKey(viewerMid: Long, ownerMid: Long, seasonId: Long, field: String): String =
        "followed_collection_${field}_${viewerMid}_${ownerMid}_$seasonId"

    var gaiaVgateVVoucher: String?
        get() = prefs.getString(KEY_GAIA_VGATE_V_VOUCHER, null)?.trim()?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_GAIA_VGATE_V_VOUCHER, value?.trim()).apply()

    var gaiaVgateVVoucherSavedAtMs: Long
        get() = prefs.getLong(KEY_GAIA_VGATE_V_VOUCHER_SAVED_AT_MS, -1L)
        set(value) = prefs.edit().putLong(KEY_GAIA_VGATE_V_VOUCHER_SAVED_AT_MS, value).apply()

    fun addSearchHistory(keyword: String, maxSize: Int = 20) {
        val k = keyword.trim()
        if (k.isBlank()) return
        val old = searchHistory
        val out = ArrayList<String>(old.size + 1)
        out.add(k)
        for (item in old) {
            if (item.equals(k, ignoreCase = true)) continue
            out.add(item)
            if (out.size >= maxSize) break
        }
        searchHistory = out
    }

    fun clearSearchHistory() {
        prefs.edit().remove(KEY_SEARCH_HISTORY).apply()
    }

    fun removeSearchHistory(keyword: String) {
        val target = keyword.trim()
        if (target.isBlank()) return
        searchHistory = searchHistory.filterNot { it.equals(target, ignoreCase = true) }
    }

    fun exportConfigSnapshotJson(): JSONObject =
        SharedPreferencesSnapshot.encode(
            prefs = prefs,
            excludeKeys = CREDENTIAL_KEYS,
        )

    fun exportDiagnosticsSnapshotJson(): JSONObject =
        SharedPreferencesSnapshot.encode(
            prefs = prefs,
            excludeKeys = DIAGNOSTIC_EXCLUDED_KEYS,
        )

    fun exportCredentialsSnapshotJson(): JSONObject =
        SharedPreferencesSnapshot.encode(
            prefs = prefs,
            includeKeys = CREDENTIAL_KEYS,
        )

    fun replaceConfigFromSnapshotJson(root: JSONObject) =
        SharedPreferencesSnapshot.replaceAll(
            prefs = prefs,
            root = root,
            excludeKeys = CREDENTIAL_KEYS,
        )

    fun replaceCredentialsFromSnapshotJson(root: JSONObject) =
        SharedPreferencesSnapshot.replaceAll(
            prefs = prefs,
            root = root,
            includeKeys = CREDENTIAL_KEYS,
        )

    private fun loadStringList(key: String): List<String> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotBlank()) out.add(s)
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun saveStringList(key: String, value: List<String>) {
        val arr = JSONArray()
        for (s in value) {
            val v = s.trim()
            if (v.isNotBlank()) arr.put(v)
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun normalizeStringList(value: List<String>): List<String> {
        if (value.isEmpty()) return emptyList()
        val out = ArrayList<String>(value.size)
        val seen = HashSet<String>(value.size * 2)
        for (raw in value) {
            val key = raw.trim()
            if (key.isBlank()) continue
            if (seen.add(key)) out.add(key)
        }
        return out
    }

    private fun migratePlayerOsdDetailButtonIfNeeded(normalized: List<String>): List<String> {
        if (prefs.getBoolean(KEY_PLAYER_OSD_BUTTONS_DETAIL_MIGRATED, false)) return normalized
        // Requirement: auto-enable the new "Detail" button even for users who previously customized OSD.
        // Do it only once so the user can later disable it in Settings.
        prefs.edit().putBoolean(KEY_PLAYER_OSD_BUTTONS_DETAIL_MIGRATED, true).apply()
        if (normalized.contains(PLAYER_OSD_BTN_DETAIL)) return normalized

        val migrated = normalized + PLAYER_OSD_BTN_DETAIL
        saveStringList(KEY_PLAYER_OSD_BUTTONS, migrated)
        return migrated
    }

    private fun normalizePlayerOsdButtons(value: List<String>): List<String> {
        val out = ArrayList<String>(value.size + 1)
        val seen = HashSet<String>(value.size + 1)
        for (raw in value) {
            val key = raw.trim()
            if (key.isBlank()) continue
            if (!PLAYER_OSD_BUTTON_KEYS.contains(key)) continue
            if (seen.add(key)) out.add(key)
        }
        if (!seen.contains(PLAYER_OSD_BTN_PLAY_PAUSE)) {
            out.add(0, PLAYER_OSD_BTN_PLAY_PAUSE)
        }
        // 85 号：「更多设置」永远排最后（锁底）；用户取消勾选的仍保持取消，不强制启用。
        if (seen.contains(PLAYER_OSD_BTN_ADVANCED)) {
            out.remove(PLAYER_OSD_BTN_ADVANCED)
            out.add(PLAYER_OSD_BTN_ADVANCED)
        }
        return out
    }

    private fun normalizeCardLongPressActions(value: List<String>): List<String> {
        val out = ArrayList<String>(value.size)
        val seen = HashSet<String>(value.size)
        for (raw in value) {
            val key = raw.trim()
            if (key.isBlank()) continue
            if (!CARD_LONG_PRESS_ACTION_KEYS.contains(key)) continue
            if (seen.add(key)) out.add(key)
        }
        return out
    }

    private fun normalizeUiScaleFactor(value: Float): Float {
        val v = if (value.isFinite()) value else UI_SCALE_FACTOR_DEFAULT
        val clamped = v.coerceIn(UI_SCALE_FACTOR_MIN, UI_SCALE_FACTOR_MAX)
        val scaled = (clamped * 100f).roundToInt()
        val step = (UI_SCALE_FACTOR_STEP * 100f).roundToInt().coerceAtLeast(1)
        val snapped = ((scaled + step / 2) / step) * step
        return (snapped / 100f).coerceIn(UI_SCALE_FACTOR_MIN, UI_SCALE_FACTOR_MAX)
    }

    private fun normalizePlayerShortSeekStepSeconds(value: Int): Int {
        return if (PLAYER_SHORT_SEEK_STEP_SECONDS_OPTIONS.contains(value)) value else PLAYER_SHORT_SEEK_STEP_SECONDS_DEFAULT
    }

    private fun normalizePlayerHoldScrubSeconds(value: Int): Int {
        return if (PLAYER_HOLD_SCRUB_SECONDS_OPTIONS.contains(value)) value else PLAYER_HOLD_SCRUB_SECONDS_DEFAULT
    }

    companion object {
        /**
         * 85 号统一排序：按 order 里的 key 顺序重排 items。
         * order 为空返回原列表；order 里没有的 item 排在最后、保持原相对顺序（排序稳定）。
         */
        fun <T> applyOrder(
            items: List<T>,
            order: List<String>,
            keyOf: (T) -> String,
        ): List<T> {
            if (order.isEmpty()) return items
            val pos = order.withIndex().associate { it.value to it.index }
            return items.sortedBy { pos[keyOf(it)] ?: Int.MAX_VALUE }
        }

        const val STARTUP_PAGE_HOME = "home"
        const val STARTUP_PAGE_CATEGORY = "category"
        const val STARTUP_PAGE_DYNAMIC = "dynamic"
        const val STARTUP_PAGE_LIVE = "live"
        const val STARTUP_PAGE_MY = "my"
        const val STARTUP_PAGE_CUSTOM = "custom"

        const val SIDEBAR_SIZE_SMALL = "small"
        const val SIDEBAR_SIZE_MEDIUM = "medium"
        const val SIDEBAR_SIZE_LARGE = "large"

        const val UI_SCALE_FACTOR_MIN = 0.70f
        const val UI_SCALE_FACTOR_MAX = 1.40f
        const val UI_SCALE_FACTOR_STEP = 0.05f
        const val UI_SCALE_FACTOR_DEFAULT = 1.00f

        const val THEME_PRESET_DEFAULT = "default"
        const val THEME_PRESET_TV_PINK = "tv_pink"
        const val THEME_PRESET_TV_PINK_ILLUSTRATION = "tv_pink_illustration"
        const val THEME_PRESET_OLED_DARK = "oled_dark"
        const val THEME_PRESET_OCEAN_BLUE = "ocean_blue"
        const val THEME_PRESET_DARK_PINK = "dark_pink"
        const val THEME_PRESET_AMBER = "amber"
        const val THEME_PRESET_XMBL_BLUE = "xmbl_blue"
        const val THEME_PRESET_NEON_PUNCH = "neon_punch"
        const val THEME_PRESET_DEEP_CYAN = "deep_cyan"
        const val THEME_PRESET_BLACK_GOLD = "black_gold"

        const val FOLLOWING_LIST_ORDER_FOLLOW_TIME = "follow_time"
        const val FOLLOWING_LIST_ORDER_RECENT_VISIT = "recent_visit"

        // Main page back focus schemes for "Settings -> Page Settings".
        const val MAIN_BACK_FOCUS_SCHEME_A = "A"
        const val MAIN_BACK_FOCUS_SCHEME_B = "B"
        const val MAIN_BACK_FOCUS_SCHEME_C = "C"

        const val VIDEO_CARD_LONG_PRESS_ACTION_MANUAL = "manual"
        const val VIDEO_CARD_LONG_PRESS_ACTION_WATCH_LATER = "watch_later"
        const val VIDEO_CARD_LONG_PRESS_ACTION_VIDEO_DISLIKE = "video_dislike"
        const val VIDEO_CARD_LONG_PRESS_ACTION_UP_DISLIKE = "up_dislike"
        const val VIDEO_CARD_LONG_PRESS_ACTION_DISMISS = "dismiss"

        private const val KEY_DISCLAIMER_ACCEPTED = "disclaimer_accepted"
        private const val KEY_WEB_REFRESH_TOKEN = "web_refresh_token"
        private const val KEY_APP_AUTH_SESSION = "app_auth_session"
        private const val KEY_WEB_COOKIE_REFRESH_CHECKED_EPOCH_DAY = "web_cookie_refresh_checked_epoch_day"
        private const val KEY_BILI_TICKET_CHECKED_EPOCH_DAY = "bili_ticket_checked_epoch_day"

        private const val KEY_UA = "ua"
        private const val KEY_API_SOURCE = "api_source"
        private const val KEY_IPV4_ONLY_ENABLED = "ipv4_only_enabled"
        private const val KEY_DEVICE_BUVID = "device_buvid"
        private const val KEY_DEVICE_UUID = "device_uuid"
        private const val KEY_BUVID_ACTIVATED_MID = "buvid_activated_mid"
        private const val KEY_BUVID_ACTIVATED_EPOCH_DAY = "buvid_activated_epoch_day"
        private const val KEY_SIDEBAR_SIZE = "sidebar_size"
        private const val KEY_UI_SCALE_FACTOR = "ui_scale_factor"
        private const val KEY_THEME_PRESET = "theme_preset"
        private const val KEY_STARTUP_PAGE = "startup_page"
        private const val KEY_CUSTOM_PAGE_CONFIG = "custom_page_config"
        private const val KEY_MAIN_HOME_VISIBLE_TABS = "main_home_visible_tabs"
        private const val KEY_MAIN_HOME_TAB_ORDER = "main_home_tab_order"
        private const val KEY_HIDE_NO_SCORE_MEDIA = "hide_no_score_media"
        private const val KEY_MAIN_CATEGORY_VISIBLE_TABS = "main_category_visible_tabs"
        private const val KEY_MAIN_CATEGORY_TAB_ORDER = "main_category_tab_order"
        private const val KEY_MAIN_LIVE_VISIBLE_TABS = "main_live_visible_tabs"
        private const val KEY_MAIN_LIVE_TAB_ORDER = "main_live_tab_order"
        private const val KEY_MAIN_MY_VISIBLE_TABS = "main_my_visible_tabs"
        private const val KEY_MAIN_MY_TAB_ORDER = "main_my_tab_order"
        private const val KEY_TO_VIEW_PLAY_ALL_ORDER = "to_view_play_all_order"
        private const val KEY_FAV_FOLDER_PLAY_ALL_ORDER_PREFIX = "fav_folder_play_all_order_"
        private const val KEY_HISTORY_DELETED_AT = "history_deleted_at"
        private const val KEY_TO_VIEW_PROGRESS_CLEARED = "to_view_progress_cleared"
        private const val KEY_FOLLOWING_LIST_ORDER = "following_list_order"
        private const val KEY_DYNAMIC_FOLLOWING_RECENT_UPDATE_DOT_ENABLED = "dynamic_following_recent_update_dot_enabled"
        private const val KEY_AUTO_UPDATE_CHECK_ENABLED = "auto_update_check_enabled"
        private const val KEY_AUTO_UPDATE_IGNORED_VERSION_NAME = "auto_update_ignored_version_name"
        private const val KEY_IMAGE_QUALITY = "image_quality"
        private const val KEY_DANMAKU_ENABLED = "danmaku_enabled"
        private const val KEY_LIVE_COMMENT_AS_DANMAKU = "live_comment_as_danmaku"
        private const val KEY_DANMAKU_ALLOW_TOP = "danmaku_allow_top"
        private const val KEY_DANMAKU_ALLOW_BOTTOM = "danmaku_allow_bottom"
        private const val KEY_DANMAKU_ALLOW_SCROLL = "danmaku_allow_scroll"
        private const val KEY_DANMAKU_ALLOW_COLOR = "danmaku_allow_color"
        private const val KEY_DANMAKU_ALLOW_SPECIAL = "danmaku_allow_special"
        private const val KEY_DANMAKU_AI_ENABLED = "danmaku_ai_enabled"
        private const val KEY_DANMAKU_AI_LEVEL = "danmaku_ai_level"
        private const val KEY_DANMAKU_FOLLOW_BILI_SHIELD = "danmaku_follow_bili_shield"
        private const val KEY_DANMAKU_KEYWORD_SHIELD_ENABLED = "danmaku_keyword_shield_enabled"
        private const val KEY_DANMAKU_KEYWORD_INCLUDE = "danmaku_keyword_include"
        private const val KEY_DANMAKU_KEYWORD_EXACT = "danmaku_keyword_exact"
        private const val KEY_DANMAKU_KEYWORD_REGEX = "danmaku_keyword_regex"
        private const val KEY_DANMAKU_SHIELD_STATS_ENABLED = "danmaku_shield_stats_enabled"
        private const val KEY_DANMAKU_SHOW_HIGH_LIKE_ICON = "danmaku_show_high_like_icon"
        private const val KEY_DANMAKU_MERGE_DUPLICATE = "danmaku_merge_duplicate"
        private const val KEY_DANMAKU_MERGE_SECONDS = "danmaku_merge_seconds"
        private const val KEY_DANMAKU_OPACITY = "danmaku_opacity"
        private const val KEY_DANMAKU_TEXT_SIZE_SP = "danmaku_text_size_sp"
        private const val KEY_DANMAKU_LANE_DENSITY = "danmaku_lane_density"
        private const val KEY_DANMAKU_STROKE_WIDTH_PX = "danmaku_stroke_width_px"
        private const val KEY_DANMAKU_FONT_WEIGHT = "danmaku_font_weight"
        private const val KEY_DANMAKU_SPEED = "danmaku_speed"
        private const val KEY_DANMAKU_AREA = "danmaku_area"
        private const val KEY_PLAYER_PREFERRED_QN = "player_preferred_qn"
        private const val KEY_PLAYER_PREFERRED_QN_PGC = "player_preferred_qn_pgc"
        private const val KEY_PLAYER_PREFERRED_QN_PORTRAIT = "player_preferred_qn_portrait"
        private const val KEY_PLAYER_CODEC = "player_codec"
        private const val KEY_PLAYER_SEAMLESS_QUALITY_SWITCH_ENABLED = "player_seamless_quality_switch_enabled"
        private const val KEY_PLAYER_PRELOAD_NEXT_VIDEO = "player_preload_next_video"
        private const val KEY_PLAYER_RENDER_VIEW = "player_render_view"
        private const val KEY_PLAYER_RENDER_VIEW_LIVE = "player_render_view_live"
        private const val KEY_PLAYER_ENGINE_KIND = "player_engine_kind"
        private const val KEY_PLAYER_STYLE = "player_style"
        private const val KEY_PLAYER_AUDIO_ID = "player_audio_id"
        private const val KEY_PLAYER_CDN_PREFERENCE = "player_cdn_preference"
        private const val KEY_LIVE_HIGH_BITRATE_ENABLED = "live_high_bitrate_enabled"
        private const val KEY_LIVE_STREAM_MODE = "live_stream_mode"
        private const val KEY_DANMAKU_LIVE_ROOM_EMOTES = "danmaku_live_room_emotes"
        private const val KEY_SUBTITLE_LANG = "subtitle_lang"
        private const val KEY_SUBTITLE_ENABLED_DEFAULT = "subtitle_enabled_default"
        private const val KEY_SUBTITLE_TEXT_SIZE_SP = "subtitle_text_size_sp"
        private const val KEY_SUBTITLE_BOTTOM_PADDING_FRACTION = "subtitle_bottom_padding_fraction"
        private const val KEY_SUBTITLE_BACKGROUND_OPACITY = "subtitle_background_opacity"
        private const val KEY_SUBTITLE_OFFSET_MS = "subtitle_offset_ms"
        private const val SUBTITLE_OFFSET_MIN_MS = -10_000
        private const val SUBTITLE_OFFSET_MAX_MS = 10_000
        private const val KEY_PLAYER_SPEED = "player_speed"
        private const val KEY_PLAYER_SHORT_SEEK_STEP_SECONDS = "player_short_seek_step_seconds"
        private const val KEY_PLAYER_HOLD_SEEK_SPEED = "player_hold_seek_speed"
        private const val KEY_PLAYER_HOLD_SEEK_MODE = "player_hold_seek_mode"
        private const val KEY_PLAYER_HOLD_SPEED_RELEASE_MODE = "player_hold_speed_release_mode"
        private const val KEY_PLAYER_HOLD_SCRUB_TRAVERSE_SECONDS = "player_hold_scrub_traverse_seconds"
        private const val KEY_PLAYER_HOLD_SCRUB_FIXED_STEP_SECONDS = "player_hold_scrub_fixed_step_seconds"
        private const val KEY_PLAYER_AUTO_RESUME_ENABLED = "player_auto_resume_enabled"
        private const val KEY_PLAYBACK_HISTORY_MODE = "playback_history_mode"
        private const val KEY_PLAYER_AUTO_SKIP_SEGMENTS_ENABLED = "player_auto_skip_segments_enabled"
        private const val KEY_PLAYER_AUTO_SKIP_SEGMENT_CATEGORIES = "player_auto_skip_segment_categories"
        private const val KEY_PLAYER_AUTO_SKIP_CATEGORY_ACTIONS = "player_auto_skip_category_actions"
        private const val KEY_PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS = "player_auto_skip_min_segment_seconds"
        private const val KEY_PLAYER_AUTO_SKIP_SKIP_HINT = "player_auto_skip_skip_hint"
        private const val KEY_PLAYER_AUTO_SKIP_REPORT_VIEWED = "player_auto_skip_report_viewed"
        private const val KEY_PLAYER_AUTO_SKIP_CATEGORY_COLORS = "player_auto_skip_category_colors"
        private const val KEY_PLAYER_AUTO_SKIP_SERVER_BASE_URL = "player_auto_skip_server_base_url"
        private const val KEY_SPONSOR_BLOCK_PRIVATE_USER_ID = "sponsor_block_private_user_id"
        private const val KEY_PLAYER_OPEN_DETAIL_BEFORE_PLAY = "player_open_detail_before_play"
        private const val KEY_FULLSCREEN = "fullscreen_enabled"
        private const val KEY_AVOID_DISPLAY_CUTOUT = "avoid_display_cutout"
        private const val KEY_TAB_SWITCH_FOLLOWS_FOCUS = "tab_switch_follows_focus"
        private const val KEY_MAIN_AUTO_HIDE_SIDEBAR_ON_ENTER_CONTENT = "main_auto_hide_sidebar_on_enter_content"
        private const val KEY_MAIN_BACK_FOCUS_SCHEME = "main_back_focus_scheme"
        private const val KEY_VIDEO_CARD_LONG_PRESS_ACTION = "video_card_long_press_action"
        private const val KEY_PLAYER_DEBUG = "player_debug_enabled"
        private const val KEY_GLOBAL_BLACKLIST_ENABLED = "global_blacklist_enabled"
        private const val KEY_SLEEP_TIMER_MINUTES = "sleep_timer_minutes"
        private const val KEY_PLAYER_SPEED_FOLLOW_UP = "player_speed_follow_up"
        private const val KEY_SCREEN_ORIENTATION_MODE = "screen_orientation_mode"
        private const val KEY_TUNNEL_PLAYBACK_ENABLED = "tunnel_playback_enabled"
        private const val KEY_CUSTOM_CDN_ENABLED = "custom_cdn_enabled"
        private const val KEY_CUSTOM_CDN_UPOS = "custom_cdn_upos"
        private const val KEY_CDN_FULL_OVERRIDE = "cdn_full_override"
        private const val KEY_CDN_ALLOW_HOUSE = "cdn_allow_house"
        private const val KEY_CDN_CUSTOM_NODES = "cdn_custom_nodes"
        private const val KEY_DANMAKU_SPEED_SYNC_PLAYBACK = "danmaku_speed_sync_playback"
        private const val KEY_PLAYER_HIGH_ENERGY_PROGRESS_ENABLED = "player_high_energy_progress_enabled"
        private const val KEY_PLAYER_HIGH_ENERGY_PROGRESS_COLORED = "player_high_energy_progress_colored"
        private const val KEY_PLAYER_SKIP_OPENING_ENDING = "player_skip_opening_ending"
        private const val KEY_STARTUP_PASSWORD = "startup_password"
        private const val KEY_PLAYER_PERF_MONITOR_ENABLED = "player_perf_monitor_enabled"
        private const val KEY_INPUT_DIAGNOSTICS_ENABLED = "input_diagnostics_enabled"
        private const val KEY_CONTENT_FILTER_ENABLED = "content_filter_enabled"
        private const val KEY_CONTENT_FILTER_KEYWORDS = "content_filter_keywords"
        private const val KEY_CONTENT_FILTER_REGEX = "content_filter_regex"
        private const val KEY_CONTENT_FILTER_MIN_PLAY_COUNT = "content_filter_min_play_count"
        private const val KEY_CONTENT_FILTER_MIN_DANMAKU = "content_filter_min_danmaku"

        const val SCREEN_ORIENTATION_AUTO = "auto"
        const val SCREEN_ORIENTATION_PORTRAIT = "portrait"
        const val SCREEN_ORIENTATION_LANDSCAPE = "landscape"
        const val SCREEN_ORIENTATION_LOCKED = "locked"
        val SCREEN_ORIENTATION_OPTIONS: List<Pair<String, String>> =
            listOf(
                SCREEN_ORIENTATION_AUTO to "自动",
                SCREEN_ORIENTATION_PORTRAIT to "竖屏",
                SCREEN_ORIENTATION_LANDSCAPE to "横屏",
                SCREEN_ORIENTATION_LOCKED to "锁定",
            )
        private const val KEY_PLAYER_DOUBLE_BACK_TO_EXIT = "player_double_back_on_ended"
        private const val KEY_PLAYER_DOWN_KEY_OSD_FOCUS_TARGET = "player_down_key_osd_focus_target"
        private const val KEY_PLAYER_TOGGLE_PLAY_STATE_SHOW_OSD = "player_toggle_play_state_show_osd"
        private const val KEY_PLAYER_PERSISTENT_BOTTOM_PROGRESS = "player_persistent_bottom_progress"
        private const val KEY_PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT = "player_persistent_bottom_progress_height"
        private const val KEY_PLAYER_PERSISTENT_CLOCK = "player_persistent_clock"
        private const val KEY_PLAYER_COMMENT_CARD_FOLLOW_THEME = "player_comment_card_follow_theme"
        private const val KEY_TOAST_SHOW_APP_ICON = "toast_show_app_icon"
        private const val KEY_PLAYER_SHOW_RECOMMEND_LIST = "player_show_recommend_list"
        private const val KEY_PLAYER_DPAD_UP_DOWN_SWAP = "player_dpad_up_down_swap"
        private const val KEY_LIVE_FOLLOWING_ONLY_LIVE = "live_following_only_live"
        private const val KEY_PLAYER_TOUCH_GESTURES_ENABLED = "player_touch_gestures_enabled"
        private const val KEY_PLAYER_VIDEOSHOT_PREVIEW_SIZE = "player_videoshot_preview_size"
        private const val KEY_PLAYER_AUDIO_BALANCE_LEVEL = "player_audio_balance_level"
        private const val KEY_PLAYER_PLAYBACK_MODE = "player_playback_mode"
        private const val KEY_PLAYER_VIDEO_FILL_MODE = "player_video_fill_mode"
        private const val KEY_PLAYER_SETTINGS_APPLY_TO_GLOBAL = "player_settings_apply_to_global"
        private const val KEY_PLAYER_UP_QUICK_CARD_ENABLED = "player_up_quick_card_enabled"
        private const val KEY_PLAYER_OSD_BUTTONS = "player_osd_buttons"
        private const val KEY_PLAYER_OSD_BUTTONS_DETAIL_MIGRATED = "player_osd_buttons_detail_migrated"
        private const val KEY_CARD_LONG_PRESS_ACTIONS = "card_long_press_actions"
        private const val KEY_CARD_LONG_PRESS_ORDER = "card_long_press_order"
        private const val KEY_TO_VIEW_CARD_LONG_PRESS_ORDER = "to_view_card_long_press_order"
        private const val KEY_LIST_CARD_LONG_PRESS_ORDER = "list_card_long_press_order"
        private const val KEY_TO_VIEW_CARD_LONG_PRESS_ACTIONS = "to_view_card_long_press_actions"
        private const val KEY_LIST_CARD_LONG_PRESS_ACTIONS = "list_card_long_press_actions"
        private const val KEY_PLAYER_CUSTOM_SHORTCUTS = "player_custom_shortcuts"
        private const val KEY_GRID_SPAN = "grid_span"
        private const val KEY_DYNAMIC_GRID_SPAN = "dynamic_grid_span"
        private const val KEY_PGC_GRID_SPAN = "pgc_grid_span"
        private const val KEY_PGC_EPISODE_ORDER_REVERSED = "pgc_episode_order_reversed"
        private const val KEY_SEARCH_HISTORY = "search_history"
        private const val KEY_GAIA_VGATE_V_VOUCHER = "gaia_vgate_v_voucher"
        private const val KEY_GAIA_VGATE_V_VOUCHER_SAVED_AT_MS = "gaia_vgate_v_voucher_saved_at_ms"

        private val CREDENTIAL_KEYS: Set<String> =
            setOf(
                KEY_WEB_REFRESH_TOKEN,
                KEY_APP_AUTH_SESSION,
                KEY_WEB_COOKIE_REFRESH_CHECKED_EPOCH_DAY,
                KEY_BILI_TICKET_CHECKED_EPOCH_DAY,
                KEY_GAIA_VGATE_V_VOUCHER,
                KEY_GAIA_VGATE_V_VOUCHER_SAVED_AT_MS,
                KEY_SPONSOR_BLOCK_PRIVATE_USER_ID,
            )

        private val DIAGNOSTIC_EXCLUDED_KEYS: Set<String> =
            CREDENTIAL_KEYS +
                setOf(
                    KEY_BUVID_ACTIVATED_MID,
                    KEY_SEARCH_HISTORY,
                )

        // PC browser UA is used to reduce CDN 403 for media resources.
        const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/116.0.0.0 Safari/537.36"

        const val PLAYER_CDN_BILIVIDEO = "bilivideo"
        const val PLAYER_CDN_MCDN = "mcdn"

        const val LIVE_STREAM_SIGNED_FLV = "signed_flv"
        const val LIVE_STREAM_SIGNED_HLS = "signed_hls"
        const val LIVE_STREAM_ORIGIN_FIRST = "origin_first"

        const val DANMAKU_LANE_DENSITY_SPARSE = "sparse"
        const val DANMAKU_LANE_DENSITY_STANDARD = "standard"
        const val DANMAKU_LANE_DENSITY_DENSE = "dense"

        const val DANMAKU_AREA_MIN = 0.10f
        const val DANMAKU_AREA_MAX = 1.00f
        const val DANMAKU_AREA_STEP = 0.10f
        const val DANMAKU_AREA_DEFAULT = 0.30f // 默认弹幕占屏比 30%（39 号随 xmbl4399 保留的默认值改动）
        const val DANMAKU_AREA_COMPAT_EPSILON = 0.0001f

        val DANMAKU_AREA_OPTIONS: List<Float> = (1..10).map { it / 10f }

        private val LEGACY_DANMAKU_AREA_OPTIONS: List<Float> =
            listOf(
                1f / 6f,
                1f / 5f,
                0.25f,
                1f / 3f,
                2f / 5f,
                0.50f,
                3f / 5f,
                2f / 3f,
                0.75f,
                4f / 5f,
                1.00f,
            )

        fun normalizeDanmakuArea(value: Float): Float {
            val v = value.takeIf { it.isFinite() } ?: DANMAKU_AREA_DEFAULT
            val clamped = v.coerceIn(DANMAKU_AREA_MIN, DANMAKU_AREA_MAX)
            val scaled = (clamped * 100f).roundToInt()
            val step = (DANMAKU_AREA_STEP * 100f).roundToInt().coerceAtLeast(1)
            val snapped = ((scaled + step / 2) / step) * step
            return (snapped / 100f).coerceIn(DANMAKU_AREA_MIN, DANMAKU_AREA_MAX)
        }

        /**
         * 0.1.22 生效，3 个版本后移除兼容：
         * 兼容历史分数档位（1/6、1/5、1/4、1/3、2/5、1/2、3/5、2/3、3/4、4/5、1），
         * 统一按新的 10% 档位四舍五入吸收到规范值。
         */
        fun normalizeLegacyDanmakuAreaCompat(value: Float): Float {
            val sanitized = value.takeIf { it.isFinite() } ?: DANMAKU_AREA_DEFAULT
            val legacy =
                LEGACY_DANMAKU_AREA_OPTIONS.firstOrNull { legacyValue ->
                    abs(legacyValue - sanitized) < DANMAKU_AREA_COMPAT_EPSILON
                }
            return normalizeDanmakuArea(legacy ?: sanitized)
        }

        fun normalizeVideoCardLongPressAction(value: String?): String {
            return when (value?.trim()) {
                VIDEO_CARD_LONG_PRESS_ACTION_WATCH_LATER -> VIDEO_CARD_LONG_PRESS_ACTION_WATCH_LATER
                VIDEO_CARD_LONG_PRESS_ACTION_VIDEO_DISLIKE -> VIDEO_CARD_LONG_PRESS_ACTION_VIDEO_DISLIKE
                VIDEO_CARD_LONG_PRESS_ACTION_UP_DISLIKE -> VIDEO_CARD_LONG_PRESS_ACTION_UP_DISLIKE
                VIDEO_CARD_LONG_PRESS_ACTION_DISMISS -> VIDEO_CARD_LONG_PRESS_ACTION_DISMISS
                else -> VIDEO_CARD_LONG_PRESS_ACTION_MANUAL
            }
        }

        const val DANMAKU_FONT_WEIGHT_NORMAL = "normal"
        const val DANMAKU_FONT_WEIGHT_BOLD = "bold"
        const val DANMAKU_FONT_WEIGHT_BLACK = "black"

        const val PLAYER_RENDER_VIEW_SURFACE_VIEW = "surface_view"
        const val PLAYER_RENDER_VIEW_TEXTURE_VIEW = "texture_view"

        const val PLAYER_ENGINE_EXO = "exoplayer"
        const val PLAYER_ENGINE_IJK = "ijkplayer"

        const val PLAYER_STYLE_FULLSCREEN = "fullscreen"
        const val PLAYER_STYLE_HD = "hd"

        const val PLAYER_AUDIO_BALANCE_OFF = "off"
        const val PLAYER_AUDIO_BALANCE_LOW = "low"
        const val PLAYER_AUDIO_BALANCE_MEDIUM = "medium"
        const val PLAYER_AUDIO_BALANCE_HIGH = "high"

        const val API_SOURCE_WEB = "web"
        const val API_SOURCE_APP = "app"

        const val PLAYER_PLAYBACK_MODE_NONE = "none"
        const val PLAYER_PLAYBACK_MODE_LOOP_ONE = "loop_one"
        const val PLAYER_PLAYBACK_MODE_EXIT = "exit"
        const val PLAYER_PLAYBACK_MODE_PAGE_LIST = "page_list"
        const val PLAYER_PLAYBACK_MODE_COLLECTION_LIST = "collection_list"
        const val PLAYER_PLAYBACK_MODE_MULTI_PAGE_LIST = "multi_page_list"
        const val PLAYER_PLAYBACK_MODE_PARTS_LIST = "parts_list"
        const val PLAYER_PLAYBACK_MODE_PARTS_LIST_THEN_RECOMMEND = "parts_list_then_recommend"
        const val PLAYER_PLAYBACK_MODE_RECOMMEND = "recommend"

        val PLAYER_SHORT_SEEK_STEP_SECONDS_OPTIONS: Set<Int> = linkedSetOf(3, 5, 8, 10, 15, 20)
        const val PLAYER_SHORT_SEEK_STEP_SECONDS_DEFAULT = 10

        const val PLAYER_HOLD_SEEK_MODE_SPEED = "speed"
        const val PLAYER_HOLD_SEEK_MODE_SCRUB = "scrub"
        const val PLAYER_HOLD_SEEK_MODE_SCRUB_FIXED_TIME = "scrub_fixed_time"
        const val PLAYER_HOLD_SEEK_SPEED_DEFAULT = 3.0f
        val PLAYER_HOLD_SCRUB_SECONDS_OPTIONS: Set<Int> = linkedSetOf(5, 8, 10, 12, 15, 17, 20, 22, 25, 27, 30)
        const val PLAYER_HOLD_SCRUB_SECONDS_DEFAULT = 10

        const val DEFAULT_PLAYER_AUTO_SKIP_SERVER_BASE_URL = "https://bsbsb.top"
        const val FALLBACK_PLAYER_AUTO_SKIP_SERVER_BASE_URL = "http://154.222.28.109"

        const val PLAYER_VIDEOSHOT_PREVIEW_SIZE_OFF = "off"
        const val PLAYER_VIDEOSHOT_PREVIEW_SIZE_SMALL = "small"
        const val PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM = "medium"
        const val PLAYER_VIDEOSHOT_PREVIEW_SIZE_LARGE = "large"

        val PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_OPTIONS: Set<Int> = linkedSetOf(0, 1, 2, 3, 5, 8, 10)
        const val PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_DEFAULT = 0

        val PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_OPTIONS: Set<Int> = linkedSetOf(2, 3, 4, 5, 6, 8, 10)
        const val PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_DEFAULT = 5

        private const val SUBTITLE_BOTTOM_PADDING_FRACTION_DEFAULT = 0.02f
        private const val SUBTITLE_BACKGROUND_OPACITY_DEFAULT = 34f / 255f

        const val PLAYER_OSD_BTN_PREV = "prev"
        const val PLAYER_OSD_BTN_PLAY_PAUSE = "play_pause"
        const val PLAYER_OSD_BTN_NEXT = "next"
        const val PLAYER_OSD_BTN_SUBTITLE = "subtitle"
        const val PLAYER_OSD_BTN_DANMAKU = "danmaku"
        const val PLAYER_OSD_BTN_COMMENTS = "comments"
        const val PLAYER_OSD_BTN_DETAIL = "detail"
        const val PLAYER_OSD_BTN_UP = "up"
        const val PLAYER_OSD_BTN_LIKE = "like"
        const val PLAYER_OSD_BTN_COIN = "coin"
        const val PLAYER_OSD_BTN_FAV = "fav"
        const val PLAYER_OSD_BTN_LIST_PANEL = "list_panel"
        const val PLAYER_OSD_BTN_SPONSOR_SUBMIT = "sponsor_submit"
        const val PLAYER_OSD_BTN_SKIP_SEGMENT = "skip_segment"
        const val PLAYER_OSD_BTN_VOTE_SEGMENT = "vote_segment"
        const val PLAYER_OSD_BTN_ADVANCED = "advanced"
        const val PLAYER_OSD_BTN_CLOSE_PLAYER = "close_player"
        const val PLAYER_OSD_BTN_AUDIO_ONLY = "audio_only"
        const val PLAYER_OSD_BTN_INTERACT = "interact"
        const val PLAYER_OSD_BTN_TO_VIEW = "to_view"

        val DEFAULT_PLAYER_OSD_BUTTONS: List<String> =
            listOf(
                PLAYER_OSD_BTN_PLAY_PAUSE,
                PLAYER_OSD_BTN_NEXT,
                PLAYER_OSD_BTN_SUBTITLE,
                PLAYER_OSD_BTN_DANMAKU,
                PLAYER_OSD_BTN_COMMENTS,
                PLAYER_OSD_BTN_DETAIL,
                PLAYER_OSD_BTN_UP,
                PLAYER_OSD_BTN_LIKE,
                PLAYER_OSD_BTN_COIN,
                PLAYER_OSD_BTN_FAV,
                PLAYER_OSD_BTN_TO_VIEW,
                PLAYER_OSD_BTN_LIST_PANEL,
                PLAYER_OSD_BTN_ADVANCED,
                PLAYER_OSD_BTN_CLOSE_PLAYER,
            )
        // 「提交空降片段」「跳过片段」「投票空降片段」「仅音频」「互动」「上一个」不在默认显示里（72 号职责划清前不做联动，按静态默认）。

        // 84 号：视频卡片长按菜单候选（2×4 八格，设置里从 11 个候选勾选显示；菜单本体后续版本接线）。
        const val CARD_ACTION_CLEAR_PROGRESS = "clear_progress"
        const val CARD_ACTION_REMOVE = "remove_from_list"
        const val CARD_ACTION_WATCH_LATER = "watch_later"
        const val CARD_ACTION_CONTENT_DISLIKE = "content_dislike"
        const val CARD_ACTION_UP_DISLIKE = "up_dislike"
        const val CARD_ACTION_VISIT_UP = "visit_up"
        const val CARD_ACTION_TOO_MUCH = "too_much_content"
        const val CARD_ACTION_RECOMMENDED = "recommended_before"
        const val CARD_ACTION_BLOCK_UP = "block_up"
        const val CARD_ACTION_INCOGNITO = "incognito"
        const val CARD_ACTION_AI_SUMMARY = "ai_summary"
        const val CARD_ACTION_CHANNEL_1 = "channel_1"
        const val CARD_ACTION_CHANNEL_2 = "channel_2"

        val DEFAULT_CARD_LONG_PRESS_ACTIONS: List<String> =
            listOf(
                CARD_ACTION_WATCH_LATER,
                CARD_ACTION_CONTENT_DISLIKE,
                CARD_ACTION_UP_DISLIKE,
                CARD_ACTION_VISIT_UP,
                CARD_ACTION_TOO_MUCH,
                CARD_ACTION_RECOMMENDED,
                CARD_ACTION_BLOCK_UP,
                CARD_ACTION_INCOGNITO,
            )
        val DEFAULT_TO_VIEW_CARD_LONG_PRESS_ACTIONS: List<String> = listOf(
            CARD_ACTION_CLEAR_PROGRESS, CARD_ACTION_CONTENT_DISLIKE, CARD_ACTION_UP_DISLIKE,
            CARD_ACTION_TOO_MUCH, CARD_ACTION_RECOMMENDED, CARD_ACTION_BLOCK_UP,
            CARD_ACTION_INCOGNITO, CARD_ACTION_REMOVE,
        )
        val DEFAULT_LIST_CARD_LONG_PRESS_ACTIONS: List<String> = listOf(
            CARD_ACTION_CONTENT_DISLIKE, CARD_ACTION_UP_DISLIKE, CARD_ACTION_VISIT_UP,
            CARD_ACTION_TOO_MUCH, CARD_ACTION_RECOMMENDED, CARD_ACTION_BLOCK_UP,
            CARD_ACTION_INCOGNITO, CARD_ACTION_REMOVE,
        )
        // AI总结/频道1/频道2 默认不显示（AI 总结、单视频无痕、标签长按功能均搁置中），需要时在设置里勾选。

        val CARD_LONG_PRESS_ACTION_KEYS: Set<String> =
            setOf(
                CARD_ACTION_WATCH_LATER,
                CARD_ACTION_CONTENT_DISLIKE,
                CARD_ACTION_UP_DISLIKE,
                CARD_ACTION_VISIT_UP,
                CARD_ACTION_TOO_MUCH,
                CARD_ACTION_RECOMMENDED,
                CARD_ACTION_BLOCK_UP,
                CARD_ACTION_INCOGNITO,
                CARD_ACTION_AI_SUMMARY,
                CARD_ACTION_CHANNEL_1,
                CARD_ACTION_CHANNEL_2,
            )

        private val PLAYER_OSD_BUTTON_KEYS: Set<String> =
            setOf(
                PLAYER_OSD_BTN_PREV,
                PLAYER_OSD_BTN_PLAY_PAUSE,
                PLAYER_OSD_BTN_NEXT,
                PLAYER_OSD_BTN_SUBTITLE,
                PLAYER_OSD_BTN_DANMAKU,
                PLAYER_OSD_BTN_COMMENTS,
                PLAYER_OSD_BTN_DETAIL,
                PLAYER_OSD_BTN_UP,
                PLAYER_OSD_BTN_LIKE,
                PLAYER_OSD_BTN_COIN,
                PLAYER_OSD_BTN_FAV,
                PLAYER_OSD_BTN_TO_VIEW,
                PLAYER_OSD_BTN_LIST_PANEL,
                PLAYER_OSD_BTN_SPONSOR_SUBMIT,
                PLAYER_OSD_BTN_SKIP_SEGMENT,
                PLAYER_OSD_BTN_VOTE_SEGMENT,
                PLAYER_OSD_BTN_ADVANCED,
                PLAYER_OSD_BTN_CLOSE_PLAYER,
                PLAYER_OSD_BTN_AUDIO_ONLY,
                PLAYER_OSD_BTN_INTERACT,
            )

        const val PLAYER_DOWN_KEY_OSD_FOCUS_PREV = "prev"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE = "play_pause"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_NEXT = "next"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_SUBTITLE = "subtitle"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_DANMAKU = "danmaku"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_COMMENTS = "comments"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_DETAIL = "detail"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_UP = "up"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_LIKE = "like"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_COIN = "coin"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_FAV = "fav"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_LIST_PANEL = "list_panel"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_SPONSOR_SUBMIT = "sponsor_submit"
        const val PLAYER_DOWN_KEY_OSD_FOCUS_ADVANCED = "advanced"

        private const val PLAYER_DOWN_KEY_OSD_FOCUS_RECOMMEND_LEGACY = "recommend"
        private const val PLAYER_DOWN_KEY_OSD_FOCUS_PLAYLIST_LEGACY = "playlist"

        private fun generateBuvid(): String {
            val bytes = ByteArray(16)
            java.security.SecureRandom().nextBytes(bytes)
            val md5 = java.security.MessageDigest.getInstance("MD5").digest(bytes)
            val hex = buildString(md5.size * 2) { md5.forEach { append(String.format(java.util.Locale.US, "%02x", it)) } }
            return "XY${hex[2]}${hex[12]}${hex[22]}$hex"
        }

        /** 设置里手动填写空降助手用户ID时的要求：至少 30 位，只能是英文字母和数字。 */
        fun isEditableSponsorBlockPrivateUserId(text: String): Boolean {
            val value = text.trim()
            return value.length >= 30 && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
        }

        fun newSponsorBlockPrivateUserId(): String = generateSponsorBlockPrivateUserId()

        private fun isValidSponsorBlockPrivateUserId(text: String): Boolean {
            val value = text.trim()
            return value.length >= 30 && value.none { it.isWhitespace() }
        }

        private fun generateSponsorBlockPrivateUserId(): String {
            val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            val random = java.security.SecureRandom()
            return buildString(40) {
                repeat(40) {
                    append(alphabet[random.nextInt(alphabet.length)])
                }
            }
        }

        private fun isValidUuid(text: String): Boolean {
            return runCatching {
                UUID.fromString(text.trim())
                true
            }.getOrDefault(false)
        }

        fun normalizePlayerAutoSkipServerBaseUrl(raw: String?): String? {
            val value = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val url = value.toHttpUrlOrNull() ?: return null
            if (url.query != null || url.fragment != null) return null
            return url.toString().trimEnd('/')
        }

        fun normalizeThemePreset(value: String?): String {
            return when (value?.trim()) {
                THEME_PRESET_TV_PINK -> THEME_PRESET_TV_PINK
                THEME_PRESET_TV_PINK_ILLUSTRATION -> THEME_PRESET_TV_PINK_ILLUSTRATION
                THEME_PRESET_OLED_DARK -> THEME_PRESET_OLED_DARK
                THEME_PRESET_OCEAN_BLUE -> THEME_PRESET_OCEAN_BLUE
                THEME_PRESET_DARK_PINK -> THEME_PRESET_DARK_PINK
                THEME_PRESET_AMBER -> THEME_PRESET_AMBER
                THEME_PRESET_XMBL_BLUE -> THEME_PRESET_XMBL_BLUE
                THEME_PRESET_NEON_PUNCH -> THEME_PRESET_NEON_PUNCH
                THEME_PRESET_DEEP_CYAN -> THEME_PRESET_DEEP_CYAN
                THEME_PRESET_BLACK_GOLD -> THEME_PRESET_BLACK_GOLD
                else -> THEME_PRESET_DEFAULT
            }
        }

        fun normalizeApiSource(value: String?): String {
            return when (value?.trim()?.lowercase()) {
                API_SOURCE_APP -> API_SOURCE_APP
                else -> API_SOURCE_WEB
            }
        }
    }

    private fun deriveDeviceUuid(): String {
        val androidId =
            runCatching {
                Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull()
                ?.trim()
                ?.takeIf { it.isNotBlank() }

        if (!androidId.isNullOrBlank()) {
            val name = "blbl:device_uuid:$androidId"
            return UUID.nameUUIDFromBytes(name.toByteArray(Charsets.UTF_8)).toString()
        }

        return UUID.randomUUID().toString()
    }
}
