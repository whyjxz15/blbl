package blbl.cat3399.core.prefs

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], application = Application::class)
class CardLongPressPrefsTest {
    private lateinit var prefs: AppPrefs

    @Before
    fun setup() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("blbl_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = AppPrefs(context)
    }

    // Unconfigured menus independently use their own default; saves preserve order and filter
    // duplicates, invalid keys and actions unavailable in the to-view context. Reset restores defaults.
    @Test
    fun contextMenusDefaultSaveAndResetIndependently() {
        assertEquals(AppPrefs.DEFAULT_TO_VIEW_CARD_LONG_PRESS_ACTIONS, prefs.toViewCardLongPressActions)
        assertEquals(AppPrefs.DEFAULT_LIST_CARD_LONG_PRESS_ACTIONS, prefs.listCardLongPressActions)
        assertFalse(prefs.toViewCardLongPressActions.contains(AppPrefs.CARD_ACTION_WATCH_LATER))
        assertTrue(prefs.listCardLongPressActions.contains(AppPrefs.CARD_ACTION_REMOVE))
        prefs.toViewCardLongPressActions = listOf(AppPrefs.CARD_ACTION_REMOVE, AppPrefs.CARD_ACTION_WATCH_LATER,
            AppPrefs.CARD_ACTION_CLEAR_PROGRESS, AppPrefs.CARD_ACTION_REMOVE, "invalid")
        assertEquals(listOf(AppPrefs.CARD_ACTION_REMOVE, AppPrefs.CARD_ACTION_CLEAR_PROGRESS), prefs.toViewCardLongPressActions)
        assertEquals(AppPrefs.DEFAULT_LIST_CARD_LONG_PRESS_ACTIONS, prefs.listCardLongPressActions)
        prefs.resetToViewCardLongPressActions()
        assertEquals(AppPrefs.DEFAULT_TO_VIEW_CARD_LONG_PRESS_ACTIONS, prefs.toViewCardLongPressActions)
    }
    // Ordering is separate from selection: hidden rows retain their position when reopened,
    // while updating the order never makes them enabled. Reset clears both values.
    @Test
    fun hiddenOrderSurvivesReopeningAndReset() {
        val hidden = AppPrefs.CARD_ACTION_AI_SUMMARY
        val shown = AppPrefs.CARD_ACTION_CONTENT_DISLIKE
        prefs.cardLongPressActions = listOf(shown)
        prefs.cardLongPressOrder = listOf(hidden, shown)
        val reopened = AppPrefs(RuntimeEnvironment.getApplication())
        assertEquals(listOf(hidden, shown), reopened.cardLongPressOrder)
        assertEquals(listOf(shown), reopened.cardLongPressActions)
        reopened.resetCardLongPressActions()
        assertEquals(AppPrefs.DEFAULT_CARD_LONG_PRESS_ACTIONS, reopened.cardLongPressOrder)
    }

}
