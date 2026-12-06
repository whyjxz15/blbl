@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package blbl.cat3399.feature.video

import android.app.Application
import blbl.cat3399.core.model.VideoCard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], application = Application::class)
class VideoCardFeedbackTest {
    @After
    fun clear() = VideoCardVisibilityFilter.clearSessionState()

    // 实际行为：等待反馈完成；成功后隐藏、通知移除和提示，异常时只提示，卡片保留。
    // 视频与 UP 主两条路径分别调用对应反馈，重复点击在请求进行中不会再次发出。
    @Test
    fun feedbackFailureKeepsCardAndSuccessHidesOnlyAfterResponse() = runTest {
        for (id in listOf(VideoCardQuickActionId.VIDEO_DISLIKE, VideoCardQuickActionId.UP_DISLIKE)) {
            VideoCardVisibilityFilter.clearSessionState()
            val card = VideoCard(
                bvid = "BV1xx411c7mD", cid = 1L, title = "test", coverUrl = "", durationSec = 0,
                ownerName = "up", ownerFace = null, ownerMid = 42L,
                view = null, danmaku = null, pubDate = null, pubDateText = null,
            )
            var response = CompletableDeferred<Unit>()
            var calls = 0
            var removed = 0
            val messages = mutableListOf<String>()
            val feedback: suspend (VideoCard) -> Unit = { calls++; response.await() }
            val controller = VideoCardActionController(
                context = RuntimeEnvironment.getApplication(),
                scope = this,
                dismissBehavior = VideoCardDismissBehavior.DeleteHistory,
                onOpenDetail = { _, _ -> error("unexpected") },
                onOpenUp = { error("unexpected") },
                onCardRemoved = { removed++ },
                videoFeedback = feedback,
                upFeedback = feedback,
                feedbackDispatcher = StandardTestDispatcher(testScheduler),
                feedbackMessage = { messages.add(it.toString()) },
            )
            val action = VideoCardQuickAction(id, null, "test")
            controller.onActionSelected(card, 0, action)
            controller.onActionSelected(card, 0, action)
            runCurrent()
            assertEquals(1, calls)
            assertEquals(listOf(card), VideoCardVisibilityFilter.filterVisible(listOf(card)))
            assertEquals(0, removed)
            response.completeExceptionally(IllegalStateException("feedback failed"))
            runCurrent()
            assertEquals(listOf(card), VideoCardVisibilityFilter.filterVisible(listOf(card)))
            assertEquals(0, removed)
            assertEquals(listOf("feedback failed"), messages)

            response = CompletableDeferred()
            controller.onActionSelected(card, 0, action)
            runCurrent()
            assertEquals(2, calls)
            assertEquals(listOf(card), VideoCardVisibilityFilter.filterVisible(listOf(card)))
            response.complete(Unit)
            runCurrent()
            assertEquals(emptyList<VideoCard>(), VideoCardVisibilityFilter.filterVisible(listOf(card)))
            assertEquals(1, removed)
            assertEquals(2, messages.size)
        }
    }
}
