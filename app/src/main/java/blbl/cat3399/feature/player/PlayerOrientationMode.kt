package blbl.cat3399.feature.player

import android.content.pm.ActivityInfo
import blbl.cat3399.core.prefs.AppPrefs

/** 屏幕方向模式：进入播放器时应用，返回列表时由系统按 Activity 生命周期恢复。 */
internal fun PlayerActivity.applyScreenOrientationMode(mode: String) {
    requestedOrientation =
        when (mode) {
            AppPrefs.SCREEN_ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            AppPrefs.SCREEN_ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            AppPrefs.SCREEN_ORIENTATION_LOCKED -> if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
}
