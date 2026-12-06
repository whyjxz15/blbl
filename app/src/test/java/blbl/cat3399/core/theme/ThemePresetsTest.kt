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
    // preset's base theme and accent overlay; classic and deep cyan use drawable backdrops.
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
            Triple(AppPrefs.THEME_PRESET_NEON_PUNCH, R.color.blbl_accent_neon_punch, R.color.blbl_bg_neon_punch),
            Triple(AppPrefs.THEME_PRESET_DEEP_CYAN, R.color.blbl_accent_deep_cyan, R.drawable.bg_deep_cyan_gradient),
            Triple(AppPrefs.THEME_PRESET_BLACK_GOLD, R.color.blbl_accent_black_gold, R.color.blbl_bg_black_gold),
        )
        assertEquals(11, cases.map { it.first }.distinct().size)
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

    private data class FocusCase(
        val preset: String, val label: String, val surface: Int, val accent: Int,
        val focus: Int, val listFocus: Int,
    )

    // The three new presets use their own surface and focus resources. Deep cyan keeps
    // a color-valued colorBackground while page backdrop and window use the gradient.
    @Test
    fun newPresetsUseTheirOwnSurfacesAndFocusDrawables() {
        val cases = listOf(
            FocusCase(AppPrefs.THEME_PRESET_NEON_PUNCH, "霓虹撞色", R.color.blbl_surface_neon_punch, R.color.blbl_accent_neon_punch, R.drawable.blbl_focus_bg_round_neon_punch, R.drawable.blbl_focus_list_selector_round_neon_punch),
            FocusCase(AppPrefs.THEME_PRESET_DEEP_CYAN, "苍青渐变", R.color.blbl_surface_deep_cyan, R.color.blbl_accent_deep_cyan, R.drawable.blbl_focus_bg_round_deep_cyan, R.drawable.blbl_focus_list_selector_round_deep_cyan),
            FocusCase(AppPrefs.THEME_PRESET_BLACK_GOLD, "黑金", R.color.blbl_surface_black_gold, R.color.blbl_accent_black_gold, R.drawable.blbl_focus_bg_round_black_gold, R.drawable.blbl_focus_list_selector_round_black_gold),
        )
        for ((preset, label, surface, accent, focus, listFocus) in cases) {
            val key = preset
            BiliClient.prefs.themePreset = key
            assertEquals(label, SettingsText.themePresetText(key))
            val activity = Robolectric.buildActivity(BaseActivity::class.java).create().get()
            assertEquals(ContextCompat.getColor(activity, surface), ThemeColor.resolve(activity, R.attr.blblContentBackground, R.color.blbl_surface))
            assertEquals(ContextCompat.getColor(activity, accent), ThemeColor.resolve(activity, R.attr.blblFocusStrokeColor, R.color.blbl_purple))
            val typed = android.util.TypedValue()
            activity.theme.resolveAttribute(R.attr.blblFocusBgRound, typed, true)
            assertEquals(focus, typed.resourceId)
            activity.theme.resolveAttribute(R.attr.blblFocusListSelectorRound, typed, true)
            assertEquals(listFocus, typed.resourceId)
            activity.finish()
        }
    }
}
