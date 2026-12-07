package blbl.cat3399.feature.video

import android.app.Application
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import blbl.cat3399.R
import blbl.cat3399.core.model.VideoCard
import blbl.cat3399.databinding.ItemVideoCardBinding
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], application = Application::class)
class VideoCardActionTextTest {
    @After
    fun clearHiddenCards() = VideoCardVisibilityFilter.clearSessionState()

    @Test
    fun allEightActionSlotsHaveTheirOwnTextView() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val binding = ItemVideoCardBinding.inflate(LayoutInflater.from(context))
        val expectedIds = listOf(
            R.id.tv_action_1, R.id.tv_action_2, R.id.tv_action_3, R.id.tv_action_4,
            R.id.tv_action_5, R.id.tv_action_6, R.id.tv_action_7, R.id.tv_action_8,
        )
        assertEquals(expectedIds, videoCardActionLabels(binding).map { it.id })
        val secondRow = binding.llActionsRow2.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(context.resources.getDimensionPixelSize(R.dimen.video_card_action_row_gap), secondRow.topMargin)
    }

    @Test
    fun actionRowsShareAvailableHeightAroundFixedGap() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val binding = ItemVideoCardBinding.inflate(LayoutInflater.from(context))
        binding.llActions.visibility = View.VISIBLE
        binding.llActionsRow2.visibility = View.VISIBLE
        for (index in 0 until binding.llActionsRow2.childCount) {
            binding.llActionsRow2.getChildAt(index).visibility = View.VISIBLE
        }
        val density = context.resources.displayMetrics.density
        val width = (240 * density).toInt()
        val height = (100 * density).toInt()
        binding.llActions.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        binding.llActions.layout(0, 0, width, height)
        val row1 = binding.llActionsRow1
        val row2 = binding.llActionsRow2
        val gap = context.resources.getDimensionPixelSize(R.dimen.video_card_action_row_gap)
        assertEquals(gap, row2.top - row1.bottom)
        assertTrue(kotlin.math.abs(row1.height - row2.height) <= 1)
        assertEquals(row1.height, row1.getChildAt(0).height)
        assertEquals(row2.height, row2.getChildAt(0).height)
    }

    @Test
    fun gridMarginsTrackSpanChangesWithoutChangingVerticalMargins() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val binding = ItemVideoCardBinding.inflate(LayoutInflater.from(context))
        val density = context.resources.displayMetrics.density
        val params = ViewGroup.MarginLayoutParams(200, 200).apply { setMargins(8, 11, 8, 13) }
        binding.root.layoutParams = params
        var columns = 3
        VideoCardAdapter.Vh(
            binding = binding,
            fixedItemWidthDimenRes = null,
            fixedItemMarginDimenRes = null,
            onItemClick = { _, _, _ -> },
            onItemLongClick = { _, _, _ -> false },
            onOverlayActionClick = { _, _, _ -> },
            onItemFocusLost = {},
            onOverlayActionSelect = {},
            isOverlayExpanded = { false },
            subtitleTagEnabled = false,
            showProgressLabels = false,
            gridSpanCount = { columns },
        )
        fun layout(width: Int) {
            binding.root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            binding.root.layout(0, 0, width, 200)
        }
        layout(200)
        val margins = binding.root.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals((6 * density + 0.5f).toInt(), margins.leftMargin)
        assertEquals(margins.leftMargin, margins.rightMargin)
        assertEquals(11, margins.topMargin)
        assertEquals(13, margins.bottomMargin)
        val menu = binding.llActions.layoutParams as ViewGroup.MarginLayoutParams
        val row2 = binding.llActionsRow2.layoutParams as ViewGroup.MarginLayoutParams
        val button2 = binding.btnActionUpDislike.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals((5 * density + 0.5f).toInt(), menu.marginStart)
        assertEquals((8 * density + 0.5f).toInt(), menu.topMargin)
        assertEquals(menu.topMargin, row2.topMargin)
        assertEquals(menu.marginStart, button2.marginStart)
        columns = 6
        layout(201)
        assertEquals((3 * density + 0.5f).toInt(), margins.leftMargin)
        assertEquals(margins.leftMargin, margins.rightMargin)
        assertEquals(11, margins.topMargin)
        assertEquals(13, margins.bottomMargin)
        assertEquals((2 * density + 0.5f).toInt(), menu.marginStart)
        assertEquals((2 * density + 0.5f).toInt(), menu.topMargin)
        assertEquals(menu.topMargin, row2.topMargin)
        assertEquals(menu.marginStart, button2.marginStart)
    }

    @Test
    fun iconsResizeAndRestoreWhenSlotsChangeSize() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val binding = ItemVideoCardBinding.inflate(LayoutInflater.from(context))
        VideoCardAdapter.Vh(
            binding = binding,
            fixedItemWidthDimenRes = null,
            fixedItemMarginDimenRes = null,
            onItemClick = { _, _, _ -> },
            onItemLongClick = { _, _, _ -> false },
            onOverlayActionClick = { _, _, _ -> },
            onItemFocusLost = {},
            onOverlayActionSelect = {},
            isOverlayExpanded = { false },
            subtitleTagEnabled = false,
            showProgressLabels = false,
        )
        binding.llActions.visibility = View.VISIBLE
        binding.llActionsRow2.visibility = View.VISIBLE
        for (index in 0 until binding.llActionsRow2.childCount) {
            binding.llActionsRow2.getChildAt(index).visibility = View.VISIBLE
        }
        val density = context.resources.displayMetrics.density
        fun layout(widthDp: Int, heightDp: Int) {
            val width = (widthDp * density).toInt()
            val height = (heightDp * density).toInt()
            binding.llActions.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            binding.llActions.layout(0, 0, width, height)
        }
        val normal = context.resources.getDimensionPixelSize(R.dimen.video_card_action_icon_video_dislike_size)
        val small = context.resources.getDimensionPixelSize(R.dimen.video_card_action_small_icon_size)
        val medium = context.resources.getDimensionPixelSize(R.dimen.video_card_action_medium_icon_size)
        val icons = listOf(
            binding.ivActionVideoDislike, binding.ivActionUpDislike, binding.ivActionUp,
            binding.ivActionDismiss, binding.ivAction5, binding.ivAction6,
            binding.ivAction7, binding.ivAction8,
        )
        fun assertAllSizes(expected: Int) {
            icons.forEach { icon ->
                assertEquals(expected, icon.layoutParams.width)
                assertEquals(expected, icon.layoutParams.height)
            }
        }
        layout(240, 100)
        assertAllSizes(normal)
        layout(150, 70)
        assertAllSizes(medium)
        layout(100, 50)
        assertAllSizes(small)
        layout(240, 100)
        assertAllSizes(normal)
    }

    // 相同可用空间时所有位置采用 42、30、18 三档；宽或高不足时降档。
    @Test
    fun iconUsesLargestAvailableTier() {
        assertEquals(42, videoCardActionIconSize(42, 42, 42, 30, 18))
        assertEquals(30, videoCardActionIconSize(41, 42, 42, 30, 18))
        assertEquals(30, videoCardActionIconSize(42, 30, 42, 30, 18))
        assertEquals(18, videoCardActionIconSize(42, 29, 42, 30, 18))
        assertEquals(18, videoCardActionIconSize(18, 18, 42, 30, 18))
    }

    // Only the content-dislike caption loses its initial "我"; other labels are unchanged.
    // Icon actions have distinct drawables; AI summary uses the PiliPlus glyph and channels use text.
    @Test
    fun iconCaptionsAndDrawablesAreDistinct() {
        assertEquals("不想看这个内容", videoCardIconCaption("我不想看这个内容"))
        assertEquals("UP主不感兴趣", videoCardIconCaption("UP主不感兴趣"))
        assertEquals("无痕模式", videoCardIconCaption("无痕模式"))
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val icons = VideoCardMenuActionId.entries
            .filterNot { it == VideoCardMenuActionId.CHANNEL_1 || it == VideoCardMenuActionId.CHANNEL_2 }
            .map { VideoCardMenuActions.actionOf(context, it).iconResId }
        assertTrue(icons.none { it == null })
        assertEquals(icons.size, icons.distinct().size)
        assertEquals(R.drawable.ic_piliplus_ai_circle, VideoCardMenuActions.actionOf(context, VideoCardMenuActionId.AI_SUMMARY).iconResId)
        assertEquals(null, VideoCardMenuActions.actionOf(context, VideoCardMenuActionId.CHANNEL_1).iconResId)
        assertEquals(null, VideoCardMenuActions.actionOf(context, VideoCardMenuActionId.CHANNEL_2).iconResId)
    }

    // 所有菜单的内容不感兴趣项由 actionOf 映射为 VIDEO_DISLIKE，并使用踩图标；旧的快捷动作工厂也使用同一资源。
    @Test
    fun contentDislikeUsesThumbDownIcon() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val action = VideoCardMenuActions.actionOf(context, VideoCardMenuActionId.CONTENT_DISLIKE)
        assertEquals(R.drawable.ic_mdi_thumb_down_outline, action.iconResId)
        assertEquals(VideoCardQuickActionId.VIDEO_DISLIKE, VideoCardQuickActionId.fromMenuId(action.id))
        assertEquals(R.drawable.ic_mdi_thumb_down_outline, VideoCardQuickAction.videoDislike("视频").iconResId)
    }

    @Test
    fun channelTextUsesActualLabelAndSmallSuperscriptCross() {
        for (id in listOf(VideoCardQuickActionId.CHANNEL_1, VideoCardQuickActionId.CHANNEL_2)) {
            for (label in listOf("频道1", "动画")) {
                val result = videoCardActionText(id, label) as Spanned
                assertEquals("${label}×", result.toString())
                val crossIndex = label.length
                assertEquals(1, result.getSpans(crossIndex, crossIndex + 1, SuperscriptSpan::class.java).size)
                assertEquals(1, result.getSpans(crossIndex, crossIndex + 1, RelativeSizeSpan::class.java).size)
            }
        }
    }

    @Test
    fun otherLabelsAndEmptyChannelTextDoNotGetACross() {
        assertEquals("AI总结", videoCardActionText(VideoCardQuickActionId.AI_SUMMARY, "AI总结"))
        assertEquals("", videoCardActionText(VideoCardQuickActionId.CHANNEL_1, null))
    }

    // 直接长按按独立设置派发动作，不能依赖菜单按钮是否勾选。
    @Test
    fun directLongPressMapsAllConfiguredActionsWithoutMenuItems() {
        assertEquals(null, VideoCardConfiguredLongPressAction.MANUAL.directActionId())
        assertEquals(VideoCardQuickActionId.WATCH_LATER, VideoCardConfiguredLongPressAction.WATCH_LATER.directActionId())
        assertEquals(VideoCardQuickActionId.VIDEO_DISLIKE, VideoCardConfiguredLongPressAction.VIDEO_DISLIKE.directActionId())
        assertEquals(VideoCardQuickActionId.UP_DISLIKE, VideoCardConfiguredLongPressAction.UP_DISLIKE.directActionId())
        assertEquals(VideoCardQuickActionId.VIDEO_DISLIKE, VideoCardConfiguredLongPressAction.DISMISS.directActionId())
    }

    @Test
    fun directLongPressDispatchesWithoutConsultingVisibleMenu() {
        val card = VideoCard(
            bvid = "BV1xx411c7mD", cid = null, title = "test", coverUrl = "", durationSec = 0,
            ownerName = "", ownerFace = null, view = null, danmaku = null, pubDate = null, pubDateText = null,
        )
        var configured = VideoCardConfiguredLongPressAction.WATCH_LATER
        var selected: VideoCardQuickActionId? = null
        val delegate = object : VideoCardActionDelegate {
            override fun resolveLongPressAction(card: VideoCard, position: Int) = configured
            override fun manualActions(card: VideoCard, position: Int): List<VideoCardQuickAction> =
                error("Direct action must not depend on the visible menu")
            override fun onActionSelected(card: VideoCard, position: Int, action: VideoCardQuickAction) {
                selected = action.id
            }
        }
        val adapter = VideoCardAdapter(onClick = { _, _ -> }, actionDelegate = delegate)
        for ((setting, expected) in listOf(
            VideoCardConfiguredLongPressAction.WATCH_LATER to VideoCardQuickActionId.WATCH_LATER,
            VideoCardConfiguredLongPressAction.VIDEO_DISLIKE to VideoCardQuickActionId.VIDEO_DISLIKE,
            VideoCardConfiguredLongPressAction.UP_DISLIKE to VideoCardQuickActionId.UP_DISLIKE,
            VideoCardConfiguredLongPressAction.DISMISS to VideoCardQuickActionId.VIDEO_DISLIKE,
        )) {
            configured = setting
            selected = null
            assertTrue(adapter.handleItemLongClick(card, 0, false))
            assertEquals(expected, selected)
        }
    }

    @Test
    fun unfinishedPlaceholdersDoNotRemoveCardsOrScheduleFeedback() {
        VideoCardVisibilityFilter.clearSessionState()
        val context = RuntimeEnvironment.getApplication()
        val card = VideoCard(
            bvid = "BV1xx411c7mD", cid = null, title = "test", coverUrl = "", durationSec = 0,
            ownerName = "", ownerFace = null, view = null, danmaku = null, pubDate = null, pubDateText = null,
        )
        var removed = false
        val noDispatch = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                throw AssertionError("Unfinished placeholder must not schedule feedback")
            }
        }
        val controller = VideoCardActionController(
            context = context,
            scope = CoroutineScope(noDispatch),
            dismissBehavior = VideoCardDismissBehavior.LocalNotInterested,
            onOpenDetail = { _, _ -> error("Unexpected open") },
            onOpenUp = { error("Unexpected open") },
            onCardRemoved = { removed = true },
        )
        for (id in listOf(
            VideoCardQuickActionId.CHANNEL_1, VideoCardQuickActionId.CHANNEL_2,
            VideoCardQuickActionId.TOO_MUCH, VideoCardQuickActionId.RECOMMENDED,
            VideoCardQuickActionId.INCOGNITO,
        )) {
            assertTrue(isUnavailableVideoCardAction(id, card))
            controller.onActionSelected(card, 0, VideoCardQuickAction(id, null, "placeholder", "占位"))
        }
        assertTrue(!removed)
        assertEquals(listOf(card), VideoCardVisibilityFilter.filterVisible(listOf(card)))
    }
}
