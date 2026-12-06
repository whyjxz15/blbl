package blbl.cat3399.feature.player

import android.os.Handler
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerAutoResumeDispatchTest {
    // 实际行为：任务投递后执行前读取令牌、取消状态和目标索引；全部有效才调用切集。
    // 测试主线程队列的延迟执行及状态变化，不替代完整播放器或设备集成测试。
    @Test
    fun postedSwitchRechecksCancellationTokenAndTargetBeforeRunning() {
        val parts = listOf(
            PlayerPlaylistItem(bvid = "bv1", cid = 100L),
            PlayerPlaylistItem(bvid = "bv1", cid = 200L),
        )
        var cancelled = false
        var token = 7
        var currentIndex = 0
        var switches = 0
        fun schedule() {
            postAutoResumePartSwitch(
                post = { action -> Handler(Looper.getMainLooper()).post { action() } },
                canSwitch = {
                    token == 7 && !cancelled &&
                        findAutoResumePartSwitchIndex(parts, "bv1", 100L, 200L, null, currentIndex) == 1
                },
                switchPart = { switches++ },
            )
        }

        schedule()
        assertEquals(0, switches)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, switches)

        schedule()
        cancelled = true
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, switches)

        cancelled = false
        schedule()
        token = 8
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, switches)

        token = 7
        schedule()
        currentIndex = 1
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, switches)
    }
}
