package blbl.cat3399.feature.player

import android.view.KeyEvent

/** Enter the HD panel only from the right edge of the visible controls row. */
internal fun shouldEnterPlayerInfoPanel(
    panelVisible: Boolean,
    overlayVisible: Boolean,
    focusInControlsRow: Boolean,
    hasNextControlOnRight: Boolean,
    event: KeyEvent,
): Boolean =
    panelVisible && !overlayVisible && focusInControlsRow && !hasNextControlOnRight &&
        event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
        event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT

internal fun isPlayerInfoNavigationKey(keyCode: Int): Boolean =
    when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> true
        else -> false
    }
