package blbl.cat3399.core.ui

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import androidx.core.widget.NestedScrollView
import kotlin.math.roundToInt

/**
 * A [NestedScrollView] that can be scrolled with the D-pad while it holds focus.
 *
 * TV remotes have no scroll gesture: without this, DPAD_UP/DOWN only move focus and any text taller
 * than its container is unreachable. The view consumes the key while it can still scroll, and lets
 * it bubble (focus navigation) once it hits an edge.
 */
internal class DpadScrollView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : NestedScrollView(context, attrs) {
        /** Distance of one DPAD step in pixels; 0 falls back to a sensible line-ish step. */
        var dpadStepPx: Int = 0

        /**
         * When true the view keeps every navigation key to itself while focused: UP/DOWN scroll
         * (or do nothing at the edge) and LEFT/RIGHT/CENTER are swallowed. Used by the full-screen
         * reader so focus cannot escape into the list behind the overlay.
         */
        var consumeKeysWhenFocused: Boolean = false

        /**
         * Only meaningful together with [consumeKeysWhenFocused]: when false, DOWN at the bottom
         * edge is not consumed so focus can move to an action placed below the text.
         */
        var consumeDownAtBottom: Boolean = true

        /** Called when DOWN is pressed at the bottom edge and [consumeDownAtBottom] is false. */
        var onDownAtBottom: (() -> Boolean)? = null

        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
            if (consumeKeysWhenFocused && isFocused) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val moved = scrollByStep(direction = 1, repeatCount = event.repeatCount)
                        if (!moved && !consumeDownAtBottom) {
                            return onDownAtBottom?.invoke() ?: false
                        }
                        return true
                    }

                    KeyEvent.KEYCODE_DPAD_UP -> {
                        scrollByStep(direction = -1, repeatCount = event.repeatCount)
                        return true
                    }

                    KeyEvent.KEYCODE_PAGE_DOWN -> {
                        scrollByPage(direction = 1)
                        return true
                    }

                    KeyEvent.KEYCODE_PAGE_UP -> {
                        scrollByPage(direction = -1)
                        return true
                    }

                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                        -> return true
                }
            }
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> if (scrollByStep(direction = 1, repeatCount = event.repeatCount)) return true
                KeyEvent.KEYCODE_DPAD_UP -> if (scrollByStep(direction = -1, repeatCount = event.repeatCount)) return true
                KeyEvent.KEYCODE_PAGE_DOWN -> if (scrollByPage(direction = 1)) return true
                KeyEvent.KEYCODE_PAGE_UP -> if (scrollByPage(direction = -1)) return true
            }
            return super.onKeyDown(keyCode, event)
        }

        fun scrollByStep(direction: Int, repeatCount: Int = 0): Boolean {
            if (!canScrollVertically(direction)) return false
            // Holding the key should not crawl line by line.
            val steps = if (repeatCount > 0) 3 else 1
            smoothScrollBy(0, direction * stepPx() * steps)
            return true
        }

        private fun scrollByPage(direction: Int): Boolean {
            if (!canScrollVertically(direction)) return false
            smoothScrollBy(0, direction * (height * 0.85f).roundToInt())
            return true
        }

        private fun stepPx(): Int {
            val explicit = dpadStepPx
            if (explicit > 0) return explicit
            val metrics = resources.displayMetrics
            return (metrics.density * 24f).roundToInt().coerceAtLeast(1)
        }
    }
