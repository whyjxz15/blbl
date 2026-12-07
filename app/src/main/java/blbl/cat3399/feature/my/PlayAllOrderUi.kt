package blbl.cat3399.feature.my

import android.content.Context
import android.view.View
import blbl.cat3399.R
import blbl.cat3399.core.prefs.PlayAllOrder
import blbl.cat3399.core.ui.FocusTreeUtils
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.popup.PopupHost

/**
 * Shared UI pieces of the "播放全部" bar: 稍后再看 and 收藏夹 show the same choices but remember them
 * separately, so callers pass their own stored order in and out.
 */
internal object PlayAllOrderUi {
    fun orderLabelRes(order: String): Int =
        when (PlayAllOrder.normalize(order)) {
            PlayAllOrder.SHUFFLE -> R.string.play_all_order_shuffle
            PlayAllOrder.REVERSE -> R.string.play_all_order_reverse
            PlayAllOrder.DURATION_LONG_FIRST -> R.string.play_all_order_duration_long_first
            PlayAllOrder.DURATION_SHORT_FIRST -> R.string.play_all_order_duration_short_first
            PlayAllOrder.RECENT_PLAY -> R.string.play_all_order_recent_play
            else -> R.string.play_all_order_sequential
        }

    fun orderButtonText(
        context: Context,
        order: String,
    ): CharSequence = context.getString(R.string.play_all_order_button, context.getString(orderLabelRes(order)))

    fun showOrderPicker(
        context: Context,
        currentOrder: String,
        restoreFocusTarget: View,
        orders: List<String> = PlayAllOrder.ordered,
        onPicked: (String) -> Unit,
    ) {
        val current = PlayAllOrder.normalize(currentOrder)
        AppPopup.singleChoice(
            context = context,
            title = context.getString(R.string.play_all_order_title),
            items = orders.map { context.getString(orderLabelRes(it)) },
            checkedIndex = orders.indexOf(current).coerceAtLeast(0),
            onRestoreFocus = { restoreOrderButtonFocus(restoreFocusTarget) },
        ) { index, _ ->
            orders.getOrNull(index)?.let(onPicked)
        }
    }

    internal fun restoreOrderButtonFocus(target: View): Boolean {
        if (!target.canReceiveFocus()) return false
        val restoredNow = target.requestFocus()
        if (target.isInTouchMode) return restoredNow
        // Updating the wrap_content order label can schedule a relayout around dismissal
        // (especially with animations disabled). Re-check on the next frame so a fallback to null,
        // the popup parking view, or the left sidebar (top-left avatar) snaps back to the order
        // button without overriding intentional navigation inside main_container or a new modal.
        target.post {
            if (!target.canReceiveFocus() || target.isInTouchMode || target.hasFocus()) return@post
            val root = target.rootView ?: return@post
            val popupHost = root.findViewById<View>(android.R.id.content)?.getTag(R.id.tag_popup_host) as? PopupHost
            val hasActiveModal = popupHost?.hasModalView() == true
            if (shouldReclaimOrderFocus(
                    target = target,
                    root = root,
                    currentFocus = root.findFocus(),
                    hasActiveModal = hasActiveModal,
                )
            ) {
                target.requestFocus()
            }
        }
        return restoredNow
    }

    internal fun shouldReclaimOrderFocus(
        target: View,
        root: View,
        currentFocus: View?,
        hasActiveModal: Boolean,
    ): Boolean {
        if (currentFocus == null) return !hasActiveModal
        if (currentFocus === target) return false
        if (hasActiveModal) return false
        val sidebar = root.findViewById<View>(R.id.sidebar)
        if (sidebar != null && FocusTreeUtils.isDescendantOf(currentFocus, sidebar)) return true
        val mainContainer = root.findViewById<View>(R.id.main_container)
        return mainContainer != null && !FocusTreeUtils.isDescendantOf(currentFocus, mainContainer)
    }

    private fun View.canReceiveFocus(): Boolean = isAttachedToWindow && isShown && isEnabled && isFocusable
}
