package blbl.cat3399.feature.video.comment

import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.R
import blbl.cat3399.core.emote.EmoteSpannable
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.core.note.NoteImageRepository
import blbl.cat3399.core.prefs.BiliClient
import blbl.cat3399.core.ui.DpadItemKeyHandler
import blbl.cat3399.core.ui.ThemeColor
import blbl.cat3399.core.ui.cloneInUserScale
import blbl.cat3399.core.ui.setDpadItemKeyHandler
import blbl.cat3399.core.util.Format
import blbl.cat3399.databinding.ItemPlayerCommentBinding
import kotlin.math.roundToInt

private const val COMMENT_COLLAPSED_MAX_LINES = 6
private const val COMMENT_INLINE_MAX_LINES = 12
private const val COMMENT_READER_MIN_LINES = 18

internal class VideoCommentsAdapter(
    private val expandedRpids: MutableSet<Long>,
    private val onClick: (VideoCommentItem) -> Unit,
    private val onTouchClick: (VideoCommentItem) -> Unit = {},
    private val onPictureClick: (VideoCommentItem, Int) -> Unit,
    private val onLongClick: (VideoCommentItem) -> Boolean = { false },
    private val onOpenReader: (VideoCommentItem) -> Unit = {},
) : RecyclerView.Adapter<VideoCommentsAdapter.Vh>() {
    private val items = ArrayList<VideoCommentItem>()
    private val requestedNotePictures = HashSet<Long>()

    init {
        setHasStableIds(true)
    }

    fun invalidateSizing() {
        if (itemCount <= 0) return
        notifyItemRangeChanged(0, itemCount)
    }

    fun setItems(list: List<VideoCommentItem>) {
        items.clear()
        items.addAll(list)
        requestedNotePictures.clear()
        notifyDataSetChanged()
    }

    fun appendItems(list: List<VideoCommentItem>) {
        if (list.isEmpty()) return
        val start = items.size
        items.addAll(list)
        notifyItemRangeInserted(start, list.size)
    }

    fun updatePictures(rpid: Long, pictures: List<VideoCommentPicture>) {
        if (pictures.isEmpty()) return
        val idx = items.indexOfFirst { it.rpid == rpid }
        if (idx !in items.indices) return
        val current = items[idx]
        if (current.pictures == pictures) return
        items[idx] = current.copy(pictures = pictures)
        notifyItemChanged(idx)
    }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].key.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
        val binding =
            ItemPlayerCommentBinding.inflate(
                LayoutInflater.from(parent.context).cloneInUserScale(parent.context),
                parent,
                false,
            )
        return Vh(binding)
    }

    override fun onBindViewHolder(holder: Vh, position: Int) {
        val item = items[position]
        maybeRequestNotePictures(item)
        holder.bind(
            item = item,
            isExpanded = expandedRpids.contains(item.rpid),
            onExpand = { rpid ->
                if (!expandedRpids.add(rpid)) return@bind
                val pos =
                    holder.bindingAdapterPosition
                        .takeIf { it != RecyclerView.NO_POSITION }
                        ?: position
                notifyItemChanged(pos)
            },
            onClick = onClick,
            onTouchClick = onTouchClick,
            onPictureClick = onPictureClick,
            onLongClick = onLongClick,
            onOpenReader = onOpenReader,
        )
    }

    private fun maybeRequestNotePictures(item: VideoCommentItem) {
        if (item.pictures.isNotEmpty()) return
        if (item.noteCvid <= 0L) return
        if (!requestedNotePictures.add(item.rpid)) return
        NoteImageRepository.load(item.noteCvid) { images ->
            updatePictures(
                item.rpid,
                images.map { it.toVideoCommentPicture() },
            )
        }
    }

    class Vh(private val binding: ItemPlayerCommentBinding) : RecyclerView.ViewHolder(binding.root) {
        private var boundExpanded: Boolean = false
        private var boundMessage: String = ""
        private var boundEmotes: Map<String, String> = emptyMap()
        private var boundBlankFallback: String = "-"
        private var messageTruncated: Boolean = false
        private var truncationWidth: Int = 0
        private var measuredLineWidth: Int = 0
        private var measuredLineCount: Int = 0
        private var boundReplyCount: Int = 0
        private var boundHasPictures: Boolean = false
        private var rootClickFromTouch = false

        init {
            // Items can be bound before the message TextView is measured (RecyclerView prefetch,
            // panel still hidden, holder reused while scrolling), and a recycled holder briefly keeps
            // the previous item's layout. Re-check on every layout instead of only once after bind.
            binding.tvMessage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyExpandHint()
            }
        }

        fun bind(
            item: VideoCommentItem,
            isExpanded: Boolean,
            onExpand: (Long) -> Unit,
            onClick: (VideoCommentItem) -> Unit,
            onTouchClick: (VideoCommentItem) -> Unit,
            onPictureClick: (VideoCommentItem, Int) -> Unit,
            onLongClick: (VideoCommentItem) -> Boolean,
            onOpenReader: (VideoCommentItem) -> Unit,
        ) {
            boundExpanded = isExpanded
            rootClickFromTouch = false
            val ctx = binding.root.context
            val previewUserColor = ContextCompat.getColor(ctx, R.color.blbl_blue)
            // 评论卡背景：默认纯黑（原样），开了「评论卡背景=跟随主题色」后跟随页面主题底色（73 号⑥）
            binding.root.setCardBackgroundColor(
                if (BiliClient.prefs.playerCommentCardFollowTheme) {
                    ThemeColor.resolve(ctx, blbl.cat3399.R.attr.blblPageBackdrop, android.R.color.black)
                } else {
                    ContextCompat.getColor(ctx, android.R.color.black)
                },
            )

            binding.tvContextTag.text = item.contextTag.orEmpty()
            binding.tvContextTag.visibility = if (item.contextTag.isNullOrBlank()) View.GONE else View.VISIBLE

            binding.tvUser.text = item.userName.ifBlank { "-" }
            binding.viewUserLevel.bind(
                level = item.userLevel,
                isSeniorMember = item.isSeniorMember,
            )
            binding.tvUpBadge.visibility = if (item.isUp) View.VISIBLE else View.GONE
            binding.tvTime.text = Format.pubDateText(item.ctimeSec)
            val hasLikes = item.likeCount > 0L
            binding.ivLike.visibility = if (hasLikes) View.VISIBLE else View.GONE
            binding.tvLike.text = if (hasLikes) Format.count(item.likeCount) else ""
            binding.tvLike.visibility = if (hasLikes) View.VISIBLE else View.GONE
            bindMessage(item = item, isExpanded = isExpanded)
            bindPictures(item, onPictureClick)

            run {
                val previews = item.replyPreviews.take(2)
                if (previews.isNotEmpty()) {
                    binding.rowReplyPreview.visibility = View.VISIBLE
                    bindReplyPreviewText(binding.tvReplyPreview1, previews[0], previewUserColor)
                    if (previews.size >= 2) {
                        bindReplyPreviewText(binding.tvReplyPreview2, previews[1], previewUserColor)
                        binding.tvReplyPreview2.visibility = View.VISIBLE
                    } else {
                        binding.tvReplyPreview2.text = ""
                        binding.tvReplyPreview2.visibility = View.GONE
                    }
                } else {
                    binding.rowReplyPreview.visibility = View.GONE
                    binding.tvReplyPreview1.text = ""
                    binding.tvReplyPreview2.text = ""
                    binding.tvReplyPreview2.visibility = View.GONE
                }
            }

            if (item.canOpenThread && item.replyCount > 0) {
                val rc = Format.count(item.replyCount.toLong())
                val hasPictures = item.pictures.isNotEmpty() || item.noteCvid > 0L
                boundReplyCount = item.replyCount
                boundHasPictures = hasPictures
                binding.tvReply.text =
                    if (hasPictures) {
                        "长按查看全部 $rc 条回复"
                    } else {
                        "查看全部 $rc 条回复"
                    }
                binding.tvReply.visibility = View.VISIBLE
                binding.rowMeta.visibility = View.VISIBLE
            } else {
                boundReplyCount = 0
                boundHasPictures = false
                binding.tvReply.text = ""
                binding.tvReply.visibility = View.GONE
                binding.rowMeta.visibility = View.GONE
            }

            ImageLoader.loadInto(binding.ivAvatar, ImageUrl.avatar(item.avatarUrl))

            binding.root.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> rootClickFromTouch = true
                    MotionEvent.ACTION_CANCEL -> rootClickFromTouch = false
                }
                false
            }
            binding.root.setOnClickListener {
                val wasTouch = rootClickFromTouch
                rootClickFromTouch = false
                // If "展开" is on screen, tapping must expand: the hint and the click decision can
                // otherwise disagree when the message was measured at a different width.
                val shouldExpand =
                    !boundExpanded &&
                        (messageTruncated ||
                            binding.tvExpand.visibility == View.VISIBLE ||
                            isMessageOverflowing(binding.tvMessage))
                if (shouldExpand) {
                    if (isReaderOnly()) {
                        onOpenReader(item)
                    } else {
                        onExpand(item.rpid)
                    }
                } else if (wasTouch) {
                    onTouchClick(item)
                } else {
                    onClick(item)
                }
            }
            binding.root.setOnLongClickListener {
                onLongClick(item)
            }
        }

        private fun bindMessage(item: VideoCommentItem, isExpanded: Boolean) {
            boundMessage = item.message
            boundEmotes = item.emotes
            boundBlankFallback = if (item.pictures.isNotEmpty() || item.noteCvid > 0L) "" else "-"
            messageTruncated = false
            truncationWidth = 0
            measuredLineWidth = 0
            measuredLineCount = 0

            binding.scrollMessage.scrollTo(0, 0)
            setScrollMessageHeight(ViewGroup.LayoutParams.WRAP_CONTENT)
            binding.tvMessage.maxLines = if (isExpanded) Int.MAX_VALUE else COMMENT_COLLAPSED_MAX_LINES
            EmoteSpannable.setText(binding.tvMessage, boundMessage, boundEmotes, blankFallback = boundBlankFallback)
            installMessageScrollHandler(isExpanded)
            updateExpandHint()
            applyMessageHeight(isExpanded)
        }

        private fun updateExpandHint() {
            binding.tvExpand.visibility = View.GONE
            if (boundExpanded) return

            // Keep the immediate check for the common case, and let the layout listener installed
            // in init() correct the hint once the TextView is actually measured.
            binding.tvMessage.post { applyExpandHint() }
        }

        private fun applyExpandHint() {
            if (boundExpanded) {
                applyScrollCapNow()
                showScrollHint()
                return
            }
            val view = binding.tvMessage
            val width = availableTextWidth(view)
            if (width <= 0) return
            updateReplyAffordance()

            if (messageTruncated) {
                if (width == truncationWidth) {
                    binding.tvExpand.visibility = View.GONE
                    return
                }
                // Width changed (UI scale / panel resize): rebuild from the full text.
                messageTruncated = false
                truncationWidth = 0
                EmoteSpannable.setText(view, boundMessage, boundEmotes, blankFallback = boundBlankFallback)
                view.post { applyExpandHint() }
                return
            }

            if (!isMessageOverflowing(view)) {
                binding.tvExpand.visibility = View.GONE
                return
            }

            // The affordance is part of the text itself ("…展开" / "…阅读全文") so it can never be
            // lost to layout timing, and the "…" is always visible right where the text is cut.
            val label =
                binding.root.context.getString(
                    if (isReaderOnly()) R.string.comment_read_full else R.string.player_comment_expand,
                )
            val collapsed = buildCollapsedMessage(view = view, width = width, label = label)
            if (collapsed != null) {
                messageTruncated = true
                truncationWidth = width
                setCollapsedMessage(body = collapsed.first, suffix = collapsed.second)
                binding.tvExpand.visibility = View.GONE
            } else {
                // Fallback when no prefix fits: keep the platform ellipsis and the separate label.
                binding.tvExpand.text = label
                binding.tvExpand.setTextColor(ContextCompat.getColor(binding.root.context, R.color.blbl_blue))
                binding.tvExpand.visibility = View.VISIBLE
            }
        }

        private fun updateReplyAffordance() {
            if (boundReplyCount <= 0) return
            val count = Format.count(boundReplyCount.toLong())
            binding.tvReply.text =
                if (boundHasPictures || isReaderOnly()) {
                    "长按查看全部 $count 条回复"
                } else {
                    "查看全部 $count 条回复"
                }
        }

        private fun setCollapsedMessage(body: String, suffix: String) {            val full = body + suffix
            val ssb = SpannableStringBuilder(full)
            binding.tvMessage.setTag(R.id.tag_emote_text_key, full)
            EmoteSpannable.applyEmotes(binding.tvMessage, ssb, 0, ssb.length, boundEmotes)
            if (suffix.isNotEmpty()) {
                ssb.setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(binding.root.context, R.color.blbl_blue)),
                    body.length,
                    full.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            binding.tvMessage.setText(ssb, TextView.BufferType.SPANNABLE)
        }

        private fun showScrollHint() {
            val scrollable =
                binding.scrollMessage.canScrollVertically(1) ||
                    binding.scrollMessage.canScrollVertically(-1)
            binding.tvExpand.text = binding.root.context.getString(R.string.comment_scroll_hint)
            binding.tvExpand.setTextColor(
                ContextCompat.getColor(binding.root.context, android.R.color.darker_gray),
            )
            binding.tvExpand.visibility = if (scrollable) View.VISIBLE else View.GONE
        }

        /**
         * Long comments are read in the full-screen reader instead of growing the card: the card
         * keeps its 6-line preview and OK opens the reader.
         */
        private fun isReaderOnly(): Boolean = fullLineCount() > COMMENT_READER_MIN_LINES

        private fun fullLineCount(): Int {
            val view = binding.tvMessage
            val width = availableTextWidth(view)
            if (width <= 0 || boundMessage.isEmpty()) return 0
            if (measuredLineWidth == width && measuredLineCount > 0) return measuredLineCount
            val lines = measureLayout(text = boundMessage, view = view, width = width).lineCount
            measuredLineWidth = width
            measuredLineCount = lines
            return lines
        }

        private fun applyMessageHeight(isExpanded: Boolean) {
            binding.scrollMessage.post {
                if (boundExpanded != isExpanded) return@post
                if (!isExpanded) {
                    setScrollMessageHeight(ViewGroup.LayoutParams.WRAP_CONTENT)
                    binding.scrollMessage.scrollTo(0, 0)
                    return@post
                }
                applyExpandHint()
            }
        }

        /**
         * The expanded card must stay readable but not grow past the viewport, otherwise the list
         * cannot scroll it fully into view. Cap the message area and let DPAD scroll inside it.
         */
        private fun applyScrollCapNow() {
            val cap = messageLineHeightPx() * COMMENT_INLINE_MAX_LINES
            val contentHeight = binding.tvMessage.height
            setScrollMessageHeight(if (contentHeight > cap) cap else ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        private fun installMessageScrollHandler(isExpanded: Boolean) {
            if (!isExpanded) {
                binding.root.setDpadItemKeyHandler(null)
                return
            }
            binding.root.setDpadItemKeyHandler(
                DpadItemKeyHandler { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@DpadItemKeyHandler false
                    val direction =
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> 1
                            KeyEvent.KEYCODE_DPAD_UP -> -1
                            else -> return@DpadItemKeyHandler false
                        }
                    // Consume only while the content can still move; the grid takes over at the edges.
                    binding.scrollMessage.scrollByStep(direction = direction, repeatCount = event.repeatCount)
                },
            )
        }

        private fun setScrollMessageHeight(height: Int) {
            val params = binding.scrollMessage.layoutParams
            if (params.height == height) return
            params.height = height
            binding.scrollMessage.layoutParams = params
        }

        private fun messageLineHeightPx(): Int {
            val metrics = binding.tvMessage.paint.fontMetricsInt
            val base = (metrics.descent - metrics.ascent).coerceAtLeast(1)
            return (base + binding.tvMessage.lineSpacingExtra).roundToInt().coerceAtLeast(1)
        }

        /**
         * True when the message is clipped by the collapsed max-lines limit.
         *
         * The hint and the click-to-expand decision must agree, so both call this. It prefers the
         * TextView's own layout but falls back to measuring the text when that layout belongs to a
         * previous item or does not exist yet: a single post()/layout pass used to be enough to
         * miss the truncation, which left long comments without "…" or "展开".
         */
        private fun isMessageOverflowing(view: TextView): Boolean {
            val maxLines = view.maxLines
            if (maxLines <= 0 || maxLines == Int.MAX_VALUE) return false
            val text = view.text ?: return false
            if (text.isEmpty()) return false

            val layout = view.layout
            if (layout != null && layout.text.toString() == text.toString()) {
                if (layout.lineCount < maxLines) return false
                val last = maxLines - 1
                if (last < 0 || last >= layout.lineCount) return false
                if (layout.getEllipsisCount(last) > 0) return true
                return layout.getLineEnd(last) < text.trimEnd().length
            }

            val width = availableTextWidth(view)
            if (width <= 0) return false
            return measureLayout(text = text, view = view, width = width).lineCount > maxLines
        }

        /**
         * Builds the collapsed preview: the visible prefix plus a "…展开" / "…阅读全文" suffix.
         * The suffix is part of the text, so the affordance cannot be lost to layout timing and the
         * "…" sits exactly where the text is cut.
         */
        private fun buildCollapsedMessage(view: TextView, width: Int, label: String): Pair<String, String>? {
            val maxLines = COMMENT_COLLAPSED_MAX_LINES
            val message = boundMessage
            if (message.isEmpty()) return null
            val cut = cutIndexForCollapsed(view = view, width = width, maxLines = maxLines) ?: return null
            val end = avoidSplittingEmoteToken(message = message, cut = cut)
            if (end <= 0) return null

            val suffix = "…$label"
            var body = message.substring(0, end).trimEnd()
            while (body.isNotEmpty()) {
                if (measureLayout(text = body + suffix, view = view, width = width).lineCount <= maxLines) {
                    return body to suffix
                }
                body = dropLastCodePoint(body).trimEnd()
            }
            return null
        }

        /** Character index where the collapsed preview should stop (null when it fits). */
        private fun cutIndexForCollapsed(view: TextView, width: Int, maxLines: Int): Int? {
            val layout = view.layout
            if (layout != null && layout.text.toString() == boundMessage) {
                if (layout.lineCount < maxLines) return null
                return layout.getLineEnd(maxLines - 1)
            }
            val measured = measureLayout(text = boundMessage, view = view, width = width)
            if (measured.lineCount < maxLines) return null
            return measured.getLineEnd(maxLines - 1)
        }

        /** Keeps a "[emote]" token intact when the visible text has to be cut. */
        private fun avoidSplittingEmoteToken(message: String, cut: Int): Int {
            val end = cut.coerceIn(0, message.length)
            if (end <= 0) return 0
            val open = message.lastIndexOf('[', end - 1)
            if (open < 0) return end
            val close = message.lastIndexOf(']', end - 1)
            if (close > open) return end
            return open
        }

        private fun dropLastCodePoint(text: String): String {
            if (text.isEmpty()) return text
            val length = text.length
            val dropTwo =
                length >= 2 && text[length - 1].isLowSurrogate() && text[length - 2].isHighSurrogate()
            return text.substring(0, if (dropTwo) length - 2 else length - 1)
        }

        private fun availableTextWidth(view: TextView): Int =
            (view.width - view.compoundPaddingLeft - view.compoundPaddingRight).coerceAtLeast(0)

        @Suppress("DEPRECATION")
        private fun measureLayout(text: CharSequence, view: TextView, width: Int): StaticLayout =
            StaticLayout(
                text,
                view.paint,
                width,
                Layout.Alignment.ALIGN_NORMAL,
                view.lineSpacingMultiplier,
                view.lineSpacingExtra,
                view.includeFontPadding,
            )

        private fun bindPictures(
            item: VideoCommentItem,
            onPictureClick: (VideoCommentItem, Int) -> Unit,
        ) {
            val pictures = item.pictures.take(3).filter { it.url.isNotBlank() }
            if (pictures.isEmpty()) {
                binding.rowPictures.visibility = View.GONE
                ImageLoader.loadInto(binding.ivPicture1, null)
                ImageLoader.loadInto(binding.ivPicture2, null)
                ImageLoader.loadInto(binding.ivPicture3, null)
                binding.ivPicture1.visibility = View.GONE
                binding.ivPicture2.visibility = View.GONE
                binding.ivPicture3.visibility = View.GONE
                binding.ivPicture1.setOnClickListener(null)
                binding.ivPicture2.setOnClickListener(null)
                binding.ivPicture3.setOnClickListener(null)
                return
            }

            binding.rowPictures.visibility = View.VISIBLE
            val v1 = pictures.getOrNull(0)
            val v2 = pictures.getOrNull(1)
            val v3 = pictures.getOrNull(2)

            if (v1 != null) {
                binding.ivPicture1.visibility = View.VISIBLE
                ImageLoader.loadInto(binding.ivPicture1, ImageUrl.commentThumbnail(v1.url))
                binding.ivPicture1.setOnClickListener { onPictureClick(item, 0) }
            } else {
                binding.ivPicture1.visibility = View.GONE
                ImageLoader.loadInto(binding.ivPicture1, null)
                binding.ivPicture1.setOnClickListener(null)
            }

            if (v2 != null) {
                binding.ivPicture2.visibility = View.VISIBLE
                ImageLoader.loadInto(binding.ivPicture2, ImageUrl.commentThumbnail(v2.url))
                binding.ivPicture2.setOnClickListener { onPictureClick(item, 1) }
            } else {
                binding.ivPicture2.visibility = View.GONE
                ImageLoader.loadInto(binding.ivPicture2, null)
                binding.ivPicture2.setOnClickListener(null)
            }

            if (v3 != null) {
                binding.ivPicture3.visibility = View.VISIBLE
                ImageLoader.loadInto(binding.ivPicture3, ImageUrl.commentThumbnail(v3.url))
                binding.ivPicture3.setOnClickListener { onPictureClick(item, 2) }
            } else {
                binding.ivPicture3.visibility = View.GONE
                ImageLoader.loadInto(binding.ivPicture3, null)
                binding.ivPicture3.setOnClickListener(null)
            }
        }

        private fun bindReplyPreviewText(view: android.widget.TextView, preview: VideoCommentReplyPreview, userColor: Int) {
            val u = preview.userName.ifBlank { "-" }
            val m = preview.message.ifBlank { "-" }
            val s = "$u：$m"
            val ssb = SpannableStringBuilder(s)
            ssb.setSpan(ForegroundColorSpan(userColor), 0, u.length.coerceAtMost(s.length), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            view.setTag(R.id.tag_emote_text_key, s)
            EmoteSpannable.applyEmotes(view, ssb, start = 0, end = ssb.length, emotes = preview.emotes)
            view.setText(ssb, android.widget.TextView.BufferType.SPANNABLE)
        }
    }
}
