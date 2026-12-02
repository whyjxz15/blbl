package blbl.cat3399.feature.live

import android.graphics.drawable.BitmapDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.databinding.ItemLiveDanmakuBinding

internal data class LiveDanmakuListItem(
    val uname: String,
    val text: String,
    val color: Int,
    val faceUrl: String,
    val emoticons: List<LiveMessageClient.LiveEmoticon> = emptyList(),
)

/** Read-only list of received live comments, chat order (newest at the bottom). */
internal class LiveDanmakuListAdapter : RecyclerView.Adapter<LiveDanmakuListAdapter.Holder>() {
    private val items = ArrayList<LiveDanmakuListItem>()
    private val requestedEmoticonUrls = HashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun submit(list: List<LiveDanmakuListItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    /** Chat order: newest at the bottom. */
    fun addLast(item: LiveDanmakuListItem) {
        items.add(item)
        notifyItemInserted(items.lastIndex)
        val overflow = items.size - MAX_ITEMS
        if (overflow > 0) {
            repeat(overflow) { items.removeAt(0) }
            notifyItemRangeRemoved(0, overflow)
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemLiveDanmakuBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val missingEmoticons = holder.bind(items[position])
        if (missingEmoticons.isEmpty()) return
        var completed = false
        missingEmoticons.forEach { url ->
            if (!requestedEmoticonUrls.add(url)) return@forEach
            ImageLoader.loadBitmap(
                url = url,
                targetWidth = EMOTICON_DECODE_TARGET_PX,
                targetHeight = EMOTICON_DECODE_TARGET_PX,
            ) { bitmap ->
                if (bitmap == null || completed) return@loadBitmap
                completed = true
                // Bitmaps are cached, so rebinding turns the placeholders into images.
                mainHandler.post { notifyDataSetChanged() }
            }
        }
    }

    class Holder(
        private val binding: ItemLiveDanmakuBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        /** Returns the emoticon urls that still need to be fetched for this row. */
        fun bind(item: LiveDanmakuListItem): List<String> {
            ImageLoader.loadInto(binding.ivAvatar, ImageUrl.avatar(item.faceUrl))

            val missing = ArrayList<String>(0)
            binding.tvDanmaku.text = buildText(item, missing)
            return missing
        }

        private fun buildText(item: LiveDanmakuListItem, missing: MutableList<String>): CharSequence {
            val uname = item.uname.trim()
            val prefix = if (uname.isEmpty()) "" else "$uname："
            val body = item.text
            val sb = SpannableStringBuilder()
            if (prefix.isNotEmpty()) {
                val start = sb.length
                sb.append(prefix)
                sb.setSpan(
                    ForegroundColorSpan(NAME_COLOR),
                    start,
                    sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            val bodyStart = sb.length
            val emoticonsForDisplay =
                if (BiliClient.prefs.danmakuLiveRoomEmotes) item.emoticons else emptyList()
            if (emoticonsForDisplay.isEmpty()) {
                sb.append(body)
            } else {
                appendBodyWithEmoticons(sb, body, emoticonsForDisplay, missing)
            }
            if (sb.length > bodyStart) {
                sb.setSpan(
                    ForegroundColorSpan(readableContentColor(item.color)),
                    bodyStart,
                    sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            return sb
        }

        /** Replaces `[名称]` tokens that map to an emoticon with an inline image span. */
        private fun appendBodyWithEmoticons(
            sb: SpannableStringBuilder,
            body: String,
            emoticons: List<LiveMessageClient.LiveEmoticon>,
            missing: MutableList<String>,
        ) {
            val byText = HashMap<String, LiveMessageClient.LiveEmoticon>(emoticons.size)
            emoticons.forEach { byText[it.text] = it }
            val emojiHeightPx = (binding.tvDanmaku.textSize * EMOTICON_HEIGHT_RATIO).toInt().coerceAtLeast(1)
            var cursor = 0
            for (match in EMOTICON_REGEX.findAll(body)) {
                if (match.range.first > cursor) sb.append(body, cursor, match.range.first)
                val emote = byText[match.value]
                val bitmap = emote?.let { ImageLoader.peekBitmap(it.url) }
                when {
                    emote == null || bitmap == null -> {
                        sb.append(body, match.range.first, match.range.last + 1)
                        if (emote != null) missing.add(emote.url)
                    }
                    else -> {
                        val start = sb.length
                        sb.append(EMOTICON_PLACEHOLDER)
                        val widthPx =
                            (emojiHeightPx.toFloat() * emote.width / emote.height)
                                .toInt()
                                .coerceAtLeast(1)
                        val drawable = BitmapDrawable(binding.root.resources, bitmap)
                        drawable.setBounds(0, 0, widthPx, emojiHeightPx)
                        sb.setSpan(
                            ImageSpan(drawable, ImageSpan.ALIGN_BOTTOM),
                            start,
                            start + 1,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                cursor = match.range.last + 1
            }
            if (cursor < body.length) sb.append(body, cursor, body.length)
        }
    }

    private companion object {
        private const val MAX_ITEMS = 500
        private const val NAME_COLOR = 0x99FFFFFF.toInt()
        private const val EMOTICON_DECODE_TARGET_PX = 96
        private const val EMOTICON_HEIGHT_RATIO = 1.4f
        private const val EMOTICON_PLACEHOLDER = '\uFFFC'
        private val EMOTICON_REGEX = Regex("\\[[^\\[\\]]{1,20}]")

        /**
         * Danmaku colors arrive as 24-bit RGB, i.e. with a zero alpha; using them as-is draws
         * invisible text on the panel. Force full alpha and brighten unreadable dark colors.
         */
        private fun readableContentColor(color: Int): Int {
            val rgb = color and 0xFFFFFF
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            val safeRgb = if (luma >= 96) rgb else 0xFFFFFF
            return 0xFF000000.toInt() or safeRgb
        }
    }
}
