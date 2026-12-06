package blbl.cat3399.core.ui.popup

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import blbl.cat3399.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], application = Application::class)
class SingleChoiceAdapterTest {
    // 禁选的行依旧可点，检查回调触发但不更改勾选、也不调用选中回调；允许后正常选中。
    @Test
    fun rejectedChoiceRemainsVisibleWithoutChangingSelection() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Blbl)
        val parent = FrameLayout(context)
        var allow = false
        var attempts = 0
        var picked = -1
        val adapter = AppPopup.SingleChoiceAdapter(
            items = listOf("1", "2"),
            checkedIndex = 0,
            isAvailable = { it == 0 || allow },
            canPick = { attempts++; allow },
            onPick = { picked = it },
        )
        assertEquals(2, adapter.itemCount)
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 1)
        assertEquals(0.4f, holder.itemView.findViewById<View>(R.id.tv_label).alpha, 0.001f)
        holder.itemView.performClick()
        assertEquals(1, attempts)
        assertEquals(-1, picked)
        adapter.onBindViewHolder(holder, 0)
        assertEquals(View.VISIBLE, holder.itemView.findViewById<View>(R.id.tv_check).visibility)
        adapter.onBindViewHolder(holder, 1)
        assertEquals(View.GONE, holder.itemView.findViewById<View>(R.id.tv_check).visibility)

        allow = true
        adapter.onBindViewHolder(holder, 1)
        assertEquals(1f, holder.itemView.findViewById<View>(R.id.tv_label).alpha, 0.001f)
        holder.itemView.performClick()
        assertEquals(2, attempts)
        assertEquals(1, picked)
        adapter.onBindViewHolder(holder, 1)
        assertEquals(View.VISIBLE, holder.itemView.findViewById<View>(R.id.tv_check).visibility)
    }
}
