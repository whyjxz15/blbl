package blbl.cat3399.feature.video

import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.MarginLayoutParams
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.R
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.core.model.VideoCard
import blbl.cat3399.core.prefs.VideoProgressStore
import blbl.cat3399.core.ui.DpadItemKeyHandler
import blbl.cat3399.core.ui.VideoCardGridLimits
import blbl.cat3399.core.ui.cloneInUserScale
import blbl.cat3399.core.ui.setDpadItemKeyHandler
import blbl.cat3399.core.util.Format
import blbl.cat3399.databinding.ItemVideoCardBinding
import kotlin.math.roundToInt

/** The compact icon caption drops only the first character of this one action. */
internal fun videoCardIconCaption(description: CharSequence): String =
    description.toString().let { if (it == "我不想看这个内容") it.removePrefix("我") else it }

/** Channel labels are text with a small superscript cross, not a fixed image. */
internal fun videoCardActionText(id: VideoCardQuickActionId, text: String?): CharSequence {
    val label = text.orEmpty()
    if (label.isEmpty() || (id != VideoCardQuickActionId.CHANNEL_1 && id != VideoCardQuickActionId.CHANNEL_2)) return label
    return SpannableString("$label×").apply {
        setSpan(SuperscriptSpan(), label.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(RelativeSizeSpan(0.65f), label.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

internal fun videoCardActionLabels(binding: ItemVideoCardBinding): List<TextView> =
    listOf(
        binding.tvAction1,
        binding.tvAction2,
        binding.tvAction3,
        binding.tvAction4,
        binding.tvAction5,
        binding.tvAction6,
        binding.tvAction7,
        binding.tvAction8,
    )

/** Smaller icons are selected from the actual slot dimensions, not the card position. */
internal fun videoCardActionIconSize(slotWidth: Int, slotHeight: Int, normalSize: Int, mediumSize: Int, smallSize: Int): Int {
    val available = minOf(slotWidth, slotHeight)
    return when {
        available >= normalSize -> normalSize
        available >= mediumSize && mediumSize < normalSize -> mediumSize
        else -> smallSize
    }
}

class VideoCardAdapter(
    private val onClick: (VideoCard, Int) -> Unit,
    private val onLongClick: ((VideoCard, Int) -> Boolean)? = null,
    private val actionDelegate: VideoCardActionDelegate? = null,
    private val fixedItemWidthDimenRes: Int? = null,
    private val fixedItemMarginDimenRes: Int? = null,
    private val stableIdKey: ((VideoCard) -> String)? = null,
    private val isSelected: ((VideoCard, Int) -> Boolean)? = null,
    // Renders the uploader as a chip (like the editor's-note row) instead of an "UP xxx" line.
    private val subtitleTagEnabled: Boolean = false,
    /** When false, hide progress text labels and only show the pink bar. */
    private val showProgressLabels: Boolean = true,
) : RecyclerView.Adapter<VideoCardAdapter.Vh>() {
    private val items = ArrayList<VideoCard>()
    private var expandedCardStableKey: String? = null
    private var selectedActionIndex: Int = 0
    private var recyclerView: RecyclerView? = null

    private data class WatchProgressUi(
        val labelLeft: String,
        val labelRight: String?,
        val progressPermille: Int,
    )

    data class ActionOverlayUi(
        val actions: List<VideoCardQuickAction>,
        val selectedIndex: Int,
    )

    init {
        setHasStableIds(true)
    }

    fun invalidateSizing() {
        if (itemCount <= 0) return
        notifyItemRangeChanged(0, itemCount)
    }

    fun submit(list: List<VideoCard>) {
        val oldList = items.toList()
        val newList = list.toList()
        items.clear()
        items.addAll(newList)
        if (expandedCardStableKey != null && items.none { stableKeyFor(it) == expandedCardStableKey }) {
            expandedCardStableKey = null
            selectedActionIndex = 0
        }
        if (oldList.isEmpty()) {
            notifyDataSetChanged()
            return
        }
        val diff =
            DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = oldList.size

                    override fun getNewListSize(): Int = newList.size

                    override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                        stableKeyFor(oldList[oldPos]) == stableKeyFor(newList[newPos])

                    override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                        oldList[oldPos] == newList[newPos]
                },
            )
        diff.dispatchUpdatesTo(this)
    }

    fun append(list: List<VideoCard>) {
        if (list.isEmpty()) return
        val start = items.size
        items.addAll(list)
        notifyItemRangeInserted(start, list.size)
    }

    /** Keep existing card views and their focus when a shelf is reopened or extended. */
    fun submitIfChanged(list: List<VideoCard>): Boolean {
        if (items == list) return false
        if (list.size > items.size && items == list.subList(0, items.size)) {
            append(list.subList(items.size, list.size))
        } else {
            submit(list)
        }
        return true
    }

    fun snapshot(): List<VideoCard> = items.toList()

    /**
     * Update progress views on currently visible ViewHolders by reading cache directly.
     * Zero adapter notify — no scroll disruption.
     */
    fun updateVisibleProgress() {
        val rv = recyclerView ?: return
        for (i in 0 until itemCount) {
            val vh = rv.findViewHolderForAdapterPosition(i) as? Vh ?: continue
            vh.bindProgress(items[i])
        }
    }

    fun removeByStableKey(stableKey: String): Int {
        val index = items.indexOfFirst { stableKeyFor(it) == stableKey }
        if (index < 0) return -1
        val removedKey = stableKeyFor(items[index])
        items.removeAt(index)
        if (expandedCardStableKey == removedKey) {
            expandedCardStableKey = null
            selectedActionIndex = 0
        }
        notifyItemRemoved(index)
        if (index < items.size) {
            notifyItemRangeChanged(index, items.size - index)
        }
        return index
    }

    /**
     * 原地清除某张卡片的观看进度显示（服务端观看记录已删除，标记为未看过）。
     */
    fun clearWatchProgress(stableKey: String): Int {
        val index = items.indexOfFirst { stableKeyFor(it) == stableKey }
        if (index < 0) return -1
        items[index] = items[index].copy(progressSec = null, progressFinished = false)
        notifyItemChanged(index)
        return index
    }

    override fun getItemId(position: Int): Long {
        val item = items[position]
        val key = stableKeyFor(item)
        return key.hashCode().toLong()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
        val binding =
            ItemVideoCardBinding.inflate(
                LayoutInflater.from(parent.context).cloneInUserScale(parent.context),
                parent,
                false,
            )
        return Vh(
            binding = binding,
            fixedItemWidthDimenRes = fixedItemWidthDimenRes,
            fixedItemMarginDimenRes = fixedItemMarginDimenRes,
            onItemClick = ::handleItemClick,
            onItemLongClick = ::handleItemLongClick,
            onOverlayActionClick = ::handleOverlayActionClick,
            onItemFocusLost = ::handleItemFocusLost,
            onOverlayActionSelect = ::updateSelectedActionIndex,
            isOverlayExpanded = ::isOverlayExpanded,
            subtitleTagEnabled = subtitleTagEnabled,
            showProgressLabels = showProgressLabels,
            gridSpanCount = {
                (parent as? RecyclerView)?.layoutManager
                    ?.let { it as? GridLayoutManager }
                    ?.takeIf { it.orientation == RecyclerView.VERTICAL }
                    ?.spanCount
            },
        )
    }

    override fun onAttachedToRecyclerView(rv: RecyclerView) {
        super.onAttachedToRecyclerView(rv)
        recyclerView = rv
    }

    override fun onDetachedFromRecyclerView(rv: RecyclerView) {
        super.onDetachedFromRecyclerView(rv)
        recyclerView = null
    }

    override fun onBindViewHolder(holder: Vh, position: Int) {
        val item = items[position]
        holder.bind(
            item = item,
            position = position,
            isSelected = isSelected,
            overlayUi = currentOverlayUi(item, position),
            actionDelegate = actionDelegate,
        )
    }

    override fun getItemCount(): Int = items.size

    private fun stableKeyFor(item: VideoCard): String = stableIdKey?.invoke(item) ?: item.stableKey()

    private fun isOverlayExpanded(item: VideoCard): Boolean = expandedCardStableKey == stableKeyFor(item)

    private fun handleItemClick(
        item: VideoCard,
        position: Int,
        isRootFocused: Boolean,
    ) {
        val overlayUi = currentOverlayUi(item = item, position = position)
        if (overlayUi == null) {
            onClick(item, position)
            return
        }

        if (isRootFocused) {
            val action = overlayUi.actions.getOrNull(overlayUi.selectedIndex) ?: return
            collapseExpandedOverlay()
            actionDelegate?.onActionSelected(item, position, action)
        } else {
            collapseExpandedOverlay()
        }
    }

    internal fun handleItemLongClick(
        item: VideoCard,
        position: Int,
        isPointerLongClick: Boolean,
    ): Boolean {
        val delegate = actionDelegate ?: return onLongClick?.invoke(item, position) ?: false
        val configuredAction = delegate.resolveLongPressAction(item, position)
        return when (configuredAction) {
            VideoCardConfiguredLongPressAction.MANUAL -> {
                openOverlay(
                    item = item,
                    initialSelectedIndex = if (isPointerLongClick) NO_ACTION_SELECTED else 0,
                )
            }

            else -> {
                val id = configuredAction.directActionId() ?: return false
                delegate.onActionSelected(item, position, VideoCardQuickAction(id, null, ""))
                true
            }
        }
    }

    private fun handleOverlayActionClick(
        item: VideoCard,
        position: Int,
        actionIndex: Int,
    ) {
        val overlayUi = currentOverlayUi(item = item, position = position) ?: return
        val action = overlayUi.actions.getOrNull(actionIndex) ?: return
        updateSelectedActionIndex(actionIndex)
        collapseExpandedOverlay()
        actionDelegate?.onActionSelected(item, position, action)
    }

    private fun handleItemFocusLost(item: VideoCard) {
        if (!isOverlayExpanded(item)) return
        collapseExpandedOverlay()
    }

    private fun updateSelectedActionIndex(index: Int) {
        val expandedKey = expandedCardStableKey ?: return
        val targetIndex = index.coerceIn(0, ACTION_BUTTON_COUNT - 1)
        if (selectedActionIndex == targetIndex) return
        selectedActionIndex = targetIndex
        notifyExpandedKeyChanged(expandedKey)
    }

    private fun openOverlay(
        item: VideoCard,
        initialSelectedIndex: Int,
    ): Boolean {
        val key = stableKeyFor(item)
        if (expandedCardStableKey == key) {
            if (selectedActionIndex == NO_ACTION_SELECTED && initialSelectedIndex != NO_ACTION_SELECTED) {
                selectedActionIndex = initialSelectedIndex
            }
            notifyExpandedKeyChanged(key)
            return true
        }

        val previousKey = expandedCardStableKey
        expandedCardStableKey = key
        selectedActionIndex = initialSelectedIndex
        previousKey?.let(::notifyExpandedKeyChanged)
        notifyExpandedKeyChanged(key)
        return true
    }

    private fun collapseExpandedOverlay() {
        val key = expandedCardStableKey ?: return
        expandedCardStableKey = null
        selectedActionIndex = 0
        notifyExpandedKeyChanged(key)
    }

    private fun notifyExpandedKeyChanged(stableKey: String) {
        val index = items.indexOfFirst { stableKeyFor(it) == stableKey }
        if (index >= 0) notifyItemChanged(index)
    }

    private fun currentOverlayUi(
        item: VideoCard,
        position: Int,
    ): ActionOverlayUi? {
        if (!isOverlayExpanded(item)) return null
        val actions = actionDelegate?.manualActions(item, position).orEmpty().take(ACTION_BUTTON_COUNT)
        if (actions.isEmpty()) return null
        return ActionOverlayUi(
            actions = actions,
            selectedIndex = selectedActionIndex.takeIf { it in actions.indices } ?: NO_ACTION_SELECTED,
        )
    }

    companion object {
        private const val NO_ACTION_SELECTED = -1
        private const val ACTION_BUTTON_COUNT = 8
    }

    class Vh(
        private val binding: ItemVideoCardBinding,
        private val fixedItemWidthDimenRes: Int?,
        private val fixedItemMarginDimenRes: Int?,
        private val onItemClick: (VideoCard, Int, Boolean) -> Unit,
        private val onItemLongClick: (VideoCard, Int, Boolean) -> Boolean,
        private val onOverlayActionClick: (VideoCard, Int, Int) -> Unit,
        private val onItemFocusLost: (VideoCard) -> Unit,
        private val onOverlayActionSelect: (Int) -> Unit,
        private val isOverlayExpanded: (VideoCard) -> Boolean,
        private val subtitleTagEnabled: Boolean,
        private val showProgressLabels: Boolean,
        private val gridSpanCount: () -> Int? = { null },
    ) : RecyclerView.ViewHolder(binding.root) {
        private var pointerDownForLongClick: Boolean = false

        private val overlayButtons by lazy {
            listOf(
                binding.btnActionVideoDislike, binding.btnActionUpDislike, binding.btnActionUp,
                binding.btnActionDismiss, binding.btnAction5, binding.btnAction6, binding.btnAction7, binding.btnAction8,
            )
        }
        private val overlayIcons by lazy {
            listOf(
                binding.ivActionVideoDislike, binding.ivActionUpDislike, binding.ivActionUp,
                binding.ivActionDismiss, binding.ivAction5, binding.ivAction6, binding.ivAction7, binding.ivAction8,
            )
        }
        private val normalIconSizes by lazy {
            val res = binding.root.resources
            listOf(
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_video_dislike_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_up_dislike_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_up_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_dismiss_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_video_dislike_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_video_dislike_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_video_dislike_size),
                res.getDimensionPixelSize(R.dimen.video_card_action_icon_video_dislike_size),
            )
        }

        private fun updateOverlayIconSize(index: Int) {
            val button = overlayButtons[index]
            if (button.width <= 0 || button.height <= 0) return
            val icon = overlayIcons[index]
            val label = videoCardActionLabels(binding)[index]
            if (icon.visibility != View.VISIBLE && label.visibility == View.VISIBLE && label.text.isNotEmpty()) {
                val scaledDensity = binding.root.resources.displayMetrics.scaledDensity
                val availableWidth = (button.width - button.paddingLeft - button.paddingRight).coerceAtLeast(1)
                val availableHeight = (button.height - button.paddingTop - button.paddingBottom).coerceAtLeast(1)
                val paint = android.text.TextPaint(label.paint)
                var low = 12f * scaledDensity
                var high = maxOf(low, availableHeight.toFloat())
                repeat(10) {
                    val size = (low + high) / 2f
                    paint.textSize = size
                    @Suppress("DEPRECATION")
                    val layout = android.text.StaticLayout(label.text, paint, availableWidth,
                        android.text.Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
                    if (layout.lineCount <= 3 && layout.height <= availableHeight) low = size else high = size
                }
                if (kotlin.math.abs(label.textSize - low) > 0.5f) {
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, low)
                }
            }
            val small = binding.root.resources.getDimensionPixelSize(R.dimen.video_card_action_small_icon_size)
            val medium = binding.root.resources.getDimensionPixelSize(R.dimen.video_card_action_medium_icon_size)
            val labelHeight = if (icon.visibility == View.VISIBLE && label.visibility == View.VISIBLE) {
                label.paint.fontMetrics.let { kotlin.math.ceil((it.bottom - it.top).toDouble()).toInt() } +
                    (binding.root.resources.displayMetrics.density + 0.5f).toInt()
            } else 0
            val size = videoCardActionIconSize(button.width, (button.height - labelHeight).coerceAtLeast(0), normalIconSizes[index], medium, small)
            val lp = icon.layoutParams
            if (lp.width != size || lp.height != size) {
                lp.width = size
                lp.height = size
                icon.layoutParams = lp
            }
        }

        init {
            applyFixedSizing()
            overlayButtons.forEachIndexed { index, button ->
                button.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateOverlayIconSize(index) }
            }
            binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyGridSizing() }
        }

        fun bind(
            item: VideoCard,
            position: Int,
            isSelected: ((VideoCard, Int) -> Boolean)?,
            overlayUi: ActionOverlayUi?,
            actionDelegate: VideoCardActionDelegate?,
        ) {
            applyFixedSizing()

            binding.root.isSelected = isSelected?.invoke(item, position) == true

            // Check local progress cache and enrich item for rendering.
            val effectiveItem = enrichFromCache(item)
            val watchProgressUi = buildWatchProgressUi(effectiveItem)
            val coverLeftBottomText = item.coverLeftBottomText?.trim()
            val isEpisodeStyleCard = item.coverLeftBottomText != null
            binding.tvCoverLeftBottom.isVisible = watchProgressUi == null && coverLeftBottomText?.isNotBlank() == true
            binding.tvCoverLeftBottom.text = coverLeftBottomText.orEmpty()
            binding.tvProgressLeft.isVisible = showProgressLabels && watchProgressUi != null
            binding.tvProgressLeft.text = if (showProgressLabels) watchProgressUi?.labelLeft.orEmpty() else ""
            binding.tvProgressTime.isVisible = watchProgressUi?.labelRight != null
            binding.tvProgressTime.text = watchProgressUi?.labelRight.orEmpty()
            binding.progressWatch.isVisible = watchProgressUi != null
            binding.progressWatch.progress = watchProgressUi?.progressPermille ?: 0

            binding.tvTitle.text = item.title
            val subtitleText =
                item.pubDateText
                    ?: if (item.ownerName.isBlank()) {
                        ""
                    } else if (subtitleTagEnabled) {
                        item.ownerName.trim()
                    } else {
                        "UP ${item.ownerName}"
                    }
            val showOwnerTag = subtitleTagEnabled && item.pubDateText == null && subtitleText.isNotBlank()
            binding.tvSubtitle.text = subtitleText
            val pubDateText = item.pubDate?.let { Format.pubDateText(it) }.orEmpty()
            binding.tvPubdate.text = pubDateText
            val showSubtitleRow = !isEpisodeStyleCard && (subtitleText.isNotBlank() || pubDateText.isNotBlank())
            binding.llSubtitle.isVisible = showSubtitleRow
            binding.tvSubtitleTag.isVisible = showSubtitleRow && showOwnerTag
            binding.tvSubtitle.isVisible = showSubtitleRow && subtitleText.isNotBlank()
            binding.tvPubdate.isVisible = showSubtitleRow && pubDateText.isNotBlank()

            val reasonText = item.reasonText?.trim().orEmpty()
            binding.tvReason.text = reasonText
            binding.llReason.isVisible = !isEpisodeStyleCard && reasonText.isNotBlank()

            val showDuration = !isEpisodeStyleCard && watchProgressUi == null && item.durationSec > 0
            binding.tvDuration.isVisible = showDuration
            if (showDuration) {
                binding.tvDuration.text = Format.duration(item.durationSec)
            }

            val viewCount = item.view?.takeIf { it > 0 }
            val danmakuCount = item.danmaku?.takeIf { it > 0 }
            val showStats = !isEpisodeStyleCard && (viewCount != null || danmakuCount != null)
            binding.llStats.isVisible = showStats
            binding.ivStatPlay.isVisible = viewCount != null
            binding.tvView.isVisible = viewCount != null
            binding.ivStatDanmaku.isVisible = danmakuCount != null
            binding.tvDanmaku.isVisible = danmakuCount != null
            viewCount?.let { binding.tvView.text = Format.count(it) }
            danmakuCount?.let { binding.tvDanmaku.text = Format.count(it) }

            val accessBadgeText = item.accessBadgeText?.trim()?.takeIf { it.isNotBlank() }
            binding.tvChargeBadge.isVisible = accessBadgeText != null || item.isChargingArc
            binding.tvChargeBadge.text =
                accessBadgeText
                    ?: if (item.isChargingArc) {
                        binding.root.context.getString(R.string.badge_charging)
                    } else {
                        ""
                    }
            ImageLoader.loadInto(binding.ivCover, ImageUrl.cover(item.coverUrl))

            applyOverlayTranslations()
            bindActionOverlay(
                item = item,
                overlayUi = overlayUi,
                actionDelegate = actionDelegate,
            )

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnClickListener
                onItemClick(item, pos, binding.root.isFocused)
            }

            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnLongClickListener false
                onItemLongClick(item, pos, pointerDownForLongClick)
            }

            binding.root.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> pointerDownForLongClick = true
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL,
                    -> pointerDownForLongClick = false
                }
                false
            }

            binding.root.onFocusChangeListener =
                View.OnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) {
                        binding.root.post {
                            if (bindingAdapterPosition != RecyclerView.NO_POSITION && !binding.root.hasFocus()) {
                                onItemFocusLost(item)
                            }
                        }
                }
            }
        }

        /** Create a copy with progress fields populated from local cache, if available. */
        private fun enrichFromCache(item: VideoCard): VideoCard {
            val cached = VideoProgressStore.getCached(item.bvid) ?: return item
            return item.copy(
                progressSec = cached.progressSec,
                durationSec = cached.durationSec.takeIf { it > 0 } ?: item.durationSec,
            )
        }

        /** Lightweight partial rebind: only updates progress-related views. */
        fun bindProgress(item: VideoCard) {
            val effectiveItem = enrichFromCache(item)
            val watchProgressUi = buildWatchProgressUi(effectiveItem)
            val isEpisodeStyleCard = item.coverLeftBottomText != null
            binding.tvCoverLeftBottom.isVisible = watchProgressUi == null && item.coverLeftBottomText?.trim()?.isNotBlank() == true
            binding.tvProgressLeft.isVisible = showProgressLabels && watchProgressUi != null
            binding.tvProgressLeft.text = if (showProgressLabels) watchProgressUi?.labelLeft.orEmpty() else ""
            binding.tvProgressTime.isVisible = watchProgressUi?.labelRight != null
            binding.tvProgressTime.text = watchProgressUi?.labelRight.orEmpty()
            binding.progressWatch.isVisible = watchProgressUi != null
            binding.progressWatch.progress = watchProgressUi?.progressPermille ?: 0
            binding.tvDuration.isVisible = !isEpisodeStyleCard && watchProgressUi == null && item.durationSec > 0
        }

        private fun applyGridSizing() {
            if (fixedItemWidthDimenRes != null || fixedItemMarginDimenRes != null) return
            val columns = gridSpanCount()?.takeIf { it in 1..6 } ?: return
            val density = binding.root.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()

            val marginPx = px(VideoCardGridLimits.cardHorizontalMarginDp(columns))
            (binding.root.layoutParams as? MarginLayoutParams)?.let { lp ->
                if (lp.leftMargin != marginPx || lp.rightMargin != marginPx) {
                    lp.setMargins(marginPx, lp.topMargin, marginPx, lp.bottomMargin)
                    binding.root.layoutParams = lp
                }
            }

            val horizontal = px(VideoCardGridLimits.actionHorizontalGapDp(columns))
            val vertical = px(VideoCardGridLimits.actionVerticalGapDp(columns))
            (binding.llActions.layoutParams as? MarginLayoutParams)?.let { lp ->
                if (lp.marginStart != horizontal || lp.marginEnd != horizontal ||
                    lp.topMargin != vertical || lp.bottomMargin != vertical
                ) {
                    lp.setMargins(horizontal, vertical, horizontal, vertical)
                    lp.marginStart = horizontal
                    lp.marginEnd = horizontal
                    binding.llActions.layoutParams = lp
                }
            }
            (binding.llActionsRow2.layoutParams as? MarginLayoutParams)?.let { lp ->
                if (lp.topMargin != vertical) {
                    lp.topMargin = vertical
                    binding.llActionsRow2.layoutParams = lp
                }
            }
            overlayButtons.forEachIndexed { index, button ->
                val desired = if (index == 0 || index == 4) 0 else horizontal
                (button.layoutParams as? MarginLayoutParams)?.let { lp ->
                    if (lp.marginStart != desired) {
                        lp.marginStart = desired
                        button.layoutParams = lp
                    }
                }
            }
        }

        private fun applyFixedSizing() {
            applyGridSizing()
            if (fixedItemWidthDimenRes != null) {
                val w =
                    binding.root.resources
                        .getDimensionPixelSize(fixedItemWidthDimenRes)
                        .coerceAtLeast(1)
                val lp = binding.root.layoutParams
                if (lp != null && lp.width != w) {
                    lp.width = w
                    binding.root.layoutParams = lp
                }
            }

            if (fixedItemMarginDimenRes != null) {
                val margin = binding.root.resources.getDimensionPixelSize(fixedItemMarginDimenRes).coerceAtLeast(0)
                (binding.root.layoutParams as? MarginLayoutParams)?.let { lp ->
                    if (lp.leftMargin != margin || lp.topMargin != margin || lp.rightMargin != margin || lp.bottomMargin != margin) {
                        lp.setMargins(margin, margin, margin, margin)
                        binding.root.layoutParams = lp
                    }
                }
            }
        }

        private fun applyOverlayTranslations() {
            val res = binding.root.resources
            val textMargin = res.getDimensionPixelSize(R.dimen.video_card_text_margin)
            val padH = res.getDimensionPixelSize(R.dimen.video_card_duration_padding_h)
            val padV = res.getDimensionPixelSize(R.dimen.video_card_duration_padding_v)

            // "Closer to the left edge by 50%": the visible inset is (margin + inner padding),
            // so shift left by 50% of that total inset (more noticeable than margin-only).
            val insetX = textMargin + padH
            val shiftX = -insetX * 0.5f
            binding.llStats.translationX = shiftX
            binding.tvProgressLeft.translationX = shiftX
            binding.tvDuration.translationX = shiftX
            binding.tvProgressTime.translationX = shiftX

            // "Move down 20%": apply 20% of overlay height (and a tiny baseline from margin)
            // so the change is visible across different UI scales.
            fun applyShiftY() {
                val overlayH =
                    maxOf(
                        maxOf(binding.llStats.height, binding.tvDuration.height),
                        maxOf(binding.tvProgressLeft.height, binding.tvProgressTime.height),
                    )
                val shiftY = (textMargin + padV) * 0.2f + overlayH * 0.2f
                binding.llStats.translationY = shiftY
                binding.tvProgressLeft.translationY = shiftY
                binding.tvDuration.translationY = shiftY
                binding.tvProgressTime.translationY = shiftY
            }

            if (binding.llStats.height > 0 ||
                binding.tvDuration.height > 0 ||
                binding.tvProgressLeft.height > 0 ||
                binding.tvProgressTime.height > 0
            ) {
                applyShiftY()
            } else {
                binding.root.post { applyShiftY() }
            }
        }

        private fun bindActionOverlay(
            item: VideoCard,
            overlayUi: ActionOverlayUi?,
            actionDelegate: VideoCardActionDelegate?,
        ) {
            val isExpanded = overlayUi != null
            binding.vActionScrim.isVisible = isExpanded
            binding.llActions.isVisible = isExpanded
            if (isExpanded) {
                binding.llStats.isVisible = false
                binding.tvDuration.isVisible = false
                binding.tvProgressLeft.isVisible = false
                binding.tvProgressTime.isVisible = false
                binding.progressWatch.isVisible = false
                binding.tvCoverLeftBottom.isVisible = false
            }

            // 84 号：2×4 八格，所有位置均支持图标或文字。
            val actionButtons = overlayButtons
            val actionIcons = overlayIcons
            val actionLabels = videoCardActionLabels(binding)

            if (overlayUi == null) {
                actionButtons.forEach { it.isSelected = false }
                binding.ivActionDismiss.contentDescription = binding.root.context.getString(R.string.video_card_action_not_interested)
                binding.root.setDpadItemKeyHandler(null)
                return
            }

            // 一行按钮时不为不存在的第二排预留空间。
            binding.llActionsRow2.isVisible = overlayUi.actions.size > 4
            actionButtons.forEachIndexed { index, button ->
                val action = overlayUi.actions.getOrNull(index)
                button.isVisible = action != null
                val icon = actionIcons[index]
                val label = actionLabels[index]
                if (action == null) {
                    icon.isVisible = false
                    label.isVisible = false
                    button.setOnClickListener(null)
                    button.isClickable = false
                    return@forEachIndexed
                }
                if (action.iconResId != null) {
                    icon.setImageResource(action.iconResId)
                    icon.isVisible = true
                    label.text = videoCardIconCaption(action.contentDescription)
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 4f)
                    label.maxLines = 1
                    label.setSingleLine(true)
                    (label.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { params ->
                        params.topMargin = (binding.root.resources.displayMetrics.density + 0.5f).toInt()
                        label.layoutParams = params
                    }
                    label.isVisible = true
                } else {
                    icon.isVisible = false
                    label.text = videoCardActionText(action.id, action.textLabel)
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                    label.setSingleLine(false)
                    label.maxLines = 3
                    (label.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { params ->
                        params.topMargin = 0
                        label.layoutParams = params
                    }
                    label.isVisible = true
                }
                val unavailable = isUnavailableVideoCardAction(action.id, item)
                icon.alpha = if (unavailable) 0.4f else 1f
                label.alpha = if (unavailable) 0.4f else 1f
                updateOverlayIconSize(index)
                icon.contentDescription = action.contentDescription
                button.isClickable = true
                button.isSelected = overlayUi.selectedIndex == index
                button.setOnClickListener {
                    val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnClickListener
                    onOverlayActionClick(item, pos, index)
                }
            }
            actionButtons.forEachIndexed { index, button ->
                button.isSelected = overlayUi.selectedIndex == index
            }

            binding.root.setDpadItemKeyHandler(
                if (actionDelegate == null) {
                    null
                } else {
                    DpadItemKeyHandler { _, keyCode, event ->
                        if (!isOverlayExpanded(item)) return@DpadItemKeyHandler false
                        when (keyCode) {
                            KeyEvent.KEYCODE_BACK,
                            KeyEvent.KEYCODE_ESCAPE,
                            KeyEvent.KEYCODE_BUTTON_B,
                            ->
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    onItemFocusLost(item)
                                    true
                                } else {
                                    false
                                }

                            KeyEvent.KEYCODE_DPAD_LEFT ->
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    if (overlayUi.selectedIndex > 0) {
                                        onOverlayActionSelect(overlayUi.selectedIndex - 1)
                                        true
                                    } else {
                                        onItemFocusLost(item)
                                        false
                                    }
                                } else {
                                    false
                                }

                            KeyEvent.KEYCODE_DPAD_RIGHT ->
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    if (overlayUi.selectedIndex < overlayUi.actions.lastIndex) {
                                        onOverlayActionSelect(overlayUi.selectedIndex + 1)
                                        true
                                    } else {
                                        onItemFocusLost(item)
                                        false
                                    }
                                } else {
                                    false
                                }

                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            ->
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    // 84 号：2×4 八格里跨行移动（同列换行）；目标格不存在则交还焦点。
                                    val cur = overlayUi.selectedIndex
                                    if (cur < 0) {
                                        onItemFocusLost(item)
                                        false
                                    } else {
                                        val col = cur % 4
                                        val nextRow = if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) cur / 4 + 1 else cur / 4 - 1
                                        val next = nextRow * 4 + col
                                        if (next in overlayUi.actions.indices) {
                                            onOverlayActionSelect(next)
                                            true
                                        } else {
                                            onItemFocusLost(item)
                                            false
                                        }
                                    }
                                } else {
                                    false
                                }

                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            ->
                                event.repeatCount > 0

                            else -> false
                        }
                    }
                },
            )
        }

        private fun buildWatchProgressUi(item: VideoCard): WatchProgressUi? {
            val durationSec = item.durationSec.takeIf { it > 0 } ?: return if (item.progressFinished) {
                WatchProgressUi(
                    labelLeft = binding.root.context.getString(R.string.video_card_progress_complete),
                    labelRight = null,
                    progressPermille = 1000,
                )
            } else {
                null
            }
            if (item.progressFinished) {
                val full = Format.clock(durationSec.toLong())
                return WatchProgressUi(
                    labelLeft = binding.root.context.getString(R.string.video_card_progress_complete),
                    labelRight = "$full / $full",
                    progressPermille = 1000,
                )
            }

            val positionSec = item.progressSec?.takeIf { it > 0L } ?: return null
            val clampedPositionSec = positionSec.coerceIn(0L, durationSec.toLong())
            if (clampedPositionSec >= durationSec.toLong()) {
                val full = Format.clock(durationSec.toLong())
                return WatchProgressUi(
                    labelLeft = binding.root.context.getString(R.string.video_card_progress_complete),
                    labelRight = "$full / $full",
                    progressPermille = 1000,
                )
            }

            val percent =
                ((clampedPositionSec.toDouble() * 100.0) / durationSec.toDouble())
                    .roundToInt()
                    .coerceIn(1, 99)
            val permille =
                ((clampedPositionSec.toDouble() * 1000.0) / durationSec.toDouble())
                    .roundToInt()
                    .coerceIn(1, 999)
            return WatchProgressUi(
                labelLeft = "${percent}%",
                labelRight = "${Format.clock(clampedPositionSec)} / ${Format.clock(durationSec.toLong())}",
                progressPermille = permille,
            )
        }
    }
}
