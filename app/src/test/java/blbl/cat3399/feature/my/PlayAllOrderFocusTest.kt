package blbl.cat3399.feature.my

import android.app.Application
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import blbl.cat3399.R
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.ui.BaseActivity
import blbl.cat3399.core.ui.popup.PopupHost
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
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], application = Application::class)
class PlayAllOrderFocusTest {
    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("blbl_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        BiliClient.init(context)
    }

    // 实际行为：无活动弹窗时，若焦点为 null、落在 R.id.sidebar 内（如左上角头像）或落在
    // R.id.main_container 之外（如弹窗停靠视图），需要把焦点拉回播放顺序按钮；
    // 若焦点已在目标按钮、在 main_container 内的其他控件，或已有新弹窗打开，则不抢焦点。
    @Test
    fun shouldReclaimOrderFocusCoversFallbackAndNavigationCases() {
        val context = RuntimeEnvironment.getApplication()
        val root = FrameLayout(context)
        val sidebar = FrameLayout(context).apply { id = R.id.sidebar }
        val avatar = View(context).apply { id = R.id.iv_sidebar_user }
        sidebar.addView(avatar)
        val mainContainer = FrameLayout(context).apply { id = R.id.main_container }
        val btnPlayAll = View(context).apply { id = R.id.btn_play_all }
        val btnPlayOrder = View(context).apply { id = R.id.btn_play_order }
        mainContainer.addView(btnPlayAll)
        mainContainer.addView(btnPlayOrder)
        val parking = View(context)
        root.addView(sidebar)
        root.addView(mainContainer)
        root.addView(parking)

        assertTrue(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = null, hasActiveModal = false))
        assertFalse(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = null, hasActiveModal = true))
        assertFalse(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = btnPlayOrder, hasActiveModal = false))
        assertFalse(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = btnPlayAll, hasActiveModal = false))
        assertTrue(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = avatar, hasActiveModal = false))
        assertFalse(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = avatar, hasActiveModal = true))
        assertTrue(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = parking, hasActiveModal = false))
        assertFalse(PlayAllOrderUi.shouldReclaimOrderFocus(btnPlayOrder, root, currentFocus = parking, hasActiveModal = true))
    }

    // 实际行为：PopupHost.dismissModal 收尾时先移除弹窗视图，再恢复底层容器的 descendantFocusability，
    // 随后执行 onDismiss 和 onRestoreFocus；动画结束与 220ms 兜底同时经过也只收尾一次；
    // 触控模式下若未能把焦点交还底层控件，会禁用停靠视图以免停留在左上角 (0, 0)。
    @Test
    fun dismissDetachesModalBeforeRestoringUnderlyingFocusAndRunsOnce() {
        val activity = Robolectric.buildActivity(BaseActivity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val host = PopupHost.from(activity)

        var modalDetachedBeforeDismiss = false
        var modalDetachedBeforeRestore = false
        var underlyingRestoredBeforeDismiss = false
        var underlyingRestoredBeforeRestore = false
        var dismissCalls = 0
        var restoreCalls = 0

        val handle =
            host.showModal(
                title = "播放顺序",
                contentView = View(activity),
                cancelable = true,
                actions = emptyList(),
                onDismiss = {
                    dismissCalls++
                    modalDetachedBeforeDismiss = !host.hasModalView()
                    underlyingRestoredBeforeDismiss = container.descendantFocusability != ViewGroup.FOCUS_BLOCK_DESCENDANTS
                },
                onRestoreFocus = {
                    restoreCalls++
                    modalDetachedBeforeRestore = !host.hasModalView()
                    underlyingRestoredBeforeRestore = container.descendantFocusability != ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    false
                },
            )
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
        assertTrue(host.hasModalView())

        handle.dismiss()
        ShadowLooper.idleMainLooper(300L, TimeUnit.MILLISECONDS)

        assertFalse(host.hasModalView())
        assertEquals(1, dismissCalls)
        assertEquals(1, restoreCalls)
        assertTrue(modalDetachedBeforeDismiss)
        assertTrue(modalDetachedBeforeRestore)
        assertTrue(underlyingRestoredBeforeDismiss)
        assertTrue(underlyingRestoredBeforeRestore)
        assertEquals(ViewGroup.FOCUS_BEFORE_DESCENDANTS, container.descendantFocusability)

        if (activity.window.decorView.isInTouchMode) {
            val contentRoot = activity.findViewById<FrameLayout>(android.R.id.content)
            val hostView = contentRoot.getChildAt(contentRoot.childCount - 1) as ViewGroup
            for (i in 0 until hostView.childCount) {
                val child = hostView.getChildAt(i)
                assertFalse(child.isFocused)
                assertFalse(child.isFocusable)
            }
        }
        activity.finish()
    }

    // 实际行为：onDismiss 中若立即打开新弹窗，旧弹窗不再调用 onRestoreFocus，底层容器保持屏蔽焦点。
    @Test
    fun dismissSkipsFocusRestoreWhenOnDismissOpensAnotherModal() {
        val activity = Robolectric.buildActivity(BaseActivity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val host = PopupHost.from(activity)

        var restoreCalls = 0
        val first =
            host.showModal(
                title = "first",
                contentView = View(activity),
                cancelable = true,
                actions = emptyList(),
                onDismiss = {
                    host.showModal(
                        title = "second",
                        contentView = View(activity),
                        cancelable = true,
                        actions = emptyList(),
                    )
                },
                onRestoreFocus = {
                    restoreCalls++
                    true
                },
            )

        first.dismiss()
        ShadowLooper.idleMainLooper(300L, TimeUnit.MILLISECONDS)

        assertEquals(0, restoreCalls)
        assertTrue(host.hasModalView())
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
        activity.finish()
    }
}
