package blbl.cat3399.feature.settings

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import blbl.cat3399.R
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.databinding.ActivitySettingsBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], application = Application::class)
class PlayerStylePlacementTest {
    @Before
    fun setUp() = BiliClient.init(RuntimeEnvironment.getApplication())

    @Test
    fun playerStyleIsImmediatelyBeforeControlsAndKeepsPreference() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).get()
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val renderer = SettingsRenderer(
            activity, ActivitySettingsBinding.inflate(LayoutInflater.from(context)), SettingsState(),
            listOf("播放设置", "其他设置"), SettingsLeftAdapter { }, SettingsEntryAdapter { }, { },
        )
        val previousStyle = BiliClient.prefs.playerStyle
        try {
            BiliClient.prefs.playerStyle = AppPrefs.PLAYER_STYLE_HD
            val playback = renderer.buildEntriesForSection("播放设置")
            val styleIndex = playback.indexOfFirst { it.id == SettingId.PlayerStyle }
            val controlsIndex = playback.indexOfFirst { it.id == SettingId.PlayerOsdButtons }
            assertTrue(styleIndex >= 0)
            assertEquals(styleIndex + 1, controlsIndex)
            assertEquals("HD", playback[styleIndex].value)
            assertFalse(renderer.buildEntriesForSection("其他设置").any { it.id == SettingId.PlayerStyle })
            assertEquals(AppPrefs.PLAYER_STYLE_HD, BiliClient.prefs.playerStyle)
        } finally {
            BiliClient.prefs.playerStyle = previousStyle
        }
    }
}
