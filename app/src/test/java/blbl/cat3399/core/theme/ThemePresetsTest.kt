package blbl.cat3399.core.theme

import android.app.Application
import android.content.Context
import androidx.core.content.ContextCompat
import blbl.cat3399.R
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.ui.BaseActivity
import blbl.cat3399.core.ui.ThemeColor
import blbl.cat3399.feature.settings.SettingsText
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], application = Application::class)
class ThemePresetsTest {
    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("blbl_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        BiliClient.init(context)
    }

    // Preferences normalize unsupported values to default. Each non-player activity applies the
    // preset's base theme and accent overlay; the classic preset uses a drawable backdrop.
    @Test
    fun allPresetsPersistAndResolveExpectedAccentAndBackdrop() {
        val context = RuntimeEnvironment.getApplication()
        val cases = listOf(
            Triple(AppPrefs.THEME_PRESET_DEFAULT, R.color.blbl_purple, R.color.blbl_bg),
            Triple(AppPrefs.THEME_PRESET_TV_PINK, R.color.blbl_accent_tv_pink, R.color.blbl_bg_tv_pink),
            Triple(AppPrefs.THEME_PRESET_TV_PINK_ILLUSTRATION, R.color.blbl_accent_classic, R.drawable.bg_tv_pink_illustration_backdrop),
            Triple(AppPrefs.THEME_PRESET_OLED_DARK, R.color.blbl_purple, R.color.blbl_bg_oled),
            Triple(AppPrefs.THEME_PRESET_OCEAN_BLUE, R.color.blbl_blue, R.color.blbl_bg),
            Triple(AppPrefs.THEME_PRESET_DARK_PINK, R.color.blbl_accent_tv_pink, R.color.blbl_bg),
            Triple(AppPrefs.THEME_PRESET_AMBER, R.color.blbl_accent_amber, R.color.blbl_bg),
            Triple(AppPrefs.THEME_PRESET_XMBL_BLUE, R.color.blbl_accent_xmbl_blue, R.color.blbl_bg),
        )
        assertEquals(8, cases.map { it.first }.distinct().size)
        for ((preset, accent, backdrop) in cases) {
            BiliClient.prefs.themePreset = preset
            assertEquals(preset, AppPrefs(context).themePreset)
            val activity = Robolectric.buildActivity(BaseActivity::class.java).create().get()
            assertEquals(ContextCompat.getColor(activity, accent), ThemeColor.resolve(activity, R.attr.blblAccent, R.color.blbl_purple))
            val typed = android.util.TypedValue()
            activity.theme.resolveAttribute(R.attr.blblPageBackdrop, typed, true)
            assertEquals(backdrop, typed.resourceId)
            activity.finish()
        }
        assertEquals("xmbl4399/亮蓝色", SettingsText.themePresetText(AppPrefs.THEME_PRESET_XMBL_BLUE))
        BiliClient.prefs.themePreset = "unknown"
        assertEquals(AppPrefs.THEME_PRESET_DEFAULT, BiliClient.prefs.themePreset)
    }
}
