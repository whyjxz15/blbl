package blbl.cat3399.core.ui

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import blbl.cat3399.core.emote.EmoteSpannable
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.databinding.IncludeLongTextReaderContentBinding
import kotlin.math.roundToInt

/**
 * Full-height reader used when a comment or a video description is too long to read inline.
 *
 * The scroll area is a [DpadScrollView], so the remote's UP/DOWN scrolls the text while the view has
 * focus instead of jumping to another element. Hosts decide the surface: the comment panel shows it
 * as a dimmed in-panel overlay, the video detail page hosts it inside a popup.
 */
internal class LongTextReaderView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : FrameLayout(context, attrs) {
        private val binding =
            IncludeLongTextReaderContentBinding.inflate(LayoutInflater.from(context), this, true)

        private var focusGuardInstalled = false
        private val focusGuard =
            ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
                if (!isReaderVisible()) return@OnGlobalFocusChangeListener
                if (newFocus == null || isInside(newFocus)) return@OnGlobalFocusChangeListener
                // Focus escaped into the list behind the overlay: pull it back.
                binding.readerScroll.post {
                    if (isReaderVisible()) binding.readerScroll.requestFocus()
                }
            }

        init {
            visibility = View.GONE
            isClickable = true
            isFocusable = false
            binding.readerScroll.isFocusable = true
            binding.readerScroll.isFocusableInTouchMode = true
            binding.readerScroll.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            binding.readerScroll.consumeKeysWhenFocused = true
        }

        fun isReaderVisible(): Boolean = visibility == View.VISIBLE

        fun show(
            title: String,
            text: String,
            emotes: Map<String, String> = emptyMap(),
            pictureUrls: List<String> = emptyList(),
            actionText: String? = null,
            onAction: (() -> Unit)? = null,
        ) {
            binding.tvReaderTitle.text = title
            EmoteSpannable.setText(binding.tvReaderText, text, emotes, blankFallback = "")
            binding.readerScroll.scrollTo(0, 0)
            bindPictures(pictureUrls)
            bindAction(actionText = actionText, onAction = onAction)
            binding.readerScroll.dpadStepPx = lineStepPx()
            visibility = View.VISIBLE
            installFocusGuard()
            requestReaderFocus()
            fitAttempts = 0
            binding.root.postDelayed({ fitToVisibleArea() }, 32L)
        }

        fun hide() {
            removeFocusGuard()
            visibility = View.GONE
            restoreHeight()
            binding.tvReaderText.text = ""
            binding.readerScroll.scrollTo(0, 0)
            bindAction(actionText = null, onAction = null)
            clearPictures()
        }

        private var savedHeight: Int? = null
        private var heightAdjusted = false
        private var fitAttempts = 0

        /**
         * The comment popup content is taller than the visible card on some TV sizes, which used to
         * push the footer action below the screen. Shrink the reader to the part that is actually
         * on screen so the action and hint stay reachable.
         */
        private fun fitToVisibleArea() {
            if (!isReaderVisible()) return
            val rect = Rect()
            val measurable = isAttachedToWindow && getGlobalVisibleRect(rect) && rect.height() > 0
            if (!measurable) {
                if (fitAttempts < 5) {
                    fitAttempts++
                    binding.root.postDelayed({ fitToVisibleArea() }, 32L)
                }
                return
            }
            fitAttempts = 0
            val params = layoutParams ?: return
            if (!heightAdjusted) {
                savedHeight = params.height
                heightAdjusted = true
            }
            if (params.height != rect.height()) {
                params.height = rect.height()
                layoutParams = params
            }
        }

        private fun restoreHeight() {
            if (!heightAdjusted) return
            heightAdjusted = false
            val original = savedHeight
            savedHeight = null
            if (original == null) return
            val params = layoutParams ?: return
            if (params.height != original) {
                params.height = original
                layoutParams = params
            }
        }

        private fun bindAction(actionText: String?, onAction: (() -> Unit)?) {
            val view = binding.tvReaderAction
            val enabled = !actionText.isNullOrBlank() && onAction != null
            // Without an action the scroll area owns every key; with one, DOWN at the bottom edge
            // hands focus to the action instead of leaving the reader.
            binding.readerScroll.consumeDownAtBottom = !enabled
            binding.readerScroll.onDownAtBottom =
                if (enabled) {
                    { binding.tvReaderAction.requestFocus() }
                } else {
                    null
                }
            if (!enabled) {
                view.visibility = View.GONE
                view.setOnClickListener(null)
                view.setOnKeyListener(null)
                return
            }
            view.text = actionText
            view.visibility = View.VISIBLE
            view.setOnClickListener { onAction?.invoke() }
            view.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        binding.readerScroll.requestFocus()
                        true
                    }

                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                        -> true

                    else -> false
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (isReaderVisible()) installFocusGuard()
        }

        override fun onDetachedFromWindow() {
            removeFocusGuard()
            super.onDetachedFromWindow()
        }

        private fun installFocusGuard() {
            if (focusGuardInstalled) return
            focusGuardInstalled = true
            runCatching { viewTreeObserver.addOnGlobalFocusChangeListener(focusGuard) }
        }

        private fun removeFocusGuard() {
            if (!focusGuardInstalled) return
            focusGuardInstalled = false
            runCatching { viewTreeObserver.removeOnGlobalFocusChangeListener(focusGuard) }
        }

        private fun isInside(view: View): Boolean {
            var current: View? = view
            while (current != null) {
                if (current === this) return true
                current = current.parent as? View
            }
            return false
        }

        fun requestReaderFocus() {
            binding.readerScroll.requestFocus()
        }

        private fun bindPictures(urls: List<String>) {
            val pictures = urls.filter { it.isNotBlank() }.take(3)
            val views = listOf(binding.ivReaderPicture1, binding.ivReaderPicture2, binding.ivReaderPicture3)
            binding.rowReaderPictures.visibility = if (pictures.isEmpty()) View.GONE else View.VISIBLE
            views.forEachIndexed { index, view ->
                val url = pictures.getOrNull(index)
                if (url == null) {
                    view.visibility = View.GONE
                    ImageLoader.loadInto(view, null)
                } else {
                    view.visibility = View.VISIBLE
                    ImageLoader.loadInto(view, ImageUrl.commentThumbnail(url))
                }
            }
        }

        private fun clearPictures() {
            binding.rowReaderPictures.visibility = View.GONE
            listOf(binding.ivReaderPicture1, binding.ivReaderPicture2, binding.ivReaderPicture3).forEach { view ->
                view.visibility = View.GONE
                ImageLoader.loadInto(view, null)
            }
        }

        private fun lineStepPx(): Int {
            val metrics = binding.tvReaderText.paint.fontMetricsInt
            val lineHeight = (metrics.descent - metrics.ascent).coerceAtLeast(1)
            return (lineHeight + binding.tvReaderText.lineSpacingExtra).roundToInt().coerceAtLeast(1)
        }
    }
