package blbl.cat3399.feature.player

import android.app.Application
import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** HD entry only occurs on a fresh RIGHT from the row's right edge with no overlay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], application = Application::class)
class PlayerInfoFocusPolicyTest {
    private fun enters(
        visible: Boolean = true,
        overlay: Boolean = false,
        inRow: Boolean = true,
        hasNext: Boolean = false,
        event: KeyEvent = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT),
    ) = shouldEnterPlayerInfoPanel(visible, overlay, inRow, hasNext, event)

    @Test
    fun onlyRightEdgeOfVisibleHdControlsEntersPanel() {
        assertTrue(enters())
        assertFalse(enters(visible = false))
        assertFalse(enters(overlay = true))
        assertFalse(enters(inRow = false)) // Playback/seek-bar retains its shortcuts.
        assertFalse(enters(hasNext = true))
        assertFalse(enters(event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)))
        assertFalse(enters(event = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT)))
        assertFalse(enters(event = KeyEvent(0, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1)))
    }

    @Test
    fun panelNavigationGoesToFocusedViewsNotPlayerShortcuts() {
        listOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A,
        ).forEach { assertTrue(isPlayerInfoNavigationKey(it)) }
        assertFalse(isPlayerInfoNavigationKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
        assertFalse(isPlayerInfoNavigationKey(KeyEvent.KEYCODE_BACK))
    }
}
