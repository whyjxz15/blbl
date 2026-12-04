package blbl.cat3399.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPrefsTest {
    @Test
    fun normalizePlayerAutoSkipServerBaseUrl_should_trim_and_remove_trailing_slash() {
        val normalized = AppPrefs.normalizePlayerAutoSkipServerBaseUrl("  https://bsbsb.top/  ")

        assertEquals("https://bsbsb.top", normalized)
    }

    @Test
    fun normalizePlayerAutoSkipServerBaseUrl_should_keep_http_ip_address() {
        val normalized = AppPrefs.normalizePlayerAutoSkipServerBaseUrl("http://154.222.28.109/")

        assertEquals("http://154.222.28.109", normalized)
    }

    @Test
    fun normalizePlayerAutoSkipServerBaseUrl_should_reject_invalid_values() {
        assertNull(AppPrefs.normalizePlayerAutoSkipServerBaseUrl(""))
        assertNull(AppPrefs.normalizePlayerAutoSkipServerBaseUrl("bsbsb.top"))
        assertNull(AppPrefs.normalizePlayerAutoSkipServerBaseUrl("https://bsbsb.top/api?x=1"))
    }

    @Test
    fun persistentBottomProgressHeight_options_contain_default_and_sort_ascending() {
        val options = AppPrefs.PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_OPTIONS.toList()

        assertTrue(options.contains(AppPrefs.PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_DEFAULT))
        assertEquals(options.sorted(), options)
    }

    @Test
    fun editableSponsorBlockPrivateUserId_needs_30_letters_or_digits() {
        assertTrue(AppPrefs.isEditableSponsorBlockPrivateUserId("a".repeat(29) + "9"))
        assertTrue(AppPrefs.isEditableSponsorBlockPrivateUserId("  " + "Ab1".repeat(10) + "  "))
        assertFalse(AppPrefs.isEditableSponsorBlockPrivateUserId("a".repeat(29)))
        assertFalse(AppPrefs.isEditableSponsorBlockPrivateUserId("a".repeat(29) + "-"))
        assertFalse(AppPrefs.isEditableSponsorBlockPrivateUserId("a".repeat(15) + " " + "b".repeat(15)))
        assertFalse(AppPrefs.isEditableSponsorBlockPrivateUserId("中".repeat(30)))
    }

    @Test
    fun newSponsorBlockPrivateUserId_is_editable_and_random() {
        val first = AppPrefs.newSponsorBlockPrivateUserId()

        assertTrue(AppPrefs.isEditableSponsorBlockPrivateUserId(first))
        assertTrue(first != AppPrefs.newSponsorBlockPrivateUserId())
    }

    @Test
    fun normalizeLegacyDanmakuAreaCompat_should_map_legacy_fraction_steps_to_percent_steps() {
        assertEquals(0.2f, AppPrefs.normalizeLegacyDanmakuAreaCompat(1f / 6f), 0.0001f)
        assertEquals(0.3f, AppPrefs.normalizeLegacyDanmakuAreaCompat(0.25f), 0.0001f)
        assertEquals(0.7f, AppPrefs.normalizeLegacyDanmakuAreaCompat(2f / 3f), 0.0001f)
        assertEquals(0.8f, AppPrefs.normalizeLegacyDanmakuAreaCompat(0.75f), 0.0001f)
        assertEquals(1.0f, AppPrefs.normalizeLegacyDanmakuAreaCompat(1.0f), 0.0001f)
    }

    @Test
    fun normalizeDanmakuArea_should_snap_to_nearest_ten_percent_step() {
        assertEquals(0.1f, AppPrefs.normalizeDanmakuArea(0.09f), 0.0001f)
        assertEquals(0.3f, AppPrefs.normalizeDanmakuArea(0.26f), 0.0001f)
        assertEquals(0.6f, AppPrefs.normalizeDanmakuArea(0.55f), 0.0001f)
        // 非法值兜底到默认占屏比；39 号起默认 30%（原 100%）
        assertEquals(0.3f, AppPrefs.normalizeDanmakuArea(Float.NaN), 0.0001f)
    }
}
